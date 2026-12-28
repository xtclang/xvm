package org.xvm.lsp.mcp

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.HttpURLConnection.HTTP_ACCEPTED
import java.net.HttpURLConnection.HTTP_BAD_METHOD
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_ENTITY_TOO_LARGE
import java.net.HttpURLConnection.HTTP_FORBIDDEN
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import java.net.HttpURLConnection.HTTP_OK
import java.net.HttpURLConnection.HTTP_UNAUTHORIZED
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * A [server], which may be replaced between two requests, over MCP's Streamable HTTP, for clients of both eras: one
 * endpoint, [PATH], on this machine's loopback address alone, to which a client posts each request. The answer is one
 * JSON object, unless something goes out before it, a call's progress or, each [keepAlive], a comment that finds out
 * whether the client is still there; then it is a stream of events, which the answer ends.
 *
 * - A modern request names its revision in its `_meta`, and its headers repeat what it is about. A client that is gone
 *   has cancelled its call.
 * - A legacy client starts with `initialize`, whose answer gives it an ID for its session ([SESSION]). It cancels a call
 *   by `notifications/cancelled`, for which the server finds the call by the session's ID and the request's, as every
 *   client numbers its requests alike. The server knows a session only while a call of it runs, so none has to be ended,
 *   and one outlives the server's restart. A client that is gone has cancelled its call here too: the legacy revisions
 *   would have it go on, for a client that asks for the rest of the answer later, but this server doesn't keep any.
 *
 * The tools write files and run programs, so the endpoint takes requests only from this machine's user: with [token] as
 * their bearer token, which only a test leaves out, and never from another host's web page, nor through another host's
 * name, as DNS rebinding would have a browser send them. The answer to a request that it refuses says why, and so does
 * the log.
 */
