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
import org.eclipse.lsp4j.debug.OutputEventArgumentsCategory
import org.eclipse.lsp4j.debug.SetBreakpointsArguments
import org.eclipse.lsp4j.debug.SetExceptionBreakpointsArguments
import org.eclipse.lsp4j.debug.SetFunctionBreakpointsArguments
import org.eclipse.lsp4j.debug.Source
import org.eclipse.lsp4j.debug.SourceBreakpoint
import org.eclipse.lsp4j.debug.StoppedEventArguments
import org.eclipse.lsp4j.debug.TerminatedEventArguments
import org.xvm.debug.XtcDebugClient
import org.xvm.debug.XtcDebugServer
import org.xvm.lsp.protocol.ModuleTests
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.server.DebugSession
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration

/**
 * The programs that the tools debug, each in a debug session of its own, which ends when it is forgotten; [limits] are
 * the sessions'.
 */
internal class Debugged(
    val limits: XtcDebugServer.Limits,
) : Programs<DebuggedProgram>("debug session") {
    /**
     * A new debug session of [server] for [module], as its files are in [source], or for its [tests], whose program is
     * still to be launched.
     */
    fun open(
        server: XtcLanguageServer,
        module: String,
        source: FileSnapshot,
        tests: ModuleTests?,
    ): DebuggedProgram = add(DebuggedProgram(server, module, source, tests, limits))

    /** Ends the debug session of [program], which stops it if it still runs. */
    override fun forget(program: DebuggedProgram) {
        super.forget(program)
        program.close()
    }
}

/** Where a debugged program is once it no longer runs. */
internal sealed interface Halt {
    /** It stopped, for [reason], as DAP names it, in the fiber [fiber]; [description] says more, as of an exception. */
    class Stop(
        val fiber: Int,
        val reason: String,
        val description: String?,
    ) : Halt {
        /** Whether a call has said of this stop, so that the next one may go on from it. */
        @Volatile
        var said = false
    }

    /** It ended, with [exitCode], or for the reason [problem], which is not its own code's end, as when it could not start. */
    class End(
        val exitCode: Int,
        val problem: String?,
    ) : Halt
}

/** Where a program is to stop: at [lines], by file, and in [methods]. */
internal data class Places(
    val lines: Map<File, List<SourceBreakpoint>> = emptyMap(),
    val methods: List<FunctionBreakpoint> = emptyList(),
)

/**
 * A program of [module] that the tools debug, built from [source], or a run of its [tests], and the client of its debug
 * session with [server]: it keeps what the session reports, the program's output, how its breakpoints were installed, how
 * its tests went, and where it halts ([halted]).
 */
