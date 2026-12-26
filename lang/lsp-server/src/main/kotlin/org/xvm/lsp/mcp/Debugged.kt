package org.xvm.lsp.mcp

import org.eclipse.lsp4j.debug.Breakpoint
import org.eclipse.lsp4j.debug.BreakpointEventArguments
import org.eclipse.lsp4j.debug.ConfigurationDoneArguments
import org.eclipse.lsp4j.debug.DisconnectArguments
import org.eclipse.lsp4j.debug.ExceptionFilterOptions
import org.eclipse.lsp4j.debug.ExitedEventArguments
import org.eclipse.lsp4j.debug.FunctionBreakpoint
import org.eclipse.lsp4j.debug.InitializeRequestArguments
import org.eclipse.lsp4j.debug.OutputEventArguments
import org.eclipse.lsp4j.debug.SetBreakpointsArguments
import org.eclipse.lsp4j.debug.SetExceptionBreakpointsArguments
import org.eclipse.lsp4j.debug.SetFunctionBreakpointsArguments
import org.eclipse.lsp4j.debug.Source
import org.eclipse.lsp4j.debug.SourceBreakpoint
import org.eclipse.lsp4j.debug.StoppedEventArguments
import org.eclipse.lsp4j.debug.TerminatedEventArguments
import org.xvm.debug.XtcDebugClient
import org.xvm.debug.XtcDebugServer
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.server.DebugSession
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.TimeSource

/** The programs that the tools debug, by their IDs. */
internal class Debugged {
    private val programs = ConcurrentHashMap<String, DebuggedProgram>()

    /** A new debug session of [server] for [module], whose program is still to be launched. */
    fun open(
        server: XtcLanguageServer,
        module: String,
    ): DebuggedProgram = DebuggedProgram(server, module).also { programs[it.id] = it }

    /** The program that a tool debugs under [id]; a tool error when there is none. */
    fun find(id: String): DebuggedProgram =
        programs[id]?.also(DebuggedProgram::ask)
            ?: throw ToolError(
                "No debug session has the ID `$id`: one is forgotten once a call has said that its program ended, or after " +
                    "10 minutes without a call.",
            )

    fun holds(program: DebuggedProgram): Boolean = programs[program.id] === program

    /** Ends the debug session of [program], which stops it if it still runs. */
    fun forget(program: DebuggedProgram) {
        programs.remove(program.id)
        program.close()
    }
}

/** Where a debugged program is once it no longer runs. */
internal sealed interface Halt {
    /** It stopped, for [reason], as DAP names it, in the fiber [fiber]; [description] says more, as of an exception. */
    data class Stop(
        val fiber: Int,
        val reason: String,
        val description: String?,
    ) : Halt

    /** It ended, with [exitCode] if it said one. */
    data class End(
        val exitCode: Int?,
    ) : Halt
}

/** Where a program is to stop: at [lines], by file, in [methods], and at [exceptions]. */
internal data class Stops(
    val lines: Map<File, List<SourceBreakpoint>>,
    val methods: List<FunctionBreakpoint>,
    val exceptions: List<ExceptionFilterOptions>,
)

/**
 * A program of [module] that the tools debug, and the client of its debug session with [server]: it keeps what the
 * session reports, the program's output, how its breakpoints were installed, how its tests went, and where it halts
 * ([halted]).
 */