internal class McpHttp(
    @Volatile var server: McpServer,
    port: Int,
    val token: String?,
    private val keepAlive: Duration = KEEP_ALIVE,
) : AutoCloseable {
    private val executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("xtc-mcp-http-", 0).factory())

    /** The calls of legacy clients that run; to complete one cancels the call. */
    private val running = ConcurrentHashMap<LegacyCall, CompletableFuture<Unit>>()
    private val http = HttpServer.create(InetSocketAddress(InetAddress.getByName(LOOPBACK), port), 0)

    /** The endpoint, with the port that the system chose when none was asked for. */
    val uri: URI = URI("http://${http.address.address.hostAddress}:${http.address.port}$PATH")

    init {
        http.executor = executor
        http.createContext("/") { exchange ->
            exchange.use {
                try {
                    handle(exchange)
                } catch (refused: Refusal) {
                    logger.info("the request {} is refused with {}: {}", exchange.asked(), refused.status, refused.message)
                    refused.headers.forEach(exchange.responseHeaders::set)
                    exchange.answer(refused.status, errorResponse(refused.id, refused.error))
                } catch (left: IOException) {
                    logger.info("a request did not arrive whole, as its client left or took too long: {}", left.message)
                } catch (failure: Exception) {
                    logger.warn("the request {} failed", exchange.asked(), failure)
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
        if (exchange.requestMethod != "POST") throw Refusal(HTTP_BAD_METHOD, "The endpoint takes only POST.", mapOf("Allow" to "POST"))
        val body = exchange.requestBody.readNBytes(BODY_LIMIT + 1)
        if (body.size > BODY_LIMIT) throw Refusal(HTTP_ENTITY_TOO_LARGE, "A request has at most $BODY_LIMIT bytes.")
        val text = body.toString(Charsets.UTF_8)
        val message = parsed(text)
        val session = exchange.requestHeaders.getFirst(SESSION)
        val id = message["id"]
        val method = message.string("method")
        if (id == null || (method == null && (message.has("result") || message.has("error")))) {
            // a response is to no request of the server's, which sends none
            if (id == null) notified(message, method, session)
            exchange.sendResponseHeaders(HTTP_ACCEPTED, NO_BODY)
            return
        }
        val initializes = method == "initialize"
        val era =
            try {
                era(exchange, message, initializes)
            } catch (error: McpError) {
                throw Refusal(HTTP_BAD_REQUEST, error, id.takeIf(JsonElement::isIdentifier))
            }
        val call = session?.takeIf { era == Era.Legacy }?.let { LegacyCall(it, id) }
        val cancelled = CompletableFuture<Unit>()
        val twin = call?.let { running.putIfAbsent(it, cancelled) }
        if (twin != null) throw Refusal(HTTP_BAD_REQUEST, "The request $id is still running.")
        val opened = if (initializes && era == Era.Legacy) UUID.randomUUID().toString() else null
        opened?.let { exchange.responseHeaders[SESSION] = it }
        val reply = Reply(exchange, era)
        try {
            server.exchange(text, keepAlive, reply::send, reply::idle, cancelled, client = "session ${opened ?: session ?: "none"}")
        } finally {
            call?.let(running::remove)
        }
        reply.end()
    }

    /** Takes the notification [message] of a client, in its [session], if it is of the legacy era: only a cancel does anything. */
    private fun notified(
        message: JsonObject,
        method: String?,
        session: String?,
    ) {
        if (method?.startsWith("notifications/") != true) throw Refusal(HTTP_BAD_REQUEST, NO_ID)
        if (method == "notifications/cancelled" && session != null) {
            (message["params"] as? JsonObject)?.get("requestId")?.let { running[LegacyCall(session, it)]?.complete(Unit) }
        }
    }

    /**
     * Refuses a request that is not from this machine's user, see [McpHttp], or not to the endpoint. The path comes before
     * the token, so that a client that looks for a way to sign in, at a path of its own, finds none.
     */
    private fun admit(exchange: HttpExchange) {
        val headers = exchange.requestHeaders
        val host = headers.getFirst("Host")
        if (!local("http://$host")) throw Refusal(HTTP_FORBIDDEN, "The server answers only as ${LOCAL.joinToString(" or ")}, not as $host.")
        headers.getFirst("Origin")?.let { if (!local(it)) throw Refusal(HTTP_FORBIDDEN, "The server answers no web page of $it.") }
        if (exchange.requestURI.path != PATH) throw Refusal(HTTP_NOT_FOUND, "There is nothing here; the endpoint is $PATH.")
        if (token != null &&
            !MessageDigest.isEqual("Bearer $token".toByteArray(), headers.getFirst("Authorization").orEmpty().toByteArray())
        ) {
            throw Refusal(HTTP_UNAUTHORIZED, NO_TOKEN, mapOf("WWW-Authenticate" to "Bearer"))
        }
    }

    /** A call of a legacy client: its session's ID, and its request's, which other clients' requests may have too. */
    private data class LegacyCall(
        val session: String,
        val id: JsonElement,
    )

    /**
     * The answer to one request of [era]: the message that is its answer alone, or a stream of events once one goes before
     * it. Which of them it is, if any yet, is the state of [exchange] and [stream] alone.
     */
    private class Reply(
        private val exchange: HttpExchange,
        private val era: Era,
    ) {
        /** Where the events go; the first of them makes the answer a stream. */
        private val stream =
            lazy {
                exchange.responseHeaders["Content-Type"] = "text/event-stream"
                exchange.responseHeaders["Cache-Control"] = "no-store"
                exchange.responseHeaders["X-Accel-Buffering"] = "no"
                exchange.sendResponseHeaders(HTTP_OK, IN_PARTS)
                exchange.responseBody
            }

        fun send(message: JsonObject) {
            // an error's request may have no ID that it could name
            if (stream.isInitialized() || message.has("method")) {
                event("event: message\ndata: ${message.wireText()}\n\n")
            } else {
                exchange.answer(if (era == Era.Modern) status(message) else HTTP_OK, message)
            }
        }

        fun idle() = event(":\n\n")

        /** Ends the answer: a call that its client cancelled has none, and its stream ends without one. */
        fun end() {
            if (exchange.responseCode == UNANSWERED) idle()
        }

        private fun event(text: String) {
            stream.value.write(text.toByteArray())
            stream.value.flush()
        }

        /**
         * The status of a modern answer: a failure that the protocol gives one of its own, or [HTTP_OK]. The legacy revisions
         * give none, and take [HTTP_NOT_FOUND] for the end of the session.
         */
        private fun status(message: JsonObject): Int =
            when ((message["error"] as? JsonObject)?.get("code")?.asInt) {
                Codes.METHOD_NOT_FOUND -> HTTP_NOT_FOUND
                Codes.INVALID_REQUEST, Codes.MISSING_CLIENT_CAPABILITY -> HTTP_BAD_REQUEST
                else -> HTTP_OK
            }
    }

    /** A request that is answered with [status], [headers] and [error], which names the request's [id], if it has one. */
    private class Refusal(
        val status: Int,
        val error: McpError,
        val id: JsonElement? = null,
        val headers: Map<String, String> = emptyMap(),
    ) : Exception(error.message, null, false, false) {
        constructor(status: Int, reason: String, headers: Map<String, String> = emptyMap()) :
            this(status, McpError(Codes.INVALID_REQUEST, reason), headers = headers)
    }

    companion object {
        const val PATH = "/mcp"
        private const val LOOPBACK = "127.0.0.1"

        /** The header of a legacy client's session. */
        private const val SESSION = "Mcp-Session-Id"

        /** The names of this machine's loopback address, as a URI has them. */
        private val LOCAL = setOf(LOOPBACK, "localhost", "[::1]")

        /** How often a client that waits is written to, which alone shows that it left. */
        private val KEEP_ALIVE = 1.seconds

        /** The most bytes of a request: a snippet or an edit is far below it. */
        private const val BODY_LIMIT = 8 shl 20

        /** The status that the JDK's server gives for a request that has no answer yet. */
        private const val UNANSWERED = -1

        /** The length that the JDK's server takes for an answer without a body. */
        private const val NO_BODY = -1L

        /** The length that the JDK's server takes for an answer whose length isn't known yet, which goes out in chunks. */
        private const val IN_PARTS = 0L

        private const val NO_TOKEN =
            "The request needs the header Authorization: Bearer <token>, with the server's token: that of $TOKEN in the " +
                "server's environment, or else the one that it printed to standard error as it started, or that its editor gives."

        private const val NO_ID =
            "The message has no ID, which a request needs, and is no notification. To cancel a call, close its connection."

        private const val NO_REVISION =
            "The request names no protocol revision in _meta.$PROTOCOL_VERSION, which its header MCP-Protocol-Version does"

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
            message: JsonObject,
        ) {
            val body = message.wireText().toByteArray()
            responseHeaders["Content-Type"] = "application/json"
            sendResponseHeaders(status, body.size.toLong())
            responseBody.write(body)
            // the exchange's close would write it too, but says nothing of a client that is gone
            responseBody.flush()
        }

        private fun parsed(text: String): JsonObject {
            val message =
                try {
                    JsonParser.parseString(text)
                } catch (failure: JsonParseException) {
                    val error = McpError(Codes.PARSE_ERROR, "Parse error: ${failure.message}")
                    throw Refusal(HTTP_BAD_REQUEST, error)
                }
            return message as? JsonObject
                ?: throw Refusal(HTTP_BAD_REQUEST, "The body is not one JSON object")
        }

        /** The method and the path of the request, as the log has them. */
        private fun HttpExchange.asked(): String = "$requestMethod ${requestURI.rawPath}"

        /**
         * The era of the request [message], once its headers fit it. It is modern when its `_meta` names a revision,
         * whatever its method, or when its header names a modern one, unless it [initializes], as only a legacy client does.
         */
        private fun era(
            exchange: HttpExchange,
            message: JsonObject,
            initializes: Boolean,
        ): Era {
            val named = message.objectMember("params").objectMember("_meta").has(PROTOCOL_VERSION)
            return when {
                named || (!initializes && exchange.revision() in MODERN_VERSIONS) -> Era.Modern.also { checkHeaders(exchange, message) }
                initializes -> Era.Legacy
                else -> Era.Legacy.also { checkLegacy(exchange) }
            }
        }

        private fun HttpExchange.revision(): String? = requestHeaders.getFirst("MCP-Protocol-Version")?.trim()

        /** Checks that a legacy request's header names a revision that the server serves, if it has one. */
        private fun checkLegacy(exchange: HttpExchange) {
            val version = exchange.revision() ?: return
            if (version !in LEGACY_VERSIONS) {
                val served = (MODERN_VERSIONS + LEGACY_VERSIONS).joinToString()
                throw McpError(Codes.INVALID_REQUEST, "Unsupported protocol version: $version; the server serves $served")
            }
        }

        /**
         * Checks that a modern request names a revision that the server serves, and that its headers say what its body does,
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
