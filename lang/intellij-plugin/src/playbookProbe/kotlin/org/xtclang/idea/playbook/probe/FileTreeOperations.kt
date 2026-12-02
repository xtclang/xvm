package org.xtclang.idea.playbook.probe

import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiManager
import com.intellij.refactoring.move.MoveHandler
import com.intellij.refactoring.move.MoveHandlerDelegate
import com.intellij.refactoring.rename.RenameHandler
import com.intellij.refactoring.rename.RenameHandlerRegistry
import org.xtclang.idea.lsp.XtcFileMoveHandler
import org.xtclang.idea.lsp.XtcFileRenameHandler

/** Invoke the registered file-tree Rename handler, including its real dialog and preflight. */
object FileTreeOperations {
    @JvmStatic
    fun globalHistoryAvailable(
        project: Project,
        redo: Boolean,
    ): Boolean =
        UndoManager.getInstance(project).let {
            if (redo) it.isRedoAvailable(null) else it.isUndoAvailable(null)
        }

    @JvmStatic
    fun move(
        project: Project,
        paths: List<String>,
        destination: String,
    ) {
        val files =
            paths.map {
                requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByPath(it))
            }
        val target =
            requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByPath(destination))
        ReadAction.runBlocking<RuntimeException> {
            val manager = PsiManager.getInstance(project)
            val elements =
                files
                    .map {
                        requireNotNull(
                            if (it.isDirectory) manager.findDirectory(it) else manager.findFile(it),
                        )
                    }.toTypedArray()
            val directory = requireNotNull(manager.findDirectory(target))
            val context =
                SimpleDataContext
                    .builder()
                    .add(CommonDataKeys.PROJECT, project)
                    .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, files.toTypedArray())
                    .build()
            val handlers = MoveHandlerDelegate.EP_NAME.extensionList
            val selected = handlers.firstOrNull { it.canMove(elements, directory, null) }
            // the plugin's handler where it is registered, as in the product; IntelliJ's choice otherwise, as with UP03's
            // entry points off for their removal gate
            check(selected is XtcFileMoveHandler || handlers.none { it is XtcFileMoveHandler }) {
                "Unexpected Move handler: ${selected?.javaClass?.name}; candidates=" +
                    handlers.joinToString {
                        "${it.javaClass.name}=${it.canMove(elements, directory, null)}"
                    } +
                    "; sources=" +
                    files.joinToString { "${it.path}: ${it.children?.map { child -> child.name }}" }
            }
            // once indexing has finished: during it, the platform asks whether to move without updating usages, and
            // its modal question holds the event thread that indexing needs to finish
            DumbService.getInstance(project).smartInvokeLater {
                WriteIntentReadAction.run {
                    MoveHandler.doMove(project, elements, directory, context, null)
                }
            }
        }
    }

    @JvmStatic
    fun loadDirectory(path: String) {
        val directory = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByPath(path))
        // External fixtures are otherwise unknown to VFS: first discovery is not a create event.
        directory.children
    }

    @JvmStatic
    fun rename(
        project: Project,
        path: String,
    ) {
        val file = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByPath(path))
        ReadAction.runBlocking<RuntimeException> {
            val psi =
                requireNotNull(
                    if (file.isDirectory) {
                        PsiManager.getInstance(project).findDirectory(file)
                    } else {
                        PsiManager.getInstance(project).findFile(file)
                    },
                )
            val context =
                SimpleDataContext
                    .builder()
                    .add(CommonDataKeys.PROJECT, project)
                    .add(CommonDataKeys.VIRTUAL_FILE, file)
                    .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, arrayOf(file))
                    .add(CommonDataKeys.PSI_ELEMENT, psi)
                    .build()
            // once indexing has finished, as a move is
            DumbService.getInstance(project).smartInvokeLater {
                WriteIntentReadAction.run {
                    val handler = RenameHandlerRegistry.getInstance().getRenameHandler(context)
                    // the plugin's handler where it is registered, as in the product; IntelliJ's choice otherwise, as
                    // with UP03's entry points off for their removal gate
                    check(handler is XtcFileRenameHandler || RenameHandler.EP_NAME.extensionList.none { it is XtcFileRenameHandler }) {
                        "Unexpected file Rename handler: $handler"
                    }
                    checkNotNull(handler) { "No file Rename handler" }.invoke(project, arrayOf(psi), context)
                }
            }
        }
    }
}
