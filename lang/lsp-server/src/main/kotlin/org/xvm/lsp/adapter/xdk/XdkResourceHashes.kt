package org.xvm.lsp.adapter.xdk

import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.HexFormat
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * The content hashes of resource files ([XdkResources]), each kept with what its file was as it was read: a file whose
 * size, modification time, inode change time and file key are those is not read again. Every write of a file changes its
 * inode change time, which no tool can set, also when it sets the modification time back. As git does with its index, a
 * hash is kept only of a file whose last change was at least [settled] before the read, so that a write in the same tick
 * of the filesystem's timestamps as the read is never taken for none. Where the filesystem has no inode change time
 * ([changed] is null), as on Windows, each capture reads the file, as before.
 */
internal class XdkResourceHashes(
    private val read: (Path) -> InputStream = Files::newInputStream,
    private val changed: (Path) -> FileTime? = ::changeTime,
    private val now: () -> Instant = Instant::now,
    private val settled: Duration = Duration.ofSeconds(2),
) {
    private val hashes = ConcurrentHashMap<Path, Hashed>()

    /** What a file was as it was read; a write of the file changes it. */
    private data class Observed(
        val size: Long,
        val modified: FileTime,
        val changed: FileTime,
        val key: Any?,
    )

    private data class Hashed(
        val observed: Observed,
        val hash: String,
    )

    /** The SHA-256 of the content of the file at [path], whose [attributes] the caller read, as hex. */
    fun hash(
        path: Path,
        attributes: BasicFileAttributes,
        cancelled: () -> Boolean,
    ): String {
        val observed = changed(path)?.let { Observed(attributes.size(), attributes.lastModifiedTime(), it, attributes.fileKey()) }
        hashes[path]?.takeIf { observed != null && it.observed == observed }?.let { return it.hash }
        val reading = now()
        val hash = digest(path, cancelled)
        if (observed != null && observed.changed.toInstant() < reading - settled) {
            if (hashes.size >= LIMIT) hashes.clear()
            hashes[path] = Hashed(observed, hash)
        } else {
            hashes.remove(path)
        }
        return hash
    }

    private fun digest(
        path: Path,
        cancelled: () -> Boolean,
    ): String {
        val hash = MessageDigest.getInstance("SHA-256")
        read(path).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                if (cancelled()) throw CancellationException()
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return HexFormat.of().formatHex(hash.digest())
    }

    internal companion object {
        /** More resource files than a workspace holds; past it the hashes start over rather than grow. */
        private const val LIMIT = 100_000

        /** The inode change time of the file at [path], or null where the filesystem has none. */
        fun changeTime(path: Path): FileTime? =
            try {
                Files.getAttribute(path, "unix:ctime") as FileTime
            } catch (_: UnsupportedOperationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
    }
}
