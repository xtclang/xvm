package org.xtclang.idea.lsp

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.project.ProjectManager
import org.eclipse.lsp4j.FileRename
import org.eclipse.lsp4j.RenameFilesParams
import org.eclipse.lsp4j.jsonrpc.Endpoint
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/**
 * Connection-local, lexically scoped proof for the synchronous VFS portion of a guarded edit; and a rename that an Undo
 * or a Redo makes, which [undoing] says runs, needs no server edit either, as the Undo restores the files' contents
 * itself: the server's edit for it would change them again, under the Undo.
 */
internal class PreflightedRenames(
    private val undoing: () -> Boolean = ::undoOrRedoInProgress,
) {
    private val applying = ScopedValue.newInstance<Move>()

    /** Source and destination identifying a move already validated by the refactoring transaction. */
    private data class Move(
        val from: Path,
        val to: Path,
    )

    fun apply(
        from: Path,
        to: Path,
        change: () -> Unit,
    ) {
        ScopedValue.where(applying, Move(from, to)).run(change)
    }

    // The plugin's own file rename and move (XtcFileRenameHandler, XtcFileMoveHandler, UP03) apply an edit that the
    // server already proved; the physical operation they then make sends LSP4IJ's VFS listener's willRenameFiles for
    // it again, and for a move also oldPath -> oldPath, which would wait for the server under the write lock. Those
    // requests need no server edit, and are answered here. Renames that no handler of the plugin owns, and all
    // notifications, go to the server as before.
    fun endpoint(delegate: Endpoint): Endpoint =
        object : Endpoint {
            override fun request(
                method: String,
                parameter: Any?,
            ): CompletableFuture<*> =
                if (method == "workspace/willRenameFiles" && handled(parameter)) {
                    CompletableFuture.completedFuture<Any?>(null)
                } else {
                    delegate.request(method, parameter)
                }

            override fun notify(
                method: String,
                parameter: Any?,
            ) = delegate.notify(method, parameter)
        }

    private fun handled(parameter: Any?): Boolean {
        val files = (parameter as? RenameFilesParams)?.files ?: return false
        if (files.isEmpty()) return false
        if (undoing()) return true
        return files.all { file ->
            val move = localMove(file) ?: return@all false
            move.from == move.to || (applying.isBound && move == applying.get())
        }
    }

    private companion object {
        /** Whether IntelliJ undoes or redoes a command now, the project's or a global one, as its file renames come. */
        fun undoOrRedoInProgress(): Boolean =
            ApplicationManager.getApplication() != null &&
                (
                    UndoManager.getGlobalInstance().isUndoOrRedoInProgress ||
                        ProjectManager.getInstance().openProjects.any {
                            !it.isDisposed &&
                                UndoManager
                                    .getInstance(
                                        it,
                                    ).isUndoOrRedoInProgress
                        }
                )
    }

    private fun localMove(file: FileRename): Move? =
        try {
            // Path equality ignores a directory's optional trailing slash and file:/ vs file:///.
            // Do not resolve symlinks, fold case or normalize '..': different spellings can carry
            // meaning, and non-local URIs belong to the server's normal validation path.
            val from = URI.create(file.oldUri)
            val to = URI.create(file.newUri)
            if (from.scheme != "file" || to.scheme != "file") null else Move(Path.of(from), Path.of(to))
        } catch (_: IllegalArgumentException) {
            null
        }
}
