package org.xvm.lsp.server

import com.sun.management.GarbageCollectionNotificationInfo
import com.sun.management.HotSpotDiagnosticMXBean
import com.sun.management.VMOption
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import org.xvm.lsp.util.inSeconds
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.management.Notification
import javax.management.NotificationEmitter
import javax.management.NotificationListener
import javax.management.openmbean.CompositeData
import kotlin.time.Duration.Companion.nanoseconds
import com.sun.management.OperatingSystemMXBean as ProcessCpu
import com.sun.management.ThreadMXBean as ThreadCpu

/**
 * What the server notices about its own health, for `xtc/languageServiceStatus` and the server log: the heap that the
 * garbage collections leave in use, a compile queue whose jobs wait or run too long, a message whose handler holds up the
 * reader or a request that waits long for its answer ([MessageWatch]), and a thread that spins ([SpinWatch]). Each
 * threshold that the server crosses is logged once, as a warning, and its recovery once, at the same level, and the
 * latest of these lines stay in [events].
 *
 * The JVM tells it of each collection, so nothing polls the heap; the queue and the messages it checks every
 * [QUEUE_CHECK_SECONDS], and the threads' CPU each [ACTIVITY_SECONDS], on a thread of its own, which the reader's
 * messages never wait for.
 */
internal class ServerHealth(
    /** The compile queue's snapshot, as `xtc/languageServiceStatus` reports it; null when there is no compiler. */
    private val queue: () -> Map<String, Any>?,
    /** Called with each warning about the heap, as [HeapReportOffer.warned] offers the user a report with it. */
    heapWarned: (String) -> Unit = {},
    /** The messages that the server has in hand, as [ProtocolTrace] records them. */
    private val messages: InFlightMessages = InFlightMessages(),
    /** Shows the user a warning, as `window/showMessage` does, on the health thread; it must not wait for the reader. */
    show: (String) -> Unit = {},
) : AutoCloseable {
    private val events = HealthEvents()
    private val heap = HeapWatch(events, heapWarned)
    private val jobs = QueueWatch(events)
    private val handling = MessageWatch(events, show)
    private val spinning = SpinWatch(events)
    private val threads = ManagementFactory.getThreadMXBean()
    private val heapPools =
        ManagementFactory
            .getMemoryPoolMXBeans()
            .filter { it.type == MemoryType.HEAP }
            .map { it.name }
            .toSet()
    private val collectors = ManagementFactory.getGarbageCollectorMXBeans()
    private val requests = AtomicLong()
    private val activity = ActivityWatch(sample())
    private val listener = NotificationListener { notification, _ -> collected(notification) }
    private val checks: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor(
            Thread
                .ofPlatform()
                .daemon()
                .name("xtc-health")
                .factory(),
        )

    init {
        collectors.filterIsInstance<NotificationEmitter>().forEach { it.addNotificationListener(listener, null, null) }
        checks.scheduleWithFixedDelay(::checkQueue, QUEUE_CHECK_SECONDS, QUEUE_CHECK_SECONDS, TimeUnit.SECONDS)
        checks.scheduleWithFixedDelay(::checkMessages, QUEUE_CHECK_SECONDS, QUEUE_CHECK_SECONDS, TimeUnit.SECONDS)
        checks.scheduleWithFixedDelay(::checkActivity, ACTIVITY_SECONDS, ACTIVITY_SECONDS, TimeUnit.SECONDS)
    }

    /** The heap's figures for `xtc/languageServiceStatus`, with what the collections have left in use. */
    fun heapStatus(): Map<String, Any?> {
        val usage = ManagementFactory.getMemoryMXBean().heapMemoryUsage
        return mapOf(
            "usedBytes" to usage.used,
            "committedBytes" to usage.committed,
            "maxBytes" to usage.max,
            // the heap's target below its maximum, which only some collectors keep to; null when none is set
            "softMaxBytes" to softMax(),
            "collectors" to collectors.map { it.name },
            "collections" to collectors.sumOf { it.collectionCount.coerceAtLeast(0) },
            "collectionMillis" to collectors.sumOf { it.collectionTime.coerceAtLeast(0) },
        ) + heap.status()
    }

    /** The latest lines the server logged about its health, oldest first. */
    fun events(): List<Map<String, Any>> = events.recent()

    /** The latest minute in which the server worked, as its activity line logged it; null before one has. */
    fun activity(): Map<String, Any>? = activity.latest()

    /** Counts a request that the server answered, for its activity lines. */
    fun answered() {
        requests.incrementAndGet()
    }

    override fun close() {
        val _ = runCatching { activity.session(sample(), heap.peak(), maxHeap()) }
        checks.shutdownNow()
        collectors.filterIsInstance<NotificationEmitter>().forEach { val _ = runCatching { it.removeNotificationListener(listener) } }
    }

    private fun collected(notification: Notification) {
        if (notification.type != GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION) return
        val info = GarbageCollectionNotificationInfo.from(notification.userData as CompositeData).gcInfo
        val after =
            info.memoryUsageAfterGc
                .filterKeys(heapPools::contains)
                .values
                .sumOf { it.used }
        // ZGC's pauses report no usage; only its cycles do
        if (after > 0) heap.collected(System.currentTimeMillis(), after, ManagementFactory.getMemoryMXBean().heapMemoryUsage.max)
    }

    private fun checkActivity() {
        val _ = runCatching { activity.window(sample(), heap.range(), maxHeap()) }
        runCatching {
            spinning.window(System.currentTimeMillis(), threadSamples(), ::threadStack, ::readerNote, runningJobs())
        }.onFailure { logger.warn("Could not check the threads' CPU", it) }
    }

    private fun checkMessages() {
        runCatching {
            handling.check(
                System.currentTimeMillis(),
                messages.clock(),
                messages.reading(),
                messages.outstanding(),
                queue()?.let(::queueNote),
            )
        }.onFailure { logger.warn("Could not check the messages in hand", it) }
    }

    /** Each platform thread's name and CPU time; none where the JVM does not measure them. */
    private fun threadSamples(): Map<Long, SpinWatch.Sample> {
        if (!threads.isThreadCpuTimeSupported || !threads.isThreadCpuTimeEnabled) return emptyMap()
        val ids = threads.allThreadIds
        val cpu = (threads as? ThreadCpu)?.getThreadCpuTime(ids) ?: LongArray(ids.size) { threads.getThreadCpuTime(ids[it]) }
        val infos = threads.getThreadInfo(ids, 0)
        return ids.indices
            .filter { cpu[it] >= 0 && infos[it] != null }
            .associate { ids[it] to SpinWatch.Sample(infos[it].threadName, cpu[it]) }
    }

    private fun threadStack(id: Long): Array<StackTraceElement> = threads.getThreadInfo(id, STACK_DEPTH)?.stackTrace ?: emptyArray()

    /** What the reader handles now, with its own frames, as the warning of a carrier of virtual threads gives it. */
    private fun readerNote(): String? =
        messages.reading()?.takeIf { it.dispatched == InFlightMessages.UNFINISHED }?.let { message ->
            val frames = serverFrames(message.thread.stackTrace)
            "the server's reader has handled ${MessageWatch.subject(message)} for " +
                "${duration((messages.clock() - message.received) / 1_000_000)}" +
                (if (frames.isEmpty()) "" else ", in $frames")
        }

    /** The compile queue's running jobs, by their labels. */
    private fun runningJobs(): List<String> = (queue()?.get("runningJobs") as? List<*>)?.map(Any?::toString).orEmpty()

    /** What the compile queue does, for a request that waits: its running job and how many are queued; null when idle. */
    private fun queueNote(snapshot: Map<String, Any>): String? {
        val running = (snapshot["runningJobs"] as? List<*>)?.map(Any?::toString).orEmpty()
        val queued = (snapshot["queueSize"] as? Int) ?: 0
        if (running.isEmpty() && queued == 0) return null
        return "${running.size} running${running.firstOrNull()?.let { ", $it" } ?: ""}, and $queued queued"
    }

    private fun sample() =
        ActivityWatch.Sample(
            System.currentTimeMillis(),
            (ManagementFactory.getOperatingSystemMXBean() as? ProcessCpu)?.processCpuTime?.coerceAtLeast(0) ?: 0,
            collectors.sumOf { it.collectionCount.coerceAtLeast(0) },
            collectors.sumOf { it.collectionTime.coerceAtLeast(0) },
            requests.get(),
        )

    private fun maxHeap() = ManagementFactory.getMemoryMXBean().heapMemoryUsage.max

    private fun checkQueue() {
        runCatching {
            val snapshot = queue() ?: return
            jobs.check(
                System.currentTimeMillis(),
                (snapshot["queuedJobs"] as? List<*>)?.map(Any?::toString).orEmpty(),
                (snapshot["oldestQueuedMs"] as? Long) ?: 0,
                (snapshot["longestRunningMs"] as? Long) ?: 0,
                (snapshot["runningJobs"] as? List<*>)?.map(Any?::toString).orEmpty(),
            )
        }.onFailure { logger.warn("Could not check the compile queue's health", it) }
    }

    private fun softMax(): Long? =
        runCatching {
            ManagementFactory
                .getPlatformMXBean(HotSpotDiagnosticMXBean::class.java)
                .getVMOption("SoftMaxHeapSize")
                .takeIf { it.origin != VMOption.Origin.DEFAULT && it.origin != VMOption.Origin.ERGONOMIC }
                ?.value
                ?.toLong()
        }.getOrNull()

    companion object {
        /** How often the compile queue is checked. */
        const val QUEUE_CHECK_SECONDS = 5L

        /** How often the server logs what it did, if it worked, and checks its threads' CPU; see [ActivityWatch], [SpinWatch]. */
        const val ACTIVITY_SECONDS = 60L

        /** How many frames of a spinning thread's stack are read, of which the server's own top frames are named. */
        private const val STACK_DEPTH = 64

        private val logger = LoggerFactory.getLogger(ServerHealth::class.java)
    }
}

