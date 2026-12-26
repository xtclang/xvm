package org.xvm.lsp.mcp

import org.xvm.lsp.util.ServerLogs
import java.util.concurrent.CompletionException
import java.util.concurrent.Future

/**
 * `xtc_status`: the language server's version and state, the workspace's folders and modules, and whether the compiler
 * is busy. It never waits for a start that still runs, and says how long it has run; a ready server is told what
 * changed on disk first ([McpWorkspace.ready]), so that the modules are those of the files as they are now. It names
 * the tool groups that are not on, of [ToolGroup], and how to turn them on.
 */
internal fun statusTool(
    workspace: McpWorkspace,
    roots: Roots,
    info: Implementation,
    groups: Set<ToolGroup>,
): McpTool =
    workspaceTool(XTC_STATUS, "Ecstasy status", DESCRIPTION, SCHEMA) { call ->
        val text =
            buildString {
                val start = workspace.server
                when (start.state()) {
                    Future.State.SUCCESS -> {
                        val server = workspace.ready(call)
                        val about = server.languageServiceStatus().answer()
                        appendLine(
                            "Ecstasy language server ${about["version"]}, XDK commit ${about["xdkCommit"]}, with the ${about["adapter"]} adapter.",
                        )
                        appendLine(folders(roots))
                        appendLine("State: ready.")
                        val unsaved = workspace.unsaved().map(roots::shown).sorted()
                        if (unsaved.isNotEmpty()) {
                            appendLine(
                                "Not saved in the editor: ${unsaved.joinToString()}. The tools answer for the editor's text of them.",
                            )
                        }
                        val jobs = server.busy().answer()["compilerJobs"] as? Int ?: 0
                        appendLine(if (jobs == 0) "Compiler: idle." else "Compiler: ${counted(jobs, "job")} queued or running.")
                        val modules = server.compilerSourceModules().answer().sortedBy { it.name }
                        appendLine(if (modules.isEmpty()) "Modules: none found." else "Modules (${modules.size}):")
                        modules.take(MODULE_LIMIT).forEach { appendLine("  ${it.name}  ${roots.shown(it.uri)}") }
                        if (modules.size > MODULE_LIMIT) appendLine("  and ${modules.size - MODULE_LIMIT} more")
                    }

                    Future.State.RUNNING -> {
                        appendLine("Ecstasy language server ${info.version}.")
                        appendLine(folders(roots))
                        appendLine(
                            "State: starting, for ${workspace.elapsed().inWholeMilliseconds / 1000.0} s; a tool that needs it waits for it.",
                        )
                    }

                    Future.State.FAILED -> {
                        val failure = start.exceptionNow().let { (it as? CompletionException)?.cause ?: it }
                        appendLine("Ecstasy language server ${info.version}.")
                        appendLine(folders(roots))
                        appendLine("State: could not start: ${failure.message ?: failure}. The log says more.")
                    }

                    else -> {
                        appendLine("Ecstasy language server ${info.version}.")
                        appendLine("State: stopped.")
                    }
                }
                val off = ToolGroup.entries - groups
                if (off.isNotEmpty()) {
                    appendLine(
                        "Not on: the tools of ${off.joinToString { "${it.flag} (${it.gist})" }}, which " +
                            "`--tools=${off.joinToString(",") { it.flag }}` turns on in the server's command line.",
                    )
                }
                append("Log: ${ServerLogs.directory.resolve("server.log")}")
            }
        ToolResult.text(text)
    }

private fun folders(roots: Roots): String = "Workspace folders: ${roots.folders.joinToString()}."

/** The most modules listed by name. */
private const val MODULE_LIMIT = 100

private const val DESCRIPTION =
    "The state of the Ecstasy language server and its workspace: its version and the XDK it carries, the workspace's " +
        "folders, whether the server is ready or still starts, whether the compiler is busy, and the source modules " +
        "found, each with its file. Call it first. Paths are relative to a workspace folder."

private const val SCHEMA = """{"type": "object", "properties": {}, "additionalProperties": false}"""
