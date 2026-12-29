package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.slf4j.LoggerFactory
import org.xvm.lsp.protocol.AgentServerParams
import org.xvm.lsp.protocol.AgentServerResult
import org.xvm.lsp.protocol.AgentToolParams
import org.xvm.lsp.protocol.AgentToolResult
import org.xvm.lsp.server.XtcLanguageServer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration

/**
 * The MCP server's tools on the language server of an editor, [server], of [version] (`xtc/agentTool`): the editor's
 * client offers them to the agents that its IDE hosts, and passes their calls on. All of them can be called; which it
 * offers is the client's choice. Agents that the IDE does not host get them over HTTP, while the client has that on
 * (`xtc/agentServer`).
 */
internal class AgentTools(
    private val server: XtcLanguageServer,
    private val version: () -> String,
) : AutoCloseable {
    /** Made at the first use, as it looks at the workspace's files then. */
    private val workspace by lazy { EditorWorkspace(server) }

    private val info by lazy { Implementation(SERVER_NAME, version()) }

    /** The tools, by name. */
    private val tools: Map<String, McpTool> by lazy { tools(ToolGroup.entries.toSet()).associateBy(McpTool::name) }

    /** The endpoint for the agents that the IDE does not host, while there is one; under this object's lock. */
    private var http: McpHttp? = null

    /** Whether the language server has ended; under this object's lock. */
    private var closed = false

    /** How many calls the editor has made, which numbers each in the log, as an MCP request's id does. */
    private val calls = AtomicLong()

    private fun tools(groups: Set<ToolGroup>) = workspaceTools(workspace, info, groups)

    /**
     * The answer of the tool that [params] name; the client's cancellation interrupts the call, as an MCP client's does.
     * The log has a line for each call, as for an MCP client's, with the editor as the client.
     */
    fun call(params: AgentToolParams): CompletableFuture<AgentToolResult> {
        val answer = CompletableFuture<AgentToolResult>()
        val arguments = params.arguments ?: JsonObject()
        val request =
            JsonObject().apply {
                addProperty("name", params.name)
                add("arguments", arguments)
            }
        val log = RequestLog(JsonPrimitive(calls.incrementAndGet()), EDITOR, "tools/call", request)
        val toolCall = ToolCall(arguments) { _, _, _ -> }
        val call =
            Thread.ofVirtual().name("xtc-agent-tool").unstarted {
                val outcome =
                    runCatching {
                        val tool = tools[params.name] ?: throw unknown(params.name)
                        val result = tool.call(toolCall)
                        AgentToolResult(result.content.filterIsInstance<Content.Text>().joinToString("\n") { it.text }, result.isError)
                    }
                // logged before the answer, so the line is in the log once the editor has the answer
                log.ended(
                    when {
                        answer.isCancelled -> "cancelled"
                        outcome.isFailure -> "failed"
                        outcome.getOrThrow().isError -> "tool-error"
                        else -> "completed"
                    },
                    outcome.exceptionOrNull()?.takeUnless { answer.isCancelled }?.message,
                )
                outcome.onSuccess(answer::complete).onFailure(answer::completeExceptionally)
            }
        answer.whenComplete { _, _ ->
            if (answer.isCancelled) {
                call.interrupt()
                toolCall.cancel()
            }
        }
        call.start()
        return answer
    }

    /** Serves the tools over HTTP as [params] have it, or no longer. */
    @Synchronized
    fun serve(params: AgentServerParams): AgentServerResult {
        val token = params.token?.takeUnless(String::isBlank)
        if (token == null || token != http?.token) stop()
        if (token == null || closed) return AgentServerResult()
        val groups = ToolGroup.entries.filterTo(mutableSetOf()) { it.flag in params.groups }
        // the groups can change while a client is connected, so it keeps none of the lists
        val offered = mcpServer(tools(groups), info, groups, ttl = Duration.ZERO)
        val endpoint = http?.also { it.server = offered } ?: McpHttp(offered, port = 0, token)
        http = endpoint
        logger.info("MCP over HTTP at {}, with the tool groups {}", endpoint.uri, groups.map(ToolGroup::flag))
        return AgentServerResult(endpoint.uri.toString())
    }

    @Synchronized
    override fun close() {
        closed = true
        stop()
    }

    private fun stop() {
        http?.also { logger.info("no longer MCP over HTTP at {}", it.uri) }?.close()
        http = null
    }

    private fun unknown(name: String) =
        ResponseErrorException(ResponseError(ResponseErrorCode.InvalidParams, "The server has no tool named $name", null))

    private companion object {
        private val logger = LoggerFactory.getLogger(AgentTools::class.java)

        /** How the log names the client of an editor's calls. */
        private const val EDITOR = "editor"
    }
}
