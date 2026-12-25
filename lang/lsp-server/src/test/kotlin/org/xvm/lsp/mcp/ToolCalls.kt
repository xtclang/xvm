package org.xvm.lsp.mcp

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat

// Calls of the workspace's tools, as a model makes them, for the tests of the tools.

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
