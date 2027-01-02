package org.xvm.lsp.server

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.composeCancellable
import org.xvm.lsp.adapter.mapFailureCancellable
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.requestFailed
import org.xvm.lsp.protocol.ImportGradleParams
import org.xvm.lsp.protocol.unwrapped
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Imports what Gradle builds know of their modules (`xtc/importGradle`): runs the Ecstasy plugin's export in each build of
 * the build tree that has it, which Gradle skips where nothing changed, and joins the builds' models into one,
 * [WORKSPACE_MODEL] in the outermost build. The client gives that file to the server, now and as it next starts.
 */
internal class GradleImport(
    private val gradle: GradleRuns,
) {
    /** The builds that are imported now, by their directories. */
    private val running = ConcurrentHashMap.newKeySet<File>()

    /**
     * Imports the build in the directory of [params]; the result is the file of the joined model, or null where no build has
     * the Ecstasy plugin and no model is left from when one had it, which else gives way to one without modules. It fails
     * while another import of the build runs, and writes nothing on a failure.
     */
    fun import(params: ImportGradleParams): CompletableFuture<Path?> {
        val root = GradleRuns.directory(params.root)
        if (!running.add(root)) return CompletableFuture.failedFuture(requestFailed("An import of ${root.name} is already running"))
        return gradle
            .trusted(params.root)
            .composeCancellable { build ->
                build.find(if (params.prepare) PREPARE else EXPORT).composeCancellable { found ->
                    if (found.tasks.isEmpty()) {
                        val left = (found.builds + root).any { build -> MODELS.any { Files.exists(build.toPath().resolve(it)) } }
                        CompletableFuture.completedFuture(if (left) write(root.toPath(), found) else null)
                    } else {
                        build.run(found.tasks.keys.toList()).composeCancellable {
                            CompletableFuture.completedFuture(write(root.toPath(), found))
                        }
                    }
                }
            }.mapFailureCancellable { failure ->
                when (val reason = failure.unwrapped()) {
                    is GradleFailure -> requestFailed("Gradle failed:\n${reason.message}")

                    is ResponseErrorException, is CancellationException -> reason

                    // of any other failure, such as of a file, the client would hear only of an internal error
                    else -> {
                        logger.warn("The import of {} failed", root, reason)
                        requestFailed("The import failed: $reason")
                    }
                }
            }.also { import -> import.whenComplete { _, _ -> running -= root } }
    }

    private fun write(
        root: Path,
        found: GradleTasks,
    ): Path {
        val models =
            found.tasks.values
                .distinct()
                .map(::model)
        val joined =
            JsonObject().apply {
                addProperty("schemaVersion", 1)
                add("sourceSets", JsonArray().apply { models.forEach { addAll(it.getAsJsonArray("sourceSets")) } })
                add("buildRoots", JsonArray().apply { found.builds.forEach { add(it.toURI().toString()) } })
            }
        val written = writeWhole(root.resolve(WORKSPACE_MODEL), GSON.toJson(joined) + "\n")
        // a client that has one of the other builds open as well reads what an earlier import of it left
        (found.builds - found.tasks.values.toSet())
            .flatMap { build -> MODELS.map(build.toPath()::resolve) }
            .filter { Files.exists(it) && !Files.isSameFile(it, written) }
            .forEach(Files::delete)
        return written
    }

    /** The model that the plugin wrote of [build], which fails as one that the server cannot use does. */
    private fun model(build: File): JsonObject =
        try {
            JsonParser
                .parseString(Files.readString(build.toPath().resolve(MODEL)))
                .asJsonObject
                .also { val _ = XdkBuildModel.read(listOf(it)) }
        } catch (_: NoSuchFileException) {
            throw requestFailed("Gradle wrote no model of ${build.name}")
        } catch (e: RuntimeException) {
            throw requestFailed("Gradle's model of ${build.name} cannot be used: ${e.message}")
        }

    /** Writes [text] to [file] so that a reader finds the old text or the new one, never part of either. */
    private fun writeWhole(
        file: Path,
        text: String,
    ): Path {
        Files.createDirectories(file.parent)
        val temporary = Files.createTempFile(file.parent, "workspace-", ".json")
        try {
            Files.writeString(temporary, text)
            return try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(GradleImport::class.java)

        /** The plugin's model of one build, in the build's directory. */
        const val MODEL = ".gradle/xtc/lsp-model.json"

        /** The joined model of a build tree, in its outermost build's directory. */
        const val WORKSPACE_MODEL = ".gradle/xtc/lsp-workspace.json"

        /** What a client reads of a build: the joined model or, without one, the build's own. */
        private val MODELS = listOf(WORKSPACE_MODEL, MODEL)

        /** The plugin's task that writes [MODEL]. */
        private const val EXPORT = "exportXtcLspModel"

        /** The same, which also copies the resources. */
        private const val PREPARE = "prepareXtcLspModel"

        private val GSON = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    }
}
