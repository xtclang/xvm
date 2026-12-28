package org.xvm.lsp.mcp

import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestEventParams
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.time.Duration

/**
 * The runs that the tools started: what the language server reports of each to its client, its output, its test events
 * and its exit, goes to its [Run]. A report of a run that no tool started, or has forgotten, is dropped.
 */
internal class Runs(
    later: (delay: Duration, action: () -> Unit) -> Unit = ::later,
) : Programs<Run>("run", later) {
    /** A new run of [module]; [heard] gets each of its test events as it comes. */
    fun start(
        module: String,
        heard: (TestEvent) -> Unit = {},
    ): Run = add(Run(module, heard))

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

/** A run of a module: its test events, and its [exit], which completes once its program has ended. */
internal class Run(
    module: String,
    private val heard: (TestEvent) -> Unit,
) : Program(module) {
    val exit = CompletableFuture<RunExitedParams>()
    override val running get() = !exit.isDone
    private val events = ConcurrentLinkedQueue<TestEvent>()

    fun tested(event: TestEvent) {
        events += event
        heard(event)
    }

    /** The test events so far, in the order they came. */
    fun events(): List<TestEvent> = events.toList()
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
