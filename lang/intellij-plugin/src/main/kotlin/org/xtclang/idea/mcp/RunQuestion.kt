package org.xtclang.idea.mcp

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.COLUMNS_LARGE
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.rows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.swing.JComponent

/**
 * The question before the tool [tool] runs code for a coding agent, with the [arguments] that the agent gives it, as
 * they are: they are the agent's words, so none of them is read as markup. It is the plugin's own, as JetBrains' MCP
 * server has its question for its own tools in a module that is closed to other plugins from 2026.3. Deny has the focus
 * and is the default button, so that no key that the user was typing, not even Enter, lets the agent run anything.
 */
internal class RunQuestion private constructor(
    project: Project,
    private val tool: String,
    private val arguments: String,
) : DialogWrapper(project) {
    init {
        title = "Let the Coding Agent Run Ecstasy Code?"
        setOKButtonText("Allow")
        setCancelButtonText("Deny")
        okAction.putValue(DEFAULT_ACTION, null)
        cancelAction.putValue(DEFAULT_ACTION, true)
        init()
    }

    override fun createCenterPanel(): JComponent =
        panel {
            row {
                // it scrolls, so that no length of them pushes the rest of the question off the screen
                textArea().align(AlignX.FILL).rows(ROWS).columns(COLUMNS_LARGE).applyToComponent {
                    text = "$tool $arguments"
                    caretPosition = 0
                    isEditable = false
                    lineWrap = true
                }
            }
            row {
                comment(
                    "The code can do whatever a program that you run can. Settings | Languages & Frameworks | Ecstasy | " +
                        "Coding Agents turns this question off.",
                    MAX_LINE_LENGTH_WORD_WRAP,
                )
            }
        }

    override fun getPreferredFocusedComponent(): JComponent? = getButton(cancelAction)

    companion object {
        private const val ROWS = 5

        /** Whether the user lets [tool] run with [arguments], or lets every agent run code without being asked. */
        suspend fun allows(
            project: Project,
            tool: String,
            arguments: String,
        ): Boolean =
            !AgentToolSettings.getInstance().asksBeforeRunning ||
                withContext(Dispatchers.EDT) { RunQuestion(project, tool, arguments).showAndGet() }
    }
}
