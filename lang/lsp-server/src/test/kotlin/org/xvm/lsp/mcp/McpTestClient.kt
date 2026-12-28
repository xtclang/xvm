package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.xvm.testing.awaited
import org.xvm.testing.what
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.Pipe
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue

/** The `_meta` members of a modern request of the tests: its revision and the client's capabilities. */
internal const val MODERN = """"$PROTOCOL_VERSION": "2026-07-28", "$CLIENT_CAPABILITIES": {}"""

/**
 * A client of the MCP server that [serve] serves over pipes, as a host speaks to a stdio server: [request] and [send]
 * write lines to the server's input, and [next] takes the server's next message. [end] ends the input and waits for the
 * server to end.
 */
internal class McpClient(
    serve: (input: InputStream, output: OutputStream) -> Unit,
) : AutoCloseable {
    private val toServer = Pipe.open()
    private val fromServer = Pipe.open()
    private val input = Channels.newOutputStream(toServer.sink())
    private val messages = LinkedBlockingQueue<JsonObject>()

    private val served: CompletableFuture<Void> =
        CompletableFuture.runAsync({
            try {
                serve(Channels.newInputStream(toServer.source()), Channels.newOutputStream(fromServer.sink()))
            } finally {
                fromServer.sink().close()
            }
        }) { Thread.ofVirtual().name("mcp-server").start(it) }

    private val read: CompletableFuture<Void> =
        CompletableFuture.runAsync({
            BufferedReader(InputStreamReader(Channels.newInputStream(fromServer.source()), Charsets.UTF_8))
                .lineSequence()
                .forEach { messages += JsonParser.parseString(it).asJsonObject }
        }) { Thread.ofVirtual().name("mcp-client").start(it) }

    fun send(line: String) {
        input.write((line + "\n").toByteArray(Charsets.UTF_8))
        input.flush()
    }

    /** A modern request [id] of [method], whose params are [members] and the modern `_meta` [meta]. */
    fun request(
        id: Any,
        method: String,
        members: String = "",
        meta: String = "{$MODERN}",
    ) = send(
        """{"jsonrpc": "2.0", "id": ${if (id is String) "\"$id\"" else id}, "method": "$method", "params": {"_meta": $meta""" +
            (if (members.isEmpty()) "" else ", $members") + "}}",
    )

    /** A request [id] of [method], with [params] as they are, as a legacy client sends it. */
    fun legacy(
        id: Int,
        method: String,
        params: String = "{}",
    ) = send("""{"jsonrpc": "2.0", "id": $id, "method": "$method", "params": $params}""")

    fun next(): JsonObject = messages.awaited(what { "a message from the server" })

    fun endInput() = input.close()

    /** Ends the input, waits for the server to end, and gives the messages it sent that no [next] took. */
    fun end(): List<JsonObject> {
        endInput()
        served.awaited("the server to end with its input")
        read.awaited("the server's output to end")
        return generateSequence { messages.poll() }.toList()
    }

    override fun close() {
        end()
    }
}
