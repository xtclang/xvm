package org.xvm.lsp.server

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Coalesce small-file duplicates by content. Directory and large-file events always propagate:
 * fingerprinting an entire moved workspace on the notification thread would stall the server.
 * A report that the file is deleted while it exists, or made or changed while it does not, also
 * propagates: the file was in a state between, which a compile since may have read, as X49's did
 * of a dependency deleted and written back with its old text. So does a report of the text of the
 * one before when the server read the file otherwise since, which the watcher reports as one
 * change when the deletion and the writing reach it together.
 */
internal class FileChangeSnapshots(
    private val limit: Int = 512,
) {
    private val observed = linkedMapOf<Path, List<Byte>>()

    /** The last of each file's [events] that changes it, where [readOtherwise] tells whether the server read a file otherwise. */
    @Synchronized
    fun changed(
        events: List<FileEvent>,
        readOtherwise: (String) -> Boolean = { false },
    ): List<FileEvent> =
        events
            .groupBy { it.uri }
            .values
            .filter { reports ->
                val path =
                    runCatching { Path.of(URI(reports.first().uri)).toAbsolutePath().normalize() }.getOrNull()
                        ?: return@filter true
                val fingerprint =
                    runCatching { fingerprint(path) }.getOrNull() ?: return@filter true
                val previous = observed.put(path, fingerprint)
                while (observed.size > limit) observed.remove(observed.keys.first())
                previous != fingerprint ||
                    reports.any { (it.type == FileChangeType.Deleted) != fingerprint.isEmpty() } ||
                    readOtherwise(reports.first().uri)
            }.map { it.last() }

    private fun fingerprint(path: Path): List<Byte>? {
        if (!Files.exists(path, NOFOLLOW_LINKS)) return emptyList()
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.size(path) > 1_000_000) return null
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)).toList()
    }
}
