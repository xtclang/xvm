package org.xvm.lsp.mcp

import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestEventParams
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The runs that the tools started, by their IDs: what the language server reports of each to its client, its output, its
 * test events and its exit, goes to its [Run]. A report of a run that no tool started, or has forgotten, is dropped.
 *
 * A program may outlive the call that started it. Its run is kept until a call says that it ended, or until none has
 * asked about it for [IDLE_MINUTES] minutes, which [later] waits for, so that none outlives its client's interest.
 */
internal class Runs(
    private val later: (delay: Duration, action: () -> Unit) -> Unit = ::later,
) {
    private val runs = ConcurrentHashMap<String, Run>()

    /** A new run of [module]; [heard] gets each of its test events as it comes. */
    fun start(
        module: String,
        heard: (TestEvent) -> Unit = {},
    ): Run = Run(module, heard).also { runs[it.id] = it }

    fun output(params: RunOutputParams) {
        runs[params.runId]?.output?.append(params.text)
    }

    fun tested(params: TestEventParams) {
        params.event?.let { runs[params.runId]?.tested(it) }
    }

    fun exited(params: RunExitedParams) {
        runs[params.runId]?.exit?.complete(params)
    }

    /** The run that a tool started as [id]; a tool error when there is none. */
    fun find(id: String): Run = runs[id] ?: throw forgotten(id)

    private fun forgotten(id: String) =
        ToolError(
            "No run has the ID `$id`: one is forgotten once a call has said that its program ended, or after $IDLE_MINUTES " +
                "minutes without a call.",
        )

    /** Drops [run], whose reports then go nowhere. */
    fun forget(run: Run) {
        runs.remove(run.id)
    }

    /** What [call] answers, a tool's call about [run], which [stop] ends if none comes for [IDLE_MINUTES] minutes after it. */
    fun <T> use(
        run: Run,
        stop: () -> Unit,
        call: () -> T,
    ): T {
        if (!run.callBegins()) throw forgotten(run.id)
        try {
            return call()
        } finally {
            val last = run.callEnds()
            later(IDLE_MINUTES.minutes) {
                if (run.abandonedSince(last)) {
                    forget(run)
                    stop()
                }
            }
        }
    }

    companion object {
        /** How long a run is kept with no call about it. */
        const val IDLE_MINUTES = 10
    }
}

/**
 * A run of [module] that a tool started: the [id] by which later calls name it, its [output], its test events, and its
 * [exit], which completes once its program has ended.
 */
internal class Run(
    val module: String,
    private val heard: (TestEvent) -> Unit,
) {
    val id: String = UUID.randomUUID().toString()
    val output = Output()
    val exit = CompletableFuture<RunExitedParams>()
    private val events = ConcurrentLinkedQueue<TestEvent>()

    /** The calls about the run that go on now, and the number of those that have ended. */
    private var calls = 0
    private var ended = 0

    /** Whether the run was given up, as no call asked about it for too long. */
    private var abandoned = false

    fun tested(event: TestEvent) {
        events += event
        heard(event)
    }

    /** The test events so far, in the order they came. */
    fun events(): List<TestEvent> = events.toList()

    /** A call about the run begins; false when the run was given up already. */
    @Synchronized
    fun callBegins(): Boolean {
        if (!abandoned) calls++
        return !abandoned
    }

    /** A call about the run ends; answers its number among those that have. */
    @Synchronized
    fun callEnds(): Int {
        calls--
        return ++ended
    }

    /** Whether no call has asked about the run since the one numbered [call] ended, which gives the run up. */
    @Synchronized
    fun abandonedSince(call: Int): Boolean {
        abandoned = abandoned || (calls == 0 && ended == call)
        return abandoned
    }
}

/**
 * A run's output, as an answer shows it: its first [HEAD] characters and its last [TAIL], with how many it leaves out
 * between them, so that a long run keeps no more than that. Its characters count from the run's first, so that a call
 * can read on from where an earlier one stopped ([after]).
 */
internal class Output {
    private val head = StringBuilder()
    private val tail = StringBuilder()
    private var total = 0L

    /** Where the output that no call has read starts. */
    private var read = 0L

    @Synchronized
    fun append(text: String) {
        total += text.length
        val room = (HEAD - head.length).coerceAtLeast(0)
        head.append(text, 0, minOf(room, text.length))
        if (text.length > room) {
            tail.append(text, room, text.length)
            if (tail.length > TAIL) tail.delete(0, tail.length - TAIL)
        }
    }

    /** The output kept, with a line between its head and its tail that says how much it leaves out; empty for none. */
    fun shown(): String = after(0).text

    /**
     * The output kept from the character [offset] on, and where the output ends. Where it leaves some out, a line says how
     * much, and it goes on at the start of the next line, if the rest has one.
     */
    @Synchronized
    fun after(offset: Long): Slice {
        val tailStart = total - tail.length
        val fromHead = if (offset < head.length) head.substring(offset.toInt()) else ""
        val from = maxOf(offset, head.length.toLong())
        val left = tailStart - from
        val fromTail = tail.substring((maxOf(from, tailStart) - tailStart).toInt())
        if (left <= 0) return Slice(fromHead + fromTail, total)
        val lines = fromTail.substringAfter('\n').ifEmpty { fromTail }
        val out = left + fromTail.length - lines.length
        return Slice("$fromHead\n… $out characters left out …\n$lines", total)
    }

    /** The output that no call has read yet, which this one now has. */
    @Synchronized
    fun unread(): String = after(read).also { read = it.end }.text

    /** Output from some character on, as [text], and the character after its last, [end]. */
    data class Slice(
        val text: String,
        val end: Long,
    )

    private companion object {
        const val HEAD = 2_000
        const val TAIL = 4_000
    }
}

/** What this completes with, once it does within [limit], or null when it doesn't. */
internal fun <T> CompletableFuture<T>.within(limit: Duration): T? =
    try {
        get(limit.inWholeMilliseconds.coerceAtLeast(0), MILLISECONDS)
    } catch (_: TimeoutException) {
        null
    }

/** The most seconds that a call may wait for a program. */
internal const val MAX_WAIT = 3600

/** Does [action] once [delay] has passed. */
private fun later(
    delay: Duration,
    action: () -> Unit,
) = CompletableFuture.delayedExecutor(delay.inWholeMilliseconds, MILLISECONDS).execute(action)
