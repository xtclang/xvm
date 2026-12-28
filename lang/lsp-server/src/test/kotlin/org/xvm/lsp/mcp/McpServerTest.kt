package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.xvm.lsp.logged
import org.xvm.lsp.server.TraceRecording
import org.xvm.testing.LIVELOCK
import org.xvm.testing.awaited
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.net.HttpURLConnection.HTTP_ACCEPTED
import java.net.HttpURLConnection.HTTP_BAD_METHOD
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_FORBIDDEN
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import java.net.HttpURLConnection.HTTP_OK
import java.net.HttpURLConnection.HTTP_UNAUTHORIZED
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse
import java.net.http.HttpResponse.BodyHandlers
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.INFINITE
import kotlin.time.Duration.Companion.milliseconds

/**
 * The MCP server speaks both eras over one stream in stdio's framing. A modern request is served by itself, with the
 * modern marks on its answer; a legacy client opens the stream with `initialize`, and its answers have the legacy shape,
 * while a modern request on the same stream is still served as modern. A request that the server can't serve gets an
 * error that says why, and the stream goes on. A cancelled call sends nothing more, and its tool sees the interrupt;
 * progress goes out in increasing order. The workspace's resources are listed, read and completed. The end of the input
 * answers the calls read by then, cancels those that still run once their limit has passed, each with an error that says
 * so, and waits for no client that has stopped reading. Over HTTP only a request of this machine's user, with the
 * server's token, is served, and one that is refused is told why; a client that leaves cancels its call, also as its
 * answer goes out, and a legacy client has a session. MCP's conformance suite (mcp-checks/conformance.mjs) checks the
 * rest.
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
        val lines = CopyOnWriteArrayList<String>()
        logged(lines) {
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
        // each call has the name that the client gave as it opened the stream
        assertThat(lines).anyMatch { it.startsWith("""MCP request: "tools/call echo" client="old" id=4 outcome=completed in """) }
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
            client.request(5, "prompts/list")
            assertThat(client.next().error().codeAndMessage()).isEqualTo(Codes.METHOD_NOT_FOUND to "Method not found: prompts/list")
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
    fun `the workspace's prompts name tools that are always on, and one that lacks its argument says which`() {
        val offered = workspaceTools(Unstarted, Implementation("xtc-test", "1"), emptySet()).map(McpTool::name)
        client(McpServer(Implementation("xtc-test", "1"), emptyList(), prompts = workspacePrompts())).use { client ->
            client.request(1, "prompts/list")
            val listed =
                client
                    .next()
                    .result()["prompts"]
                    .asJsonArray
                    .map { it.asJsonObject["name"].asString }
            assertThat(listed).containsExactly("write", "fix", "test")

            listed.forEach { name ->
                client.request(
                    name,
                    "prompts/get",
                    """"name": "$name", "arguments": {"task": "Sort\nthis", "declaration": "Shop.total"}""",
                )
                val message =
                    client
                        .next()
                        .result()["messages"]
                        .asJsonArray
                        .single()
                        .asJsonObject
                val text = message["content"].asJsonObject["text"].asString
                assertThat(Regex("xtc_[a-z_]+").findAll(text).map { it.value }.toSet()).isNotEmpty().isSubsetOf(offered)
                if (name == "write") assertThat(text).startsWith("Write this in Ecstasy: Sort\nthis\n\n1. Call xtc_status")
            }

            client.request(2, "prompts/get", """"name": "test"""")
            assertThat(client.next().error().codeAndMessage())
                .isEqualTo(Codes.INVALID_PARAMS to "The prompt test needs the argument declaration")
        }
    }

    @Test
    fun `the docs, the diagnostic codes and the XDK's sources are resources, which a client lists, reads and completes`() {
        val broken = McpResource("xtc://broken", "broken", "d", "text/plain") { error("unreadable") }
        client(McpServer(Implementation("xtc-test", "1"), emptyList(), resources = workspaceResources())).use { client ->
            client.request(1, "resources/list")
            val listed = client.next().result()
            assertModern(listed, cacheable = true)
            assertThat(listed["resources"].asJsonArray.map { it.asJsonObject["uri"].asString })
                .contains("xtc://doc/notes", "xtc://doc/grammar", "xtc://doc/guide/testing")
                .hasSize(13)

            client.request(2, "resources/templates/list")
            assertThat(
                client
                    .next()
                    .result()["resourceTemplates"]
                    .asJsonArray
                    .map { it.asJsonObject["uriTemplate"].asString },
            ).containsExactly("xtc://code/{code}", "xtc://xdk/{+path}")

            fun read(uri: String): String {
                client.request(uri, "resources/read", """"uri": "$uri"""")
                val contents =
                    client
                        .next()
                        .result()
                        .also {
                            assertModern(
                                it,
                                cacheable = true,
                            )
                        }["contents"]
                        .asJsonArray
                        .single()
                        .asJsonObject
                assertThat(contents["uri"].asString).isEqualTo(uri)
                return contents["text"].asString
            }
            assertThat(read("xtc://doc/guide/testing")).startsWith("# Testing with xunit\n")
            assertThat(read("xtc://code/LEXER-03")).startsWith("LEXER-03: Invalid character: ")
            assertThat(read("xtc://xdk/ecstasy/collections/List.x")).contains("interface List<Element>")

            // only what the server has is read: no path leads out of it
            listOf("xtc://xdk/../../etc/passwd", "file:///etc/passwd", "xtc://code/NOPE-1").forEach { uri ->
                client.request(uri, "resources/read", """"uri": "$uri"""")
                val error = client.next().error()
                assertThat(error.codeAndMessage()).isEqualTo(Codes.INVALID_PARAMS to "Resource not found")
                assertThat(error["data"].asJsonObject["uri"].asString).isEqualTo(uri)
            }

            fun complete(value: String): JsonObject {
                client.request(
                    "complete $value",
                    "completion/complete",
                    """"ref": {"type": "ref/resource", "uri": "xtc://xdk/{+path}"}, "argument": {"name": "path", "value": "$value"}""",
                )
                return client
                    .next()
                    .result()
                    .also { assertModern(it, cacheable = false) }["completion"]
                    .asJsonObject
            }
            // a file's name finds it wherever it is, before the paths that only have it in the middle
            val lists = complete("list")
            assertThat(lists["values"].asJsonArray.first().asString).isEqualTo("ecstasy/collections/List.x")
            assertThat(lists["hasMore"].asBoolean).isFalse()
            val all = complete("")
            assertThat(all["values"].asJsonArray).hasSize(100)
            assertThat(all["total"].asInt).isGreaterThan(100)
            assertThat(all["hasMore"].asBoolean).isTrue()
            client.request(3, "completion/complete", """"ref": {"type": "ref/prompt", "name": "x"}""")
            assertThat(client.next().error()["code"].asInt).isEqualTo(Codes.INVALID_PARAMS)

            // a legacy client gets the same, without the modern marks
            client.legacy(4, "initialize", """{"protocolVersion": "2025-11-25"}""")
            assertThat(
                client
                    .next()
                    .result()["capabilities"]
                    .asJsonObject
                    .keySet(),
            ).contains("resources", "completions")
            client.legacy(5, "resources/read", """{"uri": "xtc://doc/notes"}""")
            assertThat(client.next().result().keySet()).containsExactly("contents")
        }
        // the server's own failure is an answer too, and the stream goes on
        client(McpServer(Implementation("xtc-test", "1"), emptyList(), resources = McpResources(listOf(broken)))).use { client ->
            client.request(1, "resources/read", """"uri": "xtc://broken"""")
            assertThat(client.next().error().codeAndMessage()).isEqualTo(Codes.INTERNAL_ERROR to "Internal error: unreadable")
            client.request(2, "resources/templates/list")
            assertThat(client.next().result()["resourceTemplates"].asJsonArray).isEmpty()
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

    @Test
    fun `over HTTP a request that is not the user's own, or not MCP's, is refused with a status and the reason`() {
        McpHttp(server(), port = 0, token = "secret", keepAlive = INFINITE).use { http ->
            fun request(
                uri: URI = http.uri,
                token: String = "secret",
                method: String = "tools/call",
                meta: String = "{$MODERN}",
            ) = httpRequest(uri, token, method, "echo", """{"arguments": {"text": "hi"}}""", meta)

            /** This request with [name] as [value], or without it. */
            fun HttpRequest.with(
                name: String,
                value: String?,
            ): HttpRequest =
                HttpRequest
                    .newBuilder(this) { header, _ -> !header.equals(name, ignoreCase = true) }
                    .apply { value?.let { header(name, it) } }
                    .build()

            fun posting(body: String) = HttpRequest.newBuilder(request()) { _, _ -> true }.POST(BodyPublishers.ofString(body)).build()

            HttpClient.newHttpClient().use { client ->
                fun assertAnswer(
                    request: HttpRequest,
                    status: Int,
                    body: String,
                ) {
                    val answer = client.sendAsync(request, BodyHandlers.ofString()).awaited("the answer with $status, $body")
                    assertThat(answer.statusCode()).describedAs(body).isEqualTo(status)
                    assertThat(answer.body()).contains(body)
                }

                assertAnswer(request(), HTTP_OK, "\"hi\"")
                assertAnswer(request().with("Mcp-Name", "=?base64?ZWNobw==?="), HTTP_OK, "\"hi\"")

                // the same address by a name that is not this machine's, as a rebound DNS name has a browser send
                assertAnswer(request(URI("http://[::ffff:127.0.0.1]:${http.uri.port}/mcp")), HTTP_FORBIDDEN, "not as [::ffff:127.0.0.1]:")
                assertAnswer(request().with("Origin", "http://example.com"), HTTP_FORBIDDEN, "no web page of http://example.com")
                assertAnswer(request(http.uri.resolve("/other"), token = "guess"), HTTP_NOT_FOUND, "the endpoint is /mcp")
                assertAnswer(request(token = "guess"), HTTP_UNAUTHORIZED, "XTC_MCP_TOKEN")
                assertAnswer(request().with("Authorization", null), HTTP_UNAUTHORIZED, "XTC_MCP_TOKEN")
                assertAnswer(HttpRequest.newBuilder(request()) { _, _ -> true }.GET().build(), HTTP_BAD_METHOD, "only POST")

                assertAnswer(posting("{x"), HTTP_BAD_REQUEST, "${Codes.PARSE_ERROR}")
                assertAnswer(posting("[]"), HTTP_BAD_REQUEST, "not one JSON object")
                assertAnswer(posting("""{"jsonrpc": "2.0", "method": "notifications/cancelled"}"""), HTTP_ACCEPTED, "")
                assertAnswer(posting("""{"jsonrpc": "2.0", "method": "notifications/cancelled", "params": []}"""), HTTP_ACCEPTED, "")
                assertAnswer(posting("""{"jsonrpc": "2.0", "id": 1, "result": {}}"""), HTTP_ACCEPTED, "")
                assertAnswer(posting("""{"jsonrpc": "2.0", "method": "tools/call"}"""), HTTP_BAD_REQUEST, "The message has no ID")
                assertAnswer(
                    posting("""{"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": []}"""),
                    HTTP_BAD_REQUEST,
                    "params is not an object",
                )
                val unnamed = """{"jsonrpc": "2.0", "id": null, "method": "tools/call", "params": {"name": "echo", "_meta": {$MODERN}}}"""
                assertAnswer(posting(unnamed), HTTP_BAD_REQUEST, "A request's ID is a string or a number")

                assertAnswer(request().with("Mcp-Name", "count"), HTTP_BAD_REQUEST, "${Codes.HEADER_MISMATCH}")
                assertAnswer(request().with("Mcp-Method", null), HTTP_BAD_REQUEST, "${Codes.HEADER_MISMATCH}")
                assertAnswer(request(meta = "{}"), HTTP_BAD_REQUEST, "names no protocol revision in _meta")
                assertAnswer(
                    request(meta = "{}").with("MCP-Protocol-Version", "2024-11-05"),
                    HTTP_BAD_REQUEST,
                    "the server serves 2026-07-28, 2025-11-25",
                )
                val earlier = request(meta = "{$MODERN}".replace("2026-07-28", "1900-01-01"))
                assertAnswer(earlier, HTTP_BAD_REQUEST, "${Codes.HEADER_MISMATCH}")
                assertAnswer(earlier.with("MCP-Protocol-Version", "1900-01-01"), HTTP_BAD_REQUEST, "${Codes.UNSUPPORTED_PROTOCOL_VERSION}")
                assertAnswer(request(method = "prompts/list"), HTTP_NOT_FOUND, "${Codes.METHOD_NOT_FOUND}")
                // the modern revision has no handshake
                assertAnswer(request(method = "initialize"), HTTP_NOT_FOUND, "${Codes.METHOD_NOT_FOUND}")
            }
        }
    }

    @Test
    fun `over HTTP a call's progress makes its answer a stream, and a client that leaves cancels its call`() {
        val tools = Tools()

        fun McpHttp.request(name: String) = httpRequest(uri, "secret", "tools/call", name, meta = """{$MODERN, "$PROGRESS_TOKEN": 1}""")

        HttpClient.newHttpClient().use { client ->
            // no comment makes this answer a stream, however long the call takes
            McpHttp(server(tools), port = 0, token = "secret", keepAlive = INFINITE).use { http ->
                val counted = client.sendAsync(http.request("count"), BodyHandlers.ofString()).awaited("the stream of the count")
                assertThat(counted.headers().firstValue("Content-Type")).hasValue("text/event-stream")
                val events =
                    counted
                        .body()
                        .lines()
                        .filter { it.startsWith("data: ") }
                        .map { JsonParser.parseString(it.removePrefix("data: ")).asJsonObject }
                assertThat(events.map { it["method"]?.asString }).containsExactly("notifications/progress", "notifications/progress", null)
                assertThat(events.last().result().text()).isEqualTo("counted")
            }
            McpHttp(server(tools), port = 0, token = "secret", keepAlive = 10.milliseconds).use { http ->
                // the comments come while the call waits, so the client can leave in the middle of it
                val waiting = client.sendAsync(http.request("wait"), BodyHandlers.ofInputStream()).awaited("the first comment")
                tools.started.awaited("the call to start")
                waiting.body().close()
                tools.interrupted.awaited("the client's leaving to interrupt the call")
            }
        }

        // a client that left as its answer goes out never hears what the call started
        val ended = Tools().apply { release.countDown() }
        val call = """{"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "wait", "_meta": {$MODERN}}}"""
        server(ended).exchange(call, INFINITE, send = { throw IOException("the client is gone") }, idle = {})
        assertThat(ended.undone.count).isZero()
    }

    @Test
    fun `over HTTP a legacy client opens a session, by which its cancel finds its own call, and the log tells it apart`() {
        val tools = Tools()
        val lines = CopyOnWriteArrayList<String>()
        val trace = TraceRecording()
        trace.use {
            logged(lines) {
                McpHttp(server(tools), port = 0, token = "secret", keepAlive = INFINITE).use { http ->
                    HttpClient.newHttpClient().use { client ->
                        fun post(
                            body: String,
                            session: String? = null,
                        ): CompletableFuture<HttpResponse<String>> {
                            val request =
                                HttpRequest
                                    .newBuilder(http.uri)
                                    .header("Authorization", "Bearer secret")
                                    .apply { session?.let { header("Mcp-Session-Id", it).header("MCP-Protocol-Version", "2025-11-25") } }
                                    .POST(BodyPublishers.ofString("""{"jsonrpc": "2.0", $body}"""))
                            return client.sendAsync(request.build(), BodyHandlers.ofString())
                        }

                        fun open(): String {
                            val asked = """{"protocolVersion": "2025-11-25", "capabilities": {}}"""
                            val opened = post(""""id": 0, "method": "initialize", "params": $asked""").awaited("the session")
                            assertThat(opened.body()).contains("\"protocolVersion\":\"2025-11-25\"", INSTRUCTIONS)
                            return opened.headers().firstValue("Mcp-Session-Id").orElseThrow()
                        }

                        val session = open()
                        val other = open()
                        assertThat(
                            post(""""method": "notifications/initialized"""", session).awaited("the notice").statusCode(),
                        ).isEqualTo(HTTP_ACCEPTED)
                        val listed = post(""""id": 1, "method": "tools/list"""", session).awaited("the tools").body()
                        assertThat(listed).contains("\"echo\"").doesNotContain("resultType")
                        // a client takes "not found" for the end of its session
                        val unknown = post(""""id": 2, "method": "prompts/list"""", session).awaited("the refusal")
                        assertThat(unknown.statusCode()).isEqualTo(HTTP_OK)
                        assertThat(unknown.body()).contains("${Codes.METHOD_NOT_FOUND}")

                        fun cancel(session: String) =
                            post(
                                """"method": "notifications/cancelled", "params": {"requestId": 3}""",
                                session,
                            ).awaited("the cancel").statusCode()
                        val waiting = post(""""id": 3, "method": "tools/call", "params": {"name": "wait"}""", session)
                        tools.started.awaited("the call to start")
                        assertThat(cancel(other)).isEqualTo(HTTP_ACCEPTED)
                        assertThat(tools.undone.count).isOne()
                        assertThat(cancel(session)).isEqualTo(HTTP_ACCEPTED)
                        assertThat(tools.undone.count).isZero()
                        assertThat(waiting.awaited("the end of the cancelled call").body()).isEqualTo(":\n\n")
                        val cancelled = """MCP request: "tools/call wait" client="session $session" id=3 outcome=cancelled in """
                        assertThat(lines).anyMatch { it.startsWith(cancelled) }
                    }
                }
            }
        }
        val requests =
            trace.entries
                .filter { it["kind"].asString == "mcp-request" }
                .groupBy(keySelector = { it["event"].asString }, valueTransform = { it["operation"].asString })
        assertThat(requests["end"]).contains("initialize", "tools/list", "tools/call wait").hasSameSizeAs(requests["start"])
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
