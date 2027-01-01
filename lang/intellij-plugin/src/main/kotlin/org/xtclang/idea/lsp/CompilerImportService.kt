package org.xtclang.idea.lsp

import com.google.gson.JsonObject
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/** A project's imported Gradle model, and what came of its last import. */
@Service(Service.Level.PROJECT)
internal class CompilerImportService(
    private val project: Project,
) {
    private val accepted = AtomicReference<JsonObject?>()
    private val outcome = AtomicReference("No compiler import run in this IDE session.")

    /** The model in the builds' files; while one cannot be read, the last that could. */
    fun model(): JsonObject? =
        try {
            CompilerWorkspaceModels.read(CompilerWorkspaceModels.roots(project)).also(accepted::set)
        } catch (failure: Exception) {
            logger<CompilerImportService>().warn("Cannot read Gradle compiler inputs; retaining previous import", failure)
            accepted.get()
        }

    fun ended(message: String) = outcome.set("$message\nLast import: ${Instant.now()}")

    fun description(): String = outcome.get()
}
