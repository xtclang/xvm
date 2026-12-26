package org.xvm.lsp.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.concurrent.CompletableFuture

/**
 * A tool that the server offers: what `tools/list` says of it, its [name], [title], [description], the JSON Schema of
 * its arguments ([inputSchema]) and what it does to its world ([hints]), and what [call] does with a call's arguments.
 *
 * A call runs on a virtual thread of its own. A client's cancel interrupts that thread, and the call's answer, if it
 * still gives one, is not sent; a call that blocks should therefore let the interrupt end it. A failure that the model
 * can correct, such as an argument out of range, is a result with [ToolResult.isError], which says what to change; what
 * [call] throws is the server's own failure, which the answer gives as JSON-RPC's internal error.
 */
internal class McpTool(
    val name: String,
    val description: String,
    inputSchema: JsonObject,
    val title: String = "",
    val hints: ToolHints = ToolHints(),
    val call: (ToolCall) -> ToolResult,
) {
    /** The tool's own copy of the schema, so that no caller's later change to theirs reaches its listing. */
    private val inputSchema: JsonObject = inputSchema.deepCopy()

    init {
        require(NAME.matches(name)) { "A tool's name is 1 to 128 of A-Z, a-z, 0-9, '_', '-' and '.': $name" }
        require(description.isNotBlank()) { "The tool $name has no description" }
        require(this.inputSchema.string("type") == "object") { "The arguments of the tool $name are not an object's schema" }
    }

    /** The tool as `tools/list` gives it. */
    fun json(): JsonObject =
        JsonObject().apply {
            addProperty("name", name)
            if (title.isNotEmpty()) addProperty("title", title)
            addProperty("description", description)
            add("inputSchema", inputSchema.deepCopy())
            add("annotations", hints.json())
        }

    private companion object {
        val NAME = Regex("[A-Za-z0-9_.-]{1,128}")
    }
}

/**
 * What a tool does to its world, as `tools/list`'s annotations say it: whether it changes nothing ([readOnly]); if it
 * does, whether it may destroy what is there ([destructive]) and whether calling it again with the same arguments
 * changes nothing more ([idempotent]); and whether it reaches beyond the workspace ([openWorld]). A client takes them as
 * hints, never as a promise. The defaults are the protocol's, those of a tool that says nothing.
 */
internal data class ToolHints(
    val readOnly: Boolean = false,
    val destructive: Boolean = true,
    val idempotent: Boolean = false,
    val openWorld: Boolean = true,
) {
    fun json(): JsonObject =
        JsonObject().apply {
            addProperty("readOnlyHint", readOnly)
            addProperty("destructiveHint", destructive)
            addProperty("idempotentHint", idempotent)
            addProperty("openWorldHint", openWorld)
        }

    companion object {
        /** A tool that only reads the workspace. */
        val READ_ONLY = ToolHints(readOnly = true, destructive = false, idempotent = true, openWorld = false)

        /** A tool that runs the workspace's code, which may do anything. */
        val RUNS_CODE = ToolHints()

        /**
         * A tool that rewrites files of the workspace, and only those ([FileEdits]): it changes what is there, so it is
         * destructive, and once it has, the same call finds something else, or nothing, to change.
         */
        val EDITS = ToolHints(destructive = true, idempotent = false, openWorld = false)
    }
}

/**
 * One call of a tool: its [arguments], an empty object when the client gave none, the client's [capabilities], which a
 * modern request declares, and [progress], which tells a client that asked for progress how far the call has come.
 */
internal class ToolCall(
    val arguments: JsonObject,
    val capabilities: JsonObject = JsonObject(),
    private val report: (done: Double, total: Double?, message: String) -> Unit,
) {
    /**
     * Says that the call has done [done] of [total], when that is known, with [message] for a person. Only a value
     * greater than the last one goes out, as progress must increase, and nothing goes out once the call has its answer
     * or its cancel, or when the client didn't ask for progress.
     */
    fun progress(
        done: Double,
        total: Double? = null,
        message: String = "",
    ) = report(done, total, message)

    private val cancelled = CompletableFuture<Unit>()

    /**
     * Does [action] once the call is cancelled, even if its tool has its result by then, which goes nowhere: for what the
     * call started that only its answer tells the client of. The interrupt of the call's thread comes besides.
     */
    fun onCancel(action: () -> Unit) {
        cancelled.thenRun(action)
    }

    /** The call is cancelled, and has no answer. */
    fun cancel() {
        cancelled.complete(Unit)
    }
}

/** What a tool call gives: its [content], and whether it failed in a way that the model can correct ([isError]). */
internal class ToolResult(
    val content: List<Content>,
    val isError: Boolean = false,
) {
    /** The result as `tools/call` answers with it. */
    fun json(): JsonObject =
        JsonObject().apply {
            add("content", JsonArray().also { array -> content.forEach { array.add(it.json()) } })
            addProperty("isError", isError)
        }

    companion object {
        /** A result of [text]. */
        fun text(text: String): ToolResult = ToolResult(listOf(Content.Text(text)))

        /** A failure that [text] says how to correct. */
        fun error(text: String): ToolResult = ToolResult(listOf(Content.Text(text)), isError = true)
    }
}

/** A part of a tool's result or of a prompt's message. */
internal interface Content {
    fun json(): JsonObject

    /** Text, for the model. */
    data class Text(
        val text: String,
    ) : Content {
        override fun json(): JsonObject =
            JsonObject().apply {
                addProperty("type", "text")
                addProperty("text", text)
            }
    }
}
