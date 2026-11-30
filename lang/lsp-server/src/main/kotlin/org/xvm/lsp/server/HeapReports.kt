package org.xvm.lsp.server

import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.heap.HeapReport
import org.xvm.lsp.heap.HeapRoot
import org.xvm.lsp.heap.HeapWalk
import org.xvm.lsp.protocol.HeapReportResponse
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CompletableFuture
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.DurationUnit.SECONDS

/**
 * `xtc/heapReport`: a walk of what the server's caches hold ([HeapWalk]), which the server logs and writes to a file of
 * its own in its log directory, whose path the response gives. The compiler's adapter runs the walk on its worker, one
 * at a time with its compiles, so that no compile changes what the walk reads; another adapter, on a pooled thread.
 *
 * Asked to, it also dumps the heap and has the dump analyzed in a JVM of its own ([HeapDumps]), which takes a full
 * collection, a dump of the heap's live objects and its parse: heavy, and so opt-in. The dump is taken at once rather
 * than between compiles, as a dump during a build shows what the build holds at its peak; the walk follows it, so that
 * the walk's own table is not in the dump. The dump is deleted once analyzed, unless the request keeps it.
 */
internal class HeapReports(
    private val adapter: Adapter,
    /** The server's own roots, its documents and the rest of its services, which follow the adapter's. */
    private val serverRoots: () -> List<HeapRoot>,
    /** The services that own the roots, which the walk enters only where a root names one. */
    private val boundaries: List<Any>,
    private val directory: Path,
    private val dumps: HeapDumps = HeapDumps(),
) {
    /** The report, logged and written to its file; with [dump], the heap's dump and its analysis too. */
    fun report(
        dump: Boolean = false,
        keepDump: Boolean = false,
    ): CompletableFuture<HeapReportResponse> {
        val started = Instant.now()
        if (!dump) return walk(started).thenApply { write(it.text(), it.summary, started) }
        val file = Files.createDirectories(directory).resolve("heap-${STAMP.format(started)}.hprof")
        val dumped = CompletableFuture.supplyAsync { dump(file) }
        val analyzed =
            dumped.thenCompose { taken ->
                val begun = System.nanoTime()
                dumps
                    .analyze(file)
                    .handle { text, failure ->
                        taken.copy(parse = (System.nanoTime() - begun).nanoseconds) to
                            (text ?: "\nThe dump's analysis failed: ${(failure.cause ?: failure).message}\n")
                    }
            }
        return dumped
            .thenCompose { walk(started) }
            .thenCombine(analyzed) { report, (taken, analysis) ->
                val note = taken.note(file.takeIf { keepDump })
                write(report.text() + "\n" + taken.header(file) + note + "\n" + analysis, report.summary, started)
                    .copy(dump = note, dumpPath = file.takeIf { keepDump }?.toString())
            }.whenComplete { _, _ -> if (!keepDump) Files.deleteIfExists(file) }
    }

    /** The report of a walk asked for at [started]. */
    fun walk(started: Instant = Instant.now()): CompletableFuture<HeapReport> {
        val xdk = adapter as? XdkAdapter
        val walk = {
            HeapWalk(boundaries).walk(xdk?.heapRoots().orEmpty() + serverRoots(), notes(started, xdk != null))
        }
        return xdk?.onCompilerWorker("heap-report", walk) ?: CompletableFuture.supplyAsync(walk)
    }

    /** Dumps the heap to [file] now, with the roots as they are, and says what the compiler was doing. */
    private fun dump(file: Path): Dumped {
        val xdk = adapter as? XdkAdapter
        val working = xdk?.compilerProgressDescription()
        val begun = System.nanoTime()
        val bytes = dumps.dump(xdk?.heapRoots().orEmpty() + serverRoots(), boundaries, file)
        return Dumped(Instant.now(), bytes, (System.nanoTime() - begun).nanoseconds, working, xdk != null)
    }

    /** A dump that was taken: when, its size, how long it and its parse took, and what the compiler was doing. */
    private data class Dumped(
        val taken: Instant,
        val bytes: Long,
        val duration: Duration,
        val working: String?,
        val compiler: Boolean,
        val parse: Duration = Duration.ZERO,
    ) {
        fun header(file: Path): String {
            val compiling =
                when {
                    !compiler -> "this adapter has no compiler"
                    working == null -> "the compiler was idle"
                    else -> "the compiler was at work: $working"
                }
            return "Heap dump ${file.fileName}, taken at $taken, at once rather than between compiles: $compiling.\n"
        }

        /** What the dump took, as the response says it too, and where it is kept, if it is. */
        fun note(kept: Path?): String =
            "It took a full collection and a dump of ${HeapReport.size(bytes)} in ${duration.toString(SECONDS, 1)}, then the " +
                "dump's parse in a JVM of its own in ${parse.toString(SECONDS, 1)}; " +
                "the dump ${kept?.let { "is kept at $it" } ?: "was deleted"}.\n"
    }

    private fun notes(
        started: Instant,
        compiler: Boolean,
    ): List<String> {
        val heap = ManagementFactory.getMemoryMXBean().heapMemoryUsage
        val where = if (compiler) "on the compiler's worker, between compiles" else "on a pooled thread"
        return listOf(
            "Asked for at $started of process ${ProcessHandle.current().pid()}, and walked $where.",
            "The JVM's heap as the walk started: ${HeapReport.size(heap.used)} in use, garbage included, of " +
                "${HeapReport.size(heap.committed)} committed and ${HeapReport.size(heap.max)} at most.",
        )
    }

    /** Logs [text] and writes it to a new file, named by when it was asked for. */
    private fun write(
        text: String,
        summary: String,
        started: Instant,
    ): HeapReportResponse {
        val file = Files.createDirectories(directory).resolve("$PREFIX${STAMP.format(started)}.txt")
        Files.writeString(file, text, CREATE_NEW, WRITE)
        logger.info("xtc/heapReport: {}\n{}", file, text)
        return HeapReportResponse(file.toString(), summary)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(HeapReports::class.java)

        /** The start of a report's file name, which the log directory's cleanup recognizes, as a dump's ([org.xvm.lsp.util.ServerLogs]). */
        private const val PREFIX = "heap-report-"
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC)
    }
}