internal class DebuggedProgram(
    val server: XtcLanguageServer,
    module: String,
    val source: FileSnapshot,
    private val tests: ModuleTests?,
    limits: XtcDebugServer.Limits,
) : Program(module),
    XtcDebugClient,
    AutoCloseable {
    private val session: DebugSession = server.debug(this, limits)

    /** What the session's debug server says went wrong: the errors of a build, or why the program ended. */
    val problems = Output()

    /** Completes where the program halts next, or halted, until it is set going again. */
    private val halt = AtomicReference(CompletableFuture<Halt>())
    private val ended = CompletableFuture<Halt.End>()
    override val running get() = !ended.isDone

    @Volatile
    private var exitCode = 0

    /** The breakpoints asked for, by their IDs, and those whose state no call has said yet. */
    private val breakpoints = ConcurrentHashMap<Int, Asked>()
    private val unsaid = ConcurrentHashMap.newKeySet<Int>()

    /** The files that have breakpoints. */
    private var files: Set<File> = emptySet()

    /** What xunit reported of the tests, in the order it came. */
    private val events = ConcurrentLinkedQueue<TestEvent>()

    /** The answer of the session's debug server to [request]; a tool error once the session has ended. */
    fun <T> answer(request: XtcDebugServer.() -> CompletableFuture<T>): T =
        try {
            session.ask(request)
        } catch (_: RejectedExecutionException) {
            throw ToolError("`$module` is no longer debugged: another call stopped it, or said that it ended.")
        }.answer()

    /** Builds the module and starts it as [arguments], a DAP launch's, say, to stop at [places] and at [exceptions]. */
    fun launch(
        arguments: Map<String, Any>,
        places: Places,
        exceptions: List<ExceptionFilterOptions>,
    ) {
        answer { initialize(InitializeRequestArguments().apply { clientID = CLIENT_NAME }) }
        stopAt(places)
        stopAt(exceptions)
        answer { configurationDone(ConfigurationDoneArguments()) }
        answer { launch(arguments) }
    }

    /** Has the program stop at [places], in place of the breakpoints before. */
    @Synchronized
    fun stopAt(places: Places) {
        breakpoints.clear()
        unsaid.clear()
        // a call that ends half-way leaves the next one all files that may have breakpoints
        files = files + places.lines.keys
        files.forEach { file ->
            val lines = places.lines[file].orEmpty()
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
        files = places.lines.keys
        val answer =
            answer { setFunctionBreakpoints(SetFunctionBreakpointsArguments().apply { breakpoints = places.methods.toTypedArray() }) }
        asked(places.methods.zip(answer.breakpoints) { method, state -> Asked(null, null, method.name, state) })
    }

    /** Has the program stop at [exceptions], in place of those before; a tool error for one that the debug server refuses. */
    fun stopAt(exceptions: List<ExceptionFilterOptions>) {
        val answer =
            answer {
                setExceptionBreakpoints(
                    SetExceptionBreakpointsArguments().apply {
                        filters = emptyArray()
                        filterOptions = exceptions.toTypedArray()
                    },
                )
            }
        answer.breakpoints.firstOrNull { !it.isVerified }?.let { throw ToolError("`exceptions`: ${it.message}") }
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

    /** Whether [breakpoint] stops nowhere because one asked for before it is on the same line, whose condition applies. */
    fun shadowed(breakpoint: Asked): Boolean =
        breakpoints.values.any {
            val earlier = it.state
            it.file != null && it.file == breakpoint.file && earlier.isVerified && earlier.line == breakpoint.state.line &&
                earlier.id < breakpoint.state.id
        }

    /** Where the program halted, or null while it runs. */
    fun halted(): Halt? = halt.get().getNow(null)

    /** Where the program halts, once it does within [limit], or null when it still runs then. */
    fun haltWithin(limit: Duration): Halt? = halt.get().within(limit)

    /** Sets the stopped program going with [request]; it then halts anew ([haltWithin]). One that has ended stays so. */
    fun go(request: XtcDebugServer.() -> CompletableFuture<*>) {
        val before = halt.get()
        val next = CompletableFuture<Halt>()
        if (before.getNow(null) is Halt.End) return
        if (!before.isDone || !halt.compareAndSet(before, next)) {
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

    /** How the tests went, for a program that runs tests, which has come to its [end]. */
    fun testRun(end: Halt.End): TestRun? =
        tests?.let {
            val code = end.exitCode.toLong().takeIf { end.problem == null }
            TestRun(it, events.toList(), RunExitedParams(id, code, end.problem))
        }

    override fun close() = session.close()

    /** The debug server's errors come as DAP's `stderr`; the program's own output, of either of its streams, does not. */
    override fun output(args: OutputEventArguments) =
        (if (args.category == OutputEventArgumentsCategory.STDERR) problems else output).append(args.output)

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
        val end = Halt.End(exitCode, problems.unread().trim().ifEmpty { null })
        ended.complete(end)
        // a program that is stopped may end, too, as when a call ends it; a call that waits hears of the end either way
        halt.getAndSet(CompletableFuture.completedFuture(end)).complete(end)
    }

    override fun xtcTest(event: TestEvent) {
        events += event
    }

    /** A breakpoint asked for at [line] of [file], or in [method], and its [state]. */
    data class Asked(
        val file: File?,
        val line: Int?,
        val method: String?,
        val state: Breakpoint,
    )
}
