package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.MessageActionItem
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.ShowMessageRequestParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.jsonrpc.messages.NotificationMessage
import org.eclipse.lsp4j.jsonrpc.messages.RequestMessage
import org.eclipse.lsp4j.jsonrpc.messages.ResponseMessage
import org.eclipse.lsp4j.launch.LSPLauncher
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Test
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.testing.LIVELOCK_SECONDS
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** The rules of the messages that hold the server up, fed with a clock and stacks of the tests' own, and one real hold-up. */
class MessageWatchTest {
    private val logged = mutableListOf<Pair<Boolean, String>>()
    private val events = HealthEvents { warning, text -> logged += warning to text }
    private val shown = mutableListOf<String>()
    private val clock = AtomicLong(1_000 * SECOND)
    private val messages = InFlightMessages(clock::get)
    private val watch = MessageWatch(events, { shown += it }) { STACK }

    @Test
    fun `a message that holds up the reader is warned of at 10 s, then at 30 s and at each twice as long, with its frames`() {
        val open = messages.received("textDocument/didOpen", null, didOpen("file:///work/lib/src/main/x/Mapping.x"))
        val warnedAt =
            (1L..300L).filter { second ->
                clock.set(open.received + second * SECOND)
                val before = logged.size
                look()
                logged.size > before
            }
        assertThat(warnedAt).containsExactly(10L, 30L, 60L, 120L, 240L)
        assertThat(logged.first()).isEqualTo(
            true to
                "The server has spent 10 s on textDocument/didOpen Mapping.x, and reads no other message until it ends; " +
                "it is in XdkWorkspaceDiscovery.Catalog.modules ← XdkAdapter.installDiscoveredCatalog ← " +
                "XdkAdapter.refreshDocumentHeader ← XdkAdapter.updateDocument ← XtcTextDocumentService.analyze",
        )
        assertThat(logged[2].second).startsWith("The server has spent 1 min 0 s on textDocument/didOpen Mapping.x")
        assertThat(logged).allMatch { it.first }
    }

    @Test
    fun `a check that comes late warns once, and the next warning is at the next interval after it`() {
        val open = messages.received("textDocument/didOpen", null, didOpen("file:///Mapping.x"))
        clock.set(open.received + 45 * SECOND)
        look()
        clock.set(open.received + 55 * SECOND)
        look()
        assertThat(logged).hasSize(1)
        assertThat(logged.single().second).startsWith("The server has spent 45 s on")
        clock.set(open.received + 60 * SECOND)
        look()
        assertThat(logged).hasSize(2)
    }

    @Test
    fun `a message that ends after a warning is said to have ended, and how long it took, and one that ends sooner says nothing`() {
        val quick = messages.received("textDocument/didChange", null, didOpen("file:///Quick.x"))
        clock.addAndGet(9 * SECOND)
        look()
        messages.dispatched(quick)
        clock.addAndGet(5 * SECOND)
        look()
        assertThat(logged).isEmpty()

        val open = messages.received("textDocument/didOpen", null, didOpen("file:///Mapping.x"))
        clock.addAndGet(12 * SECOND)
        look()
        clock.addAndGet(3 * SECOND)
        messages.dispatched(open)
        // the check comes after the message ended, which it times by its end
        clock.addAndGet(4 * SECOND)
        look()
        assertThat(logged).hasSize(2)
        assertThat(logged.last()).isEqualTo(
            false to "The server has finished textDocument/didOpen Mapping.x, after 15 s, and reads messages again",
        )
        look()
        assertThat(logged).hasSize(2)
    }

    @Test
    fun `the next message that holds up the reader is warned of anew, after the first is said to have ended`() {
        val first = messages.received("textDocument/didOpen", null, didOpen("file:///A.x"))
        clock.addAndGet(11 * SECOND)
        look()
        messages.dispatched(first)
        val second = messages.received("textDocument/didOpen", null, didOpen("file:///B.x"))
        clock.addAndGet(11 * SECOND)
        look()
        assertThat(logged.map { it.first to it.second.substringBefore(",") }).containsExactly(
            true to "The server has spent 11 s on textDocument/didOpen A.x",
            false to "The server has finished textDocument/didOpen A.x",
            true to "The server has spent 11 s on textDocument/didOpen B.x",
        )
        messages.dispatched(second)
    }

