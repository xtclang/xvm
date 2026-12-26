package org.xvm.lsp.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode.ContentModified
import org.slf4j.LoggerFactory
import org.xvm.lsp.protocol.SourceModuleConfiguration
import org.xvm.lsp.server.XtcLanguageServer
import org.xvm.lsp.util.AgentWork
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException

/** The tools that ask the language server of [workspace], whose roots are [roots], as [info], with those of [groups]. */
internal fun workspaceTools(
    workspace: McpWorkspace,
    info: Implementation,
    groups: Set<ToolGroup> = emptySet(),
): List<McpTool> {
    val roots = Roots(workspace::folders)
    return buildList {
        add(statusTool(workspace, roots, info, groups))
        add(diagnosticsTool(workspace, roots))
        add(searchTool(workspace, roots))
        add(describeTool(workspace, roots))
        add(referencesTool(workspace, roots))
        add(outlineTool(workspace, roots))
        if (ToolGroup.EXPLORE in groups) {
            add(hierarchyTool(workspace, roots))
            add(implementationsTool(workspace, roots))
            add(membersTool(workspace, roots))
            add(inferredTypesTool(workspace, roots))
        }
        add(renameTool(workspace, roots))
        add(fixTool(workspace, roots))
        add(formatTool(workspace, roots))
        add(docsTool())
        if (ToolGroup.PROJECT in groups) add(checkSnippetTool(workspace))
        add(buildTool(workspace, roots))
        add(testTool(workspace, roots))
        add(runTool(workspace, roots))
        if (ToolGroup.DEBUG in groups) {
            val debugged = Debugged()
            add(debugTool(workspace, roots, debugged))
            add(evaluateTool(roots, debugged))
        }
        if (ToolGroup.PROJECT in groups) {
            add(newProjectTool(workspace, roots))
            add(disassembleTool(workspace))
        }
    }
}

/**
 * The tools that the command line's `--tools` adds to the others, by group. Each tool is a definition that a host may
 * put in the model's context whether the model calls it or not, so the tools that most tasks need come without it.
 */
internal enum class ToolGroup(
    /** What the group's tools answer, as `xtc_status` names it. */
    val gist: String,
) {
    EXPLORE("type and call hierarchies, implementations, a type's members, and the types that the compiler infers"),
    PROJECT("snippet checks, new projects, and the compiled code of modules"),
    DEBUG("the debugger: breakpoints, stepping, and the variables of a program or a test that stops"),
    ;

    /** The group's name in `--tools`. */
    val flag: String = name.lowercase()

    companion object {
        /** The groups that [names], `--tools`'s comma-separated value, names; null when a name is no group's. */
        fun named(names: String): Set<ToolGroup>? =
            names
                .split(',')
                .map { name -> entries.firstOrNull { it.flag == name.trim() } ?: return null }
                .toSet()
    }
}

/** What the model is told of the tools as a whole, those of [groups] among them: a short workflow. */
internal fun instructions(groups: Set<ToolGroup>): String =
    "Tools for Ecstasy (.x) code, from the Ecstasy language server over the workspace's folders. " +
        "Call $XTC_STATUS first, for the workspace's modules and the server's state. " +
        "Ecstasy is not Java: before writing it, read $XTC_DOCS's notes (topic `notes`), and look up how a construct is " +
        "written with $XTC_DOCS's `query`, and what a diagnostic's code means with its `code`. " +
        "Find declarations, the workspace's and the XDK's, with $XTC_SEARCH, and read one with $XTC_DESCRIBE. " +
        "Before changing a declaration, list its uses with $XTC_REFERENCES. See what a file or module declares with " +
        "$XTC_OUTLINE. " +
        (
            if (ToolGroup.EXPLORE in groups) {
                "Follow a type's supertypes or subtypes, or a method's callers or callees, with $XTC_HIERARCHY, find " +
                    "what implements a declaration with $XTC_IMPLEMENTATIONS, a type's members, inherited ones too, with " +
                    "$XTC_MEMBERS, and the types that the compiler infers in a file with $XTC_INFERRED_TYPES. "
            } else {
                ""
            }
        ) +
        "Rename a declaration with $XTC_RENAME, apply a quick fix or refactoring with $XTC_FIX, and format files with " +
        "$XTC_FORMAT: each writes the files and answers with a diff. Make other edits with your own tools; after each " +
        "edit, call $XTC_DIAGNOSTICS, which compiles the files as they are on disk. " +
        (
            if (ToolGroup.PROJECT in
                groups
            ) {
                "Try how a construct is written with $XTC_CHECK_SNIPPET, which compiles a snippet apart. "
            } else {
                ""
            }
        ) +
        "Build the modules with $XTC_BUILD, run their tests with $XTC_TEST, and run a module with $XTC_RUN. " +
        (
            if (ToolGroup.PROJECT in groups) {
                "Start a project with $XTC_NEW_PROJECT, and read a built module's compiled code with $XTC_DISASSEMBLE. "
            } else {
                ""
            }
        ) +
        (
            if (ToolGroup.DEBUG in groups) {
                "Find out why a program or a test goes wrong with $XTC_DEBUG, which stops it at breakpoints and exceptions " +
                    "and steps through it, and with $XTC_EVALUATE, which evaluates expressions where it stopped. "
            } else {
                ""
            }
        ) +
        "Places are path:line:column, 1-based, with paths relative to a workspace folder. A long answer is cut, and " +
        "says so and how to narrow it: `limit`, `paths`, or `detail` concise."

