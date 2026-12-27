package org.xtclang.idea.playbook.probe

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.WindowManager
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/** Native project lifetime; no fake language clients or process termination in the assertions. */
object ProjectLifecycle {
    /** The last open that [open] started of each path, which [closeAt] lets end first. */
    private val opening = ConcurrentHashMap<Path, CompletableFuture<Project?>>()

    @JvmStatic
    fun open(path: String): CompletableFuture<Project?> =
        CompletableFuture
            .supplyAsync {
                runBlocking {
                    // The driver created this fixture. Trust only its exact path in the disposable IDE.
                    TrustedProjects.setProjectTrusted(Path.of(path), true)
                    ProjectManagerEx.getInstanceEx().openProjectAsync(
                        Path.of(path),
                        OpenProjectTask {
                            forceOpenInNewFrame = true
                            isNewProject = !Files.exists(Path.of(path, ".idea"))
                        },
                    )
                }
            }.also { opening[Path.of(path)] = it }

    /** The open project at [path], such as one that New Project made, or null while none is open there. */
    @JvmStatic
    fun openAt(path: String): Project? =
        ProjectManager.getInstance().openProjects.firstOrNull { it.basePath?.let(Path::of) == Path.of(path) }

    @JvmStatic
    fun close(project: Project): CompletableFuture<Boolean> =
        CompletableFuture.supplyAsync {
            runBlocking { ProjectManagerEx.getInstanceEx().forceCloseProjectAsync(project, save = true) }
        }

    /**
     * Closes the open project at [path], once an open of it that [open] started has ended, however it ended: a wait for
     * the open that gave up leaves the project to open later. Answers whether a project was open there.
     */
    @JvmStatic
    fun closeAt(path: String): CompletableFuture<Boolean> {
        val root = Path.of(path)
        val pending = opening.remove(root) ?: CompletableFuture.completedFuture(null)
        return pending
            .handle { _, _ -> }
            .thenCompose {
                ProjectManager
                    .getInstance()
                    .openProjects
                    .firstOrNull { project -> project.basePath?.let(Path::of) == root }
                    ?.let(::close) ?: CompletableFuture.completedFuture(false)
            }
    }

    @JvmStatic
    fun show(
        project: Project,
        path: String,
    ) {
        ApplicationManager.getApplication().assertIsDispatchThread()
        WriteIntentReadAction.run { openFile(project, path) }
    }

    @JvmStatic
    fun edit(
        project: Project,
        path: String,
        text: String,
    ) {
        ApplicationManager.getApplication().assertIsDispatchThread()
        WriteIntentReadAction.run {
            val file = openFile(project, path)
            val document =
                ReadAction.computeBlocking<Document, RuntimeException> {
                    requireNotNull(FileDocumentManager.getInstance().getDocument(file))
                }
            WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
        }
    }

    private fun openFile(
        project: Project,
        path: String,
    ): VirtualFile =
        requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(Path.of(path))).also {
            FileEditorManager.getInstance(project).openFile(it, false)
        }

    /**
     * Closes the editors of the files at [paths] as a tab's close button does, under the write-intent lock, which some
     * versions of IntelliJ require of closing a file and which the driver's calls on the EDT do not take.
     */
    @JvmStatic
    fun closeEditors(
        project: Project,
        paths: List<String>,
    ) {
        ApplicationManager.getApplication().assertIsDispatchThread()
        val manager = FileEditorManager.getInstance(project)
        WriteIntentReadAction.run {
            paths.mapNotNull(LocalFileSystem.getInstance()::findFileByPath).forEach(manager::closeFile)
        }
    }

    /**
     * Reverts the documents of the files at [paths] to their text on disk, as Reload from Disk does, under the
     * write-intent lock, which some versions of IntelliJ require of it as of closing a file.
     */
    @JvmStatic
    fun reloadFromDisk(paths: List<String>) {
        ApplicationManager.getApplication().assertIsDispatchThread()
        val manager = FileDocumentManager.getInstance()
        WriteIntentReadAction.run {
            paths
                .mapNotNull(LocalFileSystem.getInstance()::findFileByPath)
                .mapNotNull(manager::getCachedDocument)
                .forEach(manager::reloadFromDisk)
        }
    }

    @JvmStatic
    fun text(path: String): String =
        ReadAction.computeBlocking<String, RuntimeException> {
            val file = requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(Path.of(path)))
            requireNotNull(FileDocumentManager.getInstance().getDocument(file)).text
        }

    @JvmStatic
    fun visible(project: Project): Boolean {
        ApplicationManager.getApplication().assertIsDispatchThread()
        return WindowManager
            .getInstance()
            .getIdeFrame(project)
            ?.component
            ?.isShowing == true
    }
}
