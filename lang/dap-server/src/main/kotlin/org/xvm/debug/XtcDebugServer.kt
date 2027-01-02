package org.xvm.debug

import org.eclipse.lsp4j.debug.Breakpoint
import org.eclipse.lsp4j.debug.BreakpointEventArguments
import org.eclipse.lsp4j.debug.BreakpointEventArgumentsReason
import org.eclipse.lsp4j.debug.CancelArguments
import org.eclipse.lsp4j.debug.Capabilities
import org.eclipse.lsp4j.debug.CompletionItem
import org.eclipse.lsp4j.debug.CompletionItemType
import org.eclipse.lsp4j.debug.CompletionsArguments
import org.eclipse.lsp4j.debug.CompletionsResponse
import org.eclipse.lsp4j.debug.ConfigurationDoneArguments
import org.eclipse.lsp4j.debug.ContinueArguments
import org.eclipse.lsp4j.debug.ContinueResponse
import org.eclipse.lsp4j.debug.DataBreakpointAccessType
import org.eclipse.lsp4j.debug.DataBreakpointInfoArguments
import org.eclipse.lsp4j.debug.DataBreakpointInfoResponse
import org.eclipse.lsp4j.debug.DisconnectArguments
import org.eclipse.lsp4j.debug.EvaluateArguments
import org.eclipse.lsp4j.debug.EvaluateArgumentsContext
import org.eclipse.lsp4j.debug.EvaluateResponse
import org.eclipse.lsp4j.debug.ExceptionBreakMode
import org.eclipse.lsp4j.debug.ExceptionBreakpointsFilter
import org.eclipse.lsp4j.debug.ExceptionDetails
import org.eclipse.lsp4j.debug.ExceptionInfoArguments
import org.eclipse.lsp4j.debug.ExceptionInfoResponse
import org.eclipse.lsp4j.debug.ExitedEventArguments
import org.eclipse.lsp4j.debug.InitializeRequestArguments
import org.eclipse.lsp4j.debug.InvalidatedAreas
import org.eclipse.lsp4j.debug.InvalidatedEventArguments
import org.eclipse.lsp4j.debug.LoadedSourcesArguments
import org.eclipse.lsp4j.debug.LoadedSourcesResponse
import org.eclipse.lsp4j.debug.Module
import org.eclipse.lsp4j.debug.ModulesArguments
import org.eclipse.lsp4j.debug.ModulesResponse
import org.eclipse.lsp4j.debug.NextArguments
import org.eclipse.lsp4j.debug.OutputEventArguments
import org.eclipse.lsp4j.debug.OutputEventArgumentsCategory
import org.eclipse.lsp4j.debug.PauseArguments
import org.eclipse.lsp4j.debug.RestartFrameArguments
import org.eclipse.lsp4j.debug.Scope
import org.eclipse.lsp4j.debug.ScopePresentationHint
import org.eclipse.lsp4j.debug.ScopesArguments
import org.eclipse.lsp4j.debug.ScopesResponse
import org.eclipse.lsp4j.debug.SetBreakpointsArguments
import org.eclipse.lsp4j.debug.SetBreakpointsResponse
import org.eclipse.lsp4j.debug.SetDataBreakpointsArguments
import org.eclipse.lsp4j.debug.SetDataBreakpointsResponse
import org.eclipse.lsp4j.debug.SetExceptionBreakpointsArguments
import org.eclipse.lsp4j.debug.SetExceptionBreakpointsResponse
import org.eclipse.lsp4j.debug.SetFunctionBreakpointsArguments
import org.eclipse.lsp4j.debug.SetFunctionBreakpointsResponse
import org.eclipse.lsp4j.debug.SetVariableArguments
import org.eclipse.lsp4j.debug.SetVariableResponse
import org.eclipse.lsp4j.debug.Source
import org.eclipse.lsp4j.debug.StackFrame
import org.eclipse.lsp4j.debug.StackTraceArguments
import org.eclipse.lsp4j.debug.StackTraceResponse
import org.eclipse.lsp4j.debug.StepInArguments
import org.eclipse.lsp4j.debug.StepInTarget
import org.eclipse.lsp4j.debug.StepInTargetsArguments
import org.eclipse.lsp4j.debug.StepInTargetsResponse
import org.eclipse.lsp4j.debug.StepOutArguments
import org.eclipse.lsp4j.debug.StoppedEventArguments
import org.eclipse.lsp4j.debug.StoppedEventArgumentsReason
import org.eclipse.lsp4j.debug.TerminateArguments
import org.eclipse.lsp4j.debug.TerminatedEventArguments
import org.eclipse.lsp4j.debug.Thread
import org.eclipse.lsp4j.debug.ThreadEventArguments
import org.eclipse.lsp4j.debug.ThreadEventArgumentsReason
import org.eclipse.lsp4j.debug.ThreadsResponse
import org.eclipse.lsp4j.debug.ValueFormat
import org.eclipse.lsp4j.debug.Variable
import org.eclipse.lsp4j.debug.VariablePresentationHint
import org.eclipse.lsp4j.debug.VariablesArguments
import org.eclipse.lsp4j.debug.VariablesArgumentsFilter
import org.eclipse.lsp4j.debug.VariablesResponse
import org.eclipse.lsp4j.debug.services.IDebugProtocolServer
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest
import org.slf4j.LoggerFactory
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestSelector
import org.xvm.lsp.protocol.unwrapped
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * One Ecstasy Debug Adapter Protocol (DAP) session. A launch builds and runs its module through [runs], the
 * language server's embedded build and run, so a debug launch and a Run use the same build, worker and program
 * output; the runtime debugger runs in that worker, beside the program.
 *
 * Breakpoints the client sets before the program starts are installed before its first line: they are answered
 * as pending, and `breakpoint` events report how they were installed. A stop is reported with every fiber
 * stopped; `threads` lists the program's fibers, `stackTrace` their stacks, `scopes` a frame's local variables,
 * `variables` their values and the fields and elements of objects and arrays; `next`, `stepIn` and `stepOut` step a
 * fiber, and the program stops again with the reason `step`; `restartFrame` makes a frame's caller call it again,
 * stopping with the reason `restart`; and `continue` resumes it. A breakpoint may have a
 * condition, an expression whose Boolean value must be True, a hit condition (`N` for the Nth hit, `>= N`, `> N` or
 * `% N`), and a log message, which makes it a logpoint: its message, with each `{expression}` replaced by its value,
 * goes to the console, and the program runs on. A function breakpoint names a method, alone or after its class's, as
 * `twice` or `Point.move`, and stops at the first line of the program's methods of that name, with the reason
 * `function breakpoint`. A data breakpoint watches a field of an object, which `dataBreakpointInfo` names from a
 * variable of the stopped program: once the field's value has changed, the program stops at the next line of the
 * object's service with the reason `data breakpoint`. The exception filters stop the program where an exception that nothing catches,
 * or any exception, is thrown, with the reason `exception`, and each may name exception classes, separated by
 * commas, to stop only for them and the classes that extend them; `exceptionInfo` tells of the exception. They are
 * installed before the program's first line as breakpoints are. `pause` stops a running
 * program at the next line one of its fibers reaches, and a launch with `stopOnEntry` stops it at its first line,
 * with the reason `entry`. `evaluate` in a stopped frame evaluates expressions, such as `point.x + 1` or
 * `ints[i] > 0`, for watches and hovers without running the program's code: variables, their fields and elements,
 * literals, and operators that the runtime computes natively. A line typed in the console is evaluated so too, and
 * what that refuses, such as a call, runs as code on the stopped fiber, for at most [Limits.console]; `cancel` ends it
 * sooner, and once code has run, `invalidated` tells a client that takes it to read the variables again. A launch
 * with `evaluationRunsProgram` lets the whole program run while such code does, for a program whose code waits on
 * work that its other fibers do; they then wait at their next line once it ends, and `invalidated` asks for everything
 * again, since the stop's threads and stacks may have moved. A launch or an attach may set its own limits, in
 * milliseconds: [EVALUATION_TIME_LIMIT] for such code, and [LAZY_VALUE_TIME_LIMIT] for the code that computes a lazy
 * variable's value.
 *
 * The session owns the program it launches. Terminating or disconnecting stops it, also while it still builds or
 * is stopped; its exit ends the session with `exited` and `terminated`; and the language server stops it when the
 * session's transport or the server itself goes away. A line typed in the client's debug console while the program
 * runs is the program's console input. A session that attaches instead, to a program the launcher runs with
 * `--debug`, does not own it: terminating or disconnecting detaches, the program runs on without the session's
 * breakpoints, and the session ends with `terminated`; the program's own exit ends it as a launched one's does.
 *
 * [afterResponse] runs a task after the message being handled has been answered, which is when the `initialized`
 * event may be sent. [limits] bound what the session runs for the client, its defaults unless a test lifts them, where
 * the launch or the attach sets none of its own.
 */
