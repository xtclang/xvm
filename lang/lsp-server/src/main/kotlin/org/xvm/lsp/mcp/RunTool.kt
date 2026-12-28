package org.xvm.lsp.mcp

import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunInputParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.server.XtcLanguageServer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * `xtc_run`: runs a workspace module, as an editor's Run does, through the language server's embedded run (`xtc/run`),
 * of the files as they are on disk, with console input if the call gives it. It waits up to `wait` for the program to
 * end, and says its exit and what it printed. A program that still runs then runs on, under its run ID: later calls
 * with that `runId` read what it prints next, send it input, or stop it. A run that no call asks about for
 * [Programs.IDLE_MINUTES] minutes is stopped, so that none outlives its client's interest.
 */
internal fun runTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_RUN, "Ecstasy run", DESCRIPTION, RunArguments, ToolHints.RUNS_CODE) { call ->
        val input = Input(call[input], call[end])
        val running = Running(workspace.ready(call), workspace, call, roots, call[wait].seconds)
        val answer =
            when (val id = call[runId]) {
                null -> {
                    if (call.sets(action)) throw ToolError("`action` acts on a run that started: give its `runId`.")
                    running.start(call[module] ?: throw missing(module.name), call[method], call[args], input)
                }

                else -> {
                    startOnly.firstOrNull(call::sets)?.let { throw ToolError("`${it.name}` goes with a new run, not with `runId`.") }
                    running.act(workspace.runs.find(id), call[action], input)
                }
            }
        ToolResult.text(answer)
    }

/** Console input for a run: [text] as typed, if any, and whether it [end]s the input. */
private data class Input(
    val text: String?,
    val end: Boolean,
) {
    val given get() = text != null || end
}

/**
 * One call's run of a program, or its action on one that runs, by the [server] of the [workspace], which has the runs; it
 * waits up to [wait] for the program's end.
 */
private class Running(
    val server: XtcLanguageServer,
    val workspace: McpWorkspace,
    val call: ToolCall,
    val roots: Roots,
    val wait: Duration,
) {
    private val runs = workspace.runs

    /** Builds and starts [module], with its [method] and [args], sends it [input], and says how it went within [wait]. */
    fun start(
        module: String,
        method: String?,
        args: List<String>,
        input: Input,
    ): String {
        server.checkCompiled()
        server.sourceModule(module)
        val run = runs.start(module)
        // the client of a cancelled call never hears of the run
        call.onCancel { drop(run) }
        return asking(run) { start(run, method, args, input) }
    }

    private fun start(
        run: Run,
        method: String?,
        args: List<String>,
        input: Input,
    ): String {
        val module = run.module
        try {
            call.progress(1.0, message = "Building `$module` and starting it")
            val params = RunParams(module = module, method = method, args = args.ifEmpty { null }, runId = run.id, moduleName = module)
            val response = server.run(params, workspace.client).answer()
            if (response.runId == null) {
                runs.forget(run)
                return "`$module` did not run: its build failed.\n" + buildReport(response.build, roots)
            }
            val untaken = send(run, input)
            return answer(run, run.exit.within(wait)) + untaken
        } catch (failure: Exception) {
            // a cancelled or failed call stops its run, which ends before its program starts if it still builds; the
            // server says false for a run it doesn't know
            drop(run)
            throw failure
        }
    }

    /** Stops [run], if it still builds or runs, and forgets it. */
    private fun drop(run: Run) {
        server.stopRun(StopRunParams(run.id))
        runs.forget(run)
    }

    /** Does [action] to [run], sending it [input] first, if any, and says how it went within [wait]. */
    fun act(
        run: Run,
        action: RunAction,
        input: Input,
    ): String = asking(run) { perform(run, action, input) }

    /** What [call] answers about [run], which is stopped if no other call comes in time. */
    private fun asking(
        run: Run,
        call: () -> String,
    ): String = runs.use(run, stop = { if (!run.exit.isDone) server.stopRun(StopRunParams(run.id)) }, call)

    private fun perform(
        run: Run,
        action: RunAction,
        input: Input,
    ): String {
        if (action != RunAction.INPUT && input.given) throw ToolError("`input` and `end` go with `action` input.")
        return when (action) {
            RunAction.STOP -> {
                val stopped = !run.exit.isDone && server.stopRun(StopRunParams(run.id)).answer()
                answer(run, run.exit.within(workspace.stopLimit), stopped)
            }

            RunAction.INPUT -> {
                if (!input.given) throw ToolError("`action` input sends `input`, or ends the input with `end`: give one.")
                if (run.exit.isDone) throw ToolError("`${run.module}` has ended; it takes no input.")
                val untaken = send(run, input)
                answer(run, run.exit.within(wait)) + untaken
            }

            RunAction.OUTPUT -> answer(run, run.exit.within(wait))
        }
    }

    /** Sends [run] the [input], if any; says so when its program had ended before that. */
    private fun send(
        run: Run,
        input: Input,
    ): String {
        val taken = !input.given || server.runInput(RunInputParams(run.id, input.text, input.end.takeIf { it })).answer()
        return if (taken) "" else "\nThe program had ended before the input was sent.\n"
    }

    /**
     * What [run] printed since a call last read it, and how it ended ([exit]), or was [stopped] by this call; or, if it
     * still runs, how to go on with it.
     */
    private fun answer(
        run: Run,
        exit: RunExitedParams?,
        stopped: Boolean = false,
    ): String {
        val printed =
            run.output
                .unread()
                .trimEnd()
                .let { if (it.isEmpty()) "No new output.\n" else "Output:\n$it\n" }
        val name = run.module
        if (exit == null) {
            val state = if (stopped) "was asked to stop, and has not ended yet" else "still runs"
            return "`$name` $state, as the run `${run.id}`.\n\n$printed\n$ON_WITH"
        }
        runs.forget(run)
        val how =
            when {
                exit.error != null -> "`$name` ended: ${exit.error}"
                stopped -> "`$name` was stopped, and ended with the exit code ${exit.exitCode}."
                else -> "`$name` ended with the exit code ${exit.exitCode}."
            }
        return "$how\n\n$printed"
    }
}

