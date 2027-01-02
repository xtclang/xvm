package org.xvm.lsp.server

import org.eclipse.lsp4j.services.LanguageClient
import org.slf4j.LoggerFactory
import org.xvm.debug.AttachTarget
import org.xvm.debug.BreakpointRequest
import org.xvm.debug.BreakpointState
import org.xvm.debug.ChildFilter
import org.xvm.debug.CompletionsState
import org.xvm.debug.DataBreakpointRequest
import org.xvm.debug.DataInfoState
import org.xvm.debug.DebugSetup
import org.xvm.debug.DebugTask
import org.xvm.debug.ExceptionInfoState
import org.xvm.debug.ExceptionStops
import org.xvm.debug.FrameState
import org.xvm.debug.FunctionBreakpointRequest
import org.xvm.debug.LaunchTarget
import org.xvm.debug.ModuleState
import org.xvm.debug.ProgramEvents
import org.xvm.debug.ScopeState
import org.xvm.debug.SourceBreakpoints
import org.xvm.debug.StepKind
import org.xvm.debug.StepTargetState
import org.xvm.debug.StopState
import org.xvm.debug.ThreadState
import org.xvm.debug.VariableState
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.composeCancellable
import org.xvm.lsp.adapter.mapCancellable
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkBuildOutput
import org.xvm.lsp.adapter.xdk.XdkBuildResult
import org.xvm.lsp.adapter.xdk.XdkRunSettings
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.adapter.xdk.XdkTest
import org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.DebugTaskParams
import org.xvm.lsp.protocol.DebugTaskResult
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunInputParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.RunResponse
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestEventParams
import org.xvm.lsp.protocol.TestSelector
import org.xvm.lsp.protocol.WholeLines
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.unwrapped
import org.xvm.lsp.run.AttachedProgram
import org.xvm.lsp.run.JvmOptions
import org.xvm.lsp.run.RunDebugClient
import org.xvm.lsp.run.RunWorkerProcess
import org.xvm.lsp.util.snapshot
import org.xvm.tool.TestRunner
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Embedded build and run for IDE clients: builds through the compiler adapter's serialized queue, then runs
 * the built module in the execution worker JVM. Clients that do not implement [XtcClientProtocol] can still
 * build; runs then have nowhere to report.
 *
 * Where the imported Gradle build model says what the module's Gradle project runs it with ([runSettings]), a run
 * takes the method and arguments of its `xtcRun` where the run gives none, and runs with the JVM options of `xtcRun`,
 * or of `xtcTest` for a run of tests, but for those that [JvmOptions] leaves out; the run's output says, ahead of the
 * program's, which it took and which it left out, which options hold a relative path, what the model's export could
 * not read, and that it is on the interpreter where the project asks for the JIT, which no embedded run uses. The
 * server builds and runs only with its own XDK: a module whose Gradle build compiles it with another one, as the model
 * names it, has no embedded build, run or debug session, which [XdkAdapter.buildAsync] refuses, and its workspace folder
 * builds and runs with Gradle ([XdkAdapter.gradleFolders]).
 */
