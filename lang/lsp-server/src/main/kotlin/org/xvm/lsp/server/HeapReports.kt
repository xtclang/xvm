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

/**
 * `xtc/heapReport`: a walk of what the server's caches hold ([HeapWalk]), which the server logs and writes to a file of
 * its own in its log directory, whose path the response gives. The compiler's adapter runs the walk on its worker, one
 * at a time with its compiles, so that no compile changes what the walk reads; another adapter, on a pooled thread.
 */
internal class HeapReports(
    private val adapter: Adapter,
    /** The server's own roots, its documents and the rest of its services, which follow the adapter's. */
    private val serverRoots: () -> List<HeapRoot>,
    /** The services that own the roots, which the walk enters only where a root names one. */
    private val boundaries: List<Any>,
    private val directory: Path,
) {
    /** The report, logged and written to its file. */
    fun report(): CompletableFuture<HeapReportResponse> {
        val started = Instant.now()
        return walk(started).thenApply { write(it, started) }
    }

    /** The report of a walk asked for at [started]. */
    fun walk(started: Instant = Instant.now()): CompletableFuture<HeapReport> {
        val xdk = adapter as? XdkAdapter
        val walk = {
            HeapWalk(boundaries).walk(xdk?.heapRoots().orEmpty() + serverRoots(), notes(started, xdk != null))
        }
        return xdk?.onCompilerWorker("heap-report", walk) ?: CompletableFuture.supplyAsync(walk)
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

    /** Logs [report] and writes it to a new file, named by when it was asked for. */
    private fun write(
        report: HeapReport,
        started: Instant,
    ): HeapReportResponse {
        val text = report.text()
        val file = Files.createDirectories(directory).resolve("$PREFIX${STAMP.format(started)}.txt")
        Files.writeString(file, text, CREATE_NEW, WRITE)
        logger.info("xtc/heapReport: {}\n{}", file, text)
        return HeapReportResponse(file.toString(), report.summary)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(HeapReports::class.java)

        /** The start of a report's file name, which the log directory's cleanup recognizes ([org.xvm.lsp.util.ServerLogs]). */
        private const val PREFIX = "heap-report-"
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC)
    }
}
