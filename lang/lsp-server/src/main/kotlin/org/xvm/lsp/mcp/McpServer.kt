package org.xvm.lsp.mcp

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import org.slf4j.LoggerFactory
import org.xvm.lsp.util.ExecutionTrace
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * An MCP server that offers [tools], [resources] and [prompts], as [info], with [instructions] for the model when they
 * aren't empty, to clients of both of MCP's eras, over a byte stream in MCP's stdio framing, one JSON-RPC message per
 * line, in UTF-8 ([serve]), or one request at a time ([exchange]), as over HTTP ([McpHttp]).
 *
 * - A request whose `_meta` names a modern revision ([MODERN_VERSIONS]) is served by itself, as the modern revision
 *   has every request do: `server/discover`, the methods of what the server offers, and `completion/complete`. Its
 *   answer says that it is complete and which server gives it, and an answer that stays the same, as a list or a
 *   resource's text does, says how long a client may keep it ([ttl]).
 * - `initialize` agrees on a legacy revision ([LEGACY_VERSIONS]) for the rest of the stream; after it, a request
 *   without a modern `_meta` is served as the legacy revision has it, with `ping` too, and the other methods answer
 *   as they do for a modern request, without the modern marks.
 * - A request that the server can't serve gets an error that says why, at once: a client that probes for the modern
 *   revision with `server/discover` waits for an answer, and a silent server would stall it. Nothing that a client
 *   sends ends the stream, an unknown method included.
 *
 * The protocol's own methods are answered on the thread that reads the input, so that their answers don't wait for
 * tool calls; each tool call runs on a virtual thread of its own ([McpTool]). A cancel interrupts its call, which then
 * sends no answer: `notifications/cancelled` in a stream, and what its caller says in an exchange. A call whose request
 * carries a `progressToken` may send progress notifications until its answer goes out.
 *
 * The server holds no state of its own: the stream that [serve] serves has it, and each [exchange] its own.
 */
