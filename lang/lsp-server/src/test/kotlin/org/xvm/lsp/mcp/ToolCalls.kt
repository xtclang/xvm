package org.xvm.lsp.mcp

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.testing.awaited
import java.nio.file.Path

// Calls of the workspace's tools, as a model makes them, for the tests of the tools.

/** Runs [test] with the tools, those of [groups] among them, of a workspace of the folder [directory], once it is analyzed. */
internal fun withTools(
    directory: Path,
    groups: Set<ToolGroup>,
    test: (McpWorkspace, Map<String, McpTool>) -> Unit,
) {
    CompilerTestSupport.configure()
    OwnWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
        workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
        test(workspace, tools(workspace, groups))
    }
}

/** The workspace's tools, with those of [groups], by name. */
internal fun tools(
    workspace: McpWorkspace,
    groups: Set<ToolGroup> = emptySet(),
): Map<String, McpTool> = workspaceTools(workspace, Implementation(SERVER_NAME, "1"), groups).associateBy { it.name }

internal fun Map<String, McpTool>.result(
    name: String,
    arguments: String,
): ToolResult = getValue(name).call(ToolCall(JsonParser.parseString(arguments).asJsonObject) { _, _, _ -> })

internal fun ToolResult.text(): String = content.filterIsInstance<Content.Text>().single().text

/** The text of a call of [name] that succeeds. */
internal fun Map<String, McpTool>.text(
    name: String,
    arguments: String = "{}",
): String = result(name, arguments).also { assertThat(it.isError).describedAs(it.text()).isFalse() }.text()

/** The text of a call of [name] that is a tool error. */
internal fun Map<String, McpTool>.error(
    name: String,
    arguments: String = "{}",
): String = result(name, arguments).also { assertThat(it.isError).describedAs(it.text()).isTrue() }.text()
