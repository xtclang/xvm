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
    workspaceTool(XTC_RUN, "Ecstasy run", DESCRIPTION, SCHEMA, ToolHints.RUNS_CODE) { call ->
        val arguments = call.arguments
        val wait = arguments.integer("wait", DEFAULT_WAIT, 0..MAX_WAIT).seconds
        val text = arguments.get("input")?.let { arguments.string("input") ?: throw ToolError("`input` is text, not $it") }
        val input = Input(text, arguments.flag("end"))
        val runs = workspace.client.runs
        val running = Running(workspace.ready(call), workspace.client, call, roots, wait)
        val answer =
            when (val id = arguments.get("runId")?.let { arguments.text("runId") }) {
                null -> {
                    if (arguments.has("action")) throw ToolError("`action` acts on a run that started: give its `runId`.")
                    val method = arguments.get("method")?.let { arguments.text("method") }
                    running.start(arguments.text("module"), method, arguments.strings("args"), input)
                }

                else -> {
                    START_ONLY.firstOrNull(arguments::has)?.let { throw ToolError("`$it` goes with a new run, not with `runId`.") }
                    running.act(runs.find(id), arguments.choice("action", OUTPUT, ACTIONS), input)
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
 * One call's run of a program, or its action on one that runs, by the [server], which reports to [client]; it waits up to
 * [wait] for the program's end.
 */
private class Running(
    val server: XtcLanguageServer,
    val client: ToolsClient,
    val call: ToolCall,
    val roots: Roots,
    val wait: Duration,
) {
    private val runs = client.runs

    /** Builds and starts [module], with its [method] and [args], sends it [input], and says how it went within [wait]. */
    fun start(
        module: String,
        method: String?,
        args: List<String>,
        input: Input,
    ): String {
        server.sourceModule(module)
        val run = runs.start(module)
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
            val response = server.run(params, client).answer()
            if (response.runId == null) {
                runs.forget(run)
                return "`$module` did not run: its build failed.\n" + buildReport(response.build, roots)
            }
            send(run, input)
            return answer(run, run.exit.within(wait))
        } catch (failure: Exception) {
            // a cancelled or failed call stops its run, which ends before its program starts if it still builds; the
            // server says false for a run it doesn't know
            server.stopRun(StopRunParams(run.id))
            runs.forget(run)
            throw failure
        }
    }

    /** Does [action] to [run], sending it [input] first, if any, and says how it went within [wait]. */
    fun act(
        run: Run,
        action: String,
        input: Input,
    ): String = asking(run) { did(run, action, input) }

    /** What [call] answers about [run], which is stopped if no other call comes in time. */
    private fun asking(
        run: Run,
        call: () -> String,
    ): String = runs.use(run, stop = { if (!run.exit.isDone) server.stopRun(StopRunParams(run.id)) }, call)

    private fun did(
        run: Run,
        action: String,
        input: Input,
    ): String {
        if (action == INPUT && !input.given) throw ToolError("`action` input sends `input`, or ends the input with `end`: give one.")
        if (action != INPUT && input.given) throw ToolError("`input` and `end` go with `action` input.")
        return when (action) {
            STOP -> {
                val stopped = !run.exit.isDone && server.stopRun(StopRunParams(run.id)).answer()
                answer(run, run.exit.within(STOP_LIMIT), stopped)
            }

            else -> {
                if (action == INPUT && run.exit.isDone) throw ToolError("`${run.module}` has ended; it takes no input.")
                send(run, input)
                answer(run, run.exit.within(wait))
            }
        }
    }

    private fun send(
        run: Run,
        input: Input,
    ) {
        if (input.given) server.runInput(RunInputParams(run.id, input.text, input.end.takeIf { it })).answer()
    }

    /**
     * What [run] printed since a call last read it, and its [exit], which a call that [stopped] it says so; or, if it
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
        if (exit == null) return "`$name` still runs, as the run `${run.id}`.\n\n$printed\n$ON_WITH"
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

private const val OUTPUT = "output"
private const val INPUT = "input"
private const val STOP = "stop"
private val ACTIONS = listOf(OUTPUT, INPUT, STOP)

/** The arguments that only a call that starts a run gives. */
private val START_ONLY = listOf("module", "method", "args")

private const val DEFAULT_WAIT = 30
private const val MAX_WAIT = 3600

/** How long a stopped run's exit is waited for. */
private val STOP_LIMIT = 10.seconds

private val ON_WITH =
    "Call $XTC_RUN with this `runId` to read what it prints next (`action` output, the default), send it `input` " +
        "(`action` input), or stop it (`action` stop). A run that no call asks about for ${Programs.IDLE_MINUTES} minutes is stopped.\n"

private const val DESCRIPTION =
    "Runs a module of the workspace, as an editor's Run does: builds it, runs its entry method, `run` by default, " +
        "with `args`, sends it `input` for its console, and waits up to `wait` seconds (30 by default; 0 answers once " +
        "it started) for it to end. It says the exit code or the error, and what the program printed, its head and " +
        "tail. A program that still runs then runs on under a `runId`: call again with that `runId` and an `action`: " +
        "output, to read what it printed since; input, to send `input`, and `end` to end its input; stop, to stop it. " +
        "A run that no call asks about for ${Programs.IDLE_MINUTES} minutes is stopped. It builds and runs the files as they are on disk."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "module": {
          "type": "string",
          "minLength": 1,
          "description": "The name of the module to run, as $XTC_STATUS lists it."
        },
        "method": {
          "type": "string",
          "minLength": 1,
          "description": "The entry method, `run` by default, or as the module's Gradle project runs it."
        },
        "args": {
          "type": "array",
          "items": {"type": "string"},
          "description": "The arguments of the entry method, as given; none by default, or as the module's Gradle project runs it."
        },
        "runId": {
          "type": "string",
          "minLength": 1,
          "description": "A run that still runs, as an earlier call said it, to act on instead of starting one."
        },
        "action": {
          "type": "string",
          "enum": ["output", "input", "stop"],
          "description": "With `runId`: read what it printed since (output, the default), send it `input` (input), or stop it (stop)."
        },
        "input": {
          "type": "string",
          "description": "Text for the program's console, with its line ends, as typed: \"Ada\\n\" answers one readLine."
        },
        "end": {
          "type": "boolean",
          "description": "End the program's input after `input`, if any: a program that reads a line then gets an empty one."
        },
        "wait": {
          "type": "integer",
          "minimum": 0,
          "maximum": 3600,
          "description": "How many seconds to wait for the program to end, after its build; 30 by default, 0 for not at all."
        }
      },
      "additionalProperties": false
    }
    """.trimIndent()