internal class McpServer(
    val info: Implementation,
    val tools: List<McpTool>,
    val instructions: String = "",
    val resources: McpResources = McpResources(),
    val prompts: List<McpPrompt> = emptyList(),
    private val ttl: Duration = CACHE_TTL,
) {
    private val byName: Map<String, McpTool> = tools.associateBy(McpTool::name)

    init {
        require(byName.size == tools.size) { "Two tools share a name: ${tools.map(McpTool::name)}" }
    }

    /**
     * Serves the stream that [input] reads and [output] writes, until [input] ends. Then the tool calls read by then
     * have [answerLimit] to send their answers; those still running are cancelled, each with an error that says so, and
     * after that nothing goes out, so that the output never ends inside a message. What takes over [cancelLimit] to stop
     * or to go out, as a message to a client that has stopped reading does, is not waited for. Fails with the
     * [IOException] of input that can't be read, or of output that couldn't be written, once the stream ends.
     */
    fun serve(
        input: InputStream,
        output: OutputStream,
        answerLimit: Duration = ANSWER_LIMIT,
        cancelLimit: Duration = CANCEL_LIMIT,
    ) {
        val messages =
            Messages({ logger.warn("the output can't be written, and ends: {}", it.message) }) { message ->
                output.write((message.wireText() + "\n").toByteArray(Charsets.UTF_8))
                output.flush()
            }
        Session(messages).serve(input, answerLimit, cancelLimit)
        messages.failure?.let { throw it }
    }

    /**
     * Serves [message] alone, a request of either era, and returns once its answer is out: [send] sends the answer, and any
     * progress before it. [idle] is called each [interval] until then, and tells whether the client is still there: an
     * [IOException] of either cancels the call, as nobody waits for its answer, also when it is the answer that can't go out.
     * So does [cancelled], once it is complete; the call then has no answer. A legacy request is served as after
     * `initialize`, which the server can't tell of. [client] is how the log names a client that the request doesn't name.
     */
    fun exchange(
        message: String,
        interval: Duration,
        send: (JsonObject) -> Unit,
        idle: () -> Unit,
        cancelled: CompletableFuture<Unit> = CompletableFuture(),
        client: String = UNNAMED,
    ) {
        val messages = Messages({ logger.info("the client left before its answer, which cancels its call: {}", it.message) }, send)
        Session(messages, legacy = client).exchange(message, interval, idle, cancelled)
    }

    /**
     * The state of one stream: its calls still to be answered, and how the log names the [legacy] client that it is of, null
     * until `initialize` has opened it for one, which only the thread that reads the input sees.
     */
    private inner class Session(
        private val messages: Messages,
        private var legacy: String? = null,
    ) {
        /** The tool calls whose answers are still to be sent, by their requests' IDs. */
        private val calls = ConcurrentHashMap<JsonElement, Call>()

        private val executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("xtc-mcp-call-", 0).factory())

        fun serve(
            input: InputStream,
            answerLimit: Duration,
            cancelLimit: Duration,
        ) {
            try {
                input
                    .bufferedReader()
                    .lineSequence()
                    .filter(String::isNotBlank)
                    .forEach(::receive)
            } finally {
                end(answerLimit, cancelLimit)
            }
        }

        fun exchange(
            message: String,
            interval: Duration,
            idle: () -> Unit,
            cancelled: CompletableFuture<Unit>,
        ) {
            try {
                receive(message)
                cancelled.thenRun(::cancelAll)
                executor.shutdown()
                while (messages.failure == null && !executor.awaitTermination(interval)) {
                    // a call leaves [calls] before its answer goes out, so nothing follows the answer
                    messages.locked { if (calls.isNotEmpty()) attempt(idle) }
                }
            } finally {
                // a call that still runs has no client any more, or its thread was interrupted as the server closes
                cancelAll()
                messages.end(CANCEL_LIMIT)
            }
        }

        private fun cancelAll() = calls.keys.toList().forEach { cancel(it) }

        private fun receive(line: String) {
            val message =
                try {
                    JsonParser.parseString(line)
                } catch (failure: JsonParseException) {
                    return messages.send(errorResponse(id = null, McpError(Codes.PARSE_ERROR, "Parse error: ${failure.message}")))
                }
            if (message !is JsonObject) {
                return messages.send(
                    errorResponse(id = null, McpError(Codes.INVALID_REQUEST, "A message is one JSON object; MCP has no batches")),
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
                    logger.debug("a request that the server can't serve ({}): {}", error.message, line)
                    messages.send(errorResponse(id.takeIf(JsonElement::isIdentifier), error))
                }
            } catch (failure: Exception) {
                logger.warn("the message failed: {}", line, failure)
                if (id != null) messages.send(errorResponse(id.takeIf(JsonElement::isIdentifier), internalError(failure)))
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
            val log = RequestLog(id, RequestLog.client(meta.objectMember(CLIENT_INFO)) ?: legacy ?: UNNAMED, method, params)
            try {
                when {
                    meta.has(PROTOCOL_VERSION) -> served(id, method, params, meta, modernEra(meta), log)
                    method == "initialize" -> initialize(id, params)
                    method == "ping" -> messages.send(response(id, JsonObject()))
                    legacy != null -> served(id, method, params, meta, Era.Legacy, log)
                    else -> throw McpError(Codes.INVALID_PARAMS, NOT_OPENED)
                }
                // a tool call goes on, and says itself how it ends
                if (method != "tools/call") log.ended("answered")
            } catch (failure: Exception) {
                log.ended("refused", failure.message)
                throw failure
            }
        }

        private fun initialize(
            id: JsonElement,
            params: JsonObject,
        ) {
            val version = legacyVersion(params.string("protocolVersion"))
            val client = legacy ?: (params["clientInfo"] as? JsonObject)?.let { RequestLog.client(it) } ?: UNNAMED
            legacy = client
            logger.info("a legacy client, {}, starts with {}, as client={}", params["clientInfo"] ?: UNNAMED, version, client)
            messages.send(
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
            log: RequestLog,
        ) {
            when (method) {
                "server/discover" -> if (era == Era.Modern) answer(id, era, discovery(), cacheable = true) else throw notFound(method)
                "tools/list" -> answer(id, era, onePage(params, toolList()), cacheable = true)
                "tools/call" -> call(id, params, meta, era, log)
                "resources/list" -> answer(id, era, onePage(params, resources.list()), cacheable = true)
                "resources/templates/list" -> answer(id, era, onePage(params, resources.templates()), cacheable = true)
                "resources/read" -> answer(id, era, resources.read(params), cacheable = true)
                "completion/complete" -> answer(id, era, prompts.complete(params) ?: resources.complete(params))
                "prompts/list" if prompts.isNotEmpty() -> answer(id, era, onePage(params, prompts.list()), cacheable = true)
                "prompts/get" if prompts.isNotEmpty() -> answer(id, era, prompts.get(params))
                else -> throw notFound(method)
            }
        }

        private fun answer(
            id: JsonElement,
            era: Era,
            result: JsonObject,
            cacheable: Boolean = false,
        ) = messages.send(response(id, era.complete(result, info, if (cacheable) ttl else null)))

        /** What the server offers, in both eras, none of which changes for the life of the process. */
        private fun capabilities(): JsonObject =
            JsonObject().apply {
                listOf("tools", "resources", "completions").forEach { add(it, JsonObject()) }
                if (prompts.isNotEmpty()) add("prompts", JsonObject())
            }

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
            log: RequestLog,
        ) {
            val name = params.string("name") ?: throw McpError(Codes.INVALID_PARAMS, "tools/call names no tool")
            val tool = byName[name] ?: throw McpError(Codes.INVALID_PARAMS, "Unknown tool: $name")
            val token = meta[PROGRESS_TOKEN]?.takeIf(JsonElement::isIdentifier)
            val call = Call(id, era, token, tool, params.objectMember("arguments"), meta.objectMember(CLIENT_CAPABILITIES), log)
            if (calls.putIfAbsent(id, call) != null) throw McpError(Codes.INVALID_REQUEST, "The call $id is still running")
            executor.execute(call.task)
        }

        /**
         * Cancels the call [id], if it still runs, with [answer] when it is to have one: its thread is interrupted, and
         * it sends nothing more, as it leaves [calls] under the lock of [messages], under which its progress checks that it
         * is still there.
         */
        private fun cancel(
            id: JsonElement,
            answer: JsonObject? = null,
        ) {
            messages
                .locked { calls.remove(id)?.also { answer?.let(::write) } }
                ?.let { call ->
                    call.cancel()
                }
        }

        private fun end(
            answerLimit: Duration,
            cancelLimit: Duration,
        ) {
            try {
                executor.shutdown()
                if (!executor.awaitTermination(answerLimit)) {
                    logger.warn("the input has ended, and {} tool calls still run after {}: they are cancelled", calls.size, answerLimit)
                    val late =
                        McpError(
                            Codes.INTERNAL_ERROR,
                            "Cancelled: the input ended, and the call still ran $answerLimit later. Keep the input open until its answer comes.",
                        )
                    // on a thread of its own, as a client that has stopped reading holds up all that is written to it
                    Thread
                        .ofVirtual()
                        .name("xtc-mcp-end")
                        .start { calls.keys.toList().forEach { cancel(it, errorResponse(it, late)) } }
                        .join(cancelLimit.toJavaDuration())
                    if (!executor.awaitTermination(cancelLimit)) {
                        logger.warn("tool calls still run {} after their cancel", cancelLimit)
                    }
                }
            } finally {
                messages.end(cancelLimit)
            }
        }

        /** The tool call [id] of [tool], which [task] runs, with what its request asked for. */
        private inner class Call(
            private val id: JsonElement,
            private val era: Era,
            private val token: JsonElement?,
            tool: McpTool,
            arguments: JsonObject,
            capabilities: JsonObject,
            private val log: RequestLog,
        ) {
            /** The last progress sent, under the lock of [messages]. */
            private var progressed = Double.NEGATIVE_INFINITY

            private val made = ToolCall(arguments, capabilities, ::progress)

            val task = FutureTask { finish(runCatching { ExecutionTrace.within(log.span) { tool.call(made) } }) }

            /** Interrupts the call, and undoes what it started, if it has its result already: it left [calls] without an answer. */
            fun cancel() {
                log.ended("cancelled")
                task.cancel(true)
                made.cancel()
            }

            private fun progress(
                done: Double,
                total: Double?,
                message: String,
            ) {
                if (token == null) return
                messages.locked {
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

            /**
             * Sends the call's answer, unless it was cancelled: a failure that is no [McpError] is an internal error. An
             * answer that can't go out cancels the call too, as only it tells the client what the call started.
             */
            private fun finish(outcome: Result<ToolResult>) {
                if (!calls.remove(id, this)) return
                val answer =
                    outcome
                        .mapCatching { result -> response(id, era.complete(result.json(), info)) }
                        .getOrElse { failure ->
                            if (failure !is McpError) logger.warn("the call {} failed", id, failure)
                            errorResponse(id, failure as? McpError ?: internalError(failure))
                        }
                val sent = messages.locked { write(answer) }
                if (!sent) made.cancel()
                log.ended(
                    when {
                        !sent -> "unanswered"
                        outcome.isFailure -> "failed"
                        outcome.getOrNull()?.isError == true -> "tool-error"
                        else -> "completed"
                    },
                )
            }
        }
    }
}

/**
 * The output of a stream: one message at a time, which [output] writes whole under one lock, so that the threads of
 * several calls never write into each other's messages. A write that fails ends the output: [failed] is told, once, and
 * [failure] says why.
 */
private class Messages(
    private val failed: (IOException) -> Unit,
    private val output: (JsonObject) -> Unit,
) {
    private val lock = ReentrantLock()

    /** Whether the stream has ended, after which nothing goes out. */
    @Volatile private var ended = false

    /** Why a write failed, after which nothing goes out; written under [lock]. */
    @Volatile var failure: IOException? = null
        private set

    fun send(message: JsonObject) {
        lock.withLock { write(message) }
    }

    /** Runs [block] under the lock, for a check and a [write] that must happen together, and gives what it gives. */
    fun <T> locked(block: Messages.() -> T): T = lock.withLock { block() }

    /** Writes [message], and says whether it went out; the caller holds the lock. */
    fun write(message: JsonObject): Boolean = attempt { output(message) }

    /**
     * Runs [action], which writes to where the messages go, unless the output has ended, and says whether it did; the
     * caller holds the lock.
     */
    fun attempt(action: () -> Unit): Boolean {
        check(lock.isHeldByCurrentThread)
        if (ended || failure != null) return false
        return try {
            action()
            true
        } catch (lost: IOException) {
            failure = lost
            failed(lost)
            false
        }
    }

    /**
     * Ends the output: a message that another thread is writing goes out whole first, unless it takes over [limit], as one
     * to a client that has stopped reading does.
     */
    fun end(limit: Duration) {
        val whole = lock.tryLock(limit.inWholeMilliseconds, MILLISECONDS)
        ended = true
        if (whole) lock.unlock() else logger.warn("a message took over {} to go out: the output ends without it", limit)
    }
}

private fun notFound(method: String) = McpError(Codes.METHOD_NOT_FOUND, "Method not found: $method")

private fun internalError(failure: Throwable) = McpError(Codes.INTERNAL_ERROR, "Internal error: ${failure.message ?: failure}")

/** Waits up to [limit] for the last of these tasks to end, and says whether it did. */
private fun ExecutorService.awaitTermination(limit: Duration): Boolean = awaitTermination(limit.inWholeMilliseconds, MILLISECONDS)

/** How the log names a client that has not said its name. */
private const val UNNAMED = "unnamed"

/** Why a request is refused when it names no modern revision and no legacy client has opened the stream. */
private const val NOT_OPENED =
    "The request names no protocol revision: a modern request names its revision in _meta.$PROTOCOL_VERSION, " +
        "and a legacy client opens the stream with initialize first"

/** How long the calls read by the end of the input may take to send their answers. */
internal val ANSWER_LIMIT: Duration = 10.seconds

/** How long the calls cancelled at the end of the input may take to stop, and a message to go out. */
private val CANCEL_LIMIT: Duration = 10.seconds

/** Writes a message on one line, as JSON's escapes keep a string's line breaks out of it. */
private val GSON = GsonBuilder().disableHtmlEscaping().create()

/** The message as it goes out ([GSON]). */
internal fun JsonObject.wireText(): String = GSON.toJson(this)

private val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.McpServer")