    @Test
    fun `the user is shown one line of a hold-up of 30 s, and of another only five minutes after it`() {
        fun holdUp(
            file: String,
            seconds: Long,
        ) {
            val message = messages.received("textDocument/didOpen", null, didOpen("file:///$file"))
            repeat((seconds / 5).toInt()) {
                clock.addAndGet(5 * SECOND)
                look()
            }
            messages.dispatched(message)
            look()
        }
        holdUp("A.x", 25)
        assertThat(shown).isEmpty()
        holdUp("B.x", 120)
        assertThat(shown).containsExactly(
            "The Ecstasy server has been busy for 30 s with textDocument/didOpen B.x; requests wait until it ends. " +
                "Its log has the details.",
        )
        // a minute later: logged, not shown
        clock.addAndGet(60 * SECOND)
        holdUp("C.x", 60)
        assertThat(shown).hasSize(1)
        assertThat(logged.map { it.second }).anyMatch { it.startsWith("The server has spent 30 s on textDocument/didOpen C.x") }
        // one that lasts until five minutes after the first was shown is shown then
        holdUp("D.x", 200)
        assertThat(shown).hasSize(2)
        assertThat(shown.last()).startsWith("The Ecstasy server has been busy for 1 min 30 s with textDocument/didOpen D.x")
    }

    @Test
    fun `a request that the server has not answered in a minute is warned of, and its answer said, one at a time`() {
        val definition = messages.received("textDocument/definition", Either.forRight(42), position("file:///src/Consumer.x"))
        messages.dispatched(definition)
        val pull = messages.received("workspace/diagnostic", Either.forRight(41), null)
        messages.dispatched(pull)
        clock.addAndGet(SECOND)
        val hover = messages.received("textDocument/hover", Either.forLeft("h"), position("file:///src/Other.x"))
        messages.dispatched(hover)
        clock.addAndGet(58 * SECOND)
        look("1 running, #7 compile file:///src/Library.x, and 2 queued")
        assertThat(logged).isEmpty()
        clock.addAndGet(5 * SECOND)
        look("1 running, #7 compile file:///src/Library.x, and 2 queued")
        assertThat(logged).containsExactly(
            true to
                "The server has not answered textDocument/definition Consumer.x (request 42) in 1 min 4 s; it reads other messages " +
                "meanwhile, so the request waits on other work: the compile queue's, 1 running, #7 compile file:///src/Library.x, " +
                "and 2 queued",
        )
        clock.addAndGet(6 * SECOND)
        messages.answered(Either.forRight(42))
        look()
        assertThat(logged.drop(1)).containsExactly(
            false to "The server has answered textDocument/definition Consumer.x (request 42), after 1 min 10 s",
            true to "The server has not answered textDocument/hover Other.x (request h) in 1 min 9 s; it reads other messages " +
                "meanwhile, so the request waits on other work",
        )
        // the workspace pull waits by design
        messages.answered(Either.forLeft("h"))
        clock.addAndGet(600 * SECOND)
        look()
        assertThat(logged.last().second).startsWith("The server has answered textDocument/hover Other.x")
        assertThat(logged).noneMatch { it.second.contains("workspace/diagnostic") }
    }

    @Test
    fun `a request whose handler holds up the reader is warned of as such, not as one that waits for its answer`() {
        val definition = messages.received("textDocument/definition", Either.forRight(7), position("file:///A.x"))
        clock.addAndGet(70 * SECOND)
        look()
        assertThat(logged.map { it.second }).singleElement().satisfies({
            assertThat(it).startsWith("The server has spent 1 min 10 s on textDocument/definition A.x (request 7), and reads no other")
        })
        messages.dispatched(definition)
    }