/**
 * The latest [CAPACITY] lines that the server logged about its health, which [warn] and [recovered] log too. Both log at
 * WARN: the line that says a problem is over goes wherever the warning went, as the editors' consoles, which show WARN
 * and above.
 */
internal class HealthEvents(
    private val log: (warning: Boolean, text: String) -> Unit = { _, text -> logger.warn(text) },
) {
    private val recent = ArrayDeque<Map<String, Any>>()

    fun warn(
        at: Long,
        text: String,
    ) = add(at, "warning", text)

    fun recovered(
        at: Long,
        text: String,
    ) = add(at, "recovered", text)

    @Synchronized
    fun recent(): List<Map<String, Any>> = recent.toList()

    @Synchronized
    private fun add(
        at: Long,
        kind: String,
        text: String,
    ) {
        log(kind == "warning", text)
        recent.addLast(mapOf("at" to Instant.ofEpochMilli(at).toString(), "kind" to kind, "text" to text))
        while (recent.size > CAPACITY) recent.removeFirst()
    }

    private companion object {
        const val CAPACITY = 20
        val logger: Logger = LoggerFactory.getLogger(ServerHealth::class.java)
    }
}

/**
 * The heap that the collections leave in use, of which the lowest in the last [WINDOW_MILLIS] estimates the live data:
 * one collection's figure also counts garbage that a later one frees, G1's young collections the old garbage up to its
 * next marking, by up to several times the live data. It warns once when that estimate reaches a share of the maximum
 * in [SHARES], and once more on each higher one, and says once that it is back when it falls [RECOVERY] points below
 * the share it reached; and it warns when the estimate has doubled, by at least [GROWTH_BYTES], since the last warning
 * about growth, or since the server started.
 */
