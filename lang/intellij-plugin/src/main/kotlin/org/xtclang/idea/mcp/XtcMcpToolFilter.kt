package org.xtclang.idea.mcp

import com.intellij.mcpserver.McpToolFilterProvider
import com.intellij.mcpserver.McpToolInvocationMode
import com.intellij.mcpserver.impl.McpServerService
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Leaves out the tools whose group [AgentToolSettings] have off. JetBrains' own settings can turn a tool off, but none
 * starts off there: they turn on each that the user has not, so this filter comes after theirs.
 */
class XtcMcpToolFilter : McpToolFilterProvider {
    override fun applyFilters(
        context: McpToolFilterProvider.McpToolFilterContext,
        clientInfo: Implementation?,
        sessionOptions: McpServerService.McpSessionOptions?,
        invocationMode: McpToolInvocationMode,
    ) {
        val settings = AgentToolSettings.getInstance()
        context.updateState(enabled = false) { tool -> (tool as? XtcMcpTool)?.group?.let(settings::isOn) == false }
    }

    override fun getUpdates(
        clientInfo: Implementation?,
        scope: CoroutineScope,
        sessionOptions: McpServerService.McpSessionOptions?,
        invocationMode: McpToolInvocationMode,
    ): Flow<Unit> = AgentToolSettings.getInstance().changes.map {}
}
