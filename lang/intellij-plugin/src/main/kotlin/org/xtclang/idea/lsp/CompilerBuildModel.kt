package org.xtclang.idea.lsp

import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.progress.util.ProgressIndicatorUtils
import com.intellij.openapi.project.Project
import org.eclipse.lsp4j.DidChangeConfigurationParams
import org.xtclang.idea.run.EmbeddedExecution
import org.xvm.lsp.protocol.ImportGradleParams
import org.xvm.lsp.protocol.unwrapped
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/** Portable evaluated Gradle contract. Uses only Community platform APIs. */
object CompilerBuildModel {
    const val PATH: String = ".gradle/xtc/lsp-model.json"

    fun parse(text: String): JsonObject {
        val model = JsonParser.parseString(text).asJsonObject
        require(model["schemaVersion"]?.asInt == 1 && model["sourceSets"]?.isJsonArray == true) {
            "Unsupported Gradle compiler model; refresh build configuration"
        }
        val entries = model["sourceSets"].asJsonArray.map { it.asJsonObject }
        model["buildRoots"]?.let { roots ->
            require(roots.isJsonArray && roots.asJsonArray.all { URI(it.asString).scheme == "file" }) { "Invalid Gradle build roots" }
        }
        entries.forEach { entry ->
            listOf(
                "projectId",
                "projectPath",
                "projectDirectory",
                "buildFile",
                "sourceSet",
                "resourceTask",
            ).forEach { field ->
                require(
                    entry[field]?.let {
                        it.isJsonPrimitive &&
                            it.asJsonPrimitive.isString &&
                            it.asString.isNotBlank()
                    } == true,
                ) {
                    "Invalid build-model $field"
                }
            }
            listOf(
                "sourceRoots",
                "sourceFiles",
                "moduleRoots",
                "resourceSourceRoots",
                "resourceRoots",
                "modulePath",
            ).forEach { field ->
                require(entry[field]?.isJsonArray == true) { "Missing build-model $field" }
                entry[field].asJsonArray.forEach {
                    require(URI(it.asString).scheme == "file") {
                        "Build-model paths must be file URIs"
                    }
                }
            }
            listOf("buildFile", "projectDirectory").forEach {
                require(URI(entry[it].asString).scheme == "file")
            }
            require(entry["projectDependencies"]?.isJsonArray == true)
            require(
                entry["projectDependencies"].asJsonArray.all {
                    it.isJsonPrimitive && it.asJsonPrimitive.isString
                },
            )
        }
        require(
            entries.map { it["projectId"].asString to it["sourceSet"].asString }.distinct().size ==
                entries.size,
        ) {
            "Duplicate Gradle source-set owner"
        }
        return model
    }

    fun read(project: Project): JsonObject? = project.service<CompilerImportService>().model()

    fun settings(
        project: Project,
        current: Any?,
    ): JsonObject {
        val settings =
            Gson().toJsonTree(current).takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
        val model = read(project)
        val xtc =
            settings["xtc"]?.takeIf { it.isJsonObject }?.asJsonObject
                ?: JsonObject().also { settings.add("xtc", it) }
        val compiler =
            xtc["compiler"]?.takeIf { it.isJsonObject }?.asJsonObject
                ?: JsonObject().also { xtc.add("compiler", it) }
        if (!compiler.has("sourceModules")) compiler.add("sourceModules", JsonNull.INSTANCE)
        compiler.add("buildModels", Gson().toJsonTree(listOfNotNull(model)))
        return settings
    }

