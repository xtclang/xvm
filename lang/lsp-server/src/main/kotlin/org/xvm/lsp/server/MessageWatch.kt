package org.xvm.lsp.server

import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * The client's messages that the server has in hand, which [MessageWatch] checks: the one whose handler the reader
 * thread runs now, and the requests not yet answered. lsp4j's reader runs each notification's handler to its end, and
 * each request's until it returns its future, before it reads the next message, so while one runs the server reads
 * nothing else: no request, no cancellation, no answer to its own requests. [ProtocolTrace] records each message as
 * it receives it, at the cost of a timestamp and a reference; its document is read from its parameters only when a
 * warning names it.
 */
internal class InFlightMessages(
    /** The monotonic clock of the messages' times, in nanoseconds; a test has its own. */
    val clock: () -> Long = System::nanoTime,
) {
    /**
     * A message in hand: its [method], its request ID, null for a notification, its parameters, the [thread] that
     * handles it, which may be virtual, and when it was [received], by [clock].
     */
    class Received internal constructor(
        val method: String,
        private val rawId: Either<String, Number>?,
        val params: Any?,
        val thread: Thread,
        val received: Long,
    ) {
        /** When the reader returned from its handler, by the clock; [UNFINISHED] until then. */
        @Volatile
        var dispatched: Long = UNFINISHED
            private set

        /** When the server wrote its answer, for a request, by the clock; [UNFINISHED] until then. */
        @Volatile
        var answered: Long = UNFINISHED
            private set

        /** The request's ID, as the client sent it; null for a notification. */
        val id: String? get() = rawId?.let { it.left ?: it.right.toString() }

        internal fun dispatch(at: Long) {
            dispatched = at
        }

        internal fun answer(at: Long) {
            answered = at
        }
    }

    private val reading = AtomicReference<Received?>()
    private val outstanding = ConcurrentHashMap<Either<String, Number>, Received>()

    /** Records a message that the reader is about to handle on this thread; [dispatched] ends it. */
    fun received(
        method: String,
        id: Either<String, Number>?,
        params: Any?,
    ): Received =
        Received(method, id, params, Thread.currentThread(), clock()).also {
            reading.set(it)
            if (id != null) outstanding[id] = it
        }

    /** Records that the reader has returned from [message]'s handler. */
    fun dispatched(message: Received) {
        message.dispatch(clock())
        reading.compareAndSet(message, null)
    }

    /** Records that the server has written its answer to the request [id], or will write none. */
    fun answered(id: Either<String, Number>) {
        outstanding.remove(id)?.answer(clock())
    }

    /** The message whose handler the reader runs now; null between messages. */
    fun reading(): Received? = reading.get()

    /** The requests not yet answered, the one that the reader handles now among them. */
    fun outstanding(): List<Received> = outstanding.values.toList()

    companion object {
        /** The time of what has not happened yet. */
        const val UNFINISHED = Long.MIN_VALUE
    }
}

/**
 * The messages that hold the server up. It warns once a message's handler has run on the reader for
 * [FIRST_WARNING_MILLIS], with what it is doing, its thread's top frames of the server's own code, and again at growing
 * intervals, [SECOND_WARNING_MILLIS] and then each twice as long, with its frames then; and says when the message has
 * ended, how long after. Once one has run for [SHOW_MILLIS], it shows the user one line that says so, at most once in
 * [SHOW_INTERVAL_MILLIS], as a console the user has closed shows none of the log's warnings.
 *
 * It also warns of the oldest request that the server has not answered in [SLOW_MILLIS], one at a time, and says when
 * it was answered: one that waits on other work while the reader goes on, as a navigation that waits for a compile.
 * Requests that wait by design, as a workspace pull or a run, it leaves out ([WAITING_BY_DESIGN]).
 */
