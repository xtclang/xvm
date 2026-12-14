package org.xtclang.idea.editor

import com.intellij.codeInsight.editorActions.BackspaceHandlerDelegate
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiFile
import org.xtclang.idea.XtcIntelliJLanguage

/**
 * Backspace after an opening bracket in an Ecstasy file deletes that bracket alone, as in plain text.
 *
 * IntelliJ also deletes the closing bracket right after it, if that is then left without its pair, as it would delete
 * one that it had inserted with the typed bracket. An Ecstasy file pairs no typed bracket, as [XtcBraceMatcher] says,
 * so the closing bracket is one that the user typed, and it stays.
 */
class XtcBackspaceHandlerDelegate : BackspaceHandlerDelegate() {
    override fun beforeCharDeleted(
        c: Char,
        file: PsiFile,
        editor: Editor,
    ) = Unit

    override fun charDeleted(
        c: Char,
        file: PsiFile,
        editor: Editor,
    ): Boolean = file.language == XtcIntelliJLanguage && c in "([{"
}
