package org.xvm.lsp.mcp

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import org.xvm.lsp.util.ExecutionTrace
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.DurationUnit.SECONDS

/**
 * One request of [client] in the server log and the execution trace, from its arrival until it [ended]. The log has a line
 * for each tool call, at INFO, and for each other request at DEBUG, where it also says what a request asks for; the trace
 * has a start and an end for each, as for an editor's requests, and never what one asks for.
 */
internal class RequestLog(
    private val id: JsonElement,
    private val client: String,
    method: String,
    params: JsonObject,
) {
    private val tool = params.string("name")?.takeIf { method == "tools/call" }
    private val operation = listOfNotNull(method, tool).joinToString(" ").take(NAME_LIMIT)

    /** What the trace has the request's work under. */
    val span = ExecutionTrace.span("mcp-request", operation)

    init {
        ExecutionTrace.event(span, "start", mapOf("rpcId" to id.asString, "client" to client))
        if (logger.isDebugEnabled) {
            val asked = (params["arguments"] ?: params).toString()
            logger.debug("MCP request: {} client={} id={} starts: {}", quoted(operation), quoted(client), id, asked.take(MESSAGE_LIMIT))
        }
    }

    /** The request ended with [outcome], for the reason [why] if it needs one. */
    fun ended(
        outcome: String,
        why: String? = null,
    ) {
        ExecutionTrace.event(span, "end", mapOf("rpcId" to id.asString, "client" to client, "outcome" to outcome))
        val took = (System.nanoTime() - span.created).nanoseconds.toString(SECONDS, 1)
        val level = if (tool == null) Level.DEBUG else Level.INFO
        val reason = why?.let { ": ${it.take(MESSAGE_LIMIT)}" }.orEmpty()
        logger
            .atLevel(
                level,
            ).log("MCP request: {} client={} id={} outcome={} in {}{}", quoted(operation), quoted(client), id, outcome, took, reason)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(RequestLog::class.java)

        /** How the log names the client that [info] describes, or null when it doesn't. */
        fun client(info: JsonObject): String? =
            listOfNotNull(info.string("name"), info.string("version")).joinToString(" ").take(NAME_LIMIT).ifEmpty { null }

        /** [text], which a client chose, on one line. */
        private fun quoted(text: String) = JsonPrimitive(text).toString()
    }
}
