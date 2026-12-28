package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.xvm.testing.LIVELOCK
import org.xvm.testing.awaited
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration

/**
 * The MCP server speaks both eras over one stream in stdio's framing. A modern request is served by itself, with the
 * modern marks on its answer; a legacy client opens the stream with `initialize`, and its answers have the legacy shape,
 * while a modern request on the same stream is still served as modern. A request that the server can't serve gets an
 * error that says why, and the stream goes on. A cancelled call sends nothing more, and its tool sees the interrupt;
 * progress goes out in increasing order. The end of the input answers the calls read by then, cancels those that still run
 * once their limit has passed, each with an error that says so, and waits for no client that has stopped reading.
 */
class McpServerTest {
    @Test
    fun `a modern request is served by itself, its answer complete, signed and, for discover and list, cacheable`() {
        client(server()).use { client ->
            client.request(1, "server/discover")
            val discovered = client.next().result()
            assertThat(discovered["supportedVersions"].asJsonArray.map { it.asString }).containsExactly("2026-07-28")
            assertThat(discovered["capabilities"].asJsonObject.has("tools")).isTrue()
            assertThat(discovered["instructions"].asString).isEqualTo(INSTRUCTIONS)
            assertModern(discovered, cacheable = true)

            client.request("list", "tools/list")
            val listed = client.next()
            assertThat(listed["id"].asString).isEqualTo("list")
            val tools = listed.result()["tools"].asJsonArray.map { it.asJsonObject }
            assertThat(tools.map { it["name"].asString }).containsExactly("echo", "wait", "count", "fail")
            assertThat(
                tools
                    .first()["inputSchema"]
                    .asJsonObject["required"]
                    .asJsonArray
                    .single()
                    .asString,
            ).isEqualTo("text")
            assertModern(listed.result(), cacheable = true)

            client.request(3, "tools/call", """"name": "echo", "arguments": {"text": "hello"}""")
            val called = client.next().result()
            assertThat(called.text()).isEqualTo("hello")
            assertThat(called["isError"].asBoolean).isFalse()
            assertModern(called, cacheable = false)

            // a failure that the model can correct is a result, not an error
            client.request(4, "tools/call", """"name": "echo"""")
            val refused = client.next().result()
            assertThat(refused["isError"].asBoolean).isTrue()
            assertThat(refused.text()).isEqualTo("Give the text to echo")
        }
    }

    @Test
    fun `a legacy client opens the stream with initialize, and its answers have the legacy shape`() {
        client(server()).use { client ->
            client.legacy(1, "initialize", """{"protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "old"}}""")
            val opened = client.next().result()
            assertThat(opened["protocolVersion"].asString).isEqualTo("2025-06-18")
            assertThat(opened["serverInfo"].asJsonObject["name"].asString).isEqualTo("xtc-test")
            assertThat(opened["capabilities"].asJsonObject.has("tools")).isTrue()
            assertThat(opened["instructions"].asString).isEqualTo(INSTRUCTIONS)
            client.send("""{"jsonrpc": "2.0", "method": "notifications/initialized"}""")

            client.legacy(2, "ping")
            assertThat(client.next().result().entrySet()).isEmpty()

            client.legacy(3, "tools/list")
            val listed = client.next().result()
            assertThat(listed["tools"].asJsonArray).hasSize(4)
            assertThat(listed.keySet()).containsExactly("tools")

            client.legacy(4, "tools/call", """{"name": "echo", "arguments": {"text": "old"}}""")
            val called = client.next().result()
            assertThat(called.text()).isEqualTo("old")
            assertThat(called.keySet()).containsExactlyInAnyOrder("content", "isError")

            // a modern request on the same stream is still served as modern
            client.request(5, "tools/call", """"name": "echo", "arguments": {"text": "new"}""")
            assertModern(client.next().result(), cacheable = false)

            // a revision that the server doesn't know gets the newest, for the client to take or leave
            client.legacy(6, "initialize", """{"protocolVersion": "2024-11-05", "capabilities": {}}""")
            assertThat(client.next().result()["protocolVersion"].asString).isEqualTo("2025-11-25")
        }
    }

    @Test
    fun `a request that the server can't serve gets an error that says why, and the stream goes on`() {
        client(server()).use { client ->
            client.request(1, "server/discover", meta = """{"$PROTOCOL_VERSION": "1900-01-01", "$CLIENT_CAPABILITIES": {}}""")
            val unsupported = client.next().error()
            assertThat(unsupported["code"].asInt).isEqualTo(Codes.UNSUPPORTED_PROTOCOL_VERSION)
            assertThat(unsupported["data"].asJsonObject["supported"].asJsonArray.map { it.asString }).containsExactly("2026-07-28")
            assertThat(unsupported["data"].asJsonObject["requested"].asString).isEqualTo("1900-01-01")

            client.request(2, "server/discover", meta = """{"$PROTOCOL_VERSION": "2026-07-28"}""")
            assertThat(client.next().error().message()).contains(CLIENT_CAPABILITIES)

            // a request with no revision, before any initialize
            client.legacy(3, "tools/list")
            assertThat(client.next().error().codeAndMessage()).isEqualTo(Codes.INVALID_PARAMS to NO_REVISION)

            client.request(4, "ping")
            assertThat(client.next().error()["code"].asInt).isEqualTo(Codes.METHOD_NOT_FOUND)
            client.request(5, "resources/list")
            assertThat(client.next().error().codeAndMessage()).isEqualTo(Codes.METHOD_NOT_FOUND to "Method not found: resources/list")
            client.request(6, "tools/call", """"name": "nothing"""")
            assertThat(client.next().error().codeAndMessage()).isEqualTo(Codes.INVALID_PARAMS to "Unknown tool: nothing")
            client.request(7, "tools/call", """"name": "echo", "arguments": []""")
            assertThat(client.next().error().codeAndMessage()).isEqualTo(Codes.INVALID_PARAMS to "arguments is not an object")
            client.request(8, "tools/list", """"cursor": "next"""")
            assertThat(client.next().error()["code"].asInt).isEqualTo(Codes.INVALID_PARAMS)

            // the server's own failure is an internal error
            client.request(9, "tools/call", """"name": "fail"""")
            assertThat(client.next().error().codeAndMessage()).isEqualTo(Codes.INTERNAL_ERROR to "Internal error: broken")

            // a line that isn't a request: an answer to the ID it has, and without one where there is none
            client.send("{not json")
            assertThat(client.next().let { it.has("id") to it.error()["code"].asInt }).isEqualTo(false to Codes.PARSE_ERROR)
            client.send("""[{"jsonrpc": "2.0", "id": 10, "method": "ping"}]""")
            assertThat(client.next().error()["code"].asInt).isEqualTo(Codes.INVALID_REQUEST)
            client.send("""{"jsonrpc": "1.0", "id": 11, "method": "ping"}""")
            assertThat(client.next().let { it["id"].asInt to it.error()["code"].asInt }).isEqualTo(11 to Codes.INVALID_REQUEST)
            client.send("""{"jsonrpc": "2.0", "id": true, "method": "ping"}""")
            assertThat(client.next().let { it.has("id") to it.error()["code"].asInt }).isEqualTo(false to Codes.INVALID_REQUEST)

            // a notification that the server can't take gets no answer; the next request does
            client.send("""{"jsonrpc": "2.0", "method": "notifications/unknown", "params": 3}""")
            client.request(12, "server/discover")
            assertThat(client.next()["id"].asInt).isEqualTo(12)
        }
    }

    @Test
    fun `a cancelled call sends nothing more, and its tool sees the interrupt`() {
        val tools = Tools()
        client(server(tools)).use { client ->
            client.request(7, "tools/call", """"name": "wait"""")
            tools.started.awaited("the call to start")
            client.send("""{"jsonrpc": "2.0", "method": "notifications/cancelled", "params": {"requestId": 7, "reason": "no longer"}}""")
            tools.interrupted.awaited("the cancel to interrupt the call")
            tools.undone.awaited("what the call started to be undone")

            client.request(8, "server/discover")
            assertThat(client.next()["id"].asInt).isEqualTo(8)
            assertThat(client.end()).isEmpty()
        }
    }

    @Test
    fun `progress goes to a client that asked for it, in increasing order, until the answer`() {
        client(server()).use { client ->
            client.request(1, "tools/call", """"name": "count"""", meta = """{$MODERN, "$PROGRESS_TOKEN": "p1"}""")
            val first = client.next()
            val second = client.next()
            assertThat(listOf(first, second).map { it["method"].asString }).containsOnly("notifications/progress")
            assertThat(listOf(first, second).map { it["params"].asJsonObject["progress"].asDouble }).containsExactly(1.0, 2.0)
            assertThat(first["params"].asJsonObject["progressToken"].asString).isEqualTo("p1")
            assertThat(first["params"].asJsonObject["total"].asDouble).isEqualTo(2.0)
            assertThat(first["params"].asJsonObject["message"].asString).isEqualTo("half")
            assertThat(client.next().result().text()).isEqualTo("counted")

            // without a token, the same call sends only its answer
            client.request(2, "tools/call", """"name": "count"""")
            assertThat(client.next().result().text()).isEqualTo("counted")
        }
    }

    @Test
    fun `the end of the input answers the calls read by then`() {
        val tools = Tools()
        client(server(tools), LIVELOCK).use { client ->
            client.request(1, "tools/call", """"name": "wait"""")
            tools.started.awaited("the call to start")
            client.endInput()
            tools.release.countDown()
            assertThat(client.end().map { it["id"].asInt to it.result().text() }).containsExactly(1 to "released")
        }
    }

    @Test
    fun `the end of the input cancels the calls that still run once their limit has passed`() {
        val tools = Tools()
        client(server(tools), Duration.ZERO).use { client ->
            client.request(1, "tools/call", """"name": "wait"""")
            tools.started.awaited("the call to start")
            assertThat(client.end().map { it["id"].asInt to it.error()["code"].asInt }).containsExactly(1 to Codes.INTERNAL_ERROR)
            tools.interrupted.awaited("the call to be interrupted")
        }
    }

    @Test
    fun `a client that has stopped reading does not keep the server from ending with its input`() {
        val writing = CountDownLatch(1)
        val read = CountDownLatch(1)
        val call = """{"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"_meta": {$MODERN}, "name": "echo"}}""" + "\n"
        val ending =
            object : InputStream() {
                /** The end, once the answer to the call is on its way. */
                override fun read(): Int = (-1).also { writing.await() }
            }
        val unread =
            object : OutputStream() {
                override fun write(byte: Int) {
                    writing.countDown()
                    read.await()
                }
            }
        CompletableFuture
            .runAsync({
                server().serve(SequenceInputStream(call.byteInputStream(), ending), unread, Duration.ZERO, Duration.ZERO)
            }) { Thread.ofVirtual().start(it) }
            .awaited("the server to end while its answer is not read")
        read.countDown()
    }

    @Test
    fun `a tool's name, description and schema are checked, and two tools can't share a name`() {
        assertThatThrownBy { McpTool("two words", "d", schema()) { ToolResult.text("") } }.hasMessageContaining("two words")
        assertThatThrownBy { McpTool("blank", " ", schema()) { ToolResult.text("") } }.hasMessageContaining("no description")
        assertThatThrownBy { McpTool("list", "d", JsonObject()) { ToolResult.text("") } }.hasMessageContaining("not an object's schema")
        val echo = McpTool("echo", "d", schema()) { ToolResult.text("") }
        assertThatThrownBy { McpServer(Implementation("x", "1"), listOf(echo, echo)) }.hasMessageContaining("share a name")
    }

    /** The tools of the tests, with the latches by which a test follows the `wait` tool's call. */
    private class Tools {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val undone = CountDownLatch(1)

        fun all(): List<McpTool> =
            listOf(
                McpTool("echo", "Echoes its text", schema("text"), title = "Echo") { call ->
                    call.arguments.string("text")?.let(ToolResult::text) ?: ToolResult.error("Give the text to echo")
                },
                McpTool("wait", "Waits for the test to release it", schema()) { call ->
                    call.onCancel(undone::countDown)
                    started.countDown()
                    try {
                        release.await()
                        ToolResult.text("released")
                    } catch (cancelled: InterruptedException) {
                        interrupted.countDown()
                        throw cancelled
                    }
                },
                McpTool("count", "Counts to two", schema()) { call ->
                    call.progress(1.0, 2.0, "half")
                    // neither a repeat nor a step back goes out
                    call.progress(1.0)
                    call.progress(0.5)
                    call.progress(2.0, 2.0)
                    ToolResult.text("counted")
                },
                McpTool("fail", "Fails as the server would", schema()) { error("broken") },
            )
    }

    private companion object {
        const val INSTRUCTIONS = "Use the tools of the test"

        const val NO_REVISION =
            "The request names no protocol revision: a modern request names its revision in _meta.$PROTOCOL_VERSION, " +
                "and a legacy client opens the stream with initialize first"

        fun server(tools: Tools = Tools()) = McpServer(Implementation("xtc-test", "1"), tools.all(), INSTRUCTIONS)

        /** A client of [server], whose calls read by the end of its input have [answerLimit] to answer. */
        fun client(
            server: McpServer,
            answerLimit: Duration = ANSWER_LIMIT,
        ) = McpClient { input, output -> server.serve(input, output, answerLimit, LIVELOCK) }

        /** The schema of an object whose [required] members are strings. */
        fun schema(vararg required: String): JsonObject =
            JsonObject().apply {
                addProperty("type", "object")
                add("properties", JsonObject().apply { required.forEach { add(it, JsonObject().apply { addProperty("type", "string") }) } })
                add("required", required.toList().json())
            }

        /** Checks that [result] has the modern marks, and the caching hints where it is [cacheable]. */
        fun assertModern(
            result: JsonObject,
            cacheable: Boolean,
        ) {
            assertThat(result["resultType"].asString).isEqualTo("complete")
            assertThat(result["_meta"].asJsonObject[SERVER_INFO].asJsonObject["name"].asString).isEqualTo("xtc-test")
            assertThat(result.has("ttlMs")).isEqualTo(cacheable)
            if (cacheable) {
                assertThat(result["ttlMs"].asLong).isEqualTo(CACHE_TTL.inWholeMilliseconds)
                assertThat(result["cacheScope"].asString).isEqualTo("public")
            }
        }

        fun JsonObject.result(): JsonObject = getAsJsonObject("result") ?: error("not a result: $this")

        fun JsonObject.error(): JsonObject = getAsJsonObject("error") ?: error("not an error: $this")

        fun JsonObject.message(): String = get("message").asString

        fun JsonObject.codeAndMessage(): Pair<Int, String> = get("code").asInt to message()

        fun JsonObject.text(): String =
            get("content")
                .asJsonArray
                .single()
                .asJsonObject["text"]
                .asString
    }
}
