package org.xvm.lsp.mcp

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import org.slf4j.LoggerFactory
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * An MCP server that offers [tools] and [resources], as [info], with [instructions] for the model when they aren't empty,
 * to clients of both of MCP's eras, over a byte stream in MCP's stdio framing: one JSON-RPC message per line, in UTF-8.
 *
 * - A request whose `_meta` names a modern revision ([MODERN_VERSIONS]) is served by itself, as the modern revision
 *   has every request do: `server/discover`, the methods of the tools and resources, and `completion/complete`. Its
 *   answer says that it is complete and which server gives it, and an answer that stays the same, as a list or a
 *   resource's text does, says how long a client may keep it.
 * - `initialize` agrees on a legacy revision ([LEGACY_VERSIONS]) for the rest of the stream; after it, a request
 *   without a modern `_meta` is served as the legacy revision has it, with `ping` too, and the other methods answer
 *   as they do for a modern request, without the modern marks.
 * - A request that the server can't serve gets an error that says why, at once: a client that probes for the modern
 *   revision with `server/discover` waits for an answer, and a silent server would stall it. Nothing that a client
 *   sends ends the stream, an unknown method included.
 *
 * The protocol's own methods are answered on the thread that reads the input, so that their answers don't wait for
 * tool calls; each tool call runs on a virtual thread of its own ([McpTool]). `notifications/cancelled` interrupts its
 * call, which then sends no answer; a call whose request carries a `progressToken` may send progress notifications
 * until its answer goes out.
 *
 * The server holds no state of its own: each stream that [serve] serves has its own, so that one server may serve
 * several streams at once.
 */
