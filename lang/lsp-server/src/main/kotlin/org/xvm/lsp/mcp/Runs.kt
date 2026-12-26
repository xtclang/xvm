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
import kotlin.time.TimeSource

/**
 * The runs that the tools started, by their IDs: what the language server reports of each to its client, its output,
 * its test events and its exit, goes to its [Run]. A report of a run that no tool started, or has forgotten, is dropped.
 */
internal class Runs {
    private val runs = ConcurrentHashMap<String, Run>()

    /**
     * A new run of [module], under an ID of its own; [finished] hears each test that finishes, by its `started` and
     * `finished` event.
     */
    fun start(
        module: String,
        finished: (TestEvent, TestEvent) -> Unit = { _, _ -> },
    ): Run = Run(UUID.randomUUID().toString(), module, finished).also { runs[it.id] = it }

    /** The run [id], if a tool started it and hasn't forgotten it. */
    fun find(id: String): Run? = runs[id]

    /** Drops [run], whose reports then go nowhere. */
    fun forget(run: Run) {
        runs.remove(run.id)
    }

    fun output(params: RunOutputParams) {
        runs[params.runId]?.output?.append(params.text)
    }

    fun tested(params: TestEventParams) {
        params.event?.let { runs[params.runId]?.tested(it) }
    }

    fun exited(params: RunExitedParams) {
        runs[params.runId]?.exit?.complete(params)
    }
}

/**
 * A run of [module] that a tool started: its [output], its test events, and its [exit], which completes once it has
 * ended; and, for a run that outlives its call, when a call last asked about it.
 */
internal class Run(
    val id: String,
    val module: String,
    private val finished: (TestEvent, TestEvent) -> Unit,
) {
    val output = Output()
    val exit = CompletableFuture<RunExitedParams>()
    private val events = ConcurrentLinkedQueue<TestEvent>()

    @Volatile
    private var asked = TimeSource.Monotonic.markNow()

    /** The tests and containers that started, by their IDs. */
    private val started = ConcurrentHashMap<String, TestEvent>()

    /** The run's exit, once it comes within [limit]; null if it doesn't. */
    fun exitWithin(limit: Duration): RunExitedParams? =
        try {
            exit.get(limit.inWholeMilliseconds.coerceAtLeast(0), MILLISECONDS)
        } catch (_: TimeoutException) {
            null
        }

    /** The output that no call has read yet, which this one now has. */
    fun unread(): String = output.unread()

    /** A call asks about the run. */
    fun ask() {
        asked = TimeSource.Monotonic.markNow()
    }

    /** How long since a call last asked about the run. */
    fun unasked(): Duration = asked.elapsedNow()

    /** The test events so far, in the order they came. */
    fun events(): List<TestEvent> = events.toList()

    fun tested(event: TestEvent) {
        events += event
        if (event.event == TestEvent.STARTED) event.id?.let { started[it] = event }
        val test = event.id?.let(started::get)
        if (event.event == TestEvent.FINISHED && test?.container == false) finished(test, event)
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
     * The output kept from the character [offset] on, with a line where it leaves some out, as whole lines; and where
     * the output ends.
     */
    @Synchronized
    fun after(offset: Long): Slice {
        val tailStart = total - tail.length
        val fromHead = if (offset < head.length) head.substring(offset.toInt()) else ""
        val from = maxOf(offset, head.length.toLong())
        val left = tailStart - from
        val fromTail = tail.substring((maxOf(from, tailStart) - tailStart).toInt())
        val text =
            when {
                left <= 0 -> fromHead + fromTail
                else -> "$fromHead\n… ${counted(left.toInt(), "character")} left out …\n${fromTail.substringAfter('\n')}"
            }
        return Slice(text, total)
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
