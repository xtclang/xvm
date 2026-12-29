package org.xvm.lsp.adapter.xdk

import org.xvm.lsp.util.ExecutionTrace
import org.xvm.lsp.util.ProgressLabels
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/** Observes the existing worker; no compiler work or future completion runs under this lock. */
internal class CompilerQueueTrace {
    private val queue = queues.incrementAndGet()
    private val lock = Any()
    private val submitted = AtomicLong()
    private val enqueued = AtomicLong()
    private val started = AtomicLong()
    private val jobs = linkedMapOf<Long, Job>()

    /** The module that each running job compiles now, by job ID, which a project query names as it compiles one. */
    private val compiling = ConcurrentHashMap<Long, String>()
    private val readyOrder = linkedSetOf<Long>()

    /** Scheduling phase reported for a compiler request before and during execution. */
    private enum class Phase {
        DEBOUNCING,
        QUEUED,
        RUNNING,
    }

    /** Trace span and current scheduling phase for one request, and when it entered that phase. */
    private data class Job(
        val span: ExecutionTrace.Span,
        val phase: Phase,
        val entered: ComparableTimeMark = TimeSource.Monotonic.markNow(),
    )

    fun task(
        kind: String,
        uri: String,
        result: CompletableFuture<*>,
        action: () -> Unit,
    ): Work = Work(kind, uri, result, action)

    /** Runs a queued operation inside its trace span and completes its associated result future. */
    inner class Work
        internal constructor(
            kind: String,
            uri: String,
            private val result: CompletableFuture<*>,
            private val action: () -> Unit,
        ) : Runnable {
            private val span = ExecutionTrace.span("compiler-queue", kind, uri)

            /** The job's ID, as the trace gives it. */
            val id: Long get() = span.id

            /** Names the [module] that the job compiles now, which its progress shows, or none. */
            fun compiling(module: String?) {
                if (module == null) compiling.remove(span.id) else compiling[span.id] = module
            }

            init {
                synchronized(lock) {
                    submitted.incrementAndGet()
                    jobs[span.id] = Job(span, Phase.DEBOUNCING)
                    log(span, "submitted")
                }
                result.whenComplete { _, failure ->
                    synchronized(lock) {
                        val job = jobs[span.id] ?: return@synchronized
                        if (job.phase != Phase.RUNNING) {
                            jobs.remove(span.id)
                            readyOrder.remove(span.id)
                            log(
                                span,
                                "removed",
                                mapOf(
                                    "outcome" to
                                        if (result.isCancelled) {
                                            "cancelled-before-start"
                                        } else {
                                            "completed-before-start"
                                        },
                                ),
                            )
                        } else if (failure != null) {
                            // Cancellation signals do not prove that cooperative compiler work has
                            // returned.
                            log(span, "cancel-or-failure-signalled")
                        }
                    }
                }
            }

            /** Called at the existing executor submission, after any debounce interval. */
            fun ready(): Work =
                apply {
                    synchronized(lock) {
                        jobs[span.id]?.let { jobs[span.id] = it.copy(phase = Phase.QUEUED, entered = TimeSource.Monotonic.markNow()) }
                        if (span.id in jobs) readyOrder += span.id
                        log(span, "queued", mapOf("enqueueOrder" to enqueued.incrementAndGet()))
                    }
                }

            /** Called when other work preempts this work as it runs, which stops at the compiler's next check for cancellation. */
            fun preempted() {
                synchronized(lock) { log(span, "preempted") }
            }

            /** Called when this work, preempted, is queued again, to run after the work that preempted it. */
            fun requeued(): Work =
                apply {
                    synchronized(lock) {
                        jobs[span.id] = Job(span, Phase.QUEUED)
                        readyOrder += span.id
                        log(span, "requeued", mapOf("enqueueOrder" to enqueued.incrementAndGet()))
                    }
                }

            override fun run() {
                val tracked =
                    synchronized(lock) {
                        val job = jobs[span.id]
                        if (job == null) {
                            false
                        } else {
                            jobs[span.id] = job.copy(phase = Phase.RUNNING, entered = TimeSource.Monotonic.markNow())
                            readyOrder.remove(span.id)
                            log(
                                span,
                                "start",
                                mapOf(
                                    "executionOrder" to started.incrementAndGet(),
                                    "waitMs" to ExecutionTrace.elapsed(span.created),
                                ),
                            )
                            true
                        }
                    }
                // Preserve the original runnable even if cancellation raced with dequeueing it.
                if (!tracked) {
                    action()
                    return
                }
                val begin = TimeSource.Monotonic.markNow()
                try {
                    ExecutionTrace.within(span, action)
                } finally {
                    compiling.remove(span.id)
                    synchronized(lock) {
                        // work that was queued again as it ran ([requeued]) stays a job, to run as one
                        if (jobs[span.id]?.phase == Phase.RUNNING) jobs.remove(span.id)
                        val outcome =
                            when {
                                result.isCancelled -> "cancelled"
                                result.isCompletedExceptionally -> "failed"
                                result.isDone -> "completed"
                                else -> "incomplete"
                            }
                        log(
                            span,
                            "end",
                            mapOf("outcome" to outcome, "runMs" to ExecutionTrace.elapsed(begin)),
                        )
                    }
                }
            }
        }

