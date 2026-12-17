package org.xvm.lsp.run

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.eclipse.lsp4j.services.LanguageClient
import org.mockito.Mockito.mock
import org.xvm.debug.DebugStream
import org.xvm.lsp.cli.serveDebugAdapter
import org.xvm.lsp.protocol.DebugMessageParams
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.server.DebugSessions
import org.xvm.lsp.server.EmbeddedRuns
import org.xvm.testing.awaited
import org.xvm.testing.what
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.Pipe
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import kotlin.time.Duration

/** Records the DAP messages that debug sessions send their client. */
internal class DebugClient :
    XtcClientProtocol,
    LanguageClient by mock(LanguageClient::class.java) {
    private val messages = LinkedBlockingQueue<DebugMessageParams>()

    override fun debugMessage(params: DebugMessageParams) {
        messages.add(params)
    }

    // a debug session's program reports through DAP events, not the run notifications
    override fun runOutput(params: RunOutputParams) = error("run output outside the debug session: $params")

    override fun runExited(params: RunExitedParams) = error("run exit outside the debug session: $params")

    /** The session's messages, in order, up to the first that satisfies [last]. */
    fun until(
        sessionId: String,
        last: (JsonObject) -> Boolean,
    ): List<JsonObject> {
        val received = mutableListOf<JsonObject>()
        while (received.none(last)) {
            val next = messages.awaited(what { "a DAP message after $received" })
            if (next.sessionId == sessionId) received += next.message
        }
        return received
    }

    /** The body of the session's next response to [command]. */
    fun responseBody(
        sessionId: String,
        command: String,
    ): JsonObject = until(sessionId) { it.response == command }.last()["body"].asJsonObject

    /** The body of the session's next [event]. */
    fun eventBody(
        sessionId: String,
        event: String,
    ): JsonObject = until(sessionId) { it.event == event }.last()["body"].asJsonObject
}

/** Sends a DAP request; without [arguments], it has none, as VS Code sends `configurationDone`. */
internal fun DebugSessions.request(
    sessionId: String,
    seq: Int,
    command: String,
    arguments: String? = null,
) = receive(DebugMessageParams(sessionId, JsonParser.parseString(requestJson(seq, command, arguments)).asJsonObject))

/** A DAP request's JSON; without [arguments], it has none. */
internal fun requestJson(
    seq: Int,
    command: String,
    arguments: String?,
) = """{"seq": $seq, "type": "request", "command": "$command"${arguments?.let { ", \"arguments\": $it" }.orEmpty()}}"""

/**
 * A DAP client over a byte stream in DAP's own framing ([DebugStream]), as a client without the language server speaks
 * to the debug adapter's stdio mode: [request] writes to the adapter's input, and [until] takes the adapter's messages,
 * which a thread of its own reads as they come. Closing it ends the adapter's input, which ends the session.
 */
internal class DapStreamClient(
    fromAdapter: InputStream,
    private val toAdapter: OutputStream,
) : AutoCloseable {
    private val stream = DebugStream(fromAdapter, toAdapter)
    private val messages = LinkedBlockingQueue<JsonObject>()

    /** Completes once the adapter's output ends; fails if it carried anything but DAP's messages. */
    val ended: CompletableFuture<Void> =
        CompletableFuture.runAsync({
            generateSequence(stream::read).forEach { messages += JsonParser.parseString(it).asJsonObject }
        }) { Thread.ofVirtual().name("dap-stream-client").start(it) }

    /** Sends a DAP request; without [arguments], it has none. */
    fun request(
        seq: Int,
        command: String,
        arguments: String? = null,
    ) = stream.write(requestJson(seq, command, arguments))

    /** The adapter's messages, in order, up to the first that satisfies [last]. */
    fun until(last: (JsonObject) -> Boolean): List<JsonObject> {
        val received = mutableListOf<JsonObject>()
        while (received.none(last)) received += messages.awaited(what { "a DAP message after $received" })
        return received
    }

    /** The adapter's messages not taken yet, once its output has ended. */
    fun rest(): List<JsonObject> {
        ended.awaited("the debug adapter's output to end")
        return generateSequence { messages.poll() }.toList()
    }

    override fun close() = toAdapter.close()

    companion object {
        /**
         * What [use] answers with a client of the debug adapter's stdio mode, which [serveDebugAdapter] serves with [runs]
         * and [answerLimit] in this process, over pipes; then the adapter's input ends, and its session with it, which
         * this waits for.
         */
        fun <T> stdio(
            runs: EmbeddedRuns,
            answerLimit: Duration = DebugStream.ANSWER_LIMIT,
            use: (DapStreamClient) -> T,
        ): T {
            val toAdapter = Pipe.open()
            val fromAdapter = Pipe.open()
            val served =
                CompletableFuture.runAsync({
                    serveDebugAdapter(
                        runs,
                        Channels.newInputStream(toAdapter.source()),
                        Channels.newOutputStream(fromAdapter.sink()),
                        answerLimit,
                    )
                }) { Thread.ofVirtual().name("stdio-debug-adapter").start(it) }
            val result = DapStreamClient(Channels.newInputStream(fromAdapter.source()), Channels.newOutputStream(toAdapter.sink())).use(use)
            served.awaited("the debug adapter to end with its input")
            fromAdapter.sink().close()
            return result
        }
    }
}

/** The top frame of the stopped fiber [thread], as the session [sessionId] answers a stackTrace request [seq] of [client]. */
internal fun DebugSessions.topFrame(
    client: DebugClient,
    sessionId: String,
    seq: Int,
    thread: Int,
): JsonObject {
    request(sessionId, seq, "stackTrace", """{"threadId": $thread}""")
    return client
        .responseBody(sessionId, "stackTrace")["stackFrames"]
        .asJsonArray
        .first()
        .asJsonObject
}

internal val JsonObject.event get() = takeIf { it["type"]?.asString == "event" }?.get("event")?.asString

internal val JsonObject.response get() = takeIf { it["type"]?.asString == "response" }?.get("command")?.asString

/** Writes [text] to the file [path] in [directory], with the directories it is in, and answers the file's URI. */
internal fun writeSource(
    directory: Path,
    path: String,
    text: String,
): String {
    val file = directory.resolve(path).toFile()
    file.parentFile.mkdirs()
    file.writeText(text)
    return file.toURI().toString()
}