/**
 * A failure that the model can correct, such as an argument out of range, or one that it should know of, such as a
 * language server that could not start; its [message] says what to do. A workspace tool throws it, and its result is
 * [ToolResult.error] of that message.
 */
internal open class ToolError(
    override val message: String,
) : Exception(message, null, false, false)

/** A request that the server did not answer because the workspace changed meanwhile; asked again, it answers for it as it is. */
internal class Overtaken(
    message: String,
) : ToolError("$message. Call the tool again.")

/** [call]'s answer, made again when a change overtook it, as when the user types in an editor that shares the server. */
private fun settled(call: () -> ToolResult): ToolResult {
    repeat(OVERTAKEN_LIMIT) {
        try {
            return call()
        } catch (_: Overtaken) {
            logger.debug("a change overtook the tool's requests, which it makes again")
        }
    }
    return call()
}

/** How many times a tool that only reads starts again after a change that overtook it. */
private const val OVERTAKEN_LIMIT = 5

/**
 * A tool of the workspace, read-only unless its [hints] say otherwise, whose [call] may throw [ToolError] for a failure
 * the model can correct. Any other failure, but an interrupt, is an error result too, which says what failed, with
 * its stack in the server's log: the model reads a result, as it may not read a protocol error.
 */
internal fun workspaceTool(
    name: String,
    title: String,
    description: String,
    inputSchema: String,
    hints: ToolHints = ToolHints.READ_ONLY,
    call: (ToolCall) -> ToolResult,
): McpTool {
    val schema = JsonParser.parseString(inputSchema).asJsonObject
    return McpTool(name, description, schema, title, hints) { toolCall ->
        try {
            checkArguments(toolCall.arguments, schema)
            AgentWork.within { if (hints.readOnly) settled { call(toolCall) } else call(toolCall) }
        } catch (failure: ToolError) {
            ToolResult.error(failure.message)
        } catch (interrupted: InterruptedException) {
            throw interrupted
        } catch (failure: Exception) {
            logger.warn("the tool {} failed", name, failure)
            val cause = failure.unwrapped()
            ToolResult.error(
                "$name failed: ${cause.message ?: cause.javaClass.simpleName}. The server's log has its stack; " +
                    "$XTC_STATUS says whether the language server still runs.",
            )
        }
    }
}

/** How much a data tool says of each thing it lists: [CONCISE], its place and gist; [FULL], its source lines too. */
internal enum class Detail { CONCISE, FULL }

/** The argument `detail`, [Detail.FULL] when it is absent. */
internal fun JsonObject.detail(): Detail = Detail.valueOf(choice("detail", "full", listOf("concise", "full")).uppercase())

/** The failure that this one, a future's, wraps, or this one. */
private tailrec fun Throwable.unwrapped(): Throwable {
    val inner = cause
    return if ((this is ExecutionException || this is CompletionException) && inner != null) inner.unwrapped() else this
}

private val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.WorkspaceTools")

/**
 * The language server, once it has started and been told what changed on disk ([McpWorkspace.current]), which a
 * tool waits for, saying so in its progress. One that could not start is a [ToolError].
 */
internal fun McpWorkspace.ready(call: ToolCall): XtcLanguageServer {
    val current = current()
    if (!current.isDone) call.progress(0.0, message = "The language server starts")
    return try {
        current.get().also { awaitReload() }
    } catch (failure: ExecutionException) {
        val cause = (failure.cause as? CompletionException)?.cause ?: failure.cause
        throw ToolError("The language server could not start: ${cause?.message ?: cause}. $XTC_STATUS says more.")
    }
}

