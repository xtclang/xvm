package org.xtclang.idea.lsp

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.invokeLater
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/** Which Gradle builds the language server may run, and with them their build scripts. */
internal object GradleTrust {
    /** Whether the build in the directory [root], a file URI, may run; asks the user for one outside what they trust. */
    fun mayRun(
        project: Project,
        root: String,
    ): CompletableFuture<Boolean> {
        val directory = Path.of(URI(root))
        return when {
            !TrustedProjects.isProjectTrusted(project) -> CompletableFuture.completedFuture(false)
            isIn(directory, CompilerWorkspaceModels.roots(project)) -> CompletableFuture.completedFuture(true)
            TrustedProjects.isProjectTrusted(directory) -> CompletableFuture.completedFuture(true)
            else -> ask(project, directory)
        }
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
    ): CompletableFuture<Boolean> {
        val answer = CompletableFuture<Boolean>()
        invokeLater {
            val allowed =
                !project.isDisposed &&
                    MessageDialogBuilder
                        .yesNo(
                            "Run the Gradle build in $directory?",
                            "It is outside this project. Its build scripts can run any code.",
                        ).yesText("Trust and Run Gradle")
                        .noText("Cancel")
                        .ask(project)
            if (allowed) TrustedProjects.setProjectTrusted(directory, true)
            answer.complete(allowed)
        }
        return answer
    }
}
