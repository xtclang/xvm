package org.xvm.lsp.protocol

import com.google.gson.JsonObject

/**
 * `xtc/agentTool` parameters: a coding agent's call of the tool [name] of the server's MCP mode, with [arguments], as
 * the tool's schema has them.
 */
data class AgentToolParams(
    val name: String,
    val arguments: JsonObject? = null,
)

/** `xtc/agentTool` result: the tool's answer, [text] for the agent, and whether it says what to correct ([isError]). */
data class AgentToolResult(
    val text: String,
    val isError: Boolean = false,
)
