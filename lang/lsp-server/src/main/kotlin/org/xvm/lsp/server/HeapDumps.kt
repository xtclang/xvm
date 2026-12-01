package org.xvm.lsp.server

import com.sun.management.HotSpotDiagnosticMXBean
import org.slf4j.LoggerFactory
import org.xvm.lsp.heap.HeapDumpRoots
import org.xvm.lsp.heap.HeapReport
import org.xvm.lsp.heap.HeapRoot
import org.xvm.lsp.heap.HprofAnalyzer
import java.io.IOException
import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import com.sun.management.OperatingSystemMXBean as Machine

/**
 * The heap dumps that `xtc/heapReport` takes when asked to: the server's live objects, which takes a full collection,
 * dumped with the report's roots ([HeapDumpRoots]), and analyzed by [HprofAnalyzer] in a JVM of its own, never in the
 * server's, as parsing a dump of hundreds of megabytes takes several times as much heap.
 *
 * It owns the dumps' files and the analyses' processes until each is released: [close], which the server's close calls,
 * and the JVM's exit, through a shutdown hook, end the processes and delete the files. An analysis also ends when its
 * input does, as when the server is killed ([HprofAnalyzer]), and a closed session's cleanup deletes its dumps.
 */
internal class HeapDumps(
    /** The command line that analyzes the dump into the report's file; [analyzerCommand] sizes its heap to the dump. */
    private val command: (dump: Path, report: Path) -> List<String> = ::analyzerCommand,
    /** How long the analysis may take before it is ended: a last resort, so that no request waits forever. */
    private val limit: Duration = ANALYSIS_LIMIT,
    /** Writes the heap's live objects to a new file. */
    private val writer: (Path) -> Unit = ::dumpHeap,
    /** The usable space of the file store of a directory. */
    private val space: (Path) -> Long = { Files.getFileStore(it).usableSpace },
    /** The heap in use, garbage included, which bounds what a dump of the live objects takes. */
    private val heapInUse: () -> Long = { ManagementFactory.getMemoryMXBean().heapMemoryUsage.used },
    /** The machine's memory, which an analysis' heap must fit in. */
    private val memory: () -> Long = { ManagementFactory.getPlatformMXBean(Machine::class.java).totalMemorySize },
) : AutoCloseable {
    /** Why a dump or its analysis is not taken: what the request's answer says. */
    class Refused(
        message: String,
    ) : IllegalStateException(message)

    private val lock = Any()

    /** Under [lock]: whether [close] was called, after which nothing starts. */
    private var closed = false

    /** Under [lock]: the dumps' files and the analyses' files that are not released yet. */
    private val files = linkedSetOf<Path>()

    /** Under [lock]: the analyses that run. */
    private val processes = linkedSetOf<Process>()

    /** Under [lock]: the hook that cleans up at the JVM's exit, once something is owned. */
    private var hook: Thread? = null

    /** The analyses that run now, for tests. */
    internal fun running(): List<Process> = synchronized(lock) { processes.toList() }

    /**
     * Dumps the heap's live objects to [file], a new `.hprof` file, holding [roots] and [boundaries] in the dump for
     * the analysis to find; returns its size in bytes. Refused when the file's store has not the room that the heap in
     * use may take, or after [close]. The file is this object's until [release].
     */
    fun dump(
        roots: List<HeapRoot>,
        boundaries: List<Any>,
        file: Path,
    ): Long {
        val needed = heapInUse() / 2 * 3 + MARGIN
        val free = space(file.parent)
        if (free < needed) {
            throw Refused(
                "Not enough free space for a heap dump in ${file.parent}: ${HeapReport.size(free)} free, and a dump of this heap may " +
                    "take ${HeapReport.size(needed)}",
            )
        }
        own { files.add(file) }
        val held = HeapDumpRoots(roots, boundaries)
        writer(file)
        // the dump has the roots only while something holds them, which nothing else does
        Reference.reachabilityFence(held)
        return Files.size(file)
    }

    /**
     * The analysis of [dump], as its JVM writes it, once that JVM ends. It fails when the JVM fails or takes longer than
     * the limit, which ends it, and is refused when the machine has not the memory that it needs. Its scratch file is
     * deleted whatever the outcome, once its JVM has ended.
     */
    fun analyze(dump: Path): CompletableFuture<String> {
        val needed = analysisHeap(Files.size(dump))
        val machine = memory()
        if (needed > machine / 2) {
            return CompletableFuture.failedFuture(
                Refused(
                    "The analysis of a dump of ${HeapReport.size(Files.size(dump))} needs about ${HeapReport.size(needed)} of heap, " +
                        "more than half of this machine's ${HeapReport.size(machine)}",
                ),
            )
        }
        val report = dump.resolveSibling(dump.fileName.toString().removeSuffix(".hprof") + ".analysis")
        val process =
            own {
                files.add(report)
                ProcessBuilder(command(dump, report)).redirectErrorStream(true).start().also { processes.add(it) }
            }
        Thread
            .ofPlatform()
            .name("xtc-heap-analysis-${process.pid()}")
            .daemon(true)
            .start { process.inputStream.bufferedReader().useLines { lines -> lines.forEach { logger.info("heap analysis: {}", it) } } }
        val analyzed = CompletableFuture<String>()
        process
            .onExit()
            .orTimeout(limit.inWholeMilliseconds, TimeUnit.MILLISECONDS)
            .whenComplete { ended, failure ->
                val outcome = runCatching { outcome(ended, failure, report) }
                // a process that is ended, which on Windows ends some time after, may hold the file still
                process.destroyForcibly()
                process.onExit().whenComplete { _, _ ->
                    synchronized(lock) { processes.remove(process) }
                    release(report, keep = false)
                    outcome.fold(analyzed::complete, analyzed::completeExceptionally)
                }
            }
        return analyzed
    }

    /** What an analysis' end means: its report's text, or why there is none. */
    private fun outcome(
        ended: Process?,
        failure: Throwable?,
        report: Path,
    ): String {
        if (failure is TimeoutException) throw IllegalStateException("The heap dump's analysis took longer than $limit, and was ended")
        if (failure != null) throw failure
        val code = checkNotNull(ended).exitValue()
        check(code == 0) { "The heap dump's analysis ended with exit code $code; see the server log" }
        return Files.readString(report)
    }

    /** Lets go of [file], which is deleted unless [keep]; a failure to delete it is logged, as it fails no report. */
    fun release(
        file: Path,
        keep: Boolean,
    ) {
        synchronized(lock) { files.remove(file) }
        if (!keep) delete(file)
    }

    /** Ends the analyses that run, waits for each to end, and deletes the files that are not released. */
    override fun close() {
        val (ending, owned) =
            synchronized(lock) {
                closed = true
                hook?.let(::removeHook)
                hook = null
                processes.toList() to files.toList()
            }
        ending.forEach { it.destroyForcibly() }
        ending.forEach { it.onExit().completeOnTimeout(it, CLOSE_WAIT.inWholeMilliseconds, TimeUnit.MILLISECONDS).join() }
        owned.forEach(::delete)
    }

    /** Takes what [take] adds, under the lock, unless closed, with the hook that cleans it up at the JVM's exit. */
    private fun <T> own(take: () -> T): T =
        synchronized(lock) {
            if (closed) throw Refused("The language server is shutting down")
            if (hook == null) {
                hook = Thread(::close, "xtc-heap-dump-cleanup").also { Runtime.getRuntime().addShutdownHook(it) }
            }
            take()
        }

    private fun removeHook(hook: Thread) {
        try {
            Runtime.getRuntime().removeShutdownHook(hook)
        } catch (_: IllegalStateException) {
            // the JVM is exiting: the hook is what runs this
        }
    }

    private fun delete(file: Path) {
        try {
            Files.deleteIfExists(file)
        } catch (failure: IOException) {
            logger.warn("heap dump: cannot delete {}", file, failure)
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(HeapDumps::class.java)

        /** Far more than a dump of a few gigabytes takes to parse. */
        private val ANALYSIS_LIMIT = 30.minutes

        /** How long [close] waits for an ended analysis to be gone, before it deletes its files. */
        private val CLOSE_WAIT = 10.seconds

        /** Room beyond what a dump takes, so that a dump does not fill the disk. */
        private const val MARGIN = 256L shl 20

        /** About what the analysis takes for each byte of the dump: arrays for each object and each reference. */
        private const val HEAP_PER_DUMP_BYTE = 3L

        private const val MEGABYTE = 1L shl 20

        /** What an analysis' JVM takes beside its arrays. */
        private const val BASE_HEAP = 256L shl 20

        /** The heap that the analysis of a dump of [bytes] is given. */
        fun analysisHeap(bytes: Long): Long = bytes * HEAP_PER_DUMP_BYTE + BASE_HEAP

        /**
         * The analysis runs from the server's own classpath, on the same Java runtime, as the execution worker does, with
         * a heap sized to the dump, and ends when its input does, as when the server is gone.
         */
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
                "-Xmx${analysisHeap(Files.size(dump)) / MEGABYTE}m",
                "-cp",
                System.getProperty("java.class.path"),
                HprofAnalyzer::class.java.name,
                HprofAnalyzer.UNTIL_INPUT_ENDS,
                dump.toString(),
                report.toString(),
            )

        private fun dumpHeap(file: Path) =
            ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean::class.java).dumpHeap(file.toString(), true)
    }
}