    @Test
    fun `the wire's trace keeps the message that the reader handles, and each request until its answer is written`() {
        ProtocolTrace(messages = messages).use { trace ->
            val seen = mutableListOf<InFlightMessages.Received?>()
            val received =
                trace.wrap(
                    {
                        seen += messages.reading()
                        seen += messages.outstanding().singleOrNull()
                    },
                    received = true,
                )
            val written = trace.wrap({}, received = false)
            received.consume(
                RequestMessage().apply {
                    id = "3"
                    method = "textDocument/hover"
                    params = position("file:///A.x")
                },
            )
            assertThat(seen.map { it?.method }).containsExactly("textDocument/hover", "textDocument/hover")
            assertThat(seen[0]?.thread).isSameAs(Thread.currentThread())
            assertThat(seen[0]?.dispatched).isNotEqualTo(InFlightMessages.UNFINISHED)
            assertThat(messages.reading()).isNull()
            assertThat(messages.outstanding()).hasSize(1)
            written.consume(
                ResponseMessage().apply {
                    id = "3"
                    result = null
                },
            )
            assertThat(messages.outstanding()).isEmpty()
            assertThat(seen[0]?.answered).isNotEqualTo(InFlightMessages.UNFINISHED)

            seen.clear()
            received.consume(
                NotificationMessage().apply {
                    method = "textDocument/didOpen"
                    params = didOpen("file:///B.x")
                },
            )
            assertThat(seen[0]?.let(MessageWatch::subject)).isEqualTo("textDocument/didOpen B.x")
            assertThat(seen[1]).isNull()
            assertThat(messages.reading()).isNull()
        }
    }

    @Test
    fun `a stack is named by its top frames of the server's own code, without the wire's, and each frame once`() {
        assertThat(serverFrames(STACK)).isEqualTo(
            "XdkWorkspaceDiscovery.Catalog.modules ← XdkAdapter.installDiscoveredCatalog ← XdkAdapter.refreshDocumentHeader ← " +
                "XdkAdapter.updateDocument ← XtcTextDocumentService.analyze",
        )
        assertThat(serverFrames(STACK, count = 10)).endsWith(
            "XtcTextDocumentService.analyze ← XtcTextDocumentService.didOpen ← XtcTextDocumentService.change ← " +
                "XtcTextDocumentService.didOpen",
        )
        assertThat(serverFrames(arrayOf(frame("java.lang.Object", "wait")))).isEmpty()
    }

