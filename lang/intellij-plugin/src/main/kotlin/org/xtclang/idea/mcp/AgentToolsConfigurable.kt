package org.xtclang.idea.mcp

import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.panel

/**
 * Settings | Languages & Frameworks | Ecstasy | Coding Agents: the groups of tools that agents get beside the others, and
 * whether the IDE asks before one runs code.
 */
class AgentToolsConfigurable : BoundConfigurable("Coding Agents") {
    override fun createPanel(): DialogPanel {
        val settings = AgentToolSettings.getInstance()
        return panel {
            row {
                comment(
                    "Coding agents get the Ecstasy tools from the IDE's MCP server, which Settings | Tools | MCP Server turns " +
                        "on. These groups of tools are off until you choose them, as each tool takes room in the agent's context.",
                    MAX_LINE_LENGTH_WORD_WRAP,
                )
            }
            row {
                checkBox("Ask before an agent runs Ecstasy code")
                    .bindSelected(settings::asksBeforeRunning)
                    .comment("Without it, an agent's tests, programs and debug sessions start at once.", MAX_LINE_LENGTH_WORD_WRAP)
                    .applyToComponent { name = "xtc.agentTools.ask" }
            }
            AgentToolDefinitions.groups.forEach { group ->
                row {
                    checkBox(group.name.replaceFirstChar(Char::uppercase))
                        .bindSelected({ settings.isOn(group.name) }, { settings.turn(group.name, it) })
                        .comment("${group.gist.replaceFirstChar(Char::uppercase)}.", MAX_LINE_LENGTH_WORD_WRAP)
                        .applyToComponent { name = "xtc.agentTools.${group.name}" }
                }
            }
        }
    }
}