internal class MessageWatch(
    private val events: HealthEvents,
    /** Shows the user a warning, as `window/showMessage` does; called on the thread that checks. */
    private val show: (String) -> Unit = {},
    /** A thread's stack, which a test gives as it likes. */
    private val stack: (Thread) -> Array<StackTraceElement> = Thread::getStackTrace,
) {
    /** The message warned of, how long it will have run at its next warning, and whether the user has been shown it. */
    private data class Stall(
        val message: InFlightMessages.Received,
        val next: Long,
        val shown: Boolean = false,
    )

    private var stall: Stall? = null
    private var shownAt: Long? = null
    private var slow: InFlightMessages.Received? = null

    /**
     * Called at [at] epoch milliseconds, which the lines carry, and at [now] by the messages' clock, with the message
     * the reader handles, the requests not yet answered and what the compile queue does, if anything.
     */
    @Synchronized
    fun check(
        at: Long,
        now: Long,
        reading: InFlightMessages.Received?,
        outstanding: Collection<InFlightMessages.Received>,
        compiler: String? = null,
    ) {
        val current = reading?.takeIf { it.dispatched == InFlightMessages.UNFINISHED }
        stall?.takeIf { it.message !== current }?.message?.let { ended ->
            val took = (ended.dispatched.takeIf { it != InFlightMessages.UNFINISHED } ?: now) - ended.received
            events.recovered(at, "The server has finished ${subject(ended)}, after ${duration(took / NANOS)}, and reads messages again")
            stall = null
        }
        if (current != null) reader(at, now, current)
        requests(at, now, current, outstanding, compiler)
    }

    private fun reader(
        at: Long,
        now: Long,
        message: InFlightMessages.Received,
    ) {
        val elapsed = (now - message.received) / NANOS
        val known = stall
        if (if (known == null) elapsed >= FIRST_WARNING_MILLIS else elapsed >= known.next) {
            events.warn(
                at,
                "The server has spent ${duration(elapsed)} on ${subject(message)}, and reads no other message until it ends; " +
                    where(message.thread),
            )
            stall = Stall(message, nextWarning(elapsed), known?.shown == true)
        }
        val warned = stall ?: return
        val last = shownAt
        if (!warned.shown && elapsed >= SHOW_MILLIS && (last == null || (now - last) / NANOS >= SHOW_INTERVAL_MILLIS)) {
            show(
                "The Ecstasy server has been busy for ${duration(elapsed)} with ${subject(message)}; requests wait until it ends. " +
                    "Its log has the details.",
            )
            shownAt = now
            stall = warned.copy(shown = true)
        }
    }

    private fun requests(
        at: Long,
        now: Long,
        reading: InFlightMessages.Received?,
        outstanding: Collection<InFlightMessages.Received>,
        compiler: String?,
    ) {
        slow?.takeIf { it.answered != InFlightMessages.UNFINISHED || it !in outstanding }?.let { answered ->
            val took = (answered.answered.takeIf { it != InFlightMessages.UNFINISHED } ?: now) - answered.received
            events.recovered(at, "The server has answered ${subject(answered)}, after ${duration(took / NANOS)}")
            slow = null
        }
        if (slow != null) return
        val oldest =
            outstanding
                .filter { it !== reading && it.method !in WAITING_BY_DESIGN && it.answered == InFlightMessages.UNFINISHED }
                .minByOrNull { it.received } ?: return
        val waited = (now - oldest.received) / NANOS
        if (waited < SLOW_MILLIS) return
        slow = oldest
        events.warn(
            at,
            "The server has not answered ${subject(oldest)} in ${duration(waited)}; it reads other messages meanwhile, " +
                "so the request waits on other work" + (compiler?.let { ": the compile queue's, $it" } ?: ""),
        )
    }

    /** Where [thread] is, by its top frames of the server's own code, and whether it waits. */
    private fun where(thread: Thread): String {
        val frames = serverFrames(stack(thread))
        val state =
            when (thread.state) {
                Thread.State.BLOCKED -> "it waits for a lock in"
                Thread.State.WAITING, Thread.State.TIMED_WAITING -> "it waits in"
                else -> "it is in"
            }
        return if (frames.isEmpty()) "its stack shows none of the server's code" else "$state $frames"
    }

    companion object {
        const val FIRST_WARNING_MILLIS = 10_000L
        const val SECOND_WARNING_MILLIS = 30_000L
        const val SHOW_MILLIS = 30_000L
        const val SHOW_INTERVAL_MILLIS = 300_000L
        const val SLOW_MILLIS = 60_000L

        /** Requests that are answered only once something else happens: a change, a build, a run, a heap report. */
        val WAITING_BY_DESIGN = setOf("workspace/diagnostic", "xtc/build", "xtc/run", "xtc/heapReport")

        private const val NANOS = 1_000_000L

        /** How long a message will have run at its next warning after one at [elapsed]. */
        internal fun nextWarning(elapsed: Long): Long =
            generateSequence(FIRST_WARNING_MILLIS) { if (it < SECOND_WARNING_MILLIS) SECOND_WARNING_MILLIS else it * 2 }
                .first { it > elapsed }

        /** What [message] is, as the lines name it: its method, the name of its document if it has one, and its request ID. */
        internal fun subject(message: InFlightMessages.Received): String =
            listOfNotNull(
                message.method,
                document(message.params)?.let(::fileName),
                message.id?.let { "(request $it)" },
            ).joinToString(" ")

        /** The document's URI that [params] name, if they name one, as most text document messages' parameters do. */
        private fun document(params: Any?): String? =
            when (params) {
                null -> null

                is TextDocumentIdentifier -> params.uri

                is TextDocumentItem -> params.uri

                else -> {
                    runCatching { params.javaClass.getMethod("getTextDocument").invoke(params) }
                        .getOrNull()
                        ?.takeIf { it !== params }
                        ?.let(::document)
                }
            }

        private fun fileName(uri: String): String =
            (runCatching { URI(uri).path }.getOrNull() ?: uri.substringBefore('?').substringBefore('#'))
                .trimEnd('/')
                .substringAfterLast('/')
                .ifEmpty { uri }
    }
}

/** The classes of the server that only carry each message to its handler, which say nothing of where it is. */
private val PLUMBING =
    setOf(
        "org.xvm.lsp.server.ProtocolTrace",
        "org.xvm.lsp.server.ProtocolLifecycle",
        "org.xvm.lsp.server.InFlightMessages",
        "org.xvm.lsp.util.ExecutionTrace",
    )

/**
 * The top [count] frames of the server's own code in [stack], innermost first, as `Class.method`, joined by arrows: a
 * nested class by its outer class's name, a lambda by its function's, and a frame that repeats the one before once.
 */
internal fun serverFrames(
    stack: Array<StackTraceElement>,
    count: Int = 5,
): String =
    stack
        .asSequence()
        .filter { it.className.startsWith("org.xvm.") && it.className.substringBefore('$') !in PLUMBING }
        .map(::frame)
        .fold(emptyList<String>()) { frames, frame -> if (frames.lastOrNull() == frame) frames else frames + frame }
        .take(count)
        .joinToString(" ← ")

private fun frame(element: StackTraceElement): String {
    val names =
        element.className
            .substringAfterLast('.')
            .split('$')
            .filter { it.isNotEmpty() && !it.all(Char::isDigit) }
    val method = element.methodName.split('$').firstOrNull { it.isNotEmpty() && it != "access" } ?: element.methodName
    return (if (method == "invoke" && names.size > 1) names else names + method).joinToString(".")
}
