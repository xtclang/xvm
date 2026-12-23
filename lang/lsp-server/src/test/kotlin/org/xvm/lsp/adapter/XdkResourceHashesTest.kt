package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkResourceHashes
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** A resource capture reads only the files that changed since it last read them ([XdkResourceHashes]). */
class XdkResourceHashesTest {
    @TempDir lateinit var directory: Path

    private val reads = AtomicInteger()

    /** The files' inode change time, which the test sets: the filesystem's can stay in one tick across two writes. */
    private val changed = AtomicReference<FileTime?>(FileTime.from(NOW.minusSeconds(60)))

    private val hashes =
        XdkResourceHashes(
            read = {
                reads.incrementAndGet()
                Files.newInputStream(it)
            },
            changed = { changed.get() },
            now = { NOW },
        )

    private fun hash(file: Path) = hashes.hash(file, Files.readAttributes(file, BasicFileAttributes::class.java)) { false }

    private fun file(text: String): Path = directory.resolve("page.html").also { Files.writeString(it, text) }

    @Test
    fun `a file that has not changed since it was read is not read again`() {
        val file = file("<p>one</p>")
        val first = hash(file)
        assertThat(List(3) { hash(file) }).containsOnly(first)
        assertThat(reads).hasValue(1)
    }

    @Test
    fun `a write of the same size that sets the modification time back is read again`() {
        val file = file("<p>one</p>")
        val modified = Files.getLastModifiedTime(file)
        val first = hash(file)
        Files.writeString(file, "<p>two</p>")
        Files.setLastModifiedTime(file, modified)
        changed.set(FileTime.from(NOW.minusSeconds(30)))
        assertThat(hash(file)).isNotEqualTo(first)
        assertThat(reads).hasValue(2)
    }

    @Test
    fun `a write of another size is read again`() {
        val file = file("<p>one</p>")
        val first = hash(file)
        Files.writeString(file, "<p>three</p>")
        assertThat(hash(file)).isNotEqualTo(first)
        assertThat(reads).hasValue(2)
    }

    @Test
    fun `a file that changed just before it was read is read again the next time`() {
        val file = file("<p>one</p>")
        // as a write in the tick of the read, which a second write in that tick would leave unchanged
        changed.set(FileTime.from(NOW.minusSeconds(1)))
        val first = hash(file)
        assertThat(hash(file)).isEqualTo(first)
        assertThat(reads).hasValue(2)
    }

    @Test
    fun `without an inode change time each hash reads the file`() {
        val file = file("<p>one</p>")
        changed.set(null)
        val first = hash(file)
        assertThat(hash(file)).isEqualTo(first)
        assertThat(reads).hasValue(2)
    }

    // the filesystems of macOS and Linux have one; Windows has none, where each capture reads the file, as before
    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `the filesystem gives a file's inode change time`() {
        assertThat(XdkResourceHashes.changeTime(file("<p>one</p>"))).isNotNull()
    }

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-23T12:00:00Z")
    }
}