internal class HeapWatch(
    private val events: HealthEvents,
    /** Called with each warning, not with a recovery, after it is logged. */
    private val warned: (String) -> Unit = {},
) {
    private val window = ArrayDeque<Pair<Long, Long>>()
    private var share = 0
    private var last = 0L
    private var peak = 0L
    private var grownFrom = 0L

    /** Called after each collection, at [at] milliseconds, with the heap it left in use and the heap's maximum. */
    @Synchronized
    fun collected(
        at: Long,
        after: Long,
        max: Long,
    ) {
        last = after
        peak = maxOf(peak, after)
        window.addLast(at to after)
        while (window.first().first < at - WINDOW_MILLIS) window.removeFirst()
        val live = window.minOf { it.second }
        val percent = (live * 100 / max).toInt()
        val reached = SHARES.lastOrNull { percent >= it } ?: 0
        if (reached > share) {
            share = reached
            warn(at, "The heap the garbage collections leave in use is at $percent% of its maximum: ${mb(live)} of ${mb(max)}")
        } else if (share > 0 && percent < share - RECOVERY) {
            events.recovered(at, "The heap the garbage collections leave in use is back at $percent% of its maximum, below $share%")
            share = SHARES.lastOrNull { percent >= it } ?: 0
        }
        if (grownFrom == 0L || live < grownFrom) {
            grownFrom = live
        } else if (live >= 2 * grownFrom && live - grownFrom >= GROWTH_BYTES) {
            warn(at, "The heap the garbage collections leave in use grew from ${mb(grownFrom)} to ${mb(live)}")
            grownFrom = live
        }
    }

    private fun warn(
        at: Long,
        text: String,
    ) {
        events.warn(at, text)
        warned(text)
    }

    /** The lowest and the most that the collections of the last [WINDOW_MILLIS] left in use; null without one. */
    @Synchronized
    fun range(): LongRange? = window.takeIf { it.isNotEmpty() }?.let { it.minOf { e -> e.second }..it.maxOf { e -> e.second } }

    /** The most that a collection has left in use since the server started; null before one. */
    @Synchronized
    fun peak(): Long? = peak.takeIf { window.isNotEmpty() }

    /** What the collections have left in use: after the last, the lowest in the last [WINDOW_MILLIS], and the most. */
    @Synchronized
    fun status(): Map<String, Any?> =
        mapOf(
            "afterLastCollectionBytes" to last.takeIf { window.isNotEmpty() },
            "lowestAfterCollectionBytes" to window.minOfOrNull { it.second },
            "peakAfterCollectionBytes" to peak.takeIf { window.isNotEmpty() },
        )

    companion object {
        const val WINDOW_MILLIS = 60_000L
        val SHARES = listOf(50, 75, 90)
        const val RECOVERY = 10
        const val GROWTH_BYTES = 256L shl 20
    }
}

