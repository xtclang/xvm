package org.xvm.lsp.mcp

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.xdk.XdkResourceHashes
import org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

/**
 * The files in a workspace's folders as a look at the disk found them, by path. They are the files whose changes a
 * client's watcher reports ([XdkWorkspaceDiscovery.files]), so a look leaves out what discovery leaves out. Two looks
 * tell what a watcher would have reported between them ([changes]).
 *
 * A file is what its size, modification time, inode change time and file key say, as for [XdkResourceHashes]: every
 * write changes its inode change time, also one that sets the modification time back. A write in the same tick of the
 * filesystem's timestamps as the look before, at the same size, can look like none. A workspace pull finds it all the
 * same: it reads the graph's sources and resources again, and keeps a resource's hash only once its file has settled.
 */
internal class FileSnapshot(
    private val files: Map<Path, Stat> = emptyMap(),
) {
    /** What a file was as a look found it. */
    data class Stat(
        val size: Long,
        val modified: FileTime,
        val changed: FileTime?,
        val key: Any?,
    )

    /** The events by which a watcher reports the files created, changed and deleted between this look and [later]. */
    fun changes(later: FileSnapshot): List<FileEvent> =
        later.files.mapNotNull { (path, stat) ->
            when (files[path]) {
                null -> event(path, FileChangeType.Created)
                stat -> null
                else -> event(path, FileChangeType.Changed)
            }
        } + (files.keys - later.files.keys).map { event(it, FileChangeType.Deleted) }

    /** The files that have been as this look found them since before [time]; one written later is left out, so that it counts as new. */
    fun unchangedSince(time: FileTime): FileSnapshot =
        FileSnapshot(files.filterValues { maxOf(it.modified, it.changed ?: it.modified) < time })

    /** Whether [file] is now what this look found, or is none that a look finds. */
    fun unchanged(file: File): Boolean = file.toPath().let { path -> files[path]?.equals(stat(path)) ?: true }

    companion object {
        private val logger = LoggerFactory.getLogger(FileSnapshot::class.java)

        /** A look at the files in [folders]. */
        fun of(folders: List<File>): FileSnapshot =
            FileSnapshot(
                XdkWorkspaceDiscovery
                    .files(folders)
                    .map(File::toPath)
                    .mapNotNull { path -> stat(path)?.let { path to it } }
                    .toMap(),
            )

        /** What the file at [path] is, or null for one that is gone since the walk found it or that cannot be read. */
        private fun stat(path: Path): Stat? =
            try {
                val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                Stat(attributes.size(), attributes.lastModifiedTime(), XdkResourceHashes.changeTime(path), attributes.fileKey())
            } catch (_: NoSuchFileException) {
                null
            } catch (failure: IOException) {
                logger.debug("a look at the disk leaves out {}: {}", path.toUri(), failure.toString())
                null
            }

        private fun event(
            path: Path,
            type: FileChangeType,
        ) = FileEvent(path.toFile().toURI().toString(), type)
    }
}
