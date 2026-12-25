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

/**
 * The runs that the tools started, by their IDs: what the language server reports of each to its client, its output,
 * its test events and its exit, goes to its [Run]. A report of a run that no tool started, or has forgotten, is dropped.
 */
internal class Runs {
    private val runs = ConcurrentHashMap<String, Run>()

    /** A new run, under an ID of its own; [finished] hears each test that finishes, by its `started` and `finished` event. */
    fun start(finished: (TestEvent, TestEvent) -> Unit = { _, _ -> }): Run =
        Run(UUID.randomUUID().toString(), finished).also { runs[it.id] = it }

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

/** A run that a tool started: its [output], its test events, and its [exit], which completes once it has ended. */
internal class Run(
    val id: String,
    private val finished: (TestEvent, TestEvent) -> Unit,
) {
    val output = Output()
    val exit = CompletableFuture<RunExitedParams>()
    private val events = ConcurrentLinkedQueue<TestEvent>()

    /** The tests and containers that started, by their IDs. */
    private val started = ConcurrentHashMap<String, TestEvent>()

    /** The run's exit, once it comes within [limit]; null if it doesn't. */
    fun exitWithin(limit: Duration): RunExitedParams? =
        try {
            exit.get(limit.inWholeMilliseconds.coerceAtLeast(0), MILLISECONDS)
        } catch (_: TimeoutException) {
            null
        }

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
 * between them, so that a long run keeps no more than that.
 */
internal class Output {
    private val head = StringBuilder()
    private val tail = StringBuilder()
    private var total = 0L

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
    @Synchronized
    fun shown(): String {
        val left = total - head.length - tail.length
        return when {
            left <= 0 -> head.toString() + tail
            else -> "$head\n… ${counted(left.toInt(), "character")} left out …\n${tail.substring(tail.indexOf('\n') + 1)}"
        }
    }

    private companion object {
        const val HEAD = 2_000
        const val TAIL = 4_000
    }
}