internal class EmbeddedRuns(
    /** The language service, whose compiler builds; none for the debug adapter's stdio mode, which only attaches. */
    private val adapter: Adapter?,
    private val client: () -> LanguageClient?,
    private val worker: RunWorkerProcess = RunWorkerProcess(),
    /** How long attaching to a program waits for it to answer, [AttachedProgram.CONNECT_LIMIT] unless a test lifts it. */
    private val attachLimit: Duration = AttachedProgram.CONNECT_LIMIT,
    /** What each source module's Gradle project runs it with, by module name, from the build model that the server applied. */
    private val runSettings: () -> Map<String, XdkRunSettings> = { emptyMap() },
    /** Gives a Gradle command of the client's what the user types; false when no such command runs. */
    private val gradleInput: (RunInputParams) -> Boolean = { false },
    /** Says the run ID of a Gradle command that the client is to start, before it is asked to; the answer ends that. */
    private val expectGradle: (String) -> () -> Unit = { {} },
    /** Makes what the modules it is given are compiled from and no one edits, and answers what it did, for people to read. */
    private val makeInputs: (List<String>) -> CompletableFuture<List<String>> = { CompletableFuture.completedFuture(emptyList()) },
    /** The workspace's folders, where the debugger finds the sources of a module that no source graph names. */
    private val folders: () -> List<File> = { emptyList() },
) : Closeable {
    private val workerIds = ConcurrentHashMap<String, Long>()

    /** The programs a debugger attached to, by run ID, while it is attached. */
    private val attached = ConcurrentHashMap<String, AttachedProgram>()

    /** The tasks that run programs under the debugger for the client, by run ID, until their program ends. */
    private val taskRuns = ConcurrentHashMap<String, TaskRun>()

    /** The sources each run under the debugger was compiled from, by run ID, while it runs. */
    private val compiled = ConcurrentHashMap<String, CompiledSources>()

    /** The breakpoints of each run under the debugger as its program has them, by run ID, while it runs. */
    private val placements = ConcurrentHashMap<String, RunPlacements>()

    /** A debugged run's breakpoints, each file's by its canonical file, and the session's [events], which hear of them. */
    private class RunPlacements(
        val events: ProgramEvents,
    ) {
        val files = ConcurrentHashMap<File, FilePlacement>()
    }

    /**
     * One file's breakpoints in a debugged program: the session's [path] for the file, the [requests] the program has, on
     * their compiled lines, the [installed] states it gave them, on the lines it put them, compiled lines too, and the
     * states the session was last [told], by ID, on the lines of the file's text then.
     */
    private data class FilePlacement(
        val path: String,
        val requests: List<BreakpointRequest>,
        val installed: List<BreakpointState>,
        val told: Map<Int, BreakpointState>,
    )

    /** Input typed while a run is still building, forwarded in order when the program starts. */
    private val waiting = HashMap<String, WaitingInput>()
    private val inputLock = Any()

    /**
     * A task of the client's, [kind], that runs a program under the debugger, and where the debugger waits for it to
     * connect.
     */
    private class TaskRun(
        val kind: DebugTask,
        /** The ID of the task's Gradle command, which takes the program's input; null for tests, which read none. */
        val inputRunId: String?,
        val task: CompletableFuture<DebugTaskResult>,
        val server: ServerSocket,
        /** The Gradle setting that asks for the JIT, which cannot be debugged, as a message names it; null for none, or for `xtc`. */
        val jitSetBy: String?,
    ) {
        @Volatile
        var stopped = false

        /** Ends the task, and the program with it, as a canceled Gradle run or xtc command ends, and stops waiting for it. */
        fun stop() {
            stopped = true
            task.cancel(true)
            val _ = runCatching { server.close() }
        }
    }

    private class WaitingInput {
        val text = StringBuilder()
        var ended = false

        /** Stopped before the program started, which it then never does. */
        var stopped = false

        /** The run's build, which a stop before the program starts cancels, and its compile with it. */
        var build: CompletableFuture<XdkBuildResult>? = null
    }

    /** A client's cancellation of the request, as when VS Code's build terminal closes, stops the build. */
    fun build(params: BuildParams): CompletableFuture<BuildResponse> =
        compiler()
            ?.let { build(it, params.module, folder = params.folder, rebuild = params.rebuild == true, write = params.write == true) }
            ?.mapCancellable(::response)
            ?: unsupported()

    /** The compiler's build of [target] and the like ([XdkAdapter.buildAsync]), once Gradle has made what it compiles from. */
    private fun build(
        compiler: XdkAdapter,
        target: String?,
        fallback: String? = null,
        folder: String? = null,
        rebuild: Boolean = false,
        write: Boolean = false,
    ): CompletableFuture<XdkBuildResult> =
        makeInputs(compiler.builtModules(target, fallback, folder)).composeCancellable { notes ->
            compiler.buildAsync(target, rebuild, fallback, folder, write).mapCancellable { it.copy(notes = notes) }
        }

    fun run(params: RunParams): CompletableFuture<RunResponse> {
        val runId = params.runId ?: UUID.randomUUID().toString()
        return launch(
            params.copy(runId = runId),
            object : ProgramEvents {
                override fun output(text: String) {
                    (client() as? XtcClientProtocol)?.runOutput(RunOutputParams(runId, text))
                }

                override fun tested(event: TestEvent) {
                    (client() as? XtcClientProtocol)?.testEvent(TestEventParams(runId, event))
                }

                override fun exited(
                    code: Long?,
                    error: String?,
                ) {
                    (client() as? XtcClientProtocol)?.runExited(RunExitedParams(runId, code, error))
                }
            },
        )
    }

    /**
     * Builds the module and, if the build succeeds, runs it once [ready] completes, as `xtc/run` does at once and a
     * debug session does after its client's configuration. [ready]'s value is the debugger's setup before the
     * program's first line, or null to run it without the debugger. [events] receives the program's output and its
     * single exit, also when the run is stopped before the program starts, and a debugged run's breakpoints and stops.
     */
    internal fun launch(
        params: RunParams,
        events: ProgramEvents,
        ready: CompletionStage<out DebugSetup?> = CompletableFuture.completedFuture(null),
    ): CompletableFuture<RunResponse> {
        val module = params.module ?: return CompletableFuture.failedFuture(IllegalArgumentException("A run requires a module"))
        val compiler = compiler() ?: return unsupported()
        val runId = params.runId ?: UUID.randomUUID().toString()
        synchronized(inputLock) { waiting[runId] = WaitingInput() }
        val building = build(compiler, module, params.moduleName)
        // a run stopped before its build was asked for cancels it at once, out of the lock, as the build's end goes to
        // the run
        val stopped =
            synchronized(inputLock) {
                waiting[runId]?.let {
                    it.build = building
                    it.stopped
                } == true
            }
        if (stopped) building.cancel(true)
        return building
            .handle { result, failure -> result to failure }
            .thenCompose { (result, failure) ->
                if (failure != null) return@thenCompose stoppedBuild(runId, building, failure, events)
                val build = response(result)
                val target = result.modules.lastOrNull()
                if (!result.succeeded || target == null) {
                    logger.info(
                        "run not started: run={} build={} outcome={}",
                        runId,
                        result.id,
                        if (result.cancelled) "cancelled" else "failed",
                    )
                    synchronized(inputLock) { waiting.remove(runId) }
                    return@thenCompose CompletableFuture.completedFuture(RunResponse(build = build))
                }
                ready.thenApply { setup ->
                    start(runId, params, result, target.name, setup, if (params.tests == null) events else TestLines(events))
                    RunResponse(runId, build)
                }
            }.whenComplete { _, failure -> if (failure != null) synchronized(inputLock) { waiting.remove(runId) } }
    }

    /**
     * The answer to a run whose build ended with [failure]: a build canceled by a stop of its run, which
     * [WaitingInput.build] has, is the run's end before its program started, which [events] hears; any other failure is
     * the run's.
     */
    private fun stoppedBuild(
        runId: String,
        building: CompletableFuture<XdkBuildResult>,
        failure: Throwable,
        events: ProgramEvents,
    ): CompletableFuture<RunResponse> {
        val stopped = synchronized(inputLock) { waiting[runId]?.stopped == true && building.isCancelled && waiting.remove(runId) != null }
        if (!stopped) return CompletableFuture.failedFuture(failure.unwrapped())
        logger.info("run stopped while it built: run={}", runId)
        events.exited(null, STOPPED_BEFORE_START)
        return CompletableFuture.completedFuture(RunResponse(runId, BuildResponse(cancelled = true)))
    }

    /**
     * Attaches the debugger to a program that the launcher runs with `--debug`, whose debugger agent listens at
     * [target]'s host and port, once [ready] completes with the debugger's setup; the workspace's modules are the
     * program's own. Answers with the program's module once it has taken the setup; [events] receives the debugged
     * program's breakpoints and stops, and its exit, or the detach, as the run's last event. The program's console is
     * its own: no output comes, and none goes to it.
     */
    internal fun attach(
        runId: String,
        target: AttachTarget,
        events: ProgramEvents,
        ready: CompletionStage<out DebugSetup>,
    ): CompletableFuture<String> {
        val listener =
            object : ProgramEvents by events {
                override fun exited(
                    code: Long?,
                    error: String?,
                ) {
                    attached.remove(runId)
                    events.exited(code, error)
                }

                override fun detached(reason: String?) {
                    attached.remove(runId)
                    events.detached(reason)
                }
            }
        return ready.toCompletableFuture().thenComposeAsync({ setup ->
            val program = AttachedProgram.attach(target.host, target.port, target.token, listener, attachLimit)
            attached[runId] = program
            logger.info("run attached: run={} module={} at={}:{}", runId, program.module, target.host, target.port)
            program.debug(sourceDirs(), setup).thenApply { program.module }.whenComplete { _, failure ->
                if (failure != null && attached.remove(runId) != null) program.close()
            }
        }, attaching)
    }

    /**
     * Has the client run [target]'s module with [kind], its Gradle task or the xtc command, for the debug session
     * [sessionId], and attaches the debugger to the program, as [attach] does, once it connects and [ready] completes:
     * the task runs the program with `--debug connect:`, this server's port and the launch's own token. Answers with
     * the program's module once it has taken the setup; fails with the reason when the task ends first. [events]
     * receives what an attached program's do, but the program's end is an exit: stopping the run ends the task, and
     * the program with it.
     */
    internal fun launchWithTask(
        runId: String,
        sessionId: String,
        target: LaunchTarget,
        kind: DebugTask,
        events: ProgramEvents,
        ready: CompletionStage<out DebugSetup>,
    ): CompletableFuture<String> {
        val client =
            client() as? XtcClientProtocol
                ?: return CompletableFuture.failedFuture(UnsupportedOperationException(noTasks(kind)))
        // a module that neither the source graph nor the workspace has, such as a file compiled alone outside it, has its
        // directory from the source file that the launch names it by, since its binary no longer records one
        val moduleDir = XdkSources.file(target.module)?.parentFile?.path
        val token = UUID.randomUUID().toString()
        // IPv4's loopback address, which the agent's --debug options can name
        val server = ServerSocket(0, 1, InetAddress.getByName(LOOPBACK))
        val debug = "connect:$LOOPBACK:${server.localPort},suspend,token=$token"
        val module = taskModule(target)
        val gradleRunId = UUID.randomUUID().toString()
        // what is typed before the client's task has started Gradle; tests read no input
        val started = if (kind == DebugTask.GRADLE && target.tests == null) expectGradle(gradleRunId) else ({})
        val task =
            client.debugTask(
                DebugTaskParams(
                    sessionId,
                    module,
                    target.method,
                    target.args,
                    debug,
                    kind.buildMode,
                    target.tests,
                    gradleRunId,
                ),
            )
        val jitSetBy = runSettings()[module]?.takeIf { kind == DebugTask.GRADLE }?.jitSetBy(tests = target.tests != null)
        val run = TaskRun(kind, gradleRunId.takeIf { target.tests == null }, task, server, jitSetBy)
        taskRuns[runId] = run
        task.whenComplete { _, _ -> started() }
        // a task that ends before its program connects ends the wait
        task.whenComplete { _, _ -> val _ = runCatching { server.close() } }
        val listener =
            object : ProgramEvents by events {
                /**
                 * The program's exit comes over its own connection, ahead of what it printed last, which comes
                 * through its task: the client delivers a task's output before it answers that the task has ended,
                 * so the exit is reported once it has, or [TASK_END_WAIT] after the exit if the task does not end.
                 */
                override fun exited(
                    code: Long?,
                    error: String?,
                ) {
                    attached.remove(runId)
                    taskRuns.remove(runId)
                    task
                        .handle { _, _ -> }
                        .completeOnTimeout(Unit, TASK_END_WAIT.inWholeMilliseconds, TimeUnit.MILLISECONDS)
                        .thenRun { events.exited(code, error) }
                }

                override fun detached(reason: String?) {
                    attached.remove(runId)
                    taskRuns.remove(runId)
                    events.exited(null, reason.takeUnless { run.stopped } ?: stoppedWith(kind))
                }
            }
        return CompletableFuture
            .supplyAsync({
                try {
                    AttachedProgram.accept(server, token, listener, attachLimit)
                } catch (failure: IOException) {
                    throw IOException(neverConnected(run, failure), failure)
                } finally {
                    val _ = runCatching { server.close() }
                }
            }, attaching)
            .thenCompose { program ->
                attached[runId] = program
                logger.info("run attached after {} started it: run={} module={}", kind.tool, runId, program.module)
                val sourceDirs = sourceDirs()
                ready
                    .toCompletableFuture()
                    .thenCompose { setup ->
                        program.debug(moduleDir?.let { mapOf(program.module to it) + sourceDirs } ?: sourceDirs, setup)
                    }.thenApply { program.module }
                    .whenComplete { _, failure -> if (failure != null && attached.remove(runId) != null) program.close() }
            }.whenComplete { _, failure -> if (failure != null) taskRuns.remove(runId)?.stop() }
    }

    /**
     * The name of [target]'s module, which a Gradle task and `xtc run` take: a source URI names the workspace module it
     * roots.
     */
    private fun taskModule(target: LaunchTarget): String {
        target.moduleName?.let { return it }
        val file = XdkSources.file(target.module) ?: return target.module
        return compiler()?.sourceModuleInputs()?.firstOrNull { it.root == file }?.name ?: target.module
    }

    /** Why the program of a task's [run] never connected: it was stopped, or its task ended first. */
    private fun neverConnected(
        run: TaskRun,
        failure: IOException,
    ): String {
        val task = run.task
        return when {
            run.stopped -> STOPPED_BEFORE_START

            task.isCompletedExceptionally -> "The ${run.kind.task} could not run: ${task.exceptionNow().message}"

            task.isDone -> {
                val code =
                    task
                        .join()
                        .exitCode
                        ?.let { " with exit code $it" }
                        .orEmpty()
                "${run.kind.tool} ended$code before the program started; its output says why." +
                    run.jitSetBy?.let { " ${notDebugged(it)}" }.orEmpty()
            }

            else -> failure.message ?: "The program did not connect"
        }
    }

    private fun start(
        runId: String,
        params: RunParams,
        result: XdkBuildResult,
        module: String,
        setup: DebugSetup?,
        events: ProgramEvents,
    ) {
        val stoppedEarly = synchronized(inputLock) { waiting[runId]?.stopped == true && waiting.remove(runId) != null }
        if (stoppedEarly) {
            logger.info("run stopped before it started: run={} build={}", runId, result.id)
            events.exited(null, STOPPED_BEFORE_START)
            return
        }
        // ahead of what is kept for the run, which only its end removes: an unknown kind of test fails here
        val directory = params.workingDirectory ?: result.workingDirectory
        val injections =
            params.tests?.let {
                injections(it, XdkBuildOutput(File(result.workingDirectory)).xunit.relativeToOrSelf(File(directory).absoluteFile))
            }
        // the debugger places breakpoints on the lines the program was compiled from, which the editor may have changed
        // since; one on a line changed since has no code, and says so before the program starts
        val sources =
            setup
                ?.let {
                    CompiledSources(
                        result.compiled,
                    ) { file -> compiler()?.sourceText(file) }
                }?.also { compiled[runId] = it }
        val placed =
            setup?.copy(
                breakpoints =
                    setup.breakpoints.map { file ->
                        val lines = sources?.lines(file.path) ?: LineMap.SAME
                        refused(file, lines).takeIf { it.isNotEmpty() }?.let { events.breakpoints(file.path, it) }
                        placed(file, lines)
                    },
            )
        placed?.let { placements[runId] = RunPlacements(events) }
        // the run's own method and arguments, where it gives them, else those of the module's Gradle project's xtcRun, whose
        // JVM options the run's worker has, as its output says, which leaves out what is the default anyway
        val gradle = runSettings()[module]
        val method = params.method ?: gradle?.method ?: "run"
        val args = params.args?.takeIf { it.isNotEmpty() } ?: gradle?.args.orEmpty()
        val options = JvmOptions.of((if (injections == null) gradle?.jvmArgs else gradle?.testJvmArgs).orEmpty())
        result.notes.forEach { events.output("$it.\n") }
        gradle?.let { settings ->
            val taken =
                if (injections == null) {
                    fromGradle(
                        settings.source("xtcRun"),
                        settings.method.takeIf { params.method == null && it != "run" },
                        settings.args.takeIf { params.args.isNullOrEmpty() && !it.isNullOrEmpty() },
                        options,
                        settings.problems,
                        "the language server's",
                    )
                } else {
                    fromGradle(settings.source("xtcTest"), null, null, options, settings.testProblems, "the run's")
                }
            if (taken.isNotEmpty()) events.output(taken)
            settings.jitSetBy(tests = injections != null)?.let { events.output(interpreted(it)) }
        }
        logger.info(
            "run starting: run={} build={} artifact={} debug={}{}",
            runId,
            result.id,
            result.modules.lastOrNull { it.name == module }?.logged ?: module,
            setup != null,
            gradle?.let { " gradle=${it.project ?: "model"}" }.orEmpty(),
        )
        // a run can end before start returns, e.g. while another program still runs
        val ended = AtomicBoolean()
        val id =
            worker.start(
                RunWorkerProcess.Request(
                    result.artifacts,
                    module,
                    method,
                    args,
                    directory,
                    placed,
                    runId,
                    if (placed == null) emptyMap() else sourceDirs(),
                    options.accepted,
                    injections,
                ),
                object : ProgramEvents {
                    override fun output(text: String) = events.output(text)

                    override fun breakpoints(
                        path: String,
                        states: List<BreakpointState>,
                    ) {
                        val lines = sources?.lines(path) ?: LineMap.SAME
                        val told = states.map { it.copy(line = lines.now(it.line)) }
                        placed?.breakpoints?.firstOrNull { it.path == path }?.let { place(runId, it, states, told) }
                        events.breakpoints(path, told)
                    }

                    override fun functionBreakpoints(states: List<BreakpointState>) =
                        events.functionBreakpoints(states.map { state -> now(state) { path -> sources?.lines(path) ?: LineMap.SAME } })

                    override fun stopped(stop: StopState) = events.stopped(stop)

                    override fun logged(text: String) = events.logged(text)

                    override fun exited(
                        code: Long?,
                        error: String?,
                    ) {
                        synchronized(inputLock) {
                            ended.set(true)
                            waiting.remove(runId)
                            workerIds.remove(runId)
                        }
                        compiled.remove(runId)
                        placements.remove(runId)
                        events.exited(code, error)
                    }
                },
            )
        // input typed while the module built goes to the program, unless the run was stopped meanwhile
        val stop =
            synchronized(inputLock) {
                if (!ended.get()) workerIds[runId] = id
                val typed = waiting.remove(runId)?.takeUnless { ended.get() } ?: return@synchronized false
                if (!typed.stopped) {
                    if (typed.text.isNotEmpty()) worker.input(id, typed.text.toString())
                    if (typed.ended) worker.endInput(id)
                }
                typed.stopped
            }
        if (stop) worker.stop(id)
    }

    /**
     * Forwards console input to the run, for a task's to its Gradle command, or holds it while the run is still building; false
     * when nothing takes it.
     */
    fun input(params: RunInputParams): Boolean {
        val runId = params.runId ?: return false
        taskRuns[runId]?.let { run -> return run.inputRunId?.let { gradleInput(params.copy(runId = it)) } == true }
        synchronized(inputLock) {
            val id = workerIds[runId]
            if (id != null) {
                params.text?.takeIf { it.isNotEmpty() }?.let { worker.input(id, it) }
                if (params.end == true) worker.endInput(id)
                return true
            }
            val typed = waiting[runId] ?: return false
            params.text?.let(typed.text::append)
            if (params.end == true) typed.ended = true
            return true
        }
    }

    /**
     * Stops the run, or, while it still builds, cancels its build, whose compile stops at its next check for
     * cancellation, and keeps it from starting; the client still receives its `xtc/runExited`, unless the build fails.
     * A program a debugger attached to is not stopped: the debugger detaches from it, and it runs on. False when no
     * such run is active.
     */
    fun stop(params: StopRunParams): Boolean {
        val runId = params.runId ?: return false
        taskRuns[runId]?.let { run ->
            run.stop()
            return true
        }
        attached[runId]?.let { program ->
            program.detach()
            return true
        }
        val (id, building) =
            synchronized(inputLock) {
                val started = workerIds[runId]
                val typed = if (started == null) waiting[runId] ?: return false else null
                typed?.stopped = true
                started to typed?.build
            }
        if (id == null) {
            // a build that has not ended is canceled, out of the lock, as its end goes to the run, which then exits as
            // stopped before it started; a run whose build ended, or is not yet asked for, never starts
            building?.cancel(true)
            return true
        }
        worker.stop(id)
        return true
    }

    /** Replaces the exception stops of a running program under the debugger. False when no such run is active. */
    internal fun setExceptionStops(
        runId: String,
        stops: ExceptionStops,
    ): Boolean = commanded(runId) { setExceptionStops(it, stops) }

    /**
     * Replaces one file's breakpoints in a running program under the debugger, on the lines the program was compiled
     * from; one on a line changed since is not installed, and its state says why.
     */
    internal fun setBreakpoints(
        runId: String,
        breakpoints: SourceBreakpoints,
    ): CompletableFuture<List<BreakpointState>> {
        val lines = lines(runId, breakpoints.path)
        val refused = refused(breakpoints, lines).associateBy { it.id }
        val placed = placed(breakpoints, lines)
        return debugged(runId) { setBreakpoints(it, placed) }.thenApply { states ->
            val installed = states.associateBy { it.id }
            // in the order they were asked for, on their lines now
            breakpoints.breakpoints
                .mapNotNull { request ->
                    refused[request.id] ?: installed[request.id]?.let { it.copy(line = lines.now(it.line)) }
                }.also { told -> place(runId, placed, states, told.filter { it.id in installed }) }
        }
    }

    /**
     * Keeps a file's breakpoints of a debugged run as its program [installed] them for the [placed] requests, on their
     * compiled lines, and as the session was [told] of them, for [sourceChanged].
     */
    private fun place(
        runId: String,
        placed: SourceBreakpoints,
        installed: List<BreakpointState>,
        told: List<BreakpointState>,
    ) {
        val run = placements[runId] ?: return
        val file = runCatching { File(placed.path).canonicalFile }.getOrNull() ?: return
        synchronized(run) { run.files[file] = FilePlacement(placed.path, placed.breakpoints, installed, told.associateBy { it.id }) }
    }

    /**
     * Tells each debugged run whose program was compiled from the file at [uri] where that file's breakpoints are in its
     * text now, as an edit there moves them: each breakpoint whose line keeps its code follows that line, and the
     * session hears of it, as a client that sends its breakpoints only once the file is saved, as VS Code does, would
     * not move it until then. One whose line the edit changed or removed has no code there now: the program stops
     * there no more, and the session hears that it is unverified, and why, at the line where the change is. Completes
     * once the programs have left those.
     */
    internal fun sourceChanged(uri: String): CompletableFuture<Void> {
        val file =
            XdkSources.file(uri)?.let { runCatching { it.canonicalFile }.getOrNull() } ?: return CompletableFuture.completedFuture(null)
        val removals = mutableListOf<CompletableFuture<*>>()
        placements.forEach { (runId, run) ->
            val sources = compiled[runId] ?: return@forEach
            synchronized(run) {
                val placement = run.files[file] ?: return@forEach
                val lines = sources.lines(placement.path)
                val now =
                    placement.installed.map { state ->
                        val line = lines.now(state.line)
                        if (!state.verified || lines.compiled(line) == state.line) {
                            (placement.told[state.id] ?: state).copy(line = line)
                        } else {
                            BreakpointState(state.id, line, false, CHANGED_SINCE_BUILD)
                        }
                    }
                val changed = now.filter { it != placement.told[it.id] }
                if (changed.isEmpty()) return@forEach
                val gone = now.filter { it.message == CHANGED_SINCE_BUILD }.map { it.id }.toSet()
                val kept = placement.requests.filter { it.id !in gone }
                run.files[file] =
                    placement.copy(
                        requests = kept,
                        installed = placement.installed.filter { it.id !in gone },
                        told = placement.told + now.associateBy { it.id },
                    )
                if (gone.isNotEmpty()) {
                    removals +=
                        debugged(runId) { setBreakpoints(it, SourceBreakpoints(placement.path, kept)) }.whenComplete { _, failure ->
                            if (failure != null) {
                                logger.info(
                                    "breakpoints on changed lines not removed: run={} path={}: {}",
                                    runId,
                                    placement.path,
                                    failure.message,
                                )
                            }
                        }
                }
                run.events.breakpoints(placement.path, changed)
            }
        }
        return CompletableFuture.allOf(*removals.map { it.exceptionally { null } }.toTypedArray())
    }

    /** Names a variable of a stopped program under the debugger as a data breakpoint's target. */
    internal fun dataBreakpointInfo(
        runId: String,
        reference: Int,
        name: String,
    ): CompletableFuture<DataInfoState> = debugged(runId) { dataBreakpointInfo(it, reference, name) }

    /** Replaces the data breakpoints of a running program under the debugger. */
    internal fun setDataBreakpoints(
        runId: String,
        breakpoints: List<DataBreakpointRequest>,
    ): CompletableFuture<List<BreakpointState>> = debugged(runId) { setDataBreakpoints(it, breakpoints) }

    /** Replaces the function breakpoints of a running program under the debugger, each on its line now. */
    internal fun setFunctionBreakpoints(
        runId: String,
        breakpoints: List<FunctionBreakpointRequest>,
    ): CompletableFuture<List<BreakpointState>> =
        debugged(runId) { setFunctionBreakpoints(it, breakpoints) }.thenApply { states ->
            states.map { state -> now(state) { path -> lines(runId, path) } }
        }

    /** A function breakpoint on the line of its method's file where that line is now, which may have changed since the build. */
    private fun now(
        state: BreakpointState,
        lines: (String) -> LineMap,
    ) = state.path?.let { path -> state.copy(line = lines(path).now(state.line)) } ?: state

    /** The fibers of a stopped program under the debugger. */
    internal fun threads(runId: String): CompletableFuture<List<ThreadState>> = debugged(runId, RunDebugClient::threads)

    /** The calls that the line of a stopped frame of a program under the debugger makes. */
    internal fun stepInTargets(
        runId: String,
        frame: Int,
    ): CompletableFuture<List<StepTargetState>> = debugged(runId) { stepInTargets(it, frame) }

    /** Steps a stopped fiber of a program under the debugger into one of the calls of its line, [alone] if so asked. */
    internal fun stepInto(
        runId: String,
        thread: Int,
        target: Int,
        alone: Boolean,
    ): CompletableFuture<Boolean> = debugged(runId) { stepInto(it, thread, target, alone) }

    /** Restarts a stopped frame of a program under the debugger, which its caller calls again. */
    internal fun restartFrame(
        runId: String,
        frame: Int,
    ): CompletableFuture<Boolean> = debugged(runId) { restartFrame(it, frame) }

    /** The modules of a program under the debugger, its own and the libraries it uses. */
    internal fun modules(runId: String): CompletableFuture<List<ModuleState>> = debugged(runId, RunDebugClient::modules)

    /** A stopped fiber's stack, with each frame's line where it is now in its file, which may have changed since the build. */
    internal fun stackTrace(
        runId: String,
        thread: Int,
    ): CompletableFuture<List<FrameState>> =
        debugged(runId) { stackTrace(it, thread) }.thenApply { frames ->
            val maps = HashMap<String?, LineMap>()
            frames.map { frame -> frame.copy(line = maps.getOrPut(frame.path) { lines(runId, frame.path) }.now(frame.line)) }
        }

    /** The line map of a file of a run under the debugger, between the text it was compiled from and its text now. */
    private fun lines(
        runId: String,
        path: String?,
    ): LineMap = compiled[runId]?.lines(path) ?: LineMap.SAME

    /** The file's breakpoints on their compiled lines, without those on lines changed since the build. */
    private fun placed(
        breakpoints: SourceBreakpoints,
        lines: LineMap,
    ): SourceBreakpoints =
        breakpoints.copy(
            breakpoints =
                breakpoints.breakpoints.mapNotNull { request ->
                    lines.compiled(request.line)?.let { request.copy(line = it) }
                },
        )

    /** The states of the file's breakpoints on lines changed since the build, which the program has no code for. */
    private fun refused(
        breakpoints: SourceBreakpoints,
        lines: LineMap,
    ): List<BreakpointState> =
        breakpoints.breakpoints
            .filter { lines.compiled(it.line) == null }
            .map { BreakpointState(it.id, it.line, false, CHANGED_SINCE_BUILD) }

    /** A stopped frame's scopes. */
    internal fun scopes(
        runId: String,
        frame: Int,
    ): CompletableFuture<List<ScopeState>> = debugged(runId) { scopes(it, frame) }

    /**
     * The variables of a scope, or the fields or elements of a variable, with integers in hexadecimal if [hex]: those
     * [filter] takes, from [start], [count] of them, or all from there for 0.
     */
    internal fun variables(
        runId: String,
        reference: Int,
        hex: Boolean,
        filter: ChildFilter,
        start: Int,
        count: Int,
    ): CompletableFuture<List<VariableState>> = debugged(runId) { variables(it, reference, hex, filter, start, count) }

    /** Evaluates an expression in a frame of a stopped program under the debugger, an integer in hexadecimal if [hex]. */
    internal fun evaluate(
        runId: String,
        frame: Int,
        expression: String,
        hex: Boolean,
    ): CompletableFuture<VariableState> = debugged(runId) { evaluate(it, frame, expression, hex) }

    /** Changes a variable of a stopped program under the debugger to an expression's value, an integer in hexadecimal if [hex]. */
    internal fun setVariable(
        runId: String,
        reference: Int,
        name: String,
        expression: String,
        hex: Boolean,
    ): CompletableFuture<VariableState> = debugged(runId) { setVariable(it, reference, name, expression, hex) }

    /** The names that complete the name typed at [offset] in [text], in a frame of a stopped program under the debugger. */
    internal fun completions(
        runId: String,
        frame: Int,
        text: String,
        offset: Int,
    ): CompletableFuture<CompletionsState> = debugged(runId) { completions(it, frame, text, offset) }

    /**
     * Runs code in a frame of a stopped program under the debugger, for at most [limit], and with [program], the whole
     * program meanwhile, its integer value in hexadecimal if [hex]; cancelling it ends the run.
     */
    internal fun runCode(
        runId: String,
        frame: Int,
        expression: String,
        limit: Duration,
        program: Boolean,
        hex: Boolean,
    ): CompletableFuture<VariableState> = debugged(runId) { runCode(it, frame, expression, limit, program, hex) }

    /** The exception a fiber of a stopped program under the debugger stopped it at; null for another stop. */
    internal fun exceptionInfo(
        runId: String,
        thread: Int,
    ): CompletableFuture<ExceptionInfoState?> = debugged(runId) { exceptionInfo(it, thread) }

    /** Steps a fiber of a stopped program under the debugger, [alone] if so asked; false when that fiber does not wait. */
    internal fun step(
        runId: String,
        thread: Int,
        kind: StepKind,
        alone: Boolean,
    ): CompletableFuture<Boolean> = debugged(runId) { step(it, thread, kind, alone) }

    /** Pauses a running program under the debugger. False when no such run is active. */
    internal fun pause(runId: String): Boolean = commanded(runId, RunDebugClient::pause)

    /** Resumes a stopped program under the debugger. False when no such run is active. */
    internal fun resume(runId: String): Boolean = commanded(runId, RunDebugClient::resume)

    /** Continues one fiber of a stopped program under the debugger alone; false when that fiber does not wait. */
    internal fun resumeAlone(
        runId: String,
        thread: Int,
    ): CompletableFuture<Boolean> = debugged(runId) { resumeAlone(it, thread) }

    /** Asks the debugger of a run, in its execution worker or in the program a debugger attached to. */
    private fun <T> debugged(
        runId: String,
        request: RunDebugClient.(Long) -> CompletableFuture<T>,
    ): CompletableFuture<T> =
        workerIds[runId]?.let { worker.request(it) }
            ?: attached[runId]?.let { it.request(AttachedProgram.RUN) }
            ?: CompletableFuture.failedFuture(IllegalStateException("The program is not running"))

    /** Sends a command to the debugger of a run, as [debugged] does; false when no such run is active. */
    private fun commanded(
        runId: String,
        command: RunDebugClient.(Long) -> Unit,
    ): Boolean {
        workerIds[runId]?.let { worker.command(it) } ?: attached[runId]?.let { it.command(AttachedProgram.RUN) } ?: return false
        return true
    }

    /** Runs still tracked, here and by the execution workers, which is none once every run has ended; for tests. */
    internal fun tracked(): Int =
        synchronized(inputLock) { workerIds.size + waiting.size } + compiled.size + attached.size + taskRuns.size +
            worker.tracked()

    /** Process IDs of the live execution workers, for tests. */
    internal fun workerPids(): List<Long> = worker.workerPids()

    /** The command line of each live worker, by process ID; for tests. */
    internal fun workerCommands(): Map<Long, List<String>> = worker.workerCommands()

    /**
     * Ends the runs: the programs in the execution workers and the client's tasks stop, and those a debugger attached
     * to run on.
     */
    override fun close() {
        taskRuns.values.snapshot().forEach(TaskRun::stop)
        attached.values.snapshot().forEach(AttachedProgram::close)
        worker.close()
    }

    private fun compiler(): XdkAdapter? = adapter as? XdkAdapter

    /**
     * The workspace's own modules and the directory of each one's sources, by module name, for the debugger: it finds a
     * module's files only where its host says, as a compiled module does not record where it was compiled.
     *
     * The source graph's modules come first; then every module whose root file one place in the workspace's folders
     * declares, as discovery reads them, so a module outside an explicit graph, which a launch names only by name or an
     * [attach] finds running, still has its directory. A name that two roots declare is left out rather than guessed. A
     * launch that names its module by a source file outside the workspace adds that file's directory
     * ([launchWithTask]). Without the compiler the server knows no folders, and the debugger refuses each breakpoint.
     * It walks the workspace, so it runs off the threads that read the client's messages.
     */
    private fun sourceDirs(): Map<String, String> {
        val graph = compiler()?.sourceModuleInputs().orEmpty()
        val workspace =
            XdkWorkspaceDiscovery
                .scan(folders(), emptyMap(), graph, compiler()?.replacesLibraries() ?: true) { false }
                .groupBy { it.name }
                .filterValues { it.size == 1 }
                .mapValues { (_, modules) ->
                    modules
                        .single()
                        .root.parentFile.path
                }
        return workspace + graph.associate { it.name to it.root.parentFile.path }
    }

    private fun <T> unsupported(): CompletableFuture<T> =
        CompletableFuture.failedFuture(
            UnsupportedOperationException("Embedded build and run require the compiler language service"),
        )

    private fun response(result: XdkBuildResult) =
        BuildResponse(
            succeeded = result.succeeded,
            cancelled = result.cancelled,
            modules = result.modules.map { it.toProtocol() },
            diagnostics = result.diagnostics.toProtocol(),
            outputDirectory = result.modulePath.firstOrNull(),
            notes = result.notes,
        )

    companion object {
        private val logger = LoggerFactory.getLogger(EmbeddedRuns::class.java)

        /** Where attaching waits for the program to answer: a thread of its own for each. */
        private val attaching = Executor { Thread.ofVirtual().name("xtc-attach").start(it) }

        /** The exit of a run stopped while its module was still building. */
        const val STOPPED_BEFORE_START = "Stopped before the program started."

        /**
         * What xunit is injected with to run the tests that [tests] select, all of them when it is empty: the selection, its
         * JSON report ([TestEvent]), and its [output] directory, from the one that the run starts in.
         */
        private fun injections(
            tests: List<TestSelector>,
            output: File,
        ): Map<String, List<String>> =
            tests.filter { it.kind != XdkTest.MODULE }.groupBy({ selection(it.kind) }, { it.selector }) +
                mapOf("xvm.xunit.report" to listOf(TestEvent.REPORT), TestRunner.XUNIT_TEST_OUTPUT_DIR to listOf(output.path))

        /** The injection that selects tests of [kind]. */
        private fun selection(kind: String?): String =
            when (kind) {
                XdkTest.PACKAGE -> TestRunner.XUNIT_TEST_PACKAGES_ARG
                XdkTest.CLASS -> TestRunner.XUNIT_TEST_CLASSES_ARG
                XdkTest.TEST -> TestRunner.XUNIT_TEST_METHODS_ARG
                else -> throw IllegalArgumentException("A test's kind is module, package, class or test, not $kind")
            }

        /** The end of a program that [task] ran under the debugger, once the task was stopped. */
        fun stoppedWith(task: DebugTask) = "Stopped, with its ${task.task}."

        /** How long the exit of a program that a client's task runs waits for the task to end; see [launchWithTask]. */
        private val TASK_END_WAIT = 10.seconds

        /** Where a debugger waits for a program that the client's task runs to connect. */
        private const val LOOPBACK = "127.0.0.1"

        /** Why a client that cannot run [task] cannot debug a run of it. */
        fun noTasks(task: DebugTask) = "This client does not run ${task.task}s"

        /**
         * What a run takes from its Gradle project's [source], its `xtcRun` or `xtcTest`, as its output says ahead of the
         * program's: the [method] and the [args] that it takes from there, where it does, and the JVM options of
         * [options] that it runs with; then the options that it leaves out, each with why, those that hold a relative
         * path, which resolves against [directory] working directory, and the [problems], what the model's export could
         * not read. Empty when there is none of these.
         */
        fun fromGradle(
            source: String,
            method: String?,
            args: List<String>?,
            options: JvmOptions,
            problems: List<String>,
            directory: String,
        ): String =
            buildString {
                val named = source.replaceFirstChar(Char::uppercase)
                val taken =
                    listOfNotNull(
                        method?.let { "method $it" },
                        args?.let { "arguments $it" },
                        options.accepted.takeIf { it.isNotEmpty() }?.let { "JVM options $it" },
                    )
                if (taken.isNotEmpty()) append("From $source: ${taken.joinToString(", ")}.\n")
                if (options.refused.isNotEmpty()) {
                    append("Left out of $source JVM options: ")
                    append(options.refused.joinToString("; ") { "${it.option} (${it.why})" })
                    append(".\n")
                }
                if (options.relative.isNotEmpty()) {
                    append("$named JVM options with a relative path, which resolves against $directory working directory, ")
                    append("not the project's: ${options.relative}.\n")
                }
                if (problems.isNotEmpty()) {
                    append("Left out of $source, as the Gradle model's export could not read them: ${problems.joinToString("; ")}.\n")
                }
            }

        /** What the output of an embedded run says, ahead of the program's, where the Gradle build asks for the JIT, in [jitSetBy]. */
        fun interpreted(jitSetBy: String): String =
            "This run uses the interpreter, although $jitSetBy sets jit = true: embedded runs cannot use the JIT. " +
                "Gradle mode can, but not under the debugger.\n"

        /** Why a Gradle task cannot run its program under the debugger where the build asks for the JIT, in [jitSetBy]. */
        fun notDebugged(jitSetBy: String): String =
            "The debugger works only with the interpreter, but $jitSetBy sets jit = true. To debug, set it to false and refresh " +
                "the Gradle model."

        /** Why a breakpoint on a line changed since the program was built is not installed. */
        const val CHANGED_SINCE_BUILD =
            "This line changed after the program was built, so the running program has no code for it. Debug again to stop here."
    }
}

/**
 * [events], with the output of a run of tests in its lines, as xunit prints them: each event ([TestEvent]) is heard as
 * [ProgramEvents.tested], apart from the rest of the output, and the text after the last line's end comes ahead of the exit.
 */
internal class TestLines(
    private val events: ProgramEvents,
) : ProgramEvents by events {
    /** What the JVM itself prints comes on other threads than the tests' output. */
    private val lines = WholeLines { line -> TestEvent.parse(line)?.let(events::tested) ?: events.output("$line\n") }

    override fun output(text: String) = lines.add(text)

    override fun exited(
        code: Long?,
        error: String?,
    ) {
        lines.rest().takeIf { it.isNotEmpty() }?.let(events::output)
        events.exited(code, error)
    }
}
