package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Location
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery
import java.io.File
import java.io.IOException

/**
 * The workspace's [folders], as the tools show the paths in them and read the paths they are given. A path is shown
 * relative to the innermost folder that holds it, as a compiler prints it from the folder it builds, and read either
 * absolute or relative to a folder. One that would be read as another folder's file is shown absolute.
 */
internal class Roots(
    /** The folders as they are now, as an editor's can change. */
    private val current: () -> List<File>,
) {
    val folders: List<File> get() = current()

    /** The file of [uri] as the tools show it: relative to the innermost folder that holds it, else absolute, else [uri]. */
    fun shown(uri: String): String = XdkSources.file(uri)?.let(::shown) ?: uri

    /** Where [location] starts, as the tools show it: its file ([shown]), a colon and its 1-based line. */
    fun shown(location: Location): String = "${shown(location.uri)}:${location.range.start.line + 1}"

    /** Where [location] starts, as the tools show it: its file ([shown]), a colon and its 1-based line. */
    fun shown(location: Location): String = "${shown(location.uri)}:${location.range.start.line + 1}"

    /** [file] as the tools show it: relative to the innermost folder that holds it, else absolute. */
    fun shown(file: File): String =
        folders
            .filter { file.toPath().startsWith(it.toPath()) }
            .maxByOrNull { it.path.length }
            ?.let { file.relativeTo(it).invariantSeparatorsPath.ifEmpty { "." } }
            ?.takeIf { folders.size == 1 || inFolder(it).canonicalFile == file }
            ?: file.path

    /**
     * The file or folder that [path] names, canonical: an absolute path, or one relative to a folder, the first folder
     * that has it, else the first folder. A tool error says when it lies outside every folder, or is blank.
     */
    fun resolve(path: String): File {
        if (path.isBlank()) throw ToolError("A blank path names no file or folder")
        val given = File(path)
        val file =
            try {
                (if (given.isAbsolute) given else inFolder(path)).canonicalFile
            } catch (failure: IOException) {
                throw ToolError("`$path` cannot be read: ${failure.message}")
            }
        if (!holds(file)) throw ToolError("`$path` is outside the workspace folders: ${folders.joinToString()}")
        if (!file.exists()) throw ToolError("`$path` is no file or folder in the workspace")
        return file
    }

    /** The file that the relative [path] names: the first folder's that has it, else the first folder's. */
    private fun inFolder(path: String): File =
        folders.map { File(it, path) }.let { files ->
            files.firstOrNull(File::exists)
                ?: files.first()
        }

    /** Whether [file], a canonical one, lies in a folder. */
    fun holds(file: File): Boolean = folders.any { file.toPath().startsWith(it.toPath()) }
}

/** The files that [path] names: an Ecstasy file itself, or the `.x` files that the workspace's walk finds in a folder. */
internal fun Roots.sources(path: String): List<File> {
    val file = resolve(path)
    return when {
        file.isDirectory -> XdkWorkspaceDiscovery.files(listOf(file)).filter { it.extension == "x" }.sorted()
        file.extension == "x" -> listOf(file)
        else -> throw ToolError("`$path` is no Ecstasy (.x) file.")
    }
}
