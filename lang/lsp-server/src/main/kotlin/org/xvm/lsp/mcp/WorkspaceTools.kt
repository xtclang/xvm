package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode.ContentModified
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.protocol.SourceModuleConfiguration
import org.xvm.lsp.protocol.unwrapped
import org.xvm.lsp.server.XtcLanguageServer
import org.xvm.lsp.util.AgentWork
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/** The tools that ask the language server of [workspace], whose roots are [roots], as [info], with those of [groups]. */
internal fun workspaceTools(
    workspace: McpWorkspace,
    info: Implementation,
    groups: Set<ToolGroup>,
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
            add(debugTool(workspace, roots, workspace.debugged))
            add(evaluateTool(roots, workspace.debugged))
        }
        if (ToolGroup.PROJECT in groups) {
            add(newProjectTool(workspace, roots))
            add(disassembleTool(workspace))
        }
    }
}

/**
 * The tools that the user can turn on and off, by group: those that most tasks need are always on. Each tool is a
 * definition that a host may put in the model's context whether the model calls it or not.
 */
internal enum class ToolGroup(
    /** What the group's tools answer, as `xtc_status` names it. */
    val gist: String,
    /** Whether the group is on until the user says which are, in the editor's settings or with `--tools`. */
    val byDefault: Boolean,
) {
    EXPLORE("type and call hierarchies, implementations, a type's members, and the types that the compiler infers", true),
    PROJECT("snippet checks, new projects, and the compiled code of modules", true),
    DEBUG("the debugger: breakpoints, stepping, and the variables of a program or a test that stops", false),
    ;

    /** The group's name in `--tools`. */
    val flag: String = name.lowercase()

    companion object {
        /** The groups that are on until the user says which are. */
        val DEFAULT: Set<ToolGroup> = entries.filter { it.byDefault }.toSet()

        /** `--tools`'s value that turns every group off. */
        private const val NONE = "none"

        /** The groups that [names], `--tools`'s comma-separated value or [NONE], names; null when a name is no group's. */
        fun named(names: String): Set<ToolGroup>? =
            if (names == NONE) {
                emptySet()
            } else {
                names
                    .split(',')
                    .map { name -> entries.firstOrNull { it.flag == name.trim() } ?: return null }
                    .toSet()
            }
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
        "Rename a declaration with $XTC_RENAME, list and apply quick fixes and refactorings with $XTC_FIX, and format " +
        "files with $XTC_FORMAT: they write the files and answer with a diff. Make other edits with your own tools; after each " +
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
        "says so; that of a tool that only reads says how to narrow it: `limit`, `paths`, or `detail` concise."

private const val DEBUGGING =
    "Find out why a program or a test goes wrong with $XTC_DEBUG, which stops it at breakpoints and exceptions and steps " +
        "through it, and with $XTC_EVALUATE, which evaluates expressions where it stopped. "

/**
 * A failure that the model can correct, such as an argument out of range, or one that it should know of, such as a
 * language server that could not start; its [message] says what to do. A workspace tool throws it, and its result is
 * [ToolResult.error] of that message.
 */
internal open class ToolError(
    override val message: String,
) : Exception(message, null, false, false)

/** A request that a change of the workspace overtook; asked again, the server answers for the workspace as it is. */
internal class Overtaken(
    message: String,
) : ToolError("$message. Call the tool again.")

/** [call]'s answer, made again when a change overtook it, as when the user types in an editor that shares the server. */
internal fun settled(call: () -> ToolResult): ToolResult {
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
 * A tool of the workspace, read-only unless its [hints] say otherwise, whose [call] reads its [arguments] and may throw
 * [ToolError] for a failure the model can correct. They are the receiver of [call], so that `call[limit]` is what it gives
 * for the `limit` declared there. Any other failure, but an interrupt, is an error result too, which says what failed,
 * with its stack in the server's log: the model reads a result, as it may not read a protocol error.
 */
internal fun <A : ToolArguments> workspaceTool(
    name: String,
    title: String,
    description: String,
    arguments: A,
    hints: ToolHints = ToolHints.READ_ONLY,
    call: A.(ToolCall) -> ToolResult,
): McpTool =
    McpTool(name, description, arguments.schema(), title, hints) { toolCall ->
        try {
            checkArguments(toolCall.arguments, arguments.names)
            AgentWork.within { if (hints.readOnly) settled { arguments.call(toolCall) } else arguments.call(toolCall) }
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

/** How much a tool says of each thing it lists: [CONCISE], its place and gist; [FULL], its source lines too. */
internal enum class Detail { CONCISE, FULL }

/** Whether a request failed with this because a change of the workspace overtook it, as the server's answer says. */
internal fun Throwable.overtaken(): Boolean = (unwrapped() as? ResponseErrorException)?.responseError?.code == ContentModified.value

private val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.WorkspaceTools")

/**
 * The language server, once it has started and been told what changed on disk ([McpWorkspace.current]), which a
 * tool waits for, saying so in its progress. One that could not start is a [ToolError].
 */
internal fun McpWorkspace.ready(call: ToolCall): XtcLanguageServer {
    val current = current()
    if (!server.isDone) call.progress(0.0, message = "The language server starts")
    return try {
        current.get().also { awaitReload() }
    } catch (failure: ExecutionException) {
        if (!server.isCompletedExceptionally) throw failure
        val cause = failure.unwrapped()
        throw ToolError("The language server could not start: ${cause.message ?: cause}. $XTC_STATUS says more.")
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
        throw when (val cause = failure.unwrapped()) {
            is CancellationException -> Overtaken("The workspace changed")
            is ResponseErrorException if cause.overtaken() -> Overtaken(cause.responseError.message)
            is ResponseErrorException -> ToolError(cause.responseError.message)
            is UnsupportedOperationException -> ToolError("The language server can't: ${cause.message}")
            else -> failure
        }
    }

/**
 * A [ToolError] when the modules' graph has a problem, such as modules that import each other, with which the server
 * compiles none of them and answers as if they were empty.
 */
internal fun XtcLanguageServer.checkCompiled() {
    uncompiled().problem?.let { throw ToolError("None of the workspace's modules is compiled until this is put right: $it") }
}

/**
 * What an answer about the workspace leaves out, a line each, or nothing: the modules [unasked], whose declarations or
 * uses it can't know, which its line says as [what], and the sources that no compiled module has ([Roots.notCompiled]).
 */
internal fun XtcLanguageServer.notSearched(
    unasked: List<String>,
    roots: Roots,
    what: String = "Not searched",
): String {
    val modules =
        if (unasked.isEmpty()) {
            ""
        } else {
            "$what, as each does not compile or imports a module that does not: " +
                "${unasked.sorted().firstOf(UNASKED_LIMIT)}. $XTC_DIAGNOSTICS says why.\n"
        }
    return modules + roots.notCompiled(uncompiled())
}

/** The first [limit] of these, and how many more there are. */
private fun List<String>.firstOf(limit: Int): String = take(limit).joinToString() + if (size > limit) " and ${size - limit} more" else ""

/** The most modules that an answer names as not searched. */
private const val UNASKED_LIMIT = 20

/**
 * What of the [uncompiled] sources is [asked] for, or nothing: a line for each group of module files that declare one
 * name, and one for the files that no module has.
 */
internal fun Roots.notCompiled(
    uncompiled: XdkAdapter.Uncompiled,
    asked: (uri: String) -> Boolean = { true },
): String {
    fun named(uris: List<String>) = uris.map { "`${shown(it)}`" }
    val twins =
        uncompiled.duplicates.filter { it.any(asked) }.joinToString("") { files ->
            "Not compiled, as they declare the same module: ${named(files).joinToString()}.\n"
        }
    val unowned = uncompiled.unowned.filter(asked)
    if (unowned.isEmpty()) return twins
    val them = if (unowned.size == 1) "it" else "them"
    return "${twins}Not compiled, as no module of the workspace has $them: ${named(unowned).firstOf(UNOWNED_LIMIT)}.\n"
}

/** The most files that an answer names as in no module. */
private const val UNOWNED_LIMIT = 10

/** The workspace's source module named [name], as xtc_status lists it; a tool error names its modules. */
internal fun XtcLanguageServer.sourceModule(name: String): SourceModuleConfiguration {
    val modules = compilerSourceModules().answer()
    return modules.firstOrNull { it.name == name }
        ?: throw ToolError(
            "No module of the workspace is named `$name`" +
                if (modules.isEmpty()) "; it has none." else "; its modules: ${modules.map { it.name }.sorted().joinToString()}.",
        )
}

/** A tool error unless [arguments] has only those that are [known]. */
internal fun checkArguments(
    arguments: JsonObject,
    known: List<String>,
) {
    val unknown = arguments.keySet() - known.toSet()
    if (unknown.isNotEmpty()) {
        val accepted = if (known.isEmpty()) "it takes none" else "it takes ${known.joinToString { "`$it`" }}"
        throw ToolError("Unknown arguments ${unknown.joinToString { "`$it`" }}: $accepted")
    }
}

/** [count] of [noun], as "1 error" or "2 errors"; [plural] for a noun whose plural is not its name and an s. */
internal fun counted(
    count: Int,
    noun: String,
    plural: String = "${noun}s",
): String = "$count ${if (count == 1) noun else plural}"