internal class DebuggedProgram(
    val server: XtcLanguageServer,
    val module: String,
) : XtcDebugClient,
    AutoCloseable {
    val id = UUID.randomUUID().toString()
    val output = Output()
    private val session: DebugSession = server.debug(this)

    /** Completes where the program halts next, or halted, until it is set going again. */
    private val halt = AtomicReference(CompletableFuture<Halt>())
    private val ended = CompletableFuture<Halt.End>()
    override val running get() = !ended.isDone

    @Volatile
    private var exitCode: Int? = null

    /** The breakpoints asked for, by their IDs, and those whose state no call has said yet. */
    private val breakpoints = ConcurrentHashMap<Int, Asked>()
    private val unsaid = ConcurrentHashMap.newKeySet<Int>()

    /** The files that have breakpoints. */
    private var files: Set<File> = emptySet()

    private val started = ConcurrentHashMap<String, TestEvent>()
    private val failures = ConcurrentLinkedQueue<Pair<String, String>>()

    @Volatile
    private var asked = TimeSource.Monotonic.markNow()

    /** The answer of the session's debug server to [request]. */
    fun <T> answer(request: XtcDebugServer.() -> CompletableFuture<T>): T = session.ask(request).answer()

    /** A call asks about the program. */
    fun ask() {
        asked = TimeSource.Monotonic.markNow()
    }

    /** How long since a call last asked about the program. */
    fun unasked(): Duration = asked.elapsedNow()

    /** Builds the module and starts it as [arguments], a DAP launch's, say, to stop at [stops]. */
    fun launch(
        arguments: Map<String, Any>,
        stops: Stops,
    ) {
        answer { initialize(InitializeRequestArguments().apply { clientID = CLIENT_NAME }) }
        stopAt(stops)
        answer { configurationDone(ConfigurationDoneArguments()) }
        answer { launch(arguments) }
    }

    /** Has the program stop at [stops], in place of those before. */
    @Synchronized
    fun stopAt(stops: Stops) {
        breakpoints.clear()
        unsaid.clear()
        (files + stops.lines.keys).forEach { file ->
            val lines = stops.lines[file].orEmpty()
            val source = Source().apply { path = file.path }
            val answer =
                answer {
                    setBreakpoints(
                        SetBreakpointsArguments().apply {
                            this.source = source
                            breakpoints = lines.toTypedArray()
                        },
                    )
                }
            asked(lines.zip(answer.breakpoints) { line, state -> Asked(file, line.line, null, state) })
        }
        files = stops.lines.keys
        val answer =
            answer { setFunctionBreakpoints(SetFunctionBreakpointsArguments().apply { breakpoints = stops.methods.toTypedArray() }) }
        asked(stops.methods.zip(answer.breakpoints) { method, state -> Asked(null, null, method.name, state) })
        answer {
            setExceptionBreakpoints(
                SetExceptionBreakpointsArguments().apply {
                    filters = emptyArray()
                    filterOptions = stops.exceptions.toTypedArray()
                },
            )
        }
    }

    private fun asked(asked: List<Asked>) {
        breakpoints += asked.associateBy { it.state.id }
        unsaid += asked.map { it.state.id }
    }

    /** The breakpoints that the program has taken or refused since a call last asked, which this one now has. */
    fun installed(): List<Asked> =
        breakpoints.values
            .filter { it.state.message != XtcDebugServer.PENDING && unsaid.remove(it.state.id) }
            .sortedBy { it.state.id }

    /** Where the program halted, or null while it runs. */
    fun halted(): Halt? = halt.get().getNow(null)

    /** Where the program halts, once it does within [limit], or null when it still runs then. */
    fun haltWithin(limit: Duration): Halt? = halt.get().within(limit)

    /** Sets the halted program going with [request]; it then halts anew ([haltWithin]). */
    fun go(request: XtcDebugServer.() -> CompletableFuture<*>) {
        val before = halt.get()
        val next = CompletableFuture<Halt>()
        if (before.getNow(null) !is Halt.Stop || !halt.compareAndSet(before, next)) {
            throw ToolError("`$module` runs, and is stopped nowhere: `action` pause stops it at the next line that it reaches.")
        }
        try {
            answer { request().thenApply { } }
        } catch (refused: ToolError) {
            halt.compareAndSet(next, before)
            throw refused
        }
    }

    /** Stops the program for good, and says how it ended, if it does within [limit]. */
    fun end(limit: Duration): Halt.End? {
        answer { disconnect(DisconnectArguments()) }
        return ended.within(limit)
    }

    /** The tests that failed, each by its selector and message. */
    fun failures(): List<Pair<String, String>> = failures.toList()

    override fun close() = session.close()

    override fun output(args: OutputEventArguments) = output.append(args.output)

    override fun stopped(args: StoppedEventArguments) {
        halt.get().complete(Halt.Stop(args.threadId, args.reason, args.description))
    }

    override fun breakpoint(args: BreakpointEventArguments) {
        breakpoints.computeIfPresent(args.breakpoint.id) { _, breakpoint -> breakpoint.copy(state = args.breakpoint) }
    }

    override fun exited(args: ExitedEventArguments) {
        exitCode = args.exitCode
    }

    override fun terminated(args: TerminatedEventArguments) {
        val end = Halt.End(exitCode)
        ended.complete(end)
        // a program that is stopped may end, too, as when a call ends it
        if (!halt.get().complete(end)) halt.set(CompletableFuture.completedFuture(end))
    }

    override fun xtcTest(event: TestEvent) {
        val id = event.id ?: return
        if (event.event == TestEvent.STARTED) started[id] = event
        if (event.event == TestEvent.FINISHED && event.status in FAILED) {
            failures += (started[id]?.selector ?: event.selector ?: id) to event.message.orEmpty()
        }
    }

    /** A breakpoint asked for at [line] of [file], or in [method], and its [state]. */
    data class Asked(
        val file: File?,
        val line: Int?,
        val method: String?,
        val state: Breakpoint,
    )

    private companion object {
        val FAILED = setOf("failed", "aborted")

        fun <T> CompletableFuture<T>.within(limit: Duration): T? =
            try {
                get(limit.inWholeMilliseconds.coerceAtLeast(0), MILLISECONDS)
            } catch (_: TimeoutException) {
                null
            }
    }
}