/**
 * The compile queue's health: it warns once when the queue holds [QUEUED_JOBS] jobs or more, or its oldest job has
 * waited [WAIT_MILLIS], and says once that it has caught up when the queue is empty, how long after, and how far it
 * backed up; and it warns once of each job that runs [RUN_MILLIS] or longer.
 *
 * At DEBUG, the warning is followed by the queue's jobs, and at TRACE, by the jobs again at each check while it is backed
 * up, whenever they changed: the queued ones, oldest first, and the running ones.
 */
internal class QueueWatch(
    private val events: HealthEvents,
    private val detail: (Level, () -> String) -> Unit = { level, text ->
        if (logger.isEnabledForLevel(level)) logger.atLevel(level).log(text())
    },
) {
    /** A backlog that began at [since], with the most jobs queued at a check and the longest that one had waited. */
    private data class Backlog(
        val since: Long,
        val mostQueued: Int,
        val longestWait: Long,
    )

    private var backlog: Backlog? = null
    private var listed: List<String> = emptyList()
    private var longRunning: String? = null

    /**
     * Called at [at] milliseconds with the labels of the queued jobs, oldest first, how long the oldest has waited and
     * the longest running job has run, in milliseconds, and the labels of the running jobs.
     */
    @Synchronized
    fun check(
        at: Long,
        queued: List<String>,
        oldestWait: Long,
        longestRun: Long,
        running: List<String>,
    ) {
        val current = backlog
        when {
            current == null && (queued.size >= QUEUED_JOBS || oldestWait >= WAIT_MILLIS) -> {
                backlog = Backlog(at, queued.size, oldestWait)
                events.warn(
                    at,
                    "The compile queue is backing up: ${queued.size} jobs queued, the oldest for ${oldestWait / 1000} s; " +
                        "running: ${running.firstOrNull() ?: "none"}",
                )
                list(Level.DEBUG, queued, running)
            }

            current != null && queued.isEmpty() -> {
                backlog = null
                listed = emptyList()
                events.recovered(
                    at,
                    "The compile queue has caught up, ${duration(at - current.since)} after it began backing up; " +
                        "it held as many as ${current.mostQueued} jobs, one of them for ${current.longestWait / 1000} s",
                )
            }

            current != null -> {
                backlog =
                    current.copy(mostQueued = maxOf(current.mostQueued, queued.size), longestWait = maxOf(current.longestWait, oldestWait))
                if (queued != listed) list(Level.TRACE, queued, running)
            }
        }
        val first = running.firstOrNull()
        if (first != null && longestRun >= RUN_MILLIS && first != longRunning) {
            longRunning = first
            events.warn(at, "A compile job has run for ${longestRun / 1000} s: $first")
        }
    }

    private fun list(
        level: Level,
        queued: List<String>,
        running: List<String>,
    ) {
        listed = queued
        detail(level) {
            (
                listOf("The compile queue's jobs: ${running.size} running, ${queued.size} queued, oldest first") +
                    running.map { "    running $it" } + queued.map { "    queued  $it" }
            ).joinToString("\n")
        }
    }

    companion object {
        const val QUEUED_JOBS = 10
        const val WAIT_MILLIS = 30_000L
        const val RUN_MILLIS = 120_000L
        private val logger = LoggerFactory.getLogger(ServerHealth::class.java)
    }
}

