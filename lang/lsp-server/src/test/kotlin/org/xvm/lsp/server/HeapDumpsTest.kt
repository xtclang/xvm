package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.Slow
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.lsp.heap.HprofAnalyzer
import org.xvm.testing.awaitAsserted
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import kotlin.time.Duration.Companion.milliseconds

/**
 * The life of `xtc/heapReport`'s dumps: their analyses, which a stand-in ([AnalyzerStub]) runs in a process of its own,
 * end however the request does, on a failure, past their limit, or as the server closes, and leave no file but a kept
 * dump; and a dump is refused where it cannot be taken well. Writing a dump is stood in for too, by a few bytes, so
 * that nothing here dumps this JVM, and no outcome waits on time but for a limit that a blocked stand-in passes always.
 */
@Slow
class HeapDumpsTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `an analysis that takes longer than its limit is ended, says so, and leaves no file`() {
        val dump = dumpFile()
        // as an analyzer that wrote part of its report leaves it
        val report = Files.writeString(directory.resolve("heap-1.analysis"), "part of a report")
        val failure = failure(HeapDumps(AnalyzerStub.command("block"), 1.milliseconds).analyze(dump))
        assertThat(failure).hasMessageContaining("took longer than 1ms, and was ended")
        assertThat(report).doesNotExist()
    }

    @Test
    fun `an analysis that fails says its exit code and leaves no file`() {
        val dump = dumpFile()
        val failure = failure(HeapDumps(AnalyzerStub.command("fail")).analyze(dump))
        assertThat(failure).hasMessageContaining("exit code 3")
        assertThat(directory.resolve("heap-1.analysis")).doesNotExist()
    }

    @Test
    fun `closing ends a running analysis, waits for it, and deletes the dump and the analysis' file`() {
        val dumps = HeapDumps(AnalyzerStub.command("block"), writer = { Files.writeString(it, "a dump") })
        val dump = directory.resolve("heap-1.hprof")
        dumps.dump(emptyList(), emptyList(), dump)
        val analysis = dumps.analyze(dump)
        awaitAsserted { assertThat(dumps.running()).hasSize(1) }
        val process = dumps.running().single()

        dumps.close()
        assertThat(process.isAlive).isFalse()
        assertThat(dump).doesNotExist()
        assertThat(directory.resolve("heap-1.analysis")).doesNotExist()
        assertThat(failure(analysis)).hasMessageContaining("exit code")
        assertThatThrownBy { dumps.dump(emptyList(), emptyList(), directory.resolve("heap-2.hprof")) }
            .isInstanceOf(HeapDumps.Refused::class.java)
            .hasMessageContaining("shutting down")
    }

    @Test
    fun `a dump is refused where it has not the room that the heap may take, and writes nothing`() {
        val dumps = HeapDumps(writer = { Files.writeString(it, "a dump") }, space = { 0L })
        val dump = directory.resolve("heap-1.hprof")
        assertThatThrownBy { dumps.dump(emptyList(), emptyList(), dump) }
            .isInstanceOf(HeapDumps.Refused::class.java)
            .hasMessageContaining("Not enough free space")
        assertThat(dump).doesNotExist()
    }

    @Test
    fun `an analysis gets a heap sized to its dump, and is refused where the machine is too small for it`() {
        val dump = dumpFile()
        val command = HeapDumps.analyzerCommand(dump, directory.resolve("heap-1.analysis"))
        assertThat(command).contains("-Xmx${HeapDumps.analysisHeap(Files.size(dump)) shr 20}m", HprofAnalyzer.UNTIL_INPUT_ENDS)

        val failure = failure(HeapDumps(memory = { 1L shl 20 }).analyze(dump))
        assertThat(failure).isInstanceOf(HeapDumps.Refused::class.java).hasMessageContaining("needs about")
    }

    @Test
    fun `a dump while another is taken is refused, a walk is not, and closing ends the first and refuses the next`() {
        val dumps = HeapDumps(AnalyzerStub.command("block"), writer = { Files.writeString(it, "a dump") })
        val reports = HeapReports(MockAdapter(), { emptyList() }, emptyList(), directory, dumps)
        val first = reports.report(dump = true)
        awaitAsserted { assertThat(dumps.running()).hasSize(1) }

        assertThat(failure(reports.report(dump = true)))
            .isInstanceOf(ResponseErrorException::class.java)
            .hasMessageContaining("already")
        val walked = reports.report().awaited()
        assertThat(Path.of(walked.path)).exists()

        reports.close()
        // the request ends with its walk, and says why it has no analysis
        val ended = first.awaited()
        assertThat(ended.dump).contains("the dump was deleted")
        assertThat(Files.readString(Path.of(ended.path))).contains("The dump's analysis failed:", "exit code")
        assertThat(Files.list(directory).use { files -> files.map { it.fileName.toString() }.toList() })
            .noneMatch { it.endsWith(".hprof") || it.endsWith(".analysis") }
        assertThat(failure(reports.report())).isInstanceOf(ResponseErrorException::class.java).hasMessageContaining("shutting down")
    }

    @Test
    fun `requests asked for in the same millisecond get files of their own`() {
        val now = Instant.parse("2026-11-30T12:00:00Z")
        val reports = HeapReports(MockAdapter(), { emptyList() }, emptyList(), directory, clock = { now })
        val paths = List(2) { Path.of(reports.report().awaited().path) }
        assertThat(paths).doesNotHaveDuplicates().allMatch(Files::isRegularFile)
    }

    private fun dumpFile(): Path = Files.writeString(directory.resolve("heap-1.hprof"), "a dump")

    /** Why [future] failed, as it does here, unwrapped. */
    private fun failure(future: CompletableFuture<*>): Throwable {
        val thrown = runCatching { future.awaited() }.exceptionOrNull()
        assertThat(thrown).describedAs("the future failed").isNotNull()
        return unwrapped(thrown!!)
    }

    private tailrec fun unwrapped(failure: Throwable): Throwable {
        val cause = failure.cause
        return if ((failure is CompletionException || failure is ExecutionException) && cause != null) unwrapped(cause) else failure
    }
}
