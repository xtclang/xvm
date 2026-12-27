package org.xvm.lsp.mcp

import com.google.gson.GsonBuilder
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File
import java.util.concurrent.CompletableFuture

/**
 * Writes the MCP server's tools, as `tools/list` gives them, to the file that its argument names: `tools`, those that
 * every client gets, and `groups`, each [ToolGroup] with its `name`, its `gist`, whether it is `on` until the user says
 * which are, and its own `tools`. The build runs it
 * for a client that must list the tools before any server runs, as the IntelliJ plugin must for JetBrains' MCP server,
 * and calls them on the editor's server (`xtc/agentTool`).
 */
internal object ToolDefinitions {
    @JvmStatic
    fun main(args: Array<String>) {
        val always = tools(emptySet())
        val names = always.mapTo(HashSet()) { it.name }
        val groups =
            ToolGroup.entries.map { group ->
                mapOf(
                    "name" to group.flag,
                    "gist" to group.gist,
                    "on" to group.byDefault,
                    "tools" to json(tools(setOf(group)).filter { it.name !in names }),
                )
            }
        val definitions = mapOf("tools" to json(always), "groups" to groups)
        File(args.single()).writeText(GsonBuilder().disableHtmlEscaping().create().toJson(definitions))
    }

    private fun tools(groups: Set<ToolGroup>) = workspaceTools(Unstarted, Implementation(SERVER_NAME, ""), groups)

    private fun json(tools: List<McpTool>) = tools.map(McpTool::json)
}

/** A workspace whose server never starts, as defining the tools asks it nothing. */
internal object Unstarted : McpWorkspace() {
    override val folders: List<File> = emptyList()
    override val server = CompletableFuture<XtcLanguageServer>()

    override fun close() = Unit
}
