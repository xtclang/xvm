package org.xvm.lsp.mcp

import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.slf4j.LoggerFactory
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * A [server], which may be replaced between two requests, over MCP's Streamable HTTP, in its modern revision: one endpoint, [PATH], on this machine's loopback address
 * alone, to which a client posts each request. The answer is one JSON object, unless something goes out before it, a
 * call's progress or, each [keepAlive], a comment that finds out whether the client is still there; then it is a stream
 * of events, which the answer ends. A client that is gone has cancelled its call.
 *
 * The tools write files and run programs, so the endpoint takes requests only from this machine's user: with [token] as
 * their bearer token, when there is one, and never from a web page of another origin, nor through another host's name,
 * as DNS rebinding would have a browser send them.
 */
internal class McpHttp(
    @Volatile var server: McpServer,
    port: Int,
    val token: String?,
    private val keepAlive: Duration = KEEP_ALIVE,
) : AutoCloseable {
    private val executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("xtc-mcp-http-", 0).factory())
    private val http = HttpServer.create(InetSocketAddress(InetAddress.getByName(LOOPBACK), port), 0)

    /** The endpoint, with the port that the system chose when none was asked for. */
    val uri: URI = URI("http://$LOOPBACK:${http.address.port}$PATH")

    init {
        http.executor = executor
        http.createContext("/") { exchange ->
            exchange.use {
                try {
                    handle(exchange)
                } catch (refused: Refusal) {
                    refused.headers.forEach(exchange.responseHeaders::set)
                    exchange.answer(refused.status, refused.error)
                } catch (failure: Exception) {
                    logger.warn("the request {} {} failed", exchange.requestMethod, exchange.requestURI, failure)
                    throw failure
                }
            }
        }
        http.start()
    }

    /** Stops the endpoint, and cancels the calls that still run. */
    override fun close() {
        http.stop(0)
        executor.shutdownNow()
    }

    private fun handle(exchange: HttpExchange) {
        admit(exchange)
        if (exchange.requestURI.path != PATH) throw Refusal(404)
        if (exchange.requestMethod != "POST") throw Refusal(405, headers = mapOf("Allow" to "POST"))
        val body = exchange.requestBody.readNBytes(BODY_LIMIT + 1)
        if (body.size > BODY_LIMIT) throw Refusal(413)
        val text = body.toString(Charsets.UTF_8)
        val message = parsed(text)
        if (message["id"] == null) {
            // the revision has no notification that a client posts
            exchange.sendResponseHeaders(202, -1)
            return
        }
        try {
            checkHeaders(exchange, message)
        } catch (error: McpError) {
            throw Refusal(400, errorResponse(message["id"].takeIf { it.isIdentifier() } ?: JsonNull.INSTANCE, error))
        }
        val reply = Reply(exchange)
        server.exchange(text, keepAlive, reply::send, reply::idle)
    }

    /** Refuses a request that is not from this machine's user; see [McpHttp]. */
    private fun admit(exchange: HttpExchange) {
        val headers = exchange.requestHeaders
        val origin = headers.getFirst("Origin")
        if (!local("http://${headers.getFirst("Host")}") || (origin != null && !local(origin))) throw Refusal(403)
        if (token != null &&
            !MessageDigest.isEqual("Bearer $token".toByteArray(), headers.getFirst("Authorization").orEmpty().toByteArray())
        ) {
            throw Refusal(401, headers = mapOf("WWW-Authenticate" to "Bearer"))
        }
    }

    /** The answer to one request: the message that is its answer alone, or a stream of events once one goes before it. */
    private class Reply(
        private val exchange: HttpExchange,
    ) {
        private var streams = false

        fun send(message: JsonObject) {
            if (!streams && message.has("id")) return exchange.answer(status(message), message)
            event("event: message\ndata: ${message.wireText()}\n\n")
        }

        fun idle() = event(":\n\n")

        private fun event(text: String) {
            if (!streams) {
                exchange.responseHeaders["Content-Type"] = "text/event-stream"
                exchange.responseHeaders["Cache-Control"] = "no-store"
                exchange.responseHeaders["X-Accel-Buffering"] = "no"
                exchange.sendResponseHeaders(200, 0)
                streams = true
            }
            exchange.responseBody.write(text.toByteArray())
            exchange.responseBody.flush()
        }

        /** The status of an answer: a failure that the protocol gives one of its own, or 200. */
        private fun status(message: JsonObject): Int =
            when ((message["error"] as? JsonObject)?.get("code")?.asInt) {
                Codes.METHOD_NOT_FOUND -> 404
                Codes.INVALID_REQUEST, Codes.MISSING_CLIENT_CAPABILITY -> 400
                else -> 200
            }
    }

    /** A request that is answered with [status], [headers] and the JSON-RPC [error], if any. */
    private class Refusal(
        val status: Int,
        val error: JsonObject? = null,
        val headers: Map<String, String> = emptyMap(),
    ) : Exception("HTTP $status", null, false, false)

    companion object {
        const val PATH = "/mcp"
        private const val LOOPBACK = "127.0.0.1"

        /** The names of this machine's loopback address, as a URI has them. */
        private val LOCAL = setOf(LOOPBACK, "localhost", "[::1]")

        private val KEEP_ALIVE = 5.seconds

        /** The most bytes of a request: a snippet or an edit is far below it. */
        private const val BODY_LIMIT = 8 shl 20

        /** What a legacy client is told, too, whose user may see it. */
        private val NO_REVISION =
            "The request names no protocol revision in _meta.$PROTOCOL_VERSION. Over HTTP the server serves only " +
                "${MODERN_VERSIONS.joinToString()}: start it over standard input and output for a client of an earlier one"

        private val BASE64 = Regex("=\\?base64\\?(.*)\\?=")

        private val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.McpHttp")

        private fun local(uri: String): Boolean =
            try {
                URI(uri).host in LOCAL
            } catch (_: URISyntaxException) {
                false
            }

        private fun HttpExchange.answer(
            status: Int,
            message: JsonObject?,
        ) {
            val body = message?.wireText().orEmpty().toByteArray()
            if (message != null) responseHeaders["Content-Type"] = "application/json"
            sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
            if (body.isNotEmpty()) responseBody.write(body)
        }

        private fun parsed(text: String): JsonObject {
            val message =
                try {
                    JsonParser.parseString(text)
                } catch (failure: JsonParseException) {
                    val error = McpError(Codes.PARSE_ERROR, "Parse error: ${failure.message}")
                    throw Refusal(400, errorResponse(JsonNull.INSTANCE, error))
                }
            return message as? JsonObject
                ?: throw Refusal(400, errorResponse(JsonNull.INSTANCE, McpError(Codes.INVALID_REQUEST, "The body is not one JSON object")))
        }

        /**
         * Checks that the request names a revision that the server serves, and that its headers say what its body does,
         * so that nothing on the way, which reads the headers alone, takes it for another request.
         */
        private fun checkHeaders(
            exchange: HttpExchange,
            message: JsonObject,
        ) {
            val params = message.objectMember("params")
            val meta = params.objectMember("_meta")
            val version = meta.string(PROTOCOL_VERSION) ?: throw McpError(Codes.INVALID_PARAMS, NO_REVISION)
            exchange.checkHeader("MCP-Protocol-Version", version)
            modernEra(meta)
            val method = message.string("method").orEmpty()
            exchange.checkHeader("Mcp-Method", method)
            when (method) {
                "tools/call", "prompts/get" -> params.string("name")
                "resources/read" -> params.string("uri")
                else -> null
            }?.let { exchange.checkHeader("Mcp-Name", it) }
        }

        private fun HttpExchange.checkHeader(
            name: String,
            expected: String,
        ) {
            val given = requestHeaders.getFirst(name)?.trim() ?: throw McpError(Codes.HEADER_MISMATCH, "Header mismatch: $name is missing")
            val value =
                BASE64.matchEntire(given)?.let { encoded ->
                    try {
                        Base64.getDecoder().decode(encoded.groupValues[1]).toString(Charsets.UTF_8)
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                } ?: given
            if (value != expected) {
                throw McpError(Codes.HEADER_MISMATCH, "Header mismatch: $name header value '$given' does not match body value '$expected'")
            }
        }
    }
}