internal class McpServer(
    val info: Implementation,
    val tools: List<McpTool>,
    val instructions: String = "",
    val resources: McpResources = McpResources(),
) {
    private val byName: Map<String, McpTool> = tools.associateBy(McpTool::name)

    init {
        require(byName.size == tools.size) { "Two tools share a name: ${tools.map(McpTool::name)}" }
    }

    /**
     * Serves the stream that [input] reads and [output] writes, until [input] ends. Then the tool calls read by then
     * have [answerLimit] to send their answers; those still running are cancelled, and after that nothing goes out, so
     * that the output never ends inside a message. Fails with the [IOException] of input that can't be read, or of
     * output that couldn't be written, once the stream ends.
     */
    fun serve(
        input: InputStream,
        output: OutputStream,
        answerLimit: Duration = ANSWER_LIMIT,
    ) {
        val lines = Lines(output)
        Session(lines).serve(input, answerLimit)
        lines.failure()?.let { throw it }
    }

    /** The state of one stream: its calls still to be answered, and whether a legacy client has opened it. */
    private inner class Session(
        private val lines: Lines,
    ) {
        /** The tool calls whose answers are still to be sent, by their requests' IDs. */
        private val calls = ConcurrentHashMap<JsonElement, Call>()

        private val executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("xtc-mcp-call-", 0).factory())

        /** Whether `initialize` has opened the stream for a legacy client; only the thread that reads the input sees it. */
        private var opened = false

        fun serve(
            input: InputStream,
            answerLimit: Duration,
        ) {
            try {
                BufferedReader(InputStreamReader(input, Charsets.UTF_8))
                    .lineSequence()
                    .filter(String::isNotBlank)
                    .forEach(::receive)
            } finally {
                end(answerLimit)
            }
        }

        private fun receive(line: String) {
            val message =
                try {
                    JsonParser.parseString(line)
                } catch (failure: JsonParseException) {
                    return lines.send(errorResponse(JsonNull.INSTANCE, McpError(Codes.PARSE_ERROR, "Parse error: ${failure.message}")))
                }
            if (message !is JsonObject) {
                return lines.send(
                    errorResponse(JsonNull.INSTANCE, McpError(Codes.INVALID_REQUEST, "A message is one JSON object; MCP has no batches")),
                )
            }
            val id = message["id"]
            try {
                val method = message.string("method")
                when {
                    message.string("jsonrpc") != "2.0" -> throw McpError(Codes.INVALID_REQUEST, "jsonrpc is not \"2.0\"")

                    method == null && (message.has("result") || message.has("error")) ->
                        logger.debug("an answer to no request of the server's, which sends none: {}", line)

                    method == null -> throw McpError(Codes.INVALID_REQUEST, "The message has no method")

                    id == null -> notified(method, message.objectMember("params"))

                    !id.isIdentifier() -> throw McpError(Codes.INVALID_REQUEST, "A request's ID is a string or a number")

                    else -> requested(id, method, message.objectMember("params"))
                }
            } catch (error: McpError) {
                // a notification gets no answer, not even an error
                if (id == null) {
                    logger.debug("a notification that the server can't take ({}): {}", error.message, line)
                } else {
                    lines.send(errorResponse(id.takeIf(JsonElement::isIdentifier) ?: JsonNull.INSTANCE, error))
                }
            } catch (failure: Exception) {
                logger.warn("the message failed: {}", line, failure)
                if (id != null) lines.send(errorResponse(id, internalError(failure)))
            }
        }

        private fun notified(
            method: String,
            params: JsonObject,
        ) {
            when (method) {
                "notifications/cancelled" -> params["requestId"]?.let(::cancel)
                "notifications/initialized" -> logger.debug("the legacy client is initialized")
                else -> logger.debug("a notification that the server doesn't take: {}", method)
            }
        }

        private fun requested(
            id: JsonElement,
            method: String,
            params: JsonObject,
        ) {
            val meta = params.objectMember("_meta")
            when {
                method == "initialize" -> initialize(id, params)
                meta.has(PROTOCOL_VERSION) -> served(id, method, params, meta, modernEra(meta))
                method == "ping" -> lines.send(response(id, JsonObject()))
                opened -> served(id, method, params, meta, Era.Legacy)
                else -> throw McpError(Codes.INVALID_PARAMS, NOT_OPENED)
            }
        }

        private fun initialize(
            id: JsonElement,
            params: JsonObject,
        ) {
            val version = legacyVersion(params.string("protocolVersion"))
            opened = true
            logger.info("a legacy client, {}, opens the stream with {}", params["clientInfo"], version)
            lines.send(
                response(
                    id,
                    JsonObject().apply {
                        addProperty("protocolVersion", version)
                        add("capabilities", capabilities())
                        add("serverInfo", info.json())
                        if (instructions.isNotEmpty()) addProperty("instructions", instructions)
                    },
                ),
            )
        }

        private fun served(
            id: JsonElement,
            method: String,
            params: JsonObject,
            meta: JsonObject,
            era: Era,
        ) {
            when (method) {
                "server/discover" -> if (era is Era.Modern) answer(id, era, discovery(), cacheable = true) else throw notFound(method)
                "tools/list" -> answer(id, era, onePage(params, toolList()), cacheable = true)
                "tools/call" -> call(id, params, meta, era)
                "resources/list" -> answer(id, era, onePage(params, resources.list()), cacheable = true)
                "resources/templates/list" -> answer(id, era, onePage(params, resources.templates()), cacheable = true)
                "resources/read" -> answer(id, era, resources.read(params), cacheable = true)
                "completion/complete" -> answer(id, era, resources.complete(params))
                else -> throw notFound(method)
            }
        }

        private fun answer(
            id: JsonElement,
            era: Era,
            result: JsonObject,
            cacheable: Boolean = false,
        ) = lines.send(response(id, era.complete(result, info, cacheable)))

        private fun discovery(): JsonObject =
            JsonObject().apply {
                add("supportedVersions", MODERN_VERSIONS.json())
                add("capabilities", capabilities())
                if (instructions.isNotEmpty()) addProperty("instructions", instructions)
            }

        private fun toolList(): JsonObject =
            JsonObject().apply { add("tools", JsonArray().also { array -> tools.forEach { array.add(it.json()) } }) }

        /** The answer [list], which is whole: a cursor in [params], for a later page, is none that the server gave. */
        private fun onePage(
            params: JsonObject,
            list: JsonObject,
        ): JsonObject {
            if (params["cursor"]?.isJsonNull == false) {
                throw McpError(Codes.INVALID_PARAMS, "Invalid cursor: the server lists everything on the first page")
            }
            return list
        }

        private fun call(
            id: JsonElement,
            params: JsonObject,
            meta: JsonObject,
            era: Era,
        ) {
            val name = params.string("name") ?: throw McpError(Codes.INVALID_PARAMS, "tools/call names no tool")
            val tool = byName[name] ?: throw McpError(Codes.INVALID_PARAMS, "Unknown tool: $name")
            val call = Call(id, era, meta[PROGRESS_TOKEN]?.takeIf(JsonElement::isIdentifier), tool, params.objectMember("arguments"))
            if (calls.putIfAbsent(id, call) != null) throw McpError(Codes.INVALID_REQUEST, "The call $id is still running")
            executor.execute(call.task)
        }

        /**
         * Cancels the call [id], if it still runs: its thread is interrupted, and it sends nothing more, as it leaves
         * [calls] under the lock of [lines], under which its progress checks that it is still there.
         */
        private fun cancel(id: JsonElement) {
            lines.locked { calls.remove(id) }?.let { call ->
                logger.debug("the call {} is cancelled", id)
                call.task.cancel(true)
            }
        }

        private fun end(answerLimit: Duration) {
            try {
                executor.shutdown()
                if (!executor.awaitTermination(answerLimit.inWholeMilliseconds, MILLISECONDS)) {
                    logger.warn("the input has ended, and {} tool calls still run after {}: they are cancelled", calls.size, answerLimit)
                    calls.keys.toList().forEach(::cancel)
                    if (!executor.awaitTermination(CANCEL_LIMIT.inWholeMilliseconds, MILLISECONDS)) {
                        logger.warn("tool calls still run {} after their cancel", CANCEL_LIMIT)
                    }
                }
            } finally {
                lines.end()
            }
        }

        /** The tool call [id] of [tool], which [task] runs, with what its request asked for. */
        private inner class Call(
            private val id: JsonElement,
            private val era: Era,
            private val token: JsonElement?,
            tool: McpTool,
            arguments: JsonObject,
        ) {
            /** The last progress sent, under the lock of [lines]. */
            private var progressed = Double.NEGATIVE_INFINITY

            val task = FutureTask { finish(runCatching { tool.call(ToolCall(arguments, ::progress)) }) }

            private fun progress(
                done: Double,
                total: Double?,
                message: String,
            ) {
                if (token == null) return
                lines.locked {
                    if (calls[id] === this@Call && done > progressed) {
                        progressed = done
                        write(
                            notification(
                                "notifications/progress",
                                JsonObject().apply {
                                    add(PROGRESS_TOKEN, token)
                                    addProperty("progress", done)
                                    total?.let { addProperty("total", it) }
                                    if (message.isNotEmpty()) addProperty("message", message)
                                },
                            ),
                        )
                    }
                }
            }

            /** Sends the call's answer, unless it was cancelled: the server's own failure is an internal error. */
            private fun finish(outcome: Result<ToolResult>) {
                if (!calls.remove(id, this)) return
                lines.send(
                    outcome.fold(
                        { result -> response(id, era.complete(result.json(), info)) },
                        { failure ->
                            logger.warn("the call {} failed", id, failure)
                            errorResponse(id, internalError(failure))
                        },
                    ),
                )
            }
        }
    }
}

