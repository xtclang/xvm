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

/**
 * `xtc/agentServer` parameters: the [token] that a request must carry, without which nothing is served, and the tool
 * [groups] offered beside the tools that are always on: exactly these, as the client knows which its user has on.
 */
data class AgentServerParams(
    val token: String? = null,
    val groups: List<String> = emptyList(),
)

/** `xtc/agentServer` result: the [url] of the MCP endpoint, or null when nothing is served. */
data class AgentServerResult(
    val url: String? = null,
)
