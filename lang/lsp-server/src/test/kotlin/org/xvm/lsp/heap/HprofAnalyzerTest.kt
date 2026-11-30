package org.xvm.lsp.heap

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.Slow
import org.xvm.lsp.server.HeapDumps
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * [HprofAnalyzer] on the dump of a small JVM of its own ([HeapDumpFixture]), whose roots it knows: their objects, each
 * counted once, and the report's sections. Only the structure and the fixture's own objects are checked, never a heap
 * figure, which depends on the JVM.
 */
@Slow
class HprofAnalyzerTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `the dump's roots count each object once, for the first root, and the report has the dump's sections`() {
        val dump = dumped()
        HprofAnalyzer.read(dump).use { heap ->
            val report = HprofAnalyzer(heap).roots()
            assertThat(report.roots.map { it.label }).containsExactly("folder / first / cache", "folder / second / cache")
            val (first, second) = report.roots
            // the holder and its array; the second holder, its weak reference and its copy, and its root's name of the array
            assertThat(first.objects to first.byteArrays).isEqualTo(2L to 1L)
            assertThat(second.objects to second.byteArrays).isEqualTo(3L to 1L)
            assertThat(first.shares).isEmpty()
            assertThat(second.shares).isEqualTo(mapOf(0 to 1L))
            // the first holder alone keeps its array alive: neither the weak reference nor the roots' description does,
            // and the second retains its copy but not the array that it names, which the first holds
            assertThat(first.retained!!).isGreaterThan(first.byteArrayBytes)
            assertThat(second.retained!!).isGreaterThan(second.byteArrayBytes).isLessThan(second.byteArrayBytes + first.byteArrayBytes)
            assertThat(report.classes.map { it.name }).contains("byte[]", HeapDumpFixture.Holder::class.java.name)

            val text = HprofAnalyzer(heap).report()
            assertThat(text)
                .startsWith(report.title)
                .contains("#1 folder / second / cache: 1 into #0 folder / first / cache")
                .contains("What no root reaches:", "Byte arrays:", "Retained by module:", "Retained by constant pool:")
                .contains("Duplicates:", "strings with equal contents:", "Largest GC roots by retained size")
            // the copy leads the duplicates, as its array is the largest one that the JVM holds twice
            val duplicates = text.substringAfter("Duplicates:").substringBefore("strings with equal contents:")
            assertThat(duplicates.lines().drop(2).first()).contains("HeapDumpFixture\$Holder")
        }
    }

    @Test
    fun `its main writes the report to a file, and refuses a wrong command line`() {
        val dump = dumped()
        val report = directory.resolve("report.txt")
        assertThat(analyze(HeapDumps.analyzerCommand(dump, report))).isZero()
        assertThat(Files.readString(report)).startsWith("Heap report: an analysis of the language server's heap dump")

        assertThat(analyze(HeapDumps.analyzerCommand(dump, report).dropLast(1))).isEqualTo(2)
        assertThat(analyze(HeapDumps.analyzerCommand(directory.resolve("missing.hprof"), report))).isEqualTo(1)
    }

    /** The fixture's dump, which a JVM of its own takes. */
    private fun dumped(): Path {
        val dump = directory.resolve("fixture.hprof")
        val fixture = HeapDumpFixture.start(dump)
        val output = fixture.inputStream.bufferedReader().readText()
        assertThat(fixture.waitFor(LIMIT, TimeUnit.MINUTES)).isTrue()
        assertThat(fixture.exitValue()).describedAs(output).isZero()
        return dump
    }

    /** The exit code of the analyzer that [command] runs. */
    private fun analyze(command: List<String>): Int {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        process.inputStream.bufferedReader().readText()
        assertThat(process.waitFor(LIMIT, TimeUnit.MINUTES)).isTrue()
        return process.exitValue()
    }

    private companion object {
        /** A bound against a hang, which neither process comes near. */
        const val LIMIT = 5L
    }
}