private val ON_WITH =
    "Call $XTC_RUN with this `runId` to read what it prints next (`action` output), send it `input` " +
        "(`action` input), or stop it (`action` stop), with a `wait` of a few seconds. " +
        "A run that no call asks about for ${Programs.IDLE_MINUTES} minutes is stopped.\n"

private const val DESCRIPTION =
    "Runs a module of the workspace, as an editor's Run does: builds it, runs its entry method, `run` by default, " +
        "with `args`, sends it `input` for its console, and waits up to `wait` seconds (0 answers once " +
        "it started) for it to end. It says the exit code or the error, and what the program printed, its head and " +
        "tail. A program that still runs then runs on under a `runId`: call again with that `runId` and an `action`: " +
        "output, to read what it printed since; input, to send `input`, and `end` to end its input; stop, to stop it. " +
        "A run that no call asks about for ${Programs.IDLE_MINUTES} minutes is stopped. It builds and runs the files as they are on disk."

private object RunArguments : ToolArguments() {
    val module by text("The name of the module to run, as $XTC_STATUS lists it.").optional()
    val method by text("The entry method; without it, `run`, or the one that the module's Gradle project runs.").optional()
    val args by strings(
        "The arguments of the entry method, which takes them as a String[]; when it is empty, those that the module's " +
            "Gradle project gives, if any.",
    ).default(emptyList())
    val runId by text("A run that still runs, as an earlier call said it, to act on instead of starting one.").optional()
    val action by choice<RunAction>(
        "With `runId`: read what it printed since (output), send it `input` (input), or stop it (stop).",
    ).default(RunAction.OUTPUT)
    val input by text(
        "Text for the program's console, with its line ends, as typed: \"Ada\\n\" answers one readLine.",
        blank = true,
    ).optional()
    val end by flag(
        "End the program's input after `input`, if any: a program that reads a line then gets an empty one.",
    ).default(false)
    val wait by integer(
        0..MAX_WAIT,
        "How many seconds to wait for the program to end, after its build; 0 for not at all. A program that runs on, such as " +
            "one that waits for more input, takes them all: give it a few.",
    ).default(30)

    /** The arguments that only a call that starts a run gives. */
    val startOnly = listOf(module, method, args)
}

/** What a call does to a run that an earlier one started. */
private enum class RunAction { OUTPUT, INPUT, STOP }