/**
 * The output of a stream: one message per line, written whole under one lock, so that the threads of several calls never
 * write into each other's lines. A write that fails ends the output, and [failure] says why.
 */
private class Lines(
    private val output: OutputStream,
) {
    private val lock = ReentrantLock()

    /** Whether the stream has ended, after which nothing goes out; under [lock]. */
    private var ended = false

    /** Why a write failed, after which nothing goes out; under [lock]. */
    private var failure: IOException? = null

    fun send(message: JsonObject) = lock.withLock { write(message) }

    /** Runs [block] under the lock, for a check and a [write] that must happen together, and gives what it gives. */
    fun <T> locked(block: Lines.() -> T): T = lock.withLock { block() }

    /** Writes [message] as one line; the caller holds the lock. */
    fun write(message: JsonObject) {
        check(lock.isHeldByCurrentThread)
        if (ended || failure != null) return
        try {
            output.write((GSON.toJson(message) + "\n").toByteArray(Charsets.UTF_8))
            output.flush()
        } catch (failed: IOException) {
            failure = failed
            logger.warn("the output can't be written, and ends: {}", failed.message)
        }
    }

    fun end() = lock.withLock { ended = true }

    fun failure(): IOException? = lock.withLock { failure }
}

/** What the server offers, in both eras, none of which changes for the life of the process. */
private fun capabilities(): JsonObject =
    JsonObject().apply { listOf("tools", "resources", "completions").forEach { add(it, JsonObject()) } }

private fun notFound(method: String) = McpError(Codes.METHOD_NOT_FOUND, "Method not found: $method")

/** The server's own [failure], as a request's answer gives it. */
private fun internalError(failure: Throwable) = McpError(Codes.INTERNAL_ERROR, "Internal error: ${failure.message ?: failure}")

/** Why a request is refused when it names no modern revision and no legacy client has opened the stream. */
private const val NOT_OPENED =
    "The request names no protocol revision: a modern request names its revision in _meta.$PROTOCOL_VERSION, " +
        "and a legacy client opens the stream with initialize first"

/** How long the calls read by the end of the input may take to send their answers. */
internal val ANSWER_LIMIT: Duration = 10.seconds

/** How long the calls cancelled at the end of the input may take to stop. */
private val CANCEL_LIMIT: Duration = 10.seconds

/**
 * Writes a message on one line, as JSON's escapes keep a string's line breaks out of it, with its null members: an
 * error's `"id": null` for a request whose ID can't be read, and a tool schema's nulls.
 */
private val GSON = GsonBuilder().disableHtmlEscaping().serializeNulls().create()

private val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.McpServer")