/**
 * What the server did in each minute in which it worked, and in its whole session, for the server log: the CPU it used,
 * its collections and their time, the range of heap they left in use, and the requests it answered. A minute in which
 * it used less than [BUSY_CPU_NANOS] of CPU logs nothing, so an idle server's log stays quiet; the session's line comes
 * when the server stops.
 */
internal class ActivityWatch(
    private val start: Sample,
    private val log: (String) -> Unit = { logger.info(it) },
) {
    /** The server's totals at [at] milliseconds, of which a line gives the differences. */
    data class Sample(
        val at: Long,
        val cpuNanos: Long,
        val collections: Long,
        val collectionMillis: Long,
        val requests: Long,
    )

    private var last = start
    private var latest: Map<String, Any>? = null

    /** Logs the minute up to [now] if the server worked in it, with the heap that its collections left in use. */
    @Synchronized
    fun window(
        now: Sample,
        heap: LongRange?,
        max: Long,
    ) {
        val previous = last
        last = now
        val cpu = now.cpuNanos - previous.cpuNanos
        if (cpu < BUSY_CPU_NANOS) return
        val seconds = (now.at - previous.at) / 1000
        val share = cpu * 100 / maxOf(1, (now.at - previous.at) * 1_000_000)
        log(
            "activity in the last $seconds s: CPU ${cpu.nanoseconds.inSeconds()} ($share% of a core), " +
                "${now.collections - previous.collections} collections in ${(now.collectionMillis - previous.collectionMillis)} ms, " +
                "heap left in use ${heap?.let { "${mb(it.first)} to ${mb(it.last)}" } ?: "unknown"} of ${mb(max)}, " +
                "${now.requests - previous.requests} requests answered",
        )
        latest =
            mapOf(
                "at" to Instant.ofEpochMilli(now.at).toString(),
                "seconds" to seconds,
                "cpuMillis" to cpu / 1_000_000,
                "collections" to now.collections - previous.collections,
                "collectionMillis" to now.collectionMillis - previous.collectionMillis,
                "requests" to now.requests - previous.requests,
            ) + (heap?.let { mapOf("lowestAfterCollectionBytes" to it.first, "mostAfterCollectionBytes" to it.last) } ?: emptyMap())
    }

    /** Logs the whole session up to [now], with the most heap that a collection left in use. */
    @Synchronized
    fun session(
        now: Sample,
        peak: Long?,
        max: Long,
    ) {
        val minutes = (now.at - start.at) / 60_000
        log(
            "session of ${minutes / 60} h ${minutes % 60} min: CPU ${(now.cpuNanos - start.cpuNanos).nanoseconds.inSeconds()}, " +
                "${now.collections - start.collections} collections in ${(now.collectionMillis - start.collectionMillis) / 1000} s, " +
                "heap left in use at most ${peak?.let(::mb) ?: "unknown"} of ${mb(max)}, " +
                "${now.requests - start.requests} requests answered",
        )
    }

    @Synchronized
    fun latest(): Map<String, Any>? = latest

    companion object {
        /** The CPU in a minute below which the server is idle: under 2% of a core. */
        const val BUSY_CPU_NANOS = 1_000_000_000L
        private val logger = LoggerFactory.getLogger(ServerHealth::class.java)
    }
}

/**
 * A thread that spins: one that has used [SHARE]% of a core or more in each window in which [ServerHealth] samples the
 * threads' CPU, for [SPIN_MILLIS] in a row. It warns once of each, with its top frames of the server's own code, and
 * says once that it no longer does, or has ended.
 *
 * The JVM measures the CPU of platform threads only: a virtual thread's counts for the carrier that it runs on, a
 * platform thread such as `ForkJoinPool-1-worker-1`, whose own stack does not show the virtual thread. For a carrier
 * the warning says so, and adds the message that the reader handles, with its frames, which may be what runs on it.
 */
