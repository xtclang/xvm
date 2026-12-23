package org.xvm.lsp.server

import ch.qos.logback.classic.Level
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.lsp.loggedAtDebug
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.milliseconds

/**
 * A request's lines in server.log ([RequestLog]): its start and its end at DEBUG, as a client sends many, such as a pull
 * of each open document's diagnostics and its Run lenses every few seconds; its end at INFO only when it failed with an
 * internal error, or took [RequestLog.SLOW] or more and does not wait by design. XdkPullDiagnosticsTest has the slow ones.
 */
class RequestLogTest {
    /** The lines that the server's loggers log at DEBUG and above while a test's body runs, by level. */
    private val lines = CopyOnWriteArrayList<Pair<Level, String>>()

    @Test
    fun `a request's start and end are at DEBUG, a text document query's and the server's own alike`() {
        loggedAtDebug(lines) {
            server(MockAdapter()) { server ->
                server.textDocumentService.hover(hover()).awaited()
                server.runLenses(TextDocumentIdentifier(URI)).awaited()
                server.tests().awaited()
                server.healthCheck().awaited()
                // a query's end is logged once its result is complete, which its caller can hear of first
                awaitLine(Level.DEBUG, "textDocument/hover: completed in ")
            }
        }
        // the query's start and end, its work's, within it, and the server's own requests' start and end; a start that
        // asks of nothing in particular, as the health check's, names the request alone
        assertThat(requests().map { it.second.substringBefore(" in ").substringBefore(", ") }).containsExactlyInAnyOrder(
            "textDocument/hover: $URI",
            "textDocument/hover: $URI at 0:0",
            "textDocument/hover: no result",
            "textDocument/hover: completed",
            "xtc/runLenses: $URI",
            "xtc/runLenses: 0 lenses",
            "xtc/tests: test modules",
            "xtc/tests: completed",
            "xtc/healthCheck",
            "xtc/healthCheck: {healthy=true",
        )
        assertThat(requests()).allSatisfy { assertThat(it.first).isEqualTo(Level.DEBUG) }
    }

    @Test
    fun `a request that fails with an internal error ends at INFO, once, and one that is refused at DEBUG`() {
        val health = AtomicReference<() -> Boolean> { true }
        val failing =
            object : Adapter by MockAdapter() {
                override fun getHoverInfo(
                    uri: String,
                    line: Int,
                    column: Int,
                ): String = error("hover failed")

                // the server's initialize checks the adapter's health too, which is not one of its requests
                override fun healthCheck(): Boolean = health.get()()
            }
        loggedAtDebug(lines) {
            server(failing) { server ->
                assertThatThrownBy { server.textDocumentService.hover(hover()).awaited() }
                health.set { error("health check failed") }
                assertThatThrownBy { server.healthCheck().awaited() }
                health.set { throw ResponseErrorException(ResponseError(ResponseErrorCode.InvalidParams, "refused", null)) }
                assertThatThrownBy { server.healthCheck().awaited() }
                // the query's own end, at INFO: its work's, at DEBUG, starts alike and is logged before the caller hears
                // of the failure, which can be before the query's end
                awaitLine(Level.INFO, "textDocument/hover: failed in ")
            }
        }
        // the query's own end, not its work's, which is within it
        assertThat(requests().filter { it.first == Level.INFO }.map { it.second.substringBefore(" in ") })
            .containsExactlyInAnyOrder("textDocument/hover: failed", "xtc/healthCheck: failed")
        assertThat(lines.filter { it.first == Level.ERROR }.map { it.second })
            .containsExactly("textDocument/hover: request failed for $URI")
        assertThat(requests().filter { it.first == Level.DEBUG }.map { it.second.substringBefore(" in ") })
            .containsExactlyInAnyOrder(
                "textDocument/hover: $URI",
                "textDocument/hover: $URI at 0:0",
                "textDocument/hover: failed",
                "xtc/healthCheck",
                "xtc/healthCheck",
                "xtc/healthCheck: rejected",
            )
    }

    @Test
    fun `an end is at INFO from the threshold on, unless the request waits by design, or of an internal error`() {
        val logger = LoggerFactory.getLogger("org.xvm.lsp.requests")
        val below = RequestLog.SLOW - 1.milliseconds
        val longer = RequestLog.SLOW * 3
        val modified = ResponseErrorException(ResponseError(ResponseErrorCode.ContentModified, "", null))
        loggedAtDebug(lines) {
            RequestLog.ended(logger, "a", "completed", below)
            RequestLog.ended(logger, "b", "completed", RequestLog.SLOW)
            RequestLog.ended(logger, "c", RequestLog.outcome(IllegalStateException()), below)
            RequestLog.ended(logger, "d", RequestLog.outcome(CancellationException()), below)
            RequestLog.ended(logger, "e", RequestLog.outcome(CancellationException()), RequestLog.SLOW)
            RequestLog.ended(logger, "f", RequestLog.outcome(modified), below)
            RequestLog.ended(logger, "g", "3 lenses", below, failed = false)
            RequestLog.ended(logger, "h", RequestLog.FAILED, longer, inner = true)
            MessageWatch.WAITING_BY_DESIGN.sorted().forEach { RequestLog.ended(logger, it, "completed", longer) }
            RequestLog.ended(logger, "workspace/diagnostic", RequestLog.FAILED, below)
        }
        assertThat(lines.map { "${it.first} ${it.second.substringBefore(" in ")}" }).containsExactly(
            "DEBUG a: completed",
            "INFO b: completed",
            "INFO c: failed",
            "DEBUG d: canceled",
            "INFO e: canceled",
            "DEBUG f: rejected",
            "DEBUG g: 3 lenses",
            "DEBUG h: failed",
            "DEBUG workspace/diagnostic: completed",
            "DEBUG xtc/build: completed",
            "DEBUG xtc/heapReport: completed",
            "DEBUG xtc/run: completed",
            "INFO workspace/diagnostic: failed",
        )
    }

    /** The lines of the requests' starts and ends. */
    private fun requests() = lines.filter { (_, line) -> METHODS.any { line == it || line.startsWith("$it: ") } }

    private fun awaitLine(
        level: Level,
        prefix: String,
    ) = awaitUntil("$level $prefix") { lines.any { it.first == level && it.second.startsWith(prefix) } }

    private fun hover() = HoverParams(TextDocumentIdentifier(URI), Position(0, 0))

    private fun server(
        adapter: Adapter,
        body: (XtcLanguageServer) -> Unit,
    ) = XtcLanguageServer(adapter).use { server ->
        server.connect(mock(LanguageClient::class.java))
        server.initialize(InitializeParams()).awaited()
        body(server)
    }

    private companion object {
        const val URI = "file:///Requests.x"

        val METHODS = listOf("textDocument/hover", "xtc/runLenses", "xtc/tests", "xtc/healthCheck")
    }
}
