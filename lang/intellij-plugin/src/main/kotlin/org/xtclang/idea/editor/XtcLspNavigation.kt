package org.xtclang.idea.editor

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPromoter
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.ActionWrapperUtil
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import org.xtclang.idea.XtcFileType

// TODO LSP4IJ: UP107 — IntelliJ's own actions ask the server through LSPTargetElementEvaluator, which LSP4IJ registers
// for language="" only, while IntelliJ looks an evaluator up by the file's language (redhat-developer/lsp4ij#2537); a
// language with its own PSI registers it for itself, as LSP4IJ 0.31.0 documents (redhat-developer/lsp4ij#2539).
// Registered for Ecstasy, it answers every word with an element of LSP4IJ's own, a keyword, a number and a word of a
// comment or a string as well, also when IntelliJ asks for a referenced element only. Go to Declaration asks that
// wherever the language server has no definition, as at a declaration: Ctrl+hover then underlines the word as a link,
// and Ctrl+B or Ctrl+click goes to the word itself. Go to Type Declaration asks the same, so an evaluator of our own
// cannot leave Go to Declaration nowhere to go and still let Go to Type Declaration reach the server
// (redhat-developer/lsp4ij#2722). Drop these actions and register the evaluator for Ecstasy once a release gives a
// word that the language server has no definition of no link and nowhere to go.

/**
 * The keys of IntelliJ's Go to Type Declaration and Go to Implementation, Ctrl+Shift+B and Ctrl+Alt+B (Cmd+Shift+B and
 * Cmd+Alt+B on macOS), in an Ecstasy editor. IntelliJ's actions look for what is at the caret in the file's PSI, which
 * for an Ecstasy file is flat, and find nothing to go to; LSP4IJ's Type Definition(s) and Implementation(s) ask the
 * language server. These have IntelliJ's actions' keys and run LSP4IJ's, in an Ecstasy editor only: elsewhere they are
 * disabled, and IntelliJ's actions take the keys. [Promoter] puts them first among the actions of their keys.
 */
sealed class XtcLspNavigation(
    private val lsp: String,
) : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val delegate = ActionManager.getInstance().getAction(lsp)
        if (delegate == null || event.getData(CommonDataKeys.VIRTUAL_FILE)?.fileType != XtcFileType) {
            event.presentation.isEnabledAndVisible = false
        } else {
            ActionWrapperUtil.update(event, this, delegate)
        }
    }

    override fun actionPerformed(event: AnActionEvent) {
        ActionManager.getInstance().getAction(lsp)?.let { ActionWrapperUtil.actionPerformed(event, this, it) }
    }

    /** Go to Type Declaration's keys: LSP4IJ's Type Definition(s). */
    class TypeDeclaration : XtcLspNavigation("LSP.GotoTypeDefinition")

    /** Go to Implementation's keys: LSP4IJ's Implementation(s). */
    class Implementation : XtcLspNavigation("LSP.GotoImplementation")

    /** Puts these before IntelliJ's actions of the same keys, which they leave the keys to outside an Ecstasy editor. */
    class Promoter : ActionPromoter {
        override fun promote(
            actions: List<AnAction>,
            context: DataContext,
        ): List<AnAction> = actions.filterIsInstance<XtcLspNavigation>()
    }
}
