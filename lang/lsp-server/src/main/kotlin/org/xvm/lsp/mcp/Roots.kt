package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Location
import java.io.File
import java.io.IOException
import java.net.URI

/**
 * The workspace's [folders], as the tools show the paths in them and read the paths they are given. A path is shown
 * relative to the innermost folder that holds it, as a compiler prints it from the folder it builds, and read either
 * absolute or relative to a folder.
 */
internal class Roots(
    /** The folders as they are now, as an editor's can change. */
    private val current: () -> List<File>,
) {
    val folders: List<File> get() = current()

    /** The file of [uri] as the tools show it: relative to the innermost folder that holds it, else absolute, else [uri]. */
    fun shown(uri: String): String = file(uri)?.let(::shown) ?: uri

    /** Where [location] starts, as the tools show it: its file ([shown]), a colon and its 1-based line. */
    fun shown(location: Location): String = "${shown(location.uri)}:${location.range.start.line + 1}"

    /** [file] as the tools show it: relative to the innermost folder that holds it, else absolute. */
    fun shown(file: File): String =
        folders
            .filter { file.toPath().startsWith(it.toPath()) }
            .maxByOrNull { it.path.length }
            ?.let { file.relativeTo(it).invariantSeparatorsPath.ifEmpty { "." } }
            ?: file.path

    /**
     * The file or folder that [path] names, canonical: an absolute path, or one relative to a folder, the first folder
     * that has it, else the first folder. A tool error says when it lies outside every folder.
     */
    fun resolve(path: String): File {
        val given = File(path)
        val candidates = if (given.isAbsolute) listOf(given) else folders.map { File(it, path) }
        val file =
            try {
                (candidates.firstOrNull(File::exists) ?: candidates.first()).canonicalFile
            } catch (failure: IOException) {
                throw ToolError("`$path` cannot be read: ${failure.message}")
            }
        if (!holds(file)) throw ToolError("`$path` is outside the workspace folders: ${folders.joinToString()}")
        if (!file.exists()) throw ToolError("`$path` is no file or folder in the workspace")
        return file
    }

    /** Whether [file], a canonical one, lies in a folder. */
    fun holds(file: File): Boolean = folders.any { file.toPath().startsWith(it.toPath()) }

    companion object {
        /** The file of a `file:` [uri], or null for another scheme. */
        fun file(uri: String): File? = runCatching { URI(uri).takeIf { it.scheme == "file" }?.let(::File) }.getOrNull()
    }
}
