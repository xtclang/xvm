package org.xtclang.idea.lsp

import com.google.gson.JsonObject
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import org.xtclang.idea.snapshot
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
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

    /** The requests of the imports that run, which the language server answers. */
    private val requests = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()

    /** Whether an import runs, which would end with the language server. */
    val active: Boolean get() = requests.isNotEmpty()

    fun started(request: CompletableFuture<*>) {
        requests += request
        request.whenComplete { _, _ -> requests -= request }
    }

    /** Fails the imports that run, for [reason], as a server that is gone answers no more. */
    fun endAll(reason: String) = requests.snapshot().forEach { it.completeExceptionally(IllegalStateException(reason)) }

    fun ended(message: String) = outcome.set("$message\nLast import: ${Instant.now()}")

    fun description(): String = outcome.get()
}
