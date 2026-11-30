package org.xvm.lsp.server

import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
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
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.DurationUnit.SECONDS

/**
 * `xtc/heapReport`: a walk of what the server's caches hold ([HeapWalk]), which the server logs and writes to a file of
 * its own in its log directory, whose path the response gives. The compiler's adapter runs the walk on its worker, one
 * at a time with its compiles, so that no compile changes what the walk reads; another adapter, on a pooled thread.
 *
 * Asked to, it also dumps the heap and has the dump analyzed in a JVM of its own ([HeapDumps]), which takes a full
 * collection, a dump of the heap's live objects and its parse: heavy, and so opt-in, and one at a time: another request
 * for a dump while one is taken is refused. The dump is taken at once rather than between compiles, as a dump during a
 * build shows what the build holds at its peak; the walk follows it, so that the walk's own table is not in the dump.
 * The dump is deleted once analyzed, unless the request keeps it. Once closed, as the server is, it refuses requests,
 * and ends the analysis that runs and deletes its files.
 */
internal class HeapReports(
    private val adapter: Adapter,
    /** The server's own roots, its documents and the rest of its services, which follow the adapter's. */
    private val serverRoots: () -> List<HeapRoot>,
    /** The services that own the roots, which the walk enters only where a root names one. */
    private val boundaries: List<Any>,
    private val directory: Path,
    private val dumps: HeapDumps = HeapDumps(),
    private val clock: () -> Instant = Instant::now,
) : AutoCloseable {
    private val lock = Any()

    /** Under [lock]: whether [close] was called, after which requests are refused. */
    private var closed = false

    /** Under [lock]: whether a dump is being taken and analyzed, which another request for one may not overlap. */
    private var dumping = false

    /** Numbers the files of the requests asked for in the same millisecond apart. */
    private val requests = AtomicLong()

    /**
     * The report, logged and written to its file; with [dump], the heap's dump and its analysis too. Refused with a
     * [ResponseErrorException] once closed, for a dump while another is taken, and when the dump has not the room.
     */
    fun report(
        dump: Boolean = false,
        keepDump: Boolean = false,
    ): CompletableFuture<HeapReportResponse> {
        val started = clock()
        val name = "${STAMP.format(started)}-${requests.incrementAndGet()}"
        val refusal = admit(dump)
        return when {
            refusal != null -> refused(refusal)
            dump -> dumped(started, name, keepDump)
            else -> walk(started).thenApply { write(it.text(), it.summary, name) }
        }
    }

    /** Why a request is refused, if it is: once closed, or for a dump while another is taken; else a dump's is begun. */
    private fun admit(dump: Boolean): String? =
        synchronized(lock) {
            when {
                closed -> "The language server is shutting down"

                dump && dumping -> "A heap dump is being taken and analyzed already; ask again once its report is written"

                dump -> {
                    dumping = true
                    null
                }

                else -> null
            }
        }

    /** The report with a dump, asked for at [started], whose files are named [name]. */
    private fun dumped(
        started: Instant,
        name: String,
        keepDump: Boolean,
    ): CompletableFuture<HeapReportResponse> {
        val file = directory.resolve("heap-$name.hprof")
        val dumped = CompletableFuture.supplyAsync { takeDump(file) }
        val analyzed =
            dumped.thenCompose { taken ->
                val begun = System.nanoTime()
                dumps
                    .analyze(file)
                    .handle { text, failure ->
                        taken.copy(parse = (System.nanoTime() - begun).nanoseconds) to
                            (text ?: "\nThe dump's analysis failed: ${reason(failure)}\n")
                    }
            }
        return dumped
            .thenCompose { walk(started) }
            .thenCombine(analyzed) { report, (taken, analysis) ->
                val note = taken.note(file.takeIf { keepDump })
                write(report.text() + "\n" + taken.header(file) + note + "\n" + analysis, report.summary, name)
                    .copy(dump = note, dumpPath = file.takeIf { keepDump }?.toString())
            }.whenComplete { response, _ ->
                dumps.release(file, keep = response != null && keepDump)
                synchronized(lock) { dumping = false }
            }.exceptionallyCompose { failure ->
                val cause = unwrapped(failure)
                CompletableFuture.failedFuture(if (cause is HeapDumps.Refused) refusal(cause.message.orEmpty()) else cause)
            }
    }

    /** Refuses requests from now on, and ends the analysis that runs and deletes its files. */
    override fun close() {
        synchronized(lock) { closed = true }
        dumps.close()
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
    private fun takeDump(file: Path): Dumped {
        Files.createDirectories(directory)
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

    /** Logs [text] and writes it to a new file, named [name] after when it was asked for and its number. */
    private fun write(
        text: String,
        summary: String,
        name: String,
    ): HeapReportResponse {
        val file = Files.createDirectories(directory).resolve("$PREFIX$name.txt")
        Files.writeString(file, text, CREATE_NEW, WRITE)
        logger.info("xtc/heapReport: {}\n{}", file, text)
        return HeapReportResponse(file.toString(), summary)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(HeapReports::class.java)

        private fun refusal(message: String) = ResponseErrorException(ResponseError(ResponseErrorCode.RequestFailed, message, null))

        private fun <T> refused(message: String): CompletableFuture<T> = CompletableFuture.failedFuture(refusal(message))

        private fun unwrapped(failure: Throwable): Throwable =
            if (failure is CompletionException || failure is ExecutionException) failure.cause ?: failure else failure

        /** Why [failure] happened, as a report says it: its message, or its kind where it has none. */
        private fun reason(failure: Throwable): String = unwrapped(failure).let { it.message ?: it.javaClass.simpleName }

        /** The start of a report's file name, which the log directory's cleanup recognizes, as a dump's ([org.xvm.lsp.util.ServerLogs]). */
        private const val PREFIX = "heap-report-"
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC)
    }
}
