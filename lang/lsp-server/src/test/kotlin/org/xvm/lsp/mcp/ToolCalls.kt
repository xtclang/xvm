package org.xvm.lsp.mcp

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.testing.awaited
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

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

/** A call with [arguments], whose progress goes to [progressed]. */
internal fun call(
    arguments: String,
    progressed: (String) -> Unit = {},
): ToolCall = ToolCall(JsonParser.parseString(arguments).asJsonObject) { _, _, message -> progressed(message) }

/** Makes [call] of [tool], and interrupts it, as its cancel does, once [running] has returned; it ends so. */
internal fun interrupted(
    tool: McpTool,
    call: ToolCall,
    running: () -> Unit,
) {
    val outcome = CompletableFuture<Throwable?>()
    val caller = Thread.ofVirtual().start { outcome.complete(runCatching { tool.call(call) }.exceptionOrNull()) }
    running()
    caller.interrupt()
    assertThat(outcome.awaited("the call to end")).isInstanceOf(InterruptedException::class.java)
}

internal fun Map<String, McpTool>.result(
    name: String,
    arguments: String,
): ToolResult = getValue(name).call(call(arguments))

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