    @Test
    fun `a didOpen whose handler holds up the server's reader is named with its file and the handler's frame`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val server = XtcLanguageServer(BlockingAdapter(entered, release))
        val toServer = PipedOutputStream()
        val serverInput = PipedInputStream(toServer, PIPE)
        val toClient = PipedOutputStream()
        val clientInput = PipedInputStream(toClient, PIPE)
        val serving = Thread.ofPlatform().start { launchStdio(server, serverInput, toClient) }
        val clientThreads = Executors.newVirtualThreadPerTaskExecutor()
        val launcher = LSPLauncher.createClientLauncher(QuietClient(), clientInput, toServer, clientThreads, null)
        val listening = launcher.startListening()
        val remote = launcher.remoteProxy
        try {
            remote.initialize(InitializeParams()).awaited()
            remote.initialized(InitializedParams())
            remote.textDocumentService.didOpen(didOpen("file:///work/src/Mapping.x"))
            check(entered.awaited())
            val hover = remote.textDocumentService.hover(position("file:///work/src/Mapping.x"))
            val open = checkNotNull(server.messages.reading())
            // the handler counts down before it parks, and the warning says it waits only once it does
            awaitUntil("the didOpen's handler waits") { open.thread.state == Thread.State.TIMED_WAITING }
            val watch = MessageWatch(events)
            watch.check(0, open.received + 12 * SECOND, open, server.messages.outstanding())
            assertThat(logged).singleElement().satisfies({ (warning, text) ->
                assertThat(warning).isTrue()
                assertThat(text)
                    .startsWith(
                        "The server has spent 12 s on textDocument/didOpen Mapping.x, and reads no other message until it ends; it waits in ",
                    ).contains("BlockingAdapter.affectedAnalysisScopes", "XtcTextDocumentService.didOpen")
            })
            // the reader reads the hover only once the didOpen has ended
            assertThat(hover).isNotDone()
            release.countDown()
            hover.awaited()
            watch.check(0, server.messages.clock(), server.messages.reading(), server.messages.outstanding())
            assertThat(logged.last().first).isFalse()
            assertThat(logged.last().second).startsWith("The server has finished textDocument/didOpen Mapping.x, after ")
            remote.shutdown().awaited()
            remote.exit()
        } finally {
            release.countDown()
            toServer.close()
            serving.awaited()
            toClient.close()
            listening.cancel(true)
            clientThreads.shutdownNow()
        }
    }

    private fun look(compiler: String? = null) =
        watch.check(clock.get() / 1_000_000, clock.get(), messages.reading(), messages.outstanding(), compiler)

    /** A client that shows and logs nothing, and answers no request of the server's but by failing it, as lsp4j's defaults do. */
    private class QuietClient : LanguageClient {
        override fun telemetryEvent(value: Any?) = Unit

        override fun publishDiagnostics(diagnostics: PublishDiagnosticsParams?) = Unit

        override fun showMessage(message: MessageParams?) = Unit

        override fun showMessageRequest(request: ShowMessageRequestParams?): CompletableFuture<MessageActionItem?> =
            CompletableFuture.completedFuture(null)

        override fun logMessage(message: MessageParams?) = Unit
    }

    /** An adapter whose didOpen holds up the reader, where it says which scopes the change affects, until released. */
    private class BlockingAdapter(
        private val entered: CountDownLatch,
        private val release: CountDownLatch,
    ) : Adapter by MockAdapter() {
        override fun affectedAnalysisScopes(uri: String): Set<String> {
            entered.countDown()
            // a wait of its own, which puts no frames of org.xvm.testing above the handler's
            check(release.await(LIVELOCK_SECONDS, TimeUnit.SECONDS))
            return emptySet()
        }
    }

    private companion object {
        const val SECOND = 1_000_000_000L
        const val PIPE = 1 shl 16

        fun didOpen(uri: String) = DidOpenTextDocumentParams(TextDocumentItem(uri, "ecstasy", 1, "module Mapping {}"))

        fun position(uri: String) = HoverParams(TextDocumentIdentifier(uri), Position(0, 0))

        fun frame(
            type: String,
            method: String,
        ) = StackTraceElement(type, method, null, -1)

        /** The stack of the didOpen that held up a user's server for minutes, innermost first. */
        val STACK =
            arrayOf(
                frame("java.util.HashMap", "get"),
                frame("org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery\$Catalog", "modules"),
                frame("org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery\$Catalog", "modules\$lambda\$2"),
                frame("org.xvm.lsp.adapter.xdk.XdkAdapter", "installDiscoveredCatalog"),
                frame("org.xvm.lsp.adapter.xdk.XdkAdapter", "refreshDocumentHeader\$default"),
                frame("org.xvm.lsp.adapter.xdk.XdkAdapter", "updateDocument"),
                frame("org.xvm.lsp.server.XtcTextDocumentService", "analyze"),
                frame("org.xvm.lsp.server.XtcTextDocumentService", "didOpen\$lambda\$5"),
                frame("org.xvm.lsp.server.XtcTextDocumentService", "change"),
                frame("org.xvm.lsp.server.XtcTextDocumentService", "didOpen"),
                frame("org.xvm.lsp.util.ExecutionTrace", "within"),
                frame("org.xvm.lsp.server.ProtocolTrace", "wrap\$lambda\$0"),
                frame("org.xvm.lsp.server.ProtocolLifecycle", "wrap\$lambda\$0"),
                frame("org.eclipse.lsp4j.jsonrpc.json.StreamMessageProducer", "listen"),
            )
    }
}