/**
 * The answer to a request of the language server, once it comes. A cancelled call's interrupt cancels the request, as
 * an editor's cancel does, which stops a build; a request that the server refuses, with its reason, is a [ToolError].
 */
internal fun <T> CompletableFuture<T>.answer(): T =
    try {
        get()
    } catch (interrupted: InterruptedException) {
        cancel(true)
        throw interrupted
    } catch (_: CancellationException) {
        throw Overtaken("The language server ended the request")
    } catch (failure: ExecutionException) {
        val cause = (failure.cause as? CompletionException)?.cause ?: failure.cause
        throw when (cause) {
            is ResponseErrorException if cause.responseError.code == ContentModified.value -> Overtaken(cause.responseError.message)
            is ResponseErrorException -> ToolError(cause.responseError.message)
            is UnsupportedOperationException -> ToolError("The language server can't: ${cause.message}")
            else -> failure
        }
    }

/** The workspace's source module named [name], as xtc_status lists it; a tool error names its modules. */
internal fun XtcLanguageServer.sourceModule(name: String): SourceModuleConfiguration {
    val modules = compilerSourceModules().answer()
    return modules.firstOrNull { it.name == name }
        ?: throw ToolError(
            "No module of the workspace is named `$name`" +
                if (modules.isEmpty()) "; it has none." else "; its modules: ${modules.map { it.name }.sorted().joinToString()}.",
        )
}

/** A tool error unless [arguments] has only the properties that [schema] names. */
private fun checkArguments(
    arguments: JsonObject,
    schema: JsonObject,
) {
    val known = schema.getAsJsonObject("properties")?.keySet().orEmpty()
    val unknown = arguments.keySet() - known
    if (unknown.isNotEmpty()) {
        val accepted = if (known.isEmpty()) "it takes none" else "it takes ${known.joinToString { "`$it`" }}"
        throw ToolError("Unknown arguments ${unknown.joinToString { "`$it`" }}: $accepted")
    }
}

/** The argument [name], an integer from [range], or [default] when it is absent. */
internal fun JsonObject.integer(
    name: String,
    default: Int,
    range: IntRange,
): Int {
    val member = get(name) ?: return default
    val value =
        member
            .takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asBigDecimal
            ?.takeIf { it.stripTrailingZeros().scale() <= 0 }
            ?.toInt()
    if (value == null || value !in range) throw ToolError("`$name` is an integer from ${range.first} to ${range.last}, not $member")
    return value
}

/** The argument [name], an integer from [range], which a call must give. */
internal fun JsonObject.integer(
    name: String,
    range: IntRange,
): Int {
    if (get(name) == null) throw ToolError("`$name` is missing")
    return integer(name, range.first, range)
}

/** The argument [name], true or false, or [default] when it is absent. */
internal fun JsonObject.flag(
    name: String,
    default: Boolean = false,
): Boolean {
    val member = get(name) ?: return default
    return member.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
        ?: throw ToolError("`$name` is true or false, not $member")
}

/** The argument [name], text that is not blank, which a call must give. */
internal fun JsonObject.text(name: String): String {
    val member = get(name) ?: throw ToolError("`$name` is missing")
    return string(name)?.takeIf { it.isNotBlank() } ?: throw ToolError("`$name` is text that is not blank, not $member")
}

/** The argument [name], one of [choices], which a call must give. */
internal fun JsonObject.choice(
    name: String,
    choices: Collection<String>,
): String {
    if (get(name) == null) throw ToolError("`$name` is missing")
    return choice(name, choices.first(), choices)
}

/** The argument [name], one of [choices], or [default] when it is absent. */
internal fun JsonObject.choice(
    name: String,
    default: String,
    choices: Collection<String>,
): String {
    val member = get(name) ?: return default
    return string(name)?.takeIf { it in choices }
        ?: throw ToolError("`$name` is one of ${choices.joinToString { "`$it`" }}, not $member")
}

/** The argument [name], a list of strings, empty when it is absent. */
internal fun JsonObject.strings(name: String): List<String> {
    val member = get(name) ?: return emptyList()
    val array = member as? JsonArray ?: throw ToolError("`$name` is a list of strings, not $member")
    return array.map { element ->
        element.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            ?: throw ToolError("`$name` is a list of strings, and $element is not one")
    }
}

/** [count] of [noun], as "1 error" or "2 errors"; [plural] for a noun whose plural is not its name and an s. */
internal fun counted(
    count: Int,
    noun: String,
    plural: String = "${noun}s",
): String = "$count ${if (count == 1) noun else plural}"
