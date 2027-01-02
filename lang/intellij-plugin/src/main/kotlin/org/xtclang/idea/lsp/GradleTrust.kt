package org.xtclang.idea.lsp

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.invokeLater
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.util.concurrency.AppExecutorUtil
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/** Which Gradle builds the language server may run, and with them their build scripts. */
internal object GradleTrust {
    /**
     * Whether the build in the directory [root], a file URI, may run; asks the user for one outside what they trust, once
     * for all that ask at the same time, and not for one whose answer is canceled before its question is shown.
     */
    fun mayRun(
        project: Project,
        root: String,
    ): CompletableFuture<Boolean> {
        if (!TrustedProjects.isProjectTrusted(project)) return CompletableFuture.completedFuture(false)
        val answer = CompletableFuture<Boolean>()
        // not on the connection's thread, as the directories may be on a slow disk
        AppExecutorUtil.getAppExecutorService().execute {
            runCatching {
                val directory = real(Path.of(URI(root)))
                if (isIn(directory, CompilerWorkspaceModels.roots(project)) || TrustedProjects.isProjectTrusted(directory)) {
                    answer.complete(true)
                } else {
                    invokeLater { if (!answer.isDone) answer.complete(ask(project, directory)) }
                }
            }.onFailure(answer::completeExceptionally)
        }
        return answer
    }

    /** Whether [directory] is one of [folders] or in one. */
    fun isIn(
        directory: Path,
        folders: List<Path>,
    ): Boolean = folders.any { real(directory).startsWith(real(it)) }

    private fun real(path: Path): Path = runCatching { path.toRealPath() }.getOrElse { path.toAbsolutePath().normalize() }

    private fun ask(
        project: Project,
        directory: Path,
    ): Boolean {
        if (project.isDisposed) return false
        // an answer since this was asked
        if (TrustedProjects.isProjectTrusted(directory)) return true
        val allowed =
            MessageDialogBuilder
                .yesNo(
                    "Run the Gradle build in $directory?",
                    "It is outside this project. Its build scripts can run any code.",
                ).yesText("Trust and Run Gradle")
                .noText("Cancel")
                .ask(project)
        if (allowed) TrustedProjects.setProjectTrusted(directory, true)
        return allowed
    }
}