class XtcDebugServer(
    private val runs: DebugRuns,
    private val afterResponse: Executor,
    private val limits: Limits = Limits(),
) : IDebugProtocolServer {
    /**
     * How long code typed in the console may run on the stopped fiber, [console]: [CONSOLE_LIMIT] by default; and how
     * long the code that computes a lazy variable's value may run, [onDemand]: the debugger's own limit when null.
     */
    data class Limits(
        val console: Duration = CONSOLE_LIMIT,
        val onDemand: Duration? = null,
    )

    @Volatile
    private var client: XtcDebugClient? = null

    /** The run's ID with the language server's runs. */
    private val runId = UUID.randomUUID().toString()

    /**
     * Completes when the client has finished its configuration with `configurationDone`, which a launch or an attach
     * waits for however long the client takes; or, exceptionally, when the session ends first ([unconfigured]).
     */
    private val configured = CompletableFuture<Unit>()
    private val launched = AtomicBoolean()

    /** Completes when the launched program has exited, or will not run. */
    private val ended = CompletableFuture<Unit>()
    private val terminated = AtomicBoolean()

    /** Whether the session asked its program to stop, whose end then says it was stopped, not how the program exited. */
    private val stopping = AtomicBoolean()

    /** How the program is run: the session's own limits, with debugging, until a launch or an attach gives its own. */
    @Volatile
    private var launch = Launch(limits)

    /** What a launch or an attach asked for. */
    private class Launch(
        /** Its own limits, where it sets them, else [XtcDebugServer.limits]. */
        val limits: Limits,
        /** False for a launch without debugging. */
        val debugging: Boolean = true,
        /** True for a launch that lets the whole program run while code from the console does. */
        val evaluationRunsProgram: Boolean = false,
    )

    /** The launched module's name, which [RUNNING_THREAD] shows. */
    @Volatile
    private var programName = "program"

    /** True once the launched program has started. */
    @Volatile
    private var started = false

    /** The client's breakpoints by source path, and the sources as the client named them. */
    private val breakpoints = ConcurrentHashMap<String, SourceBreakpoints>()
    private val sources = ConcurrentHashMap<String, Source>()

    /** The client's exception filters. */
    @Volatile
    private var exceptionStops = ExceptionStops()

    /** The client's function breakpoints. */
    @Volatile
    private var functionBreakpoints: List<FunctionBreakpointRequest> = emptyList()

    /** Those of the client's that the program's debugger was set up with as it started. */
    @Volatile
    private var installed = Installed()

    /** The breakpoints by source path, the exception filters and the function breakpoints of a debugger's setup. */
    private class Installed(
        val breakpoints: Map<String, SourceBreakpoints> = emptyMap(),
        val exceptionStops: ExceptionStops = ExceptionStops(),
        val functionBreakpoints: List<FunctionBreakpointRequest> = emptyList(),
    )

    private val lastBreakpoint = AtomicInteger()

    /** Where the program installed each breakpoint, by its ID: its file's path and its line, as the program reported. */
    private val placed = ConcurrentHashMap<Int, Pair<String, Int>>()

    /** What the client said of itself as it initialized the session. */
    @Volatile
    private var traits = ClientTraits()

    /** How a client counts, and which events it takes. */
    private class ClientTraits(
        /** 0 for a client that counts lines from 1, as DAP does by default, -1 for one that counts from 0. */
        val lineBase: Int = 0,
        /** The same for columns. */
        val columnBase: Int = 0,
        /** True for a client that takes the `invalidated` event. */
        val invalidates: Boolean = false,
    )

    /**
     * True to show integers in hexadecimal for a `variables` or `evaluate` request that names no `format`: the session's
     * own choice, which `xtc/valueFormat` sets, since VS Code never sends a format (UP38).
     */
    @Volatile
    private var hexValues = false

    /** The console evaluations in progress, by their request's `seq`, which `cancel` names. */
    private val evaluations = ConcurrentHashMap<Int, Evaluation>()

    /** The `seq` of the request being handled on this thread, as [receiving] gives it; null when not known. */
    private val handling = ThreadLocal<Int?>()

    /** What runs once [receiving] has handled the request on this thread, which lsp4j has then answered or will answer. */
    private val handled = ThreadLocal<MutableList<() -> Unit>?>()

    /** The stops held back while a request that set the program going is unanswered, as [beforeStops] holds them. */
    private val heldStops = ArrayList<StopState>()

    /** How many requests that set the program going are unanswered; guarded by [heldStops]. */
    private var unanswered = 0

    companion object {
        private val logger = LoggerFactory.getLogger(XtcDebugServer::class.java)

        /** The exception filter that stops where an exception that nothing catches is thrown; on by default. */
        const val UNCAUGHT_EXCEPTIONS: String = "uncaught"

        /** The exception filter that stops where any exception is thrown. */
        const val ALL_EXCEPTIONS: String = "all"

        /** An exception class's name, as an exception filter's condition names it. */
        private val EXCEPTION_TYPE = Regex("[A-Za-z_][A-Za-z0-9_]*")

        /** What an exception filter's condition is. */
        const val EXCEPTION_TYPES: String =
            "Exception classes, separated by commas, such as IllegalArgument, OutOfBounds; " +
                "the filter then stops only at them and at the classes that extend them."

        /** The answer to `exceptionInfo` for a fiber that did not stop the program at an exception. */
        const val NO_EXCEPTION: String = "The thread did not stop the program at an exception."

        /** How the description of a stop at a breakpoint whose condition cannot be evaluated starts, then says why. */
        const val UNEVALUATED_CONDITION: String = "The condition cannot be evaluated: "

        /** A breakpoint set before the program starts. */
        const val PENDING: String = "Installed when the program starts."

        /** A breakpoint of a launch without debugging. */
        const val NOT_DEBUGGING: String = "This program runs without debugging."

        /** A breakpoint the client gives no file for. */
        const val NO_SOURCE: String = "A breakpoint needs a source file."

        /** Why a fiber cannot be stepped. */
        const val NOT_STOPPED: String = "That thread is not stopped, so it cannot be stepped."

        /** Why a fiber cannot be continued alone, with `singleThread`. */
        const val NOT_CONTINUABLE: String = "That thread is not stopped, so it cannot be continued alone."

        /** Why a variable cannot be watched by a data breakpoint, as the program also says. */
        const val ONLY_FIELDS: String = "Only a field of an object can be watched."

        /** Why a data breakpoint is not installed while no debugged program runs. */
        const val NOT_WATCHING: String = "A data breakpoint watches a field of the running program."

        /** Why a data breakpoint for reads is not installed. */
        const val ONLY_WRITES: String = "Only a change of the field's value stops the program."

        /** Why a frame cannot restart: its fiber does not wait at a line, or the frame says it cannot (`canRestart`). */
        const val NOT_RESTARTABLE: String = "That frame cannot be restarted."

        /**
         * The thread a debugged program shows while it runs and none of its fibers is stopped, named after its module:
         * the one an editor's Pause acts on, which pauses the whole program. Fiber IDs count up from 0.
         */
        const val RUNNING_THREAD: Int = Int.MAX_VALUE

        /** Why a program that does not run under the debugger cannot be paused. */
        const val NOT_PAUSABLE: String = "The program is not running under the debugger, so it cannot be paused."

        /** A launch whose build fails runs nothing. */
        const val BUILD_FAILED: String = "Build failed; nothing was run."

        /**
         * How long code typed in the console may run on the stopped fiber: longer than any
         * expression needs, short enough that a loop does not leave the console waiting.
         */
        val CONSOLE_LIMIT: Duration = 2.seconds

        /** The launch and attach argument that sets [Limits.console], in milliseconds. */
        const val EVALUATION_TIME_LIMIT: String = "evaluationTimeLimit"

        /** The launch and attach argument that sets [Limits.onDemand], in milliseconds. */
        const val LAZY_VALUE_TIME_LIMIT: String = "lazyValueTimeLimit"

        /** The shortest time limit a launch or an attach may set. */
        val MIN_TIME_LIMIT: Duration = 100.milliseconds

        /**
         * The longest [EVALUATION_TIME_LIMIT]: a bound against code that never ends, which a client that sends `cancel`
         * may end sooner.
         */
        val MAX_EVALUATION_TIME_LIMIT: Duration = 60.seconds

        /** The longest [LAZY_VALUE_TIME_LIMIT]: nothing cancels a lazy variable's read, so a client waits that long. */
        val MAX_LAZY_VALUE_TIME_LIMIT: Duration = 30.seconds

        /** The answer to an evaluation that `cancel` ended, as DAP names it. */
        const val CANCELLED: String = "cancelled"

        /** Why a debug console line is not evaluated. */
        const val NO_EVALUATION: String =
            "Nothing is evaluated while the program runs; a line typed in the console then is its input."

        /** How long a disconnect waits for the program it stopped to report its exit. */
        private const val STOP_WAIT_SECONDS = 10L
    }

    /** Connect to the DAP client (IDE). */
    fun connect(client: XtcDebugClient) {
        this.client = client
    }

    /** The session's transport has gone: the program it launched stops. */
    fun close() {
        if (launched.get() && !ended.isDone) {
            logger.info("close: stopping run {}", runId)
            stopping.set(true)
            runs.stop(runId)
        }
        unconfigured()
    }

    /**
     * The session ends, after it has stopped its run: a launch or attach that still waits for the client's
     * configuration waits no longer. A launch then starts nothing, since its run was stopped, and reports so; an attach,
     * or a launch whose client's task runs the program, fails, so that no program takes this session's debugger.
     */
    private fun unconfigured() {
        configured.completeExceptionally(CancellationException("The debug session ended before its configuration was done"))
    }

    /**
     * DAP: initialize
     *
     * Advertises the configuration handshake and terminate, then sends `initialized` once this is answered.
     */
    override fun initialize(args: InitializeRequestArguments): CompletableFuture<Capabilities> {
        logger.info("initialize: clientID={}, adapterID={}", args.clientID, args.adapterID)
        traits =
            ClientTraits(
                lineBase = if (args.linesStartAt1 == false) -1 else 0,
                columnBase = if (args.columnsStartAt1 == false) -1 else 0,
                invalidates = args.supportsInvalidatedEvent == true,
            )
        afterResponse.execute { client?.initialized() }
        val capabilities =
            Capabilities().apply {
                supportsConfigurationDoneRequest = true
                supportsTerminateRequest = true
                supportsEvaluateForHovers = true
                supportsConditionalBreakpoints = true
                supportsHitConditionalBreakpoints = true
                supportsFunctionBreakpoints = true
                supportsDataBreakpoints = true
                supportsLogPoints = true
                supportsExceptionInfoRequest = true
                supportsExceptionFilterOptions = true
                supportsCancelRequest = true
                supportsValueFormattingOptions = true
                supportsSetVariable = true
                supportsCompletionsRequest = true
                supportsModulesRequest = true
                supportsLoadedSourcesRequest = true
                supportsStepInTargetsRequest = true
                // continue, next, stepIn and stepOut take singleThread: only the thread runs, while the others stay stopped
                supportsSingleThreadExecutionRequests = true
                supportsRestartFrame = true
                completionTriggerCharacters = arrayOf(".")
                exceptionBreakpointFilters =
                    arrayOf(
                        ExceptionBreakpointsFilter().apply {
                            filter = UNCAUGHT_EXCEPTIONS
                            label = "Uncaught Exceptions"
                            description = "Stop where an exception that nothing catches is thrown."
                            default_ = true
                            supportsCondition = true
                            conditionDescription = EXCEPTION_TYPES
                        },
                        ExceptionBreakpointsFilter().apply {
                            filter = ALL_EXCEPTIONS
                            label = "All Exceptions"
                            description = "Stop where any exception is thrown, also one that is caught."
                            default_ = false
                            supportsCondition = true
                            conditionDescription = EXCEPTION_TYPES
                        },
                    )
            }
        return CompletableFuture.completedFuture(capabilities)
    }

    /**
     * DAP: setBreakpoints
     *
     * Replaces one file's breakpoints. While a debugged program runs, they are installed at once; before it starts
     * they are pending, and `breakpoint` events report how they were installed.
     */
    override fun setBreakpoints(args: SetBreakpointsArguments): CompletableFuture<SetBreakpointsResponse> {
        val path = args.source?.path
        val lines = args.breakpoints?.map { it.line } ?: args.lines?.toList().orEmpty()
        val requests =
            args.breakpoints?.map {
                BreakpointRequest(lastBreakpoint.incrementAndGet(), it.line - traits.lineBase, it.condition, it.hitCondition, it.logMessage)
            }
                ?: lines.map { BreakpointRequest(lastBreakpoint.incrementAndGet(), it - traits.lineBase) }
        logger.info("setBreakpoints: source={}, lines={}", path, lines)
        if (path == null) {
            return CompletableFuture.completedFuture(unverified(requests, NO_SOURCE, args.source))
        }
        breakpoints[path] = SourceBreakpoints(path, requests)
        args.source?.let { sources[path] = it }
        return when {
            !launch.debugging -> CompletableFuture.completedFuture(unverified(requests, NOT_DEBUGGING, args.source))

            !debuggedRunning() -> CompletableFuture.completedFuture(unverified(requests, PENDING, args.source))

            else ->
                runs.setBreakpoints(runId, breakpoints.getValue(path)).thenApply { states ->
                    place(states, path)
                    SetBreakpointsResponse().apply { this.breakpoints = states.map { breakpoint(it, path) }.toTypedArray() }
                }
        }
    }

    /**
     * DAP: setFunctionBreakpoints
     *
     * Replaces the function breakpoints, by a method's name, which stop at the first line of the program's methods of that
     * name. Each is answered at the line of the first such method, or unverified when none has the name. They are
     * installed as breakpoints are: at once while a debugged program runs, and before it starts, pending.
     */
    override fun setFunctionBreakpoints(args: SetFunctionBreakpointsArguments): CompletableFuture<SetFunctionBreakpointsResponse> {
        val requests =
            args.breakpoints.orEmpty().map {
                FunctionBreakpointRequest(lastBreakpoint.incrementAndGet(), it.name.orEmpty(), it.condition, it.hitCondition)
            }
        logger.info("setFunctionBreakpoints: names={}", requests.map { it.name })
        functionBreakpoints = requests
        val states =
            when {
                !launch.debugging -> CompletableFuture.completedFuture(requests.map { BreakpointState(it.id, 0, false, NOT_DEBUGGING) })
                !debuggedRunning() -> CompletableFuture.completedFuture(requests.map { BreakpointState(it.id, 0, false, PENDING) })
                else -> runs.setFunctionBreakpoints(runId, requests)
            }
        return states.thenApply { installed ->
            place(installed)
            SetFunctionBreakpointsResponse().apply { breakpoints = installed.map(::breakpoint).toTypedArray() }
        }
    }

    /**
     * DAP: dataBreakpointInfo
     *
     * Names a variable of the stopped program as a data breakpoint's target: a field of a mutable object, which writes
     * change; not a local, an element, a computed property, or an expression. The field keeps its data ID for the rest
     * of the session, which does not persist.
     */
    override fun dataBreakpointInfo(args: DataBreakpointInfoArguments): CompletableFuture<DataBreakpointInfoResponse> {
        val reference = args.variablesReference
        val info =
            if (reference == null || !debuggedRunning()) {
                CompletableFuture.completedFuture(DataInfoState(null, ONLY_FIELDS))
            } else {
                runs.dataBreakpointInfo(runId, reference, args.name.orEmpty()).exceptionally { DataInfoState(null, ONLY_FIELDS) }
            }
        return info.thenApply { state ->
            DataBreakpointInfoResponse().apply {
                dataId = state.dataId
                description = state.description
                accessTypes = state.dataId?.let { arrayOf(DataBreakpointAccessType.WRITE) }
                canPersist = false
            }
        }
    }

    /**
     * DAP: setDataBreakpoints
     *
     * Replaces the data breakpoints, each on a field that `dataBreakpointInfo` named: once the field's value has
     * changed, the program stops at the next line of its service, with the reason `data breakpoint`. Only writes stop
     * it; a breakpoint for reads is not installed, nor one while no debugged program runs.
     */
    override fun setDataBreakpoints(args: SetDataBreakpointsArguments): CompletableFuture<SetDataBreakpointsResponse> {
        val given = args.breakpoints.orEmpty()
        val requests =
            given.map {
                DataBreakpointRequest(
                    lastBreakpoint.incrementAndGet(),
                    it.dataId.orEmpty(),
                    it.condition,
                    it.hitCondition,
                )
            }
        logger.info("setDataBreakpoints: dataIds={}", requests.map { it.dataId })
        val writes =
            requests.filterIndexed {
                index,
                _,
                ->
                given[index].accessType.let { it == null || it == DataBreakpointAccessType.WRITE }
            }
        val states =
            if (debuggedRunning()) {
                runs.setDataBreakpoints(runId, writes)
            } else {
                CompletableFuture.completedFuture(writes.map { BreakpointState(it.id, 0, false, NOT_WATCHING) })
            }
        return states.thenApply { installed ->
            val byId = installed.associateBy { it.id }
            SetDataBreakpointsResponse().apply {
                breakpoints = requests.map { breakpoint(byId[it.id] ?: BreakpointState(it.id, 0, false, ONLY_WRITES)) }.toTypedArray()
            }
        }
    }

    /**
     * DAP: setExceptionBreakpoints
     *
     * Chooses the exception filters: [UNCAUGHT_EXCEPTIONS] and [ALL_EXCEPTIONS], by `filters`, or by `filterOptions`
     * with a condition that names exception classes ([EXCEPTION_TYPES]); a blank condition means any exception. A
     * condition that is not names leaves its filter off, and the answer says why. While a debugged program runs they
     * apply at once; before it starts, from its first line.
     */
    override fun setExceptionBreakpoints(args: SetExceptionBreakpointsArguments?): CompletableFuture<SetExceptionBreakpointsResponse> {
        val filters = args?.filters?.toList().orEmpty()
        val options = args?.filterOptions?.toList().orEmpty()
        logger.info("setExceptionBreakpoints: filters={}, options={}", filters, options.map { it.filterId to it.condition })
        val named = options.map { it to exceptionTypes(it.condition) }
        val types = named.mapNotNull { (option, classes) -> classes?.let { option.filterId to it } }.toMap()
        val answers =
            filters.map { Breakpoint().apply { isVerified = true } } +
                named.map { (option, classes) ->
                    Breakpoint().apply {
                        isVerified = classes != null
                        message = if (classes == null) "\"${option.condition}\" is not exception classes. $EXCEPTION_TYPES" else null
                    }
                }
        val chosen = filters.toSet() + types.keys
        exceptionStops =
            ExceptionStops(
                all = ALL_EXCEPTIONS in chosen,
                uncaught = UNCAUGHT_EXCEPTIONS in chosen,
                allTypes = types[ALL_EXCEPTIONS].takeUnless { ALL_EXCEPTIONS in filters }.orEmpty(),
                uncaughtTypes = types[UNCAUGHT_EXCEPTIONS].takeUnless { UNCAUGHT_EXCEPTIONS in filters }.orEmpty(),
            )
        if (debuggedRunning()) runs.setExceptionStops(runId, exceptionStops)
        return CompletableFuture.completedFuture(SetExceptionBreakpointsResponse().apply { breakpoints = answers.toTypedArray() })
    }

    /**
     * DAP: exceptionInfo
     *
     * The exception a stopped fiber stopped the program at: its type, its text, the stack trace it carries, and
     * whether it stopped as uncaught (`unhandled`) or as any thrown one (`always`).
     */
    override fun exceptionInfo(args: ExceptionInfoArguments): CompletableFuture<ExceptionInfoResponse> {
        if (!debuggedRunning()) return failed(NOT_STOPPED)
        return runs.exceptionInfo(runId, args.threadId).answered { info ->
            info ?: throw error(NO_EXCEPTION)
            ExceptionInfoResponse().apply {
                exceptionId = info.type
                description = info.text
                breakMode = if (info.uncaught) ExceptionBreakMode.UNHANDLED else ExceptionBreakMode.ALWAYS
                details =
                    ExceptionDetails().apply {
                        typeName = info.type
                        message = info.text
                        stackTrace = info.stackTrace
                    }
            }
        }
    }

    /**
     * DAP: configurationDone. A launched or attached program starts after it, however long the client takes to send
     * it: an adapter that advertises `supportsConfigurationDoneRequest` has the client send it once it has set its
     * breakpoints, as VS Code and LSP4IJ's DAP client do in a debug and a run session alike, without waiting for the
     * launch's answer. Until then the session waits, or until it ends.
     */
    override fun configurationDone(args: ConfigurationDoneArguments?): CompletableFuture<Void> {
        logger.info("configurationDone")
        configured.complete(Unit)
        return CompletableFuture.completedFuture(null)
    }

    /**
     * DAP: launch
     *
     * Builds the module and starts it, with the breakpoints set by then, answering once it has started; a failed
     * build answers with an error after reporting the build's diagnostics as output. Arguments: `module` (a module
     * name), `moduleUri` (a source URI of the module, used in place of the name when given), `method`, `args` (an
     * array, or a comma-separated string), `cwd` or `workingDirectory`, `noDebug`, `stopOnEntry`, which stops the
     * program at its first line, `evaluationRunsProgram`, which lets the whole program run while code from the
     * console does, and the time limits [EVALUATION_TIME_LIMIT] and [LAZY_VALUE_TIME_LIMIT]. With `buildMode`
     * `gradle` or `commandLine`, the client builds and runs the module instead, with its Gradle task or the xtc
     * command, and the session attaches to the program once it connects, answering then ([DebugRuns.launchWithTask]);
     * such a run without the debugger is the task itself, so `noDebug` is refused. With `tests`, an array of
     * `{selector, kind}`, xunit runs those tests of the module instead, embedded or with the client's task. A host that
     * only attaches answers a launch at once with why ([DebugRuns.launchRefusal]).
     */
    override fun launch(args: Map<String, Any>?): CompletableFuture<Void?> {
        logger.info("launch: args={}", args)
        runs.launchRefusal?.let { return failed(it) }
        val (target, given) =
            try {
                target(args.orEmpty()) to givenLimits(args.orEmpty())
            } catch (e: IllegalArgumentException) {
                return failed(e.message ?: "Invalid launch arguments")
            }
        val task = DebugTask.of(args?.get("buildMode"))
        if (task != null && args?.get("noDebug") == true) {
            return failed("A ${task.mode} run without the debugger is the module's ${task.task}; run that instead.")
        }
        if (!launched.compareAndSet(false, true)) {
            return failed("This debug session has already launched a program.")
        }
        launch = Launch(given, args?.get("noDebug") != true, args?.get("evaluationRunsProgram") == true)
        programName = target.moduleName ?: target.module.substringAfterLast('/').substringBefore('.')
        val stopOnEntry = args?.get("stopOnEntry") == true
        if (task != null) {
            return launchWithTask(target, task, stopOnEntry)
        }
        val name = target.moduleName ?: target.module
        console(
            if (target.tests == null) {
                "Building and running $name with the embedded compiler..."
            } else {
                "Building $name with the embedded compiler and running its tests..."
            },
        )
        // a session that ends first releases the launch as well, whose stopped run then reports that it never started
        val ready =
            configured.handle { _, _ -> }.thenApply { if (launch.debugging) install(stopOnEntry) else null }
        return runs
            .launch(runId, target, events, ready)
            .handle<Void?> { result, failure ->
                if (failure != null) {
                    end(sendTerminated = false)
                    val cause = failure.unwrapped()
                    throw error("Run failed: ${cause.message}")
                }
                if (result.runId == null) {
                    end(sendTerminated = false)
                    if (result.buildReport.isNotEmpty()) {
                        output(OutputEventArgumentsCategory.STDERR, "${result.buildReport}\n")
                    }
                    throw error(BUILD_FAILED)
                }
                started = true
                if (launch.debugging) {
                    client?.thread(
                        ThreadEventArguments().apply {
                            reason = ThreadEventArgumentsReason.STARTED
                            threadId = RUNNING_THREAD
                        },
                    )
                }
                if (launch.debugging) installChanged()
                null
            }
    }

    /**
     * DAP: attach
     *
     * Attaches to a program that the launcher runs with `--debug listen:<host>:<port>`, with the breakpoints set by
     * then, answering once the program has taken them. Arguments: `port`, `host` (this machine's, `localhost` when
     * not given), `token`, the one the program was given, `stopOnEntry`, which stops a program that waits for the
     * debugger (`suspend`) at its first line, and the time limits [EVALUATION_TIME_LIMIT] and [LAZY_VALUE_TIME_LIMIT].
     * Terminate and disconnect detach: the program runs on without the session's breakpoints. The program's console
     * is its own, so the debug console only evaluates.
     */
    override fun attach(args: Map<String, Any>?): CompletableFuture<Void> {
        logger.info("attach: args={}", args)
        val (target, given) =
            try {
                attachTarget(args.orEmpty()) to givenLimits(args.orEmpty())
            } catch (e: IllegalArgumentException) {
                return failed(e.message ?: "Invalid attach arguments")
            }
        if (!launched.compareAndSet(false, true)) {
            return failed("This debug session has already launched a program.")
        }
        launch = Launch(given)
        val stopOnEntry = args?.get("stopOnEntry") == true
        console("Attaching to the program at ${target.host}:${target.port}...")
        return runs
            .attach(runId, target, events, debugSetup(stopOnEntry))
            .handle { module, failure ->
                if (failure != null) {
                    end(sendTerminated = false)
                    val cause = failure.unwrapped()
                    throw error("Attach failed: ${cause.message}")
                }
                running(module, "Attached to $module.")
                null
            }
    }

    /**
     * Has the client run [target]'s module with [task] under the debugger, and answers once the program has connected
     * and taken the debugger's setup; see [launch].
     */
    private fun launchWithTask(
        target: LaunchTarget,
        task: DebugTask,
        stopOnEntry: Boolean,
    ): CompletableFuture<Void?> {
        console("Running $programName with ${task.tool} under the debugger...")
        return runs
            .launchWithTask(runId, target, task, events, debugSetup(stopOnEntry))
            .handle<Void?> { module, failure ->
                if (failure != null) {
                    end(sendTerminated = false)
                    val cause = failure.unwrapped()
                    throw error("Run failed: ${cause.message}")
                }
                running(module, "Debugging $module, which ${task.tool} runs.")
                null
            }
    }

    /** The debugger's setup, once the client has finished its configuration; it fails if the session ends first. */
    private fun debugSetup(stopOnEntry: Boolean): CompletableFuture<DebugSetup> = configured.thenApply { install(stopOnEntry) }

    /** The debugger's setup with the breakpoints that the client has set by now, which are the installed ones from here on. */
    private fun install(stopOnEntry: Boolean): DebugSetup {
        val taken = Installed(breakpoints.toMap(), exceptionStops, functionBreakpoints)
        installed = taken
        return DebugSetup(
            taken.breakpoints.values.toList(),
            taken.exceptionStops,
            stopOnEntry,
            taken.functionBreakpoints,
            launch.limits.onDemand,
        )
    }

    /** A program the session attached to, or that the client's task runs for it, has taken the debugger's setup and runs. */
    private fun running(
        module: String,
        message: String,
    ) {
        programName = module
        started = true
        console(message)
        client?.thread(
            ThreadEventArguments().apply {
                reason = ThreadEventArgumentsReason.STARTED
                threadId = RUNNING_THREAD
            },
        )
        installChanged()
    }

    /** DAP: threads. The fibers of the stopped program, those that wait at a line first; while it runs, [RUNNING_THREAD]. */
    override fun threads(): CompletableFuture<ThreadsResponse> {
        if (!debuggedRunning()) {
            return CompletableFuture.completedFuture(ThreadsResponse().apply { threads = emptyArray() })
        }
        return runs
            .threads(runId)
            .exceptionally { emptyList() }
            .thenApply { waiting ->
                val fibers = waiting.ifEmpty { listOf(ThreadState(RUNNING_THREAD, programName)) }
                ThreadsResponse().apply {
                    threads =
                        fibers
                            .map { fiber ->
                                Thread().apply {
                                    id = fiber.id
                                    name = fiber.name
                                }
                            }.toTypedArray()
                }
            }
    }

    /** DAP: stackTrace. A stopped fiber's stack, innermost frame first. */
    override fun stackTrace(args: StackTraceArguments): CompletableFuture<StackTraceResponse> {
        if (!debuggedRunning()) {
            return CompletableFuture.completedFuture(
                StackTraceResponse().apply {
                    stackFrames = emptyArray()
                    totalFrames = 0
                },
            )
        }
        return runs.stackTrace(runId, args.threadId).answered { frames ->
            val first = args.startFrame ?: 0
            val levels = args.levels?.takeIf { it > 0 } ?: frames.size
            StackTraceResponse().apply {
                stackFrames =
                    frames
                        .drop(first)
                        .take(levels)
                        .map(::stackFrame)
                        .toTypedArray()
                totalFrames = frames.size
            }
        }
    }

    /** DAP: modules. The debugged program's modules, its own and the libraries it uses, a page at a time. */
    override fun modules(args: ModulesArguments?): CompletableFuture<ModulesResponse> {
        if (!debuggedRunning()) {
            return CompletableFuture.completedFuture(
                ModulesResponse().apply {
                    modules = emptyArray()
                    totalModules = 0
                },
            )
        }
        return runs.modules(runId).exceptionally { emptyList() }.thenApply { all ->
            val first = args?.startModule ?: 0
            val count = args?.moduleCount?.takeIf { it > 0 } ?: all.size
            ModulesResponse().apply {
                modules =
                    all
                        .drop(first)
                        .take(count)
                        .map { module ->
                            Module().apply {
                                setId(module.name)
                                name = module.name
                                path = module.sourceDir
                                version = module.version
                                isUserCode = module.own
                            }
                        }.toTypedArray()
                totalModules = all.size
            }
        }
    }

    /**
     * DAP: loadedSources. The source files of the program's modules: those of its own where they were compiled from, and
     * a bundled library's in the source bundled with it, as its frames are.
     */
    override fun loadedSources(args: LoadedSourcesArguments?): CompletableFuture<LoadedSourcesResponse> {
        if (!debuggedRunning()) {
            return CompletableFuture.completedFuture(LoadedSourcesResponse().apply { sources = emptyArray() })
        }
        return runs.modules(runId).exceptionally { emptyList() }.thenApply { modules ->
            LoadedSourcesResponse().apply {
                sources =
                    modules
                        .flatMap { module ->
                            module.sources.mapNotNull { source ->
                                (runs.librarySource(module.name, source) ?: module.sourceDir?.let { it + source })?.let { file ->
                                    Source().apply {
                                        path = file
                                        name = File(file).name
                                    }
                                }
                            }
                        }.toTypedArray()
            }
        }
    }

    /** DAP: scopes. A stopped frame's local variables; a frame of a fiber that called the stopped one has none. */
    override fun scopes(args: ScopesArguments): CompletableFuture<ScopesResponse> {
        if (!debuggedRunning()) {
            return CompletableFuture.completedFuture(ScopesResponse().apply { scopes = emptyArray() })
        }
        return runs.scopes(runId, args.frameId).answered { states ->
            ScopesResponse().apply {
                scopes =
                    states
                        .map { state ->
                            Scope().apply {
                                name = state.name
                                presentationHint = ScopePresentationHint.LOCALS
                                variablesReference = state.variablesReference
                                isExpensive = false
                            }
                        }.toTypedArray()
            }
        }
    }

    /**
     * DAP: variables. A scope's variables, or a variable's fields or elements, with `start` and `count` taking a part
     * of them; none for a reference from before the program last resumed. A lazy variable's read whose code throws,
     * or runs past its limit, fails with the reason.
     */
    override fun variables(args: VariablesArguments): CompletableFuture<VariablesResponse> {
        if (!debuggedRunning()) {
            return CompletableFuture.completedFuture(VariablesResponse().apply { variables = emptyArray() })
        }
        val filter =
            when (args.filter) {
                VariablesArgumentsFilter.NAMED -> ChildFilter.NAMED
                VariablesArgumentsFilter.INDEXED -> ChildFilter.INDEXED
                else -> ChildFilter.ALL
            }
        val hex = args.format?.hex ?: hexValues
        return runs.variables(runId, args.variablesReference, hex, filter, args.start ?: 0, args.count ?: 0).answered { states ->
            VariablesResponse().apply {
                variables =
                    states
                        .map { state ->
                            Variable().apply {
                                name = state.name
                                value = state.value
                                type = state.type.ifEmpty { null }
                                variablesReference = state.variablesReference
                                // a client that pages, such as VS Code, reads a large array's elements a part at a time
                                indexedVariables = state.elements.takeIf { it > 0 }
                                if (state.lazy) {
                                    presentationHint = VariablePresentationHint().apply { lazy = true }
                                }
                            }
                        }.toTypedArray()
            }
        }
    }

    /**
     * DAP: continue. Resumes every fiber of the stopped program; with `singleThread`, only the thread's fiber, with the
     * fibers of other services it calls, while the others stay stopped, until it stops again, which the program then is
     * at. If it ends first, the program stops at another fiber, with the reason `pause`.
     */
    override fun continue_(args: ContinueArguments?): CompletableFuture<ContinueResponse> {
        if (args?.singleThread == true) {
            if (!debuggedRunning()) return failed(NOT_CONTINUABLE)
            return beforeStops {
                runs.resumeAlone(runId, args.threadId).thenApply { continued ->
                    if (continued) ContinueResponse().apply { allThreadsContinued = false } else throw error(NOT_CONTINUABLE)
                }
            }
        }
        return beforeStops {
            if (debuggedRunning()) {
                runs.resume(runId)
            }
            CompletableFuture.completedFuture(ContinueResponse().apply { allThreadsContinued = true })
        }
    }

    /**
     * DAP: next. Steps the fiber over a call, to its next line; a return continues to the caller's next line. With
     * `singleThread`, as the other steps take it, only the fiber runs, while the others stay stopped.
     */
    override fun next(args: NextArguments): CompletableFuture<Void> = step(args.threadId, StepKind.OVER, args.singleThread == true)

    /**
     * DAP: stepIn. Steps the fiber to the next line it reaches, also in a method that it calls; with a `targetId`, into
     * that call of its line, which [stepInTargets] gave.
     */
    override fun stepIn(args: StepInArguments): CompletableFuture<Void> {
        val alone = args.singleThread == true
        val target = args.targetId ?: return step(args.threadId, StepKind.IN, alone)
        if (!debuggedRunning()) return failed(NOT_STOPPED)
        return beforeStops {
            runs.stepInto(runId, args.threadId, target, alone).thenApply<Void> { stepped ->
                if (stepped) null else throw error(NOT_STOPPED)
            }
        }
    }

    /** DAP: stepInTargets. The calls that a stopped frame's line makes, in the order of its code, which stepIn goes into. */
    override fun stepInTargets(args: StepInTargetsArguments): CompletableFuture<StepInTargetsResponse> {
        if (!debuggedRunning()) {
            return CompletableFuture.completedFuture(StepInTargetsResponse().apply { targets = emptyArray() })
        }
        return runs.stepInTargets(runId, args.frameId).exceptionally { emptyList() }.thenApply { calls ->
            StepInTargetsResponse().apply {
                targets =
                    calls
                        .map { call ->
                            StepInTarget().apply {
                                id = call.id
                                label = call.label
                            }
                        }.toTypedArray()
            }
        }
    }

    /**
     * DAP: restartFrame. The frame's caller calls it again, once its fiber has left it and the frames above it without
     * running more of their code; the program stops again, with the reason `restart`, at the call's first line. Only a
     * frame with `canRestart` can: one that the program's own code called, of a fiber that waits at a line.
     */
    override fun restartFrame(args: RestartFrameArguments): CompletableFuture<Void> {
        logger.info("restartFrame: frameId={}", args.frameId)
        if (!debuggedRunning()) return failed(NOT_RESTARTABLE)
        return beforeStops {
            runs
                .restartFrame(runId, args.frameId)
                .thenApply<Void> { restarted -> if (restarted) null else throw error(NOT_RESTARTABLE) }
        }
    }

    /** DAP: stepOut. Steps the fiber until its method returns, to the caller's next line. */
    override fun stepOut(args: StepOutArguments): CompletableFuture<Void> = step(args.threadId, StepKind.OUT, args.singleThread == true)

    /**
     * DAP: pause. The program stops, with the reason `pause`, at the next line any of its fibers reaches; one whose
     * fibers all wait, for input say, stops when one of them next runs. A stopped program stays as it is, unless a
     * fiber runs alone in its stop, after a `continue` or step with `singleThread`: that fiber stops at its next line.
     */
    override fun pause(args: PauseArguments?): CompletableFuture<Void> {
        if (!debuggedRunning()) return failed(NOT_PAUSABLE)
        return beforeStops { if (runs.pause(runId)) CompletableFuture.completedFuture<Void>(null) else failed(NOT_PAUSABLE) }
    }

    /**
     * DAP: evaluate
     *
     * In a stopped frame, a watch, a hover or a line typed in the debug console evaluates an expression, such as
     * `point.x + 1` or `ints[i] > 0`, without running the program's code; what cannot be evaluated fails with the
     * reason. What that refuses in a console line, such as a call, runs as code on the stopped fiber, for at most
     * [Limits.console], the launch's own or the session's, and answers with its value's `toString()`; `cancel` ends it
     * sooner, with [CANCELLED], and so does a cancel of the answer, by a client in this process. Once code has run,
     * `invalidated` tells a client that takes it that the variables may have changed.
     * Without a frame, as while the program runs, a line typed in the debug console is the program's console input.
     */
    override fun evaluate(args: EvaluateArguments): CompletableFuture<EvaluateResponse> {
        val frameId = args.frameId
        if (frameId != null && debuggedRunning()) {
            val hex = args.format?.hex ?: hexValues
            val read = runs.evaluate(runId, frameId, args.expression, hex)
            val evaluation = Evaluation()
            val value =
                if (args.context == EvaluateArgumentsContext.REPL) {
                    // a line typed in the console is code, which runs, unless reading it as a path does without
                    // running any: that changes nothing, and shows a value as the Variables view does
                    val seq = handling.get()?.also { evaluations[it] = evaluation }
                    read
                        .exceptionallyCompose {
                            evaluation.start {
                                val program = launch.evaluationRunsProgram
                                runs.run(runId, frameId, args.expression, launch.limits.console, program, hex).also { run ->
                                    run.whenComplete { _, _ -> ran(program) }
                                }
                            }
                        }.whenComplete { _, _ -> seq?.let(evaluations::remove) }
                } else {
                    read
                }
            val answer =
                value.handle { state, failure ->
                    if (failure != null) {
                        val cause = failure.unwrapped()
                        throw error(if (cause is CancellationException) CANCELLED else cause.message ?: cause.toString())
                    }
                    EvaluateResponse().apply {
                        result = state.value
                        type = state.type.ifEmpty { null }
                        variablesReference = state.variablesReference
                        indexedVariables = state.elements.takeIf { it > 0 }
                    }
                }
            answer.whenComplete { _, _ -> if (answer.isCancelled) evaluation.cancel() }
            return answer
        }
        if (args.context != EvaluateArgumentsContext.REPL) {
            return failed(NO_EVALUATION)
        }
        if (!launched.get() || ended.isDone) {
            return failed("The program is not running, so it cannot read that line.")
        }
        if (!runs.input(runId, "${args.expression}\n")) {
            return failed("The program takes no input from here, so it cannot read that line.")
        }
        return CompletableFuture.completedFuture(
            EvaluateResponse().apply {
                result = ""
                variablesReference = 0
            },
        )
    }

    /**
     * DAP: setVariable
     *
     * Changes a stopped frame's local, an object's field or an array's element, which `variablesReference` read, to
     * the value of an expression, such as `5`, `n * 2` or `"text"`, evaluated without running the program's code; what
     * cannot take the value, as a variable of another type or a field of an immutable object, fails with the reason.
     * The answer is the variable's new value, which the client shows; the program goes on with it once it resumes.
     */
    override fun setVariable(args: SetVariableArguments): CompletableFuture<SetVariableResponse> {
        if (!debuggedRunning()) return failed("The program is not stopped, so its variables cannot be changed.")
        val hex = args.format?.hex ?: hexValues
        return runs.setVariable(runId, args.variablesReference, args.name, args.value, hex).handle { state, failure ->
            if (failure != null) {
                val cause = failure.unwrapped()
                throw error(cause.message ?: cause.toString())
            }
            SetVariableResponse().apply {
                value = state.value
                type = state.type.ifEmpty { null }
                variablesReference = state.variablesReference
                indexedVariables = state.elements.takeIf { it > 0 }
            }
        }
    }

    /**
     * DAP: completions
     *
     * Completes the name typed in the debug console where its cursor is, at `column` of `line` of `text`, in the
     * stopped frame: after a dot, with the members of the value before it, which is evaluated without running the
     * program's code, otherwise with the frame's variables, `this`, and the members of `this`. The items are the names
     * that start with what is typed of the name, which they replace: `length` characters before the cursor. Without a
     * frame, or one of the stopped program's, there are none.
     */
    override fun completions(args: CompletionsArguments): CompletableFuture<CompletionsResponse> {
        val frameId = args.frameId
        if (frameId == null ||
            !debuggedRunning()
        ) {
            return CompletableFuture.completedFuture(CompletionsResponse().apply { targets = emptyArray() })
        }
        val text = args.text
        val lines = text.split('\n')
        val line = ((args.line ?: (1 + traits.lineBase)) - traits.lineBase - 1).coerceIn(0, lines.lastIndex)
        val offset = lines.take(line).sumOf { it.length + 1 } + (args.column - traits.columnBase - 1).coerceIn(0, lines[line].length)
        return runs.completions(runId, frameId, text, offset).handle { state, failure ->
            if (failure != null) logger.debug("completions: none, {}", failure.message)
            // no start: DAP measures it in the client's column base, but adapters send it 0-based and LSP4IJ and VS
            // Code read it so, although both say columns start at 1 (UP43); with the length alone, both replace the
            // typed part before the cursor
            val typed = state?.length?.takeIf { it > 0 }
            CompletionsResponse().apply {
                targets =
                    state
                        ?.items
                        .orEmpty()
                        .map { item ->
                            CompletionItem().apply {
                                label = item.label
                                type = CompletionItemType.valueOf(item.kind.uppercase())
                                length = typed
                            }
                        }.toTypedArray()
            }
        }
    }

    /**
     * `xtc/valueFormat`, a request of this adapter's own: shows integers in hexadecimal ([ValueFormat.hex]), or in
     * decimal, for the `variables` and `evaluate` requests that name no `format`, until it is set again. VS Code's
     * Variables view sets it from the Ecstasy extension's "Show Values as Hexadecimal" item, since VS Code never sends a
     * format itself (UP38); a client that takes `invalidated` is then told to read the variables again.
     */
    @JsonRequest("xtc/valueFormat")
    fun valueFormat(args: ValueFormat?): CompletableFuture<Void> {
        hexValues = args?.hex == true
        if (traits.invalidates && debuggedRunning()) {
            client?.invalidated(InvalidatedEventArguments().apply { areas = arrayOf(InvalidatedAreas.VARIABLES) })
        }
        return CompletableFuture.completedFuture(null)
    }

    /**
     * DAP: cancel
     *
     * Ends a console evaluation that runs code, which `requestId` names, before its time limit; it then answers with
     * [CANCELLED]. Any other request is answered too soon to be cancelled, so its cancel does nothing.
     */
    override fun cancel(args: CancelArguments?): CompletableFuture<Void> {
        args?.requestId?.let(evaluations::get)?.cancel()
        return CompletableFuture.completedFuture(null)
    }

    /**
     * Handles one request, whose `seq` is [seq], with [handle]: the endpoint calls each request's method through this,
     * so that the method knows which request it answers, and a later `cancel` can name it. Once [handle] returns, lsp4j
     * has sent an answer that was ready, or will send it when it is.
     */
    internal fun <T> receiving(
        seq: Int?,
        handle: () -> T,
    ): T {
        val after = mutableListOf<() -> Unit>()
        handling.set(seq)
        handled.set(after)
        try {
            return handle()
        } finally {
            handling.remove()
            handled.remove()
            after.forEach { it() }
        }
    }

    /**
     * Sets the program going with [start], and holds the stops it reports until the request's response is out: DAP
     * sends a step's response before the `stopped` event where the step ends, and a short step can stop before the
     * program answers it. lsp4j sends the response when the returned future completes, while [receiving] still handles
     * the request or later on the thread that completes it, so the stops go out once both are done.
     */
    private fun <T> beforeStops(start: () -> CompletableFuture<T>): CompletableFuture<T> {
        synchronized(heldStops) { unanswered++ }
        val after = handled.get()
        val waiting = AtomicInteger(if (after == null) 1 else 2)
        val done = { if (waiting.decrementAndGet() == 0) releaseStops() }
        after?.add(done)
        val answer = CompletableFuture<T>()
        val started =
            try {
                start()
            } catch (e: RuntimeException) {
                CompletableFuture.failedFuture(e)
            }
        started.whenComplete { value, error ->
            if (error == null) answer.complete(value) else answer.completeExceptionally(error)
            done()
        }
        return answer
    }

    /** One request that set the program going is answered; once none is left, the stops held back go out in order. */
    private fun releaseStops() =
        synchronized(heldStops) {
            if (--unanswered == 0) {
                heldStops.forEach(::sendStopped)
                heldStops.clear()
            }
        }

    /** DAP: terminate. Stops the program, whose exit then ends the session; with no program, it ends at once. */
    override fun terminate(args: TerminateArguments?): CompletableFuture<Void> {
        logger.info("terminate: restart={}", args?.restart)
        stopping.set(true)
        if (!launched.get() || ended.isDone || !runs.stop(runId)) {
            end(sendTerminated = true)
        }
        unconfigured()
        return CompletableFuture.completedFuture(null)
    }

    /** DAP: disconnect. Stops the program the session launched, and answers once it has exited. */
    override fun disconnect(args: DisconnectArguments?): CompletableFuture<Void?> {
        logger.info("disconnect: restart={}, terminateDebuggee={}", args?.restart, args?.terminateDebuggee)
        if (!launched.get() || ended.isDone) {
            return CompletableFuture.completedFuture(null)
        }
        stopping.set(true)
        runs.stop(runId)
        unconfigured()
        return ended.copy().completeOnTimeout(Unit, STOP_WAIT_SECONDS, SECONDS).thenApply<Void?> { null }
    }

    private val events =
        object : ProgramEvents {
            override fun output(text: String) = output(OutputEventArgumentsCategory.STDOUT, text)

            override fun tested(event: TestEvent) {
                client?.xtcTest(event)
            }

            override fun exited(
                code: Long?,
                error: String?,
            ) {
                if (error != null) {
                    output(OutputEventArgumentsCategory.STDERR, "\n$error\n")
                }
                val exitCode = code?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt() ?: 1
                // a program that the session stopped did not finish: the worker reports its exit code as 143
                console(if (stopping.get()) "\nProcess stopped" else "\nProcess finished with exit code $exitCode")
                client?.exited(ExitedEventArguments().apply { this.exitCode = exitCode })
                end(sendTerminated = true)
            }

            override fun breakpoints(
                path: String,
                states: List<BreakpointState>,
            ) = changed(path, states)

            override fun functionBreakpoints(states: List<BreakpointState>) = functionsChanged(states)

            override fun logged(text: String) = output(OutputEventArgumentsCategory.CONSOLE, "$text\n")

            override fun stopped(stop: StopState) =
                synchronized(heldStops) {
                    if (unanswered > 0) heldStops += stop else sendStopped(stop)
                }

            override fun detached(reason: String?) {
                console(reason ?: "\nDetached from $programName, which runs on.")
                end(sendTerminated = true)
            }
        }

    private fun sendStopped(stop: StopState) {
        unevaluated(stop)?.let(::console)
        client?.stopped(
            StoppedEventArguments().apply {
                reason = stop.reason
                description = stop.description
                // the exception's type and text, which editors show beside the stop
                text = stop.description.takeIf { stop.reason == StoppedEventArgumentsReason.EXCEPTION }
                threadId = stop.threadId
                allThreadsStopped = true
                hitBreakpointIds = stop.breakpointIds.takeIf { it.isNotEmpty() }?.toTypedArray()
            },
        )
    }

    /**
     * For a stop at a breakpoint whose condition cannot be evaluated, the console line that says so: the breakpoint's
     * file and line, its condition, and why. The stop's description says why too, but not every client shows it:
     * LSP4IJ shows a stop's description only for exceptions and data breakpoints, while every client shows console
     * output. Null for any other stop.
     */
    private fun unevaluated(stop: StopState): String? {
        val why = stop.description?.takeIf { it.startsWith(UNEVALUATED_CONDITION) }?.removePrefix(UNEVALUATED_CONDITION) ?: return null
        val id = stop.breakpointIds.singleOrNull() ?: return null
        val condition =
            (breakpoints.values + installed.breakpoints.values)
                .firstNotNullOfOrNull { file ->
                    file.breakpoints.firstOrNull { it.id == id }
                }?.condition
                ?: (functionBreakpoints + installed.functionBreakpoints).firstOrNull { it.id == id }?.condition
        val at = placed[id]?.let { (path, line) -> " at $path:$line" }.orEmpty()
        return "The condition ${condition?.let { "`$it` " }.orEmpty()}of the breakpoint$at cannot be evaluated: $why"
    }

    /** Remembers where the program installed the breakpoints of [states], in the file at [path] or at their own. */
    private fun place(
        states: List<BreakpointState>,
        path: String? = null,
    ) {
        states.filter { it.verified }.forEach { state -> (path ?: state.path)?.let { placed[state.id] = it to state.line } }
    }

    /** Steps a stopped fiber, [alone] if so asked; the stop where the step ends is reported as a `stopped` event. */
    private fun step(
        threadId: Int,
        kind: StepKind,
        alone: Boolean,
    ): CompletableFuture<Void> {
        if (!debuggedRunning()) return failed(NOT_STOPPED)
        return beforeStops {
            runs.step(runId, threadId, kind, alone).thenApply<Void> { stepped ->
                if (stepped) null else throw error(NOT_STOPPED)
            }
        }
    }

    /**
     * Code has run on a stopped fiber: what it changed may show in the variables, which the client reads again, and
     * after a run of the whole [program], also the threads and stacks, since its other fibers moved.
     */
    private fun ran(program: Boolean) {
        if (traits.invalidates) {
            val area = if (program) InvalidatedAreas.ALL else InvalidatedAreas.VARIABLES
            client?.invalidated(InvalidatedEventArguments().apply { areas = arrayOf(area) })
        }
    }

    /** True while a debugged program runs, stopped or not. */
    private fun debuggedRunning() = launch.debugging && started && !ended.isDone

    /** Installs the breakpoints, function breakpoints and exception filters the client changed after the program's were taken, before it started. */
    private fun installChanged() {
        val taken = installed
        breakpoints.forEach { (path, current) ->
            if (taken.breakpoints[path] !== current) {
                runs.setBreakpoints(runId, current).thenAccept { states -> changed(path, states) }
            }
        }
        if (exceptionStops != taken.exceptionStops) runs.setExceptionStops(runId, exceptionStops)
        if (functionBreakpoints !== taken.functionBreakpoints) {
            runs.setFunctionBreakpoints(runId, functionBreakpoints).thenAccept(::functionsChanged)
        }
    }

    /** Tells the client how a file's breakpoints were installed. */
    private fun changed(
        path: String,
        states: List<BreakpointState>,
    ) {
        place(states, path)
        states.forEach { state ->
            client?.breakpoint(
                BreakpointEventArguments().apply {
                    reason = BreakpointEventArgumentsReason.CHANGED
                    breakpoint = breakpoint(state, path)
                },
            )
        }
    }

    /** Tells the client how the function breakpoints were installed. */
    private fun functionsChanged(states: List<BreakpointState>) {
        place(states)
        states.forEach { state ->
            client?.breakpoint(
                BreakpointEventArguments().apply {
                    reason = BreakpointEventArgumentsReason.CHANGED
                    breakpoint = breakpoint(state)
                },
            )
        }
    }

    /**
     * A breakpoint that is not of a file: a function breakpoint, at the first line of the first method of its name if one
     * has it, or a data breakpoint, which has no line.
     */
    private fun breakpoint(state: BreakpointState) =
        Breakpoint().apply {
            id = state.id
            isVerified = state.verified
            message = state.message
            state.path?.let { path ->
                line = state.line + traits.lineBase
                source = sources[path] ?: Source().apply { this.path = path }
            }
        }

    private fun breakpoint(
        state: BreakpointState,
        path: String,
    ) = Breakpoint().apply {
        id = state.id
        isVerified = state.verified
        line = state.line + traits.lineBase
        message = state.message
        source = sources[path] ?: Source().apply { this.path = path }
    }

    private fun unverified(
        requests: List<BreakpointRequest>,
        reason: String,
        file: Source?,
    ) = SetBreakpointsResponse().apply {
        breakpoints =
            requests
                .map { request ->
                    Breakpoint().apply {
                        id = request.id
                        isVerified = false
                        message = reason
                        line = request.line + traits.lineBase
                        source = file
                    }
                }.toTypedArray()
    }

    private fun stackFrame(frame: FrameState) =
        StackFrame().apply {
            id = frame.id
            name = frame.name
            // a bundled library's frame is shown in the source its code was compiled from, and a frame of its method that
            // has no line of its own, such as a native method's, at that method's declaration there
            val module = frame.module
            val sourcePath = frame.source
            val library = if (module != null && sourcePath != null) runs.librarySource(module, sourcePath) else null
            val shown = library ?: frame.path
            shown?.let { file ->
                source =
                    Source().apply {
                        path = file
                        name = File(file).name
                    }
            }
            val declared =
                if (module != null && sourcePath != null && library != null && frame.line == 0) {
                    runs.libraryLine(module, sourcePath, frame.name)
                } else {
                    null
                }
            line = (declared ?: frame.line) + traits.lineBase
            column = if (shown == null) 0 else 1 + traits.columnBase
            canRestart = frame.restartable
        }

    private fun end(sendTerminated: Boolean) {
        ended.complete(Unit)
        if (sendTerminated && terminated.compareAndSet(false, true)) {
            client?.terminated(TerminatedEventArguments())
        }
    }

    private fun console(line: String) = output(OutputEventArgumentsCategory.CONSOLE, "$line\n")

    private fun output(
        category: String,
        text: String,
    ) {
        client?.output(
            OutputEventArguments().apply {
                this.category = category
                output = text
            },
        )
    }

    /** The exception classes an exception filter's condition names; none for a blank one, and null if it is not names. */
    private fun exceptionTypes(condition: String?): List<String>? {
        if (condition.isNullOrBlank()) return emptyList()
        val names = condition.split(',').map { it.trim() }
        return names.takeIf { it.all(EXCEPTION_TYPE::matches) }
    }

    /** The limits that a launch's or an attach's arguments set, each in place of [limits]' own. */
    private fun givenLimits(args: Map<String, Any>) =
        Limits(
            console = timeLimit(args, EVALUATION_TIME_LIMIT, MAX_EVALUATION_TIME_LIMIT) ?: limits.console,
            onDemand = timeLimit(args, LAZY_VALUE_TIME_LIMIT, MAX_LAZY_VALUE_TIME_LIMIT) ?: limits.onDemand,
        )

    /**
     * The time limit that the argument [name] gives, in milliseconds, or null when not given; one shorter than
     * [MIN_TIME_LIMIT] or longer than [maximum] is refused.
     */
    private fun timeLimit(
        args: Map<String, Any>,
        name: String,
        maximum: Duration,
    ): Duration? {
        val given = args[name] ?: return null
        // a client's JSON numbers arrive as doubles
        val millis =
            when (given) {
                is Number -> given.toDouble()
                is String -> given.trim().toDoubleOrNull()
                else -> null
            }?.takeIf { it.isFinite() }
        return millis?.toLong()?.milliseconds?.takeIf { it in MIN_TIME_LIMIT..maximum }
            ?: throw IllegalArgumentException(
                "$name is a number of milliseconds from ${MIN_TIME_LIMIT.inWholeMilliseconds} to ${maximum.inWholeMilliseconds}",
            )
    }

    private fun attachTarget(args: Map<String, Any>): AttachTarget {
        val port =
            when (val given = args["port"]) {
                is Number -> given.toInt()
                is String -> given.trim().toIntOrNull()
                else -> null
            }?.takeIf { it in 1..65535 } ?: throw IllegalArgumentException("An attach requires the port the program listens on")
        return AttachTarget(
            host = (args["host"] as? String)?.takeIf { it.isNotBlank() } ?: "localhost",
            port = port,
            token = (args["token"] as? String)?.takeIf { it.isNotEmpty() },
        )
    }

    private fun target(args: Map<String, Any>): LaunchTarget {
        val name = (args["module"] as? String)?.takeIf { it.isNotBlank() }
        val uri = (args["moduleUri"] as? String)?.takeIf { it.isNotBlank() }
        val module = uri ?: name ?: throw IllegalArgumentException("A launch requires a module")
        val arguments =
            when (val given = args["args"]) {
                null -> emptyList()
                is String -> given.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                is List<*> -> given.map { it.toString() }
                else -> throw IllegalArgumentException("Launch arguments must be an array or a comma-separated string")
            }
        return LaunchTarget(
            module = module,
            moduleName = name,
            method = (args["method"] as? String)?.takeIf { it.isNotBlank() },
            args = arguments,
            workingDirectory = ((args["workingDirectory"] ?: args["cwd"]) as? String)?.takeIf { it.isNotBlank() },
            tests = tests(args["tests"]),
        )
    }

    /** A launch's `tests`: each with its xunit `selector` and its `kind`; null when the launch runs no tests. */
    private fun tests(given: Any?): List<TestSelector>? =
        when (given) {
            null -> null

            is List<*> ->
                given.map { test ->
                    val fields = test as? Map<*, *> ?: throw IllegalArgumentException("A test is an object with a selector and a kind")
                    TestSelector(fields["selector"]?.toString().orEmpty(), fields["kind"]?.toString() ?: "test")
                }

            else -> throw IllegalArgumentException("Launch tests must be an array")
        }

    private fun error(message: String) = ResponseErrorException(ResponseError(ResponseErrorCode.RequestFailed, message, null))

    /**
     * [answer] of this future's value; its failure answers the request with its reason, as LSP4J would otherwise answer
     * an exception with "Internal error.", while a cancellation stays one, and an error response stays as it is.
     */
    private fun <T, R> CompletableFuture<T>.answered(answer: (T) -> R): CompletableFuture<R> =
        handle { value, failure ->
            if (failure == null) return@handle answer(value)
            val cause = failure.unwrapped()
            throw when (cause) {
                is CancellationException, is ResponseErrorException -> cause
                else -> error(cause.message ?: cause.toString())
            }
        }

    /**
     * A console evaluation in progress, which `cancel` ends: before its code starts to run, it then never does, and
     * while it runs, the run ends.
     */
    private class Evaluation {
        @Volatile
        private var cancelled = false

        @Volatile
        private var run: CompletableFuture<*>? = null

        /** Starts the evaluation's run, unless it was cancelled first. */
        fun <T> start(run: () -> CompletableFuture<T>): CompletableFuture<T> {
            if (cancelled) return CompletableFuture.failedFuture(CancellationException())
            return run().also {
                this.run = it
                // a cancel between the check and now has no run to end yet
                if (cancelled) it.cancel(false)
            }
        }

        fun cancel() {
            cancelled = true
            run?.cancel(false)
        }
    }

    private fun <T> failed(message: String): CompletableFuture<T> = CompletableFuture.failedFuture(error(message))
}
