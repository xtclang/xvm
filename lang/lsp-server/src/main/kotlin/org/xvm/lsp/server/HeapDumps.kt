package org.xvm.lsp.server

import com.sun.management.HotSpotDiagnosticMXBean
import org.slf4j.LoggerFactory
import org.xvm.lsp.heap.HeapDumpRoots
import org.xvm.lsp.heap.HeapRoot
import org.xvm.lsp.heap.HprofAnalyzer
import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The heap dump that `xtc/heapReport` takes when asked to: the server's live objects, which takes a full collection,
 * dumped with the report's roots ([HeapDumpRoots]), and analyzed by [HprofAnalyzer] in a JVM of its own, never in the
 * server's, as parsing a dump of hundreds of megabytes takes about as much heap again.
 */
internal class HeapDumps(
    /** The command line that analyzes the dump into the report's file. */
    private val command: (dump: Path, report: Path) -> List<String> = ::analyzerCommand,
    /** How long the analysis may take before it is ended: a last resort, so that no request waits forever. */
    private val limit: Duration = ANALYSIS_LIMIT,
) {
    /**
     * Dumps the heap's live objects to [file], a new `.hprof` file, holding [roots] and [boundaries] in the dump for the
     * analysis to find; returns its size in bytes.
     */
    fun dump(
        roots: List<HeapRoot>,
        boundaries: List<Any>,
        file: Path,
    ): Long {
        val held = HeapDumpRoots(roots, boundaries)
        ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean::class.java).dumpHeap(file.toString(), true)
        // the dump has the roots only while something holds them, which nothing else does
        Reference.reachabilityFence(held)
        return Files.size(file)
    }

    /** The analysis of [dump], as its JVM writes it, once that JVM ends; it fails when the JVM fails or takes too long. */
    fun analyze(dump: Path): CompletableFuture<String> {
        val report = dump.resolveSibling(dump.fileName.toString().removeSuffix(".hprof") + ".analysis")
        val process = ProcessBuilder(command(dump, report)).redirectErrorStream(true).start()
        Thread
            .ofPlatform()
            .name("xtc-heap-analysis-${process.pid()}")
            .daemon(true)
            .start { process.inputStream.bufferedReader().useLines { lines -> lines.forEach { logger.info("heap analysis: {}", it) } } }
        return process
            .onExit()
            .orTimeout(limit.inWholeMilliseconds, TimeUnit.MILLISECONDS)
            .whenComplete { _, failure -> if (failure != null) process.destroyForcibly() }
            .thenApply { ended ->
                try {
                    val code = ended.exitValue()
                    check(code == 0) { "The heap dump's analysis ended with exit code $code; see the server log" }
                    Files.readString(report)
                } finally {
                    Files.deleteIfExists(report)
                }
            }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(HeapDumps::class.java)

        /** Far more than a dump of a few gigabytes takes to parse. */
        private val ANALYSIS_LIMIT = 30.minutes

        /** The analysis runs from the server's own classpath, on the same Java runtime, as the execution worker does. */
        fun analyzerCommand(
            dump: Path,
            report: Path,
        ): List<String> =
            listOf(
                ProcessHandle
                    .current()
                    .info()
                    .command()
                    .orElse("java"),
                "-cp",
                System.getProperty("java.class.path"),
                HprofAnalyzer::class.java.name,
                dump.toString(),
                report.toString(),
            )
    }
}