    /** Copied metadata only; never enters compiler code or waits for the worker. */
    fun snapshot(): Map<String, Any> =
        synchronized(lock) {
            fun Job.label() = "#${this.span.id} ${this.span.operation} ${this.span.uri}"
            val queued = readyOrder.mapNotNull(jobs::get).map { it.label() }
            val waiting = jobs.values.filter { it.phase == Phase.DEBOUNCING }.map { it.label() }
            val running = jobs.values.filter { it.phase == Phase.RUNNING }.map { it.label() }

            fun longest(phase: Phase): Long =
                jobs.values
                    .filter { it.phase == phase }
                    .minOfOrNull(Job::entered)
                    ?.elapsedNow()
                    ?.inWholeMilliseconds ?: 0L
            mapOf(
                "queue" to queue,
                "submittedTotal" to submitted.get(),
                "startedTotal" to started.get(),
                "queueSize" to queued.size,
                "queuedJobs" to queued,
                "debouncingSize" to waiting.size,
                "debouncingJobs" to waiting,
                "runningSize" to running.size,
                "runningJobs" to running,
                // how long, in milliseconds, the job queued longest has waited, and the job running longest has run
                "oldestQueuedMs" to longest(Phase.QUEUED),
                "longestRunningMs" to longest(Phase.RUNNING),
            )
        }

    /**
     * UI text from copied queue metadata only; never inspects an AST or enters compiler locks: each running job, how many
     * jobs run and are queued, and the first job that waits for edits to settle.
     */
    fun progressDescription(): String? {
        val current = synchronized(lock) { jobs.values.toList() }

        fun Job.label(): String {
            val operation =
                when (span.operation) {
                    "compile" -> "compiling"

                    "project-REFERENCES" -> "finding references in"

                    "project-DIAGNOSTICS" -> "checking diagnostics in"

                    "rename-proof", "project-RENAME", "project-RENAME_PROPOSAL", "project-FILE_RENAME" -> "checking rename in"

                    else -> {
                        val kind =
                            span.operation
                                .removePrefix("project-")
                                .removePrefix("cursor-")
                                .replace('_', ' ')
                                .lowercase(Locale.ROOT)
                        "checking $kind in"
                    }
                }
            return "$operation ${ProgressLabels.source(span.uri.orEmpty())}" + (compiling[span.id]?.let { ": compiling $it" } ?: "")
        }
        return buildList {
            val running = current.filter { it.phase == Phase.RUNNING }
            running.forEach { add(it.label()) }
            val queued = current.count { it.phase == Phase.QUEUED }
            if (running.isNotEmpty() || queued > 0) add("jobs: ${running.size} running, $queued queued")
            current.firstOrNull { it.phase == Phase.DEBOUNCING }?.let {
                add("waiting for edits to settle: ${it.label()}")
            }
        }.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private fun log(
        span: ExecutionTrace.Span,
        event: String,
        fields: Map<String, Any?> = emptyMap(),
    ) {
        ExecutionTrace.event(span, event, snapshot() + fields)
    }

    private companion object {
        val queues = AtomicLong()
    }
}
