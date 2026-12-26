package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.xvm.lsp.protocol.AgentToolParams
import org.xvm.lsp.protocol.AgentToolResult
import org.xvm.lsp.server.XtcLanguageServer
import java.util.concurrent.CompletableFuture

/**
 * The MCP server's tools on the language server of an editor, [server], of [version] (`xtc/agentTool`): the editor's
 * client offers them to the agents that its IDE hosts, and passes their calls on. All of them can be called; which it
 * offers is the client's choice.
 */
internal class AgentTools(
    private val server: XtcLanguageServer,
    private val version: () -> String,
) {
    /** The tools, by name; made at the first call, as they look at the workspace's files then. */
    private val tools: Map<String, McpTool> by lazy {
        workspaceTools(
            EditorWorkspace(server),
            Implementation(SERVER_NAME, version()),
            ToolGroup.entries.toSet(),
        ).associateBy(McpTool::name)
    }

    /** The answer of the tool that [params] name; the client's cancellation interrupts the call, as an MCP client's does. */
    fun call(params: AgentToolParams): CompletableFuture<AgentToolResult> {
        val answer = CompletableFuture<AgentToolResult>()
        val call =
            Thread.ofVirtual().name("xtc-agent-tool").unstarted {
                try {
                    val tool = tools[params.name] ?: throw unknown(params.name)
                    val result = tool.call(ToolCall(params.arguments ?: JsonObject()) { _, _, _ -> })
                    answer.complete(
                        AgentToolResult(result.content.filterIsInstance<Content.Text>().joinToString("\n") { it.text }, result.isError),
                    )
                } catch (failure: Throwable) {
                    answer.completeExceptionally(failure)
                }
            }
        answer.whenComplete { _, _ -> if (answer.isCancelled) call.interrupt() }
        call.start()
        return answer
    }

    private fun unknown(name: String) =
        ResponseErrorException(ResponseError(ResponseErrorCode.InvalidParams, "The server has no tool named $name", null))
}