    fun describe(project: Project): String {
        val origin =
            if (SourceGraphConfiguration.read(CompilerSettings.content(project)) != null) {
                "Explicit project override (preserved across Gradle refresh)"
            } else {
                "Gradle model when imported; workspace conventions otherwise"
            }
        val imports = project.service<CompilerImportService>()
        val options = LibraryConfiguration.read(CompilerSettings.content(project))
        val libraries =
            buildList {
                add("Bundled XDK: read-only, always included")
                add(
                    if (options.modulePath ==
                        null
                    ) {
                        "External libraries: inherited from Gradle"
                    } else {
                        "External libraries: explicit project/application override (ordered)"
                    },
                )
                options.modulePath.orEmpty().forEachIndexed { index, path -> add("  ${index + 1}. $path") }
                options.sourceAttachments.forEach { attachment ->
                    add("Attached sources for ${attachment.module} (read-only navigation):")
                    attachment.roots.forEachIndexed { index, path -> add("  ${index + 1}. $path") }
                }
            }.joinToString("\n")
        val status = imports.description() + "\n" + libraries
        val model =
            read(project)
                ?: return "$origin\n$status\nNo Gradle model imported. Manual paths also work without a build file."
        return origin +
            "\n$status\n\n" +
            model["sourceSets"].asJsonArray.joinToString("\n\n") { value ->
                val entry = value.asJsonObject
                buildList {
                    add(
                        "${entry["projectPath"].asString} / ${entry["sourceSet"].asString} [Gradle model]",
                    )
                    add("Build: ${entry["buildFile"].asString}")
                    val missing = entry["resourceRoots"].asJsonArray.count { !Files.exists(Path.of(URI(it.asString))) }
                    add("Processed resources: " + if (missing == 0) "ready" else "$missing missing; prepare generated resources")
                    listOf("sourceRoots", "resourceSourceRoots", "resourceRoots", "modulePath")
                        .forEach { kind ->
                            entry[kind].asJsonArray.forEach { item ->
                                val uri = URI(item.asString)
                                add(
                                    "  $kind: $uri" +
                                        if (Files.exists(Path.of(uri))) {
                                            ""
                                        } else {
                                            " [missing; prepare generated inputs]"
                                        },
                                )
                            }
                        }
                }.joinToString("\n")
            }
    }

    /**
     * Has the language server import the project's Gradle builds, which write the model that [publish] then gives it, and
     * says to [finished] what failed, or null. A build without the Ecstasy plugin has nothing to import. A failed or
     * canceled import leaves the last model.
     */
    fun refresh(
        project: Project,
        prepare: Boolean,
        finished: (String?) -> Unit,
    ) {
        if (!TrustedProjects.isProjectTrusted(project)) {
            finished("Trust this project before running its Gradle build. Previous compiler inputs retained.")
            return
        }
        object : Task.Backgroundable(
            project,
            if (prepare) "Prepare Ecstasy compiler inputs" else "Refresh Ecstasy compiler paths",
            true,
        ) {
            override fun run(indicator: ProgressIndicator) {
                val builds = CompilerWorkspaceModels.gradleBuilds(CompilerWorkspaceModels.roots(project))
                check(builds.isNotEmpty()) { "No Gradle build here; configure manual paths instead" }
                val server = await(EmbeddedExecution.server(project))
                val imported =
                    builds.mapNotNull { root ->
                        indicator.text2 = root.toString()
                        val request = server.importGradle(ImportGradleParams(root.toUri().toString(), prepare))
                        project.service<CompilerImportService>().started(request)
                        try {
                            await(request)
                        } catch (canceled: ProcessCanceledException) {
                            request.cancel(true)
                            throw canceled
                        }
                    }
                check(imported.isNotEmpty()) { "No Gradle build here uses the Ecstasy plugin" }
            }

            /** What [future] answers; fails as it does, without the platform's exception around its failure. */
            private fun <T> await(future: CompletableFuture<T>): T =
                try {
                    ProgressIndicatorUtils.awaitWithCheckCanceled(future)
                } catch (canceled: ProcessCanceledException) {
                    throw canceled
                } catch (failure: RuntimeException) {
                    throw (failure.cause ?: failure).unwrapped()
                }

            override fun onSuccess() {
                publish(project)
                ended("Ecstasy compiler inputs imported.", null)
            }

            override fun onCancel() {
                val message = "Import canceled; previous compiler configuration retained."
                ended(message, message)
            }

            override fun onThrowable(error: Throwable) {
                logger<CompilerImportService>().warn("The Gradle import failed", error)
                val message = "Import failed; previous compiler configuration retained.\n${error.message ?: error}"
                ended(message, message)
            }

            private fun ended(
                message: String,
                failure: String?,
            ) {
                if (project.isDisposed) return
                project.service<CompilerImportService>().ended(message)
                finished(failure)
            }
        }.queue()
    }

    fun publish(project: Project) {
        if (project.isDisposed) return
        // The evaluated inputs changed, but persisted user settings did not. LSP4IJ suppresses
        // no-op settings updates, so notify the existing connection directly.
        XtcConnections
            .of(project)
            .servers()
            .forEach { item ->
                item.initializedServer.thenAccept { server ->
                    if (!project.isDisposed) {
                        val current = CompilerSettings.store(project).getLanguageServerSettings(CompilerSettings.SERVER_ID)
                        server.workspaceService.didChangeConfiguration(
                            DidChangeConfigurationParams(settings(project, current?.getLanguageServerConfiguration(project))),
                        )
                    }
                }
            }
    }
}
