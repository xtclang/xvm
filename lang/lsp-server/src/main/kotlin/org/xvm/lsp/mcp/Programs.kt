package org.xvm.lsp.mcp

import org.xvm.lsp.protocol.TestEvent
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A program of [module] that a tool started and that may outlive its call: the [id] by which later calls name it, its
 * [output], and the tests that it runs.
 */
internal abstract class Program(
    val module: String,
) {
    val id: String = UUID.randomUUID().toString()
    val output = Output()

    /** The tests and containers that started, by their IDs. */
    private val started = ConcurrentHashMap<String, TestEvent>()

    /** The calls about the program that go on now, and the number of those that have ended. */
    private var calls = 0
    private var ended = 0

    /** Takes an event of the program's tests. */
    open fun tested(event: TestEvent) {
        val id = event.id ?: return
        when (event.event) {
            TestEvent.STARTED -> started[id] = event
            TestEvent.FINISHED -> finished(started[id], event)
        }
    }

    /** A test or container that began with [start], if it was reported, has [finished]. */
    protected abstract fun finished(
        start: TestEvent?,
        finished: TestEvent,
    )

    @Synchronized
    fun callBegins() {
        calls++
    }

    /** A call about the program ends; does [idle] once [limit] has passed with no other. */
    @Synchronized
    fun callEnds(
        limit: Duration,
        idle: () -> Unit,
    ) {
        calls--
        val last = ++ended
        CompletableFuture.delayedExecutor(limit.inWholeMilliseconds, MILLISECONDS).execute { if (quietSince(last)) idle() }
    }

    @Synchronized
    private fun quietSince(call: Int) = calls == 0 && ended == call
}

/**
 * The programs that the tools started, by their IDs, each a [kind], as a tool's answers name it. One is kept until a call
 * says that it ended, or until none has asked about it for [idle], so that none outlives its client's interest.
 */
internal open class Programs<P : Program>(
    private val kind: String,
    private val idle: Duration = IDLE_MINUTES.minutes,
) {
    private val programs = ConcurrentHashMap<String, P>()

    fun add(program: P): P = program.also { programs[it.id] = it }

    protected fun reported(id: String): P? = programs[id]

    /** The programs that have not ended, by their modules' names. */
    fun running(): List<P> = programs.values.filter(Program::running).sortedBy(Program::module)

    /** The program that a tool started as [id]; a tool error when there is none. */
    fun find(id: String): P =
        programs[id]
            ?: throw ToolError(
                "No $kind has the ID `$id`: one is forgotten once a call has said that its program ended, or after $IDLE_MINUTES " +
                    "minutes without a call.",
            )

    /** Drops [program], whose reports then go nowhere. */
    open fun forget(program: P) {
        programs.remove(program.id)
    }

    /** What [call] answers, a tool's call about [program], which [stop] ends if none comes for [idle] after it. */
    fun <T> use(
        program: P,
        stop: () -> Unit = {},
        call: () -> T,
    ): T {
        program.callBegins()
        try {
            return call()
        } finally {
            program.callEnds(idle) {
                if (programs[program.id] === program) {
                    forget(program)
                    stop()
                }
            }
        }
    }

    companion object {
        /** How long a program is kept with no call about it. */
        const val IDLE_MINUTES = 10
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

/** How long the end of a program that a call stops is waited for. */
internal val STOP_LIMIT = 10.seconds
