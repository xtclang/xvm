package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.FileChangeType
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * Two looks at the disk give the events by which a watcher reports the files created, changed and deleted between them,
 * sources and resources alike, and none for a file that did not change.
 */
class FileSnapshotTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `two looks give the events of the files created, changed and deleted between them`() {
        val folders = listOf(directory.toFile().canonicalFile)
        write("Kept.x", "module Kept {}")
        write("lib/Changed.x", "module Changed {}")
        val deleted = write("Deleted.txt", "a resource")
        val before = FileSnapshot.of(folders)
        assertThat(before.changes(FileSnapshot.of(folders))).isEmpty()
        write("lib/Changed.x", "module Changed {} // and a comment")
        Files.delete(deleted)
        write("res/Created.txt", "another resource")
        val changes =
            before.changes(FileSnapshot.of(folders)).map {
                it.type to File(URI(it.uri)).relativeTo(folders.single()).invariantSeparatorsPath
            }
        assertThat(changes).containsExactlyInAnyOrder(
            FileChangeType.Created to "res/Created.txt",
            FileChangeType.Changed to "lib/Changed.x",
            FileChangeType.Deleted to "Deleted.txt",
        )
    }

    private fun write(
        path: String,
        text: String,
    ): Path = directory.resolve(path).also { Files.createDirectories(it.parent) }.let { Files.writeString(it, text) }
}
