package org.xtclang.idea.lsp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFileManager
import org.xvm.lsp.protocol.SourceExclusions
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * What the project leaves out of its sources, which the language server's discovery leaves out too ([SourceExclusions]):
 * [folders], the excluded roots of every module's content entries, which hold the folders the user marked Excluded and
 * those a Gradle import excludes, as `file:` URIs; and [globs], the IDE's ignored file and folder names (**Settings |
 * Editor | File Types | Ignored Files and Folders**), each a glob of the name at any depth. Read from the project model,
 * with no process run.
 */
internal data class ProjectExclusions(
    val folders: List<String>,
    val globs: List<String>,
) {
    /**
     * Adds these to [compiler], the `xtc.compiler` section of the client's settings: the folders in place of any it has,
     * and the globs after those it has, which the user's configuration may hold, unless they are not an array, which the
     * server then reports.
     */
    fun addTo(compiler: JsonObject) {
        compiler.add(SourceExclusions.EXCLUDED_FOLDERS, JsonArray().apply { folders.forEach(::add) })
        val user = compiler[SourceExclusions.EXCLUDE]
        when {
            user == null || user.isJsonNull -> compiler.add(SourceExclusions.EXCLUDE, JsonArray().apply { globs.forEach(::add) })

            user.isJsonArray -> {
                val given = user.asJsonArray.toSet()
                globs.map(::JsonPrimitive).filter { it !in given }.forEach(user.asJsonArray::add)
            }
        }
    }

    /** These as the `xtc.compiler` section's fields, for the initialization options' first compiler configuration. */
    fun fields(): Map<String, List<String>> = mapOf(SourceExclusions.EXCLUDED_FOLDERS to folders, SourceExclusions.EXCLUDE to globs)

    companion object {
        /**
         * At most this many folders go to the server, those nearest the project's roots, as a project of thousands of
         * modules each excludes its own `build` and `.gradle`, which the server leaves out by their names anyway.
         */
        const val MAX_FOLDERS: Int = 1000

        private val logger = logger<ProjectExclusions>()

        /**
         * The project's exclusions, read under a read action: its excluded folders on the local file system, without
         * those under another of them, sorted, at most [MAX_FOLDERS]; and its ignored names.
         */
        fun read(project: Project): ProjectExclusions {
            val urls =
                ReadAction.computeBlocking<List<String>, RuntimeException> {
                    if (project.isDisposed) {
                        emptyList()
                    } else {
                        ModuleManager.getInstance(project).modules.flatMap { ModuleRootManager.getInstance(it).excludeRootUrls.asList() }
                    }
                }
            val paths =
                urls
                    .filter { VirtualFileManager.extractProtocol(it) == LocalFileSystem.PROTOCOL }
                    .mapNotNull { url ->
                        try {
                            Path.of(VfsUtilCore.urlToPath(url)).normalize()
                        } catch (_: InvalidPathException) {
                            null
                        }
                    }.distinct()
            // a folder under another adds nothing; a parent sorts before what it holds
            val outermost =
                paths.sortedBy(Path::getNameCount).fold(linkedSetOf<Path>()) { kept, path ->
                    kept.apply { if (generateSequence(path.parent, Path::getParent).none(kept::contains)) add(path) }
                }
            if (outermost.size > MAX_FOLDERS) {
                logger.warn("The project excludes ${outermost.size} folders; the Ecstasy server is told of the first $MAX_FOLDERS")
            }
            return ProjectExclusions(
                outermost.take(MAX_FOLDERS).sorted().map { it.toUri().toString() },
                FileTypeManager
                    .getInstance()
                    .ignoredFilesList
                    .split(';')
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .distinct()
                    .map { "**/${escaped(it)}" },
            )
        }

        /** [name], an ignored name in which only `*` and `?` are wildcards, with the glob's other special characters escaped. */
        private fun escaped(name: String): String = name.replace(Regex("""[\\\[\]{}]"""), """\\$0""")
    }
}
