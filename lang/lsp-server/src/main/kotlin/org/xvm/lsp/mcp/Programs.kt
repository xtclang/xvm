package org.xvm.lsp.mcp

import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * A program of [module] that a tool started and that may outlive its call: the [id] by which later calls name it, and
 * its [output].
 */
internal abstract class Program(
    val module: String,
) {
    val id: String = UUID.randomUUID().toString()
    val output = Output()

    /** Whether the program has not ended yet, as far as is known. */
    abstract val running: Boolean

    /** The calls about the program that go on now, and the number of those that have ended. */
    private var calls = 0
    private var ended = 0

    /** Whether the program was given up, as no call asked about it for too long. */
    private var abandoned = false

    /** A call about the program begins; false when the program was given up already. */
    @Synchronized
    fun callBegins(): Boolean {
        if (!abandoned) calls++
        return !abandoned
    }

    /** A call about the program ends; answers its number among those that have. */
    @Synchronized
    fun callEnds(): Int {
        calls--
        return ++ended
    }

    /** Whether no call has asked about the program since the one numbered [call] ended, which gives the program up. */
    @Synchronized
    fun abandonedSince(call: Int): Boolean {
        abandoned = abandoned || (calls == 0 && ended == call)
        return abandoned
    }
}

/**
 * The programs that the tools started, by their IDs, each a [kind], as a tool's answers name it.
 *
 * A program may outlive the call that started it. It is kept until a call says that it ended, or until none has asked
 * about it for [IDLE_MINUTES] minutes, which [later] waits for, so that none outlives its client's interest.
 */
internal open class Programs<P : Program>(
    private val kind: String,
    private val later: (delay: Duration, action: () -> Unit) -> Unit = ::later,
) {
    private val programs = ConcurrentHashMap<String, P>()

    protected fun add(program: P): P = program.also { programs[it.id] = it }

    /** The program that a report about [id] is of, or null when no tool started it, or has forgotten it. */
    protected fun reported(id: String): P? = programs[id]

    /** The programs that have not ended, by their modules' names. */
    fun running(): List<P> = programs.values.filter(Program::running).sortedBy(Program::module)

    /** The program that a tool started as [id]; a tool error when there is none. */
    fun find(id: String): P = programs[id] ?: throw forgotten(id)

    private fun forgotten(id: String) =
        ToolError(
            "No $kind has the ID `$id`: one is forgotten once a call has said that its program ended, or after $IDLE_MINUTES " +
                "minutes without a call.",
        )

    /** Drops [program], whose reports then go nowhere. */
    open fun forget(program: P) {
        programs.remove(program.id)
    }

    /** What [call] answers, a tool's call about [program], which [stop] ends if none comes for [IDLE_MINUTES] minutes after it. */
    fun <T> use(
        program: P,
        stop: () -> Unit = {},
        call: () -> T,
    ): T {
        if (!program.callBegins()) throw forgotten(program.id)
        try {
            return call()
        } finally {
            val last = program.callEnds()
            later(IDLE_MINUTES.minutes) {
                if (program.abandonedSince(last)) {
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

/** Does [action] once [delay] has passed. */
internal fun later(
    delay: Duration,
    action: () -> Unit,
) = CompletableFuture.delayedExecutor(delay.inWholeMilliseconds, MILLISECONDS).execute(action)