internal class SpinWatch(
    private val events: HealthEvents,
) {
    /** A platform thread's [name] and the CPU it has used, in nanoseconds. */
    data class Sample(
        val name: String,
        val cpuNanos: Long,
    )

    /** A thread at its last sample, at [at] milliseconds, and since when it has used [SHARE]% of a core, with what CPU then. */
    private data class Seen(
        val sample: Sample,
        val at: Long,
        val hotSince: Long? = null,
        val hotCpu: Long = 0,
        val warned: Boolean = false,
    )

    private var seen: Map<Long, Seen> = emptyMap()

    /**
     * Called at [at] milliseconds with each platform thread's sample by its ID; the [stack] of a thread by its ID, the
     * [reader]'s message, and the compile queue's [running] jobs are read only for a warning.
     */
    @Synchronized
    fun window(
        at: Long,
        samples: Map<Long, Sample>,
        stack: (Long) -> Array<StackTraceElement>,
        reader: () -> String?,
        running: List<String> = emptyList(),
    ) {
        (seen - samples.keys).values.filter { it.warned }.forEach {
            events.recovered(at, "The thread ${it.sample.name} has ended, after ${duration(it.at - (it.hotSince ?: it.at))} spinning")
        }
        seen =
            samples.mapValues { (id, sample) ->
                val previous = seen[id] ?: return@mapValues Seen(sample, at)
                val span = at - previous.at
                val share = if (span <= 0) 0 else (sample.cpuNanos - previous.sample.cpuNanos) * 100 / (span * 1_000_000)
                when {
                    share < SHARE -> {
                        if (previous.warned) {
                            events.recovered(
                                at,
                                "The thread ${sample.name} has used $share% of a core in the last ${span / 1000} s, after " +
                                    "${duration(previous.at - (previous.hotSince ?: previous.at))} spinning",
                            )
                        }
                        Seen(sample, at)
                    }

                    previous.hotSince == null -> {
                        Seen(sample, at, previous.at, previous.sample.cpuNanos)
                    }

                    else -> {
                        val hot = at - previous.hotSince
                        val warn = !previous.warned && hot >= SPIN_MILLIS
                        if (warn) {
                            warn(
                                at,
                                id,
                                sample,
                                hot,
                                (sample.cpuNanos - previous.hotCpu) * 100 / (hot * 1_000_000),
                                stack,
                                reader,
                                running,
                            )
                        }
                        previous.copy(sample = sample, at = at, warned = previous.warned || warn)
                    }
                }
            }
    }

    private fun warn(
        at: Long,
        id: Long,
        sample: Sample,
        hot: Long,
        share: Long,
        stack: (Long) -> Array<StackTraceElement>,
        reader: () -> String?,
        running: List<String>,
    ) {
        val frames = stack(id)
        val carrier = frames.any { it.className == VIRTUAL_THREAD } || CARRIER.matches(sample.name)
        val own = serverFrames(frames)
        val where =
            if (carrier) {
                "it carries virtual threads, and its own stack does not show the one that runs on it; " +
                    (reader()?.let { "$it, which may be what runs on it" } ?: "the server's reader handles no message")
            } else if (own.isEmpty()) {
                "its stack shows none of the server's code"
            } else {
                "it is in $own"
            }
        events.warn(
            at,
            "The thread ${sample.name} has used $share% of a core for ${duration(hot)}; $where" +
                (running.firstOrNull()?.let { "; the compile queue runs $it" } ?: ""),
        )
    }

    companion object {
        /** The share of a core, in percent, at which a thread spins. */
        const val SHARE = 80L

        /** How long a thread uses [SHARE] or more before it is warned of. */
        const val SPIN_MILLIS = 120_000L

        private const val VIRTUAL_THREAD = "java.lang.VirtualThread"

        /** The name of a carrier of virtual threads, as the JDK's default scheduler names its workers. */
        private val CARRIER = Regex("ForkJoinPool-\\d+-worker-\\d+")
    }
}

/** [bytes] in MB, as the health lines give it. */
private fun mb(bytes: Long): String = "${bytes shr 20} MB"

/** [millis] as the health lines give a duration: in seconds under a minute, else in minutes and seconds. */
internal fun duration(millis: Long): String {
    val seconds = millis / 1000
    return if (seconds < 60) "$seconds s" else "${seconds / 60} min ${seconds % 60} s"
}
