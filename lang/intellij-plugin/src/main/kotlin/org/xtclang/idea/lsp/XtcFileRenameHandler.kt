package org.xtclang.idea.lsp

import com.intellij.ide.TitledHandler
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.refactoring.rename.RenameHandler
import com.redhat.devtools.lsp4ij.LanguageServerWrapper

/**
 * The plugin's own Rename of an Ecstasy file (UP03): the server proves it with `xtc/renameFilesProposal` before the
 * file's path changes, as [XtcFileMoveHandler] has a move proved, and a rename it refuses stops with its message.
 * LSP4IJ's own path renames a refused file all the same (redhat-developer/lsp4ij#2436, UP100).
 */
class XtcFileRenameHandler :
    RenameHandler,
    TitledHandler {
    override fun getActionTitle(): String = "Rename Ecstasy File and References"

    override fun isAvailableOnDataContext(dataContext: DataContext): Boolean {
        if (CommonDataKeys.EDITOR.getData(dataContext) != null) return false
        val project = CommonDataKeys.PROJECT.getData(dataContext) ?: return false
        val file = selectedFile(dataContext) ?: return false
        return XtcFileOperations.isSourcePath(file) && XtcFileOperations.server(project) != null
    }

    override fun invoke(
        project: Project,
        editor: Editor,
        file: PsiFile,
        dataContext: DataContext,
    ): Unit = invoke(project, arrayOf(file), dataContext)

    override fun invoke(
        project: Project,
        elements: Array<out PsiElement>,
        dataContext: DataContext,
    ) {
        val file = selectedFile(dataContext) ?: return
        val wrapper = XtcFileOperations.server(project) ?: return
        RenameDialog(project, file, wrapper).show()
    }

    private fun selectedFile(context: DataContext): VirtualFile? {
        val files = CommonDataKeys.VIRTUAL_FILE_ARRAY.getData(context)
        return if (files == null) {
            CommonDataKeys.VIRTUAL_FILE.getData(context)
        } else {
            files.singleOrNull()
        }
    }

    /** Collects a source-file name before requesting and applying its compiler-validated rename. */
    private class RenameDialog(
        project: Project,
        private val file: VirtualFile,
        private val wrapper: LanguageServerWrapper,
    ) : XtcRenameDialog(project, file.name, null) {
        init {
            initDialog()
        }

        override fun areButtonsValid(): Boolean =
            name.enteredName.let {
                it.isNotBlank() &&
                    it != file.name &&
                    it != "." &&
                    it != ".." &&
                    '/' !in it &&
                    '\\' !in it &&
                    (file.isDirectory || it.endsWith(".x"))
            }

        override fun doAction() {
            val future = XtcRenameEdit.requestFileRename(wrapper, file, name.enteredName)
            close(OK_EXIT_CODE)
            XtcFileOperations.submit(project, "Rename ${file.name}", future)
        }
    }
}
