package org.xvm.lsp.mcp

import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestEventParams
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The runs that the tools started: what the language server reports of each to its client, its output, its test events
 * and its exit, goes to its [Run]. A report of a run that no tool started, or has forgotten, is dropped.
 */
internal class Runs : Programs<Run>("run") {
    /** A new run of [module]; [finished] hears each test that finishes, by its `started` and `finished` event. */
    fun start(
        module: String,
        finished: (TestEvent, TestEvent) -> Unit = { _, _ -> },
    ): Run = add(Run(module, finished))

    fun output(params: RunOutputParams) {
        reported(params.runId)?.output?.append(params.text)
    }

    fun tested(params: TestEventParams) {
        params.event?.let { reported(params.runId)?.tested(it) }
    }

    fun exited(params: RunExitedParams) {
        reported(params.runId)?.exit?.complete(params)
    }
}

/** A run of a module: its test events, and its [exit], which completes once it has ended. */
internal class Run(
    module: String,
    private val heard: (TestEvent, TestEvent) -> Unit,
) : Program(module) {
    val exit = CompletableFuture<RunExitedParams>()
    override val running get() = !exit.isDone
    private val events = ConcurrentLinkedQueue<TestEvent>()

    /** The test events so far, in the order they came. */
    fun events(): List<TestEvent> = events.toList()

    override fun tested(event: TestEvent) {
        events += event
        super.tested(event)
    }

    override fun finished(
        start: TestEvent?,
        finished: TestEvent,
    ) {
        if (start?.container == false) heard(start, finished)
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
