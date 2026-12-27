package org.xvm.lsp.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.eclipse.lsp4j.debug.ContinueArguments
import org.eclipse.lsp4j.debug.ExceptionFilterOptions
import org.eclipse.lsp4j.debug.FunctionBreakpoint
import org.eclipse.lsp4j.debug.NextArguments
import org.eclipse.lsp4j.debug.PauseArguments
import org.eclipse.lsp4j.debug.ScopesArguments
import org.eclipse.lsp4j.debug.SourceBreakpoint
import org.eclipse.lsp4j.debug.StackFrame
import org.eclipse.lsp4j.debug.StackTraceArguments
import org.eclipse.lsp4j.debug.StepInArguments
import org.eclipse.lsp4j.debug.StepOutArguments
import org.eclipse.lsp4j.debug.StoppedEventArgumentsReason
import org.eclipse.lsp4j.debug.Variable
import org.eclipse.lsp4j.debug.VariablesArguments
import org.xvm.debug.XtcDebugServer
import org.xvm.lsp.adapter.xdk.XdkLibrarySources
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * `xtc_debug`: runs a workspace module, or tests of it, under the debugger, as an editor's Debug does, through a debug
 * session of the language server in this process ([DebuggedProgram]). It waits up to `wait` for the program to stop, at
 * a breakpoint or an exception, or to end, and says where it is: the source lines, the variables and the stack, so that
 * one call answers what an editor shows at a stop. Later calls with its `debugId` go on from there. A program that no
 * call asks about for [Programs.IDLE_MINUTES] minutes is stopped.
 */
internal fun debugTool(
    workspace: McpWorkspace,
    roots: Roots,
    debugged: Debugged,
): McpTool =
    workspaceTool(XTC_DEBUG, "Ecstasy debugger", DESCRIPTION, SCHEMA, ToolHints.RUNS_CODE) { call ->
        val arguments = call.arguments
        val wait = arguments.integer("wait", DEFAULT_WAIT, 0..MAX_WAIT).seconds
        val debugging = Debugging(roots, debugged, wait)
        val answer =
            when (val id = arguments.get("debugId")?.let { arguments.text("debugId") }) {
                null -> {
                    ACT_ONLY
                        .firstOrNull(
                            arguments::has,
                        )?.let { throw ToolError("`$it` goes with a program that is debugged: give its `debugId`.") }
                    debugging.start(workspace, call)
                }

                else -> {
                    START_ONLY.firstOrNull(arguments::has)?.let { throw ToolError("`$it` goes with a new program, not with `debugId`.") }
                    debugged.find(id).let { program -> debugged.use(program) { debugging.act(program, arguments) } }
                }
            }
        ToolResult.text(answer)
    }

/** One call's start of a debugged program, or its action on one; it waits up to [wait] for the program to halt. */
private class Debugging(
    val roots: Roots,
    val debugged: Debugged,
    val wait: Duration,
) {
    /** Builds and starts the module that the [call] names, and says where it halts. */
    fun start(
        workspace: McpWorkspace,
        call: ToolCall,
    ): String {
        val arguments = call.arguments
        val module = arguments.text("module")
        val stops = stops(arguments)
        val server = workspace.ready(call)
        server.sourceModule(module)
        val launch =
            buildMap<String, Any> {
                put("module", module)
                put("args", arguments.strings("args"))
                put("stopOnEntry", arguments.flag("stopOnEntry"))
                if (arguments.has("method")) put("method", arguments.text("method"))
                if (arguments.has("tests")) {
                    val tests = server.moduleTests(module)
                    val selected = arguments.strings("tests").map { selector(tests, it) }
                    put("tests", selected.map { mapOf("selector" to it.selector, "kind" to it.kind) })
                }
            }
        val program = debugged.open(server, module)
        return debugged.use(program) { launch(program, launch, stops, call) }
    }

    private fun launch(
        program: DebuggedProgram,
        launch: Map<String, Any>,
        stops: Stops,
        call: ToolCall,
    ): String {
        val module = program.module
        try {
            call.progress(1.0, message = "Building `$module` and starting it under the debugger")
            program.launch(launch, stops)
            return answer(program, program.haltWithin(wait))
        } catch (failure: Exception) {
            // a cancelled or failed call stops its program
            debugged.forget(program)
            if ((failure as? ToolError)?.message != XtcDebugServer.BUILD_FAILED) throw failure
            return "`$module` did not run: its build failed.\n\n${program.output.unread().trim()}\n$XTC_BUILD says more.\n"
        }
    }

    /** Does what [arguments] ask to [program], after setting its stops if they give some, and says where it halts. */
    fun act(
        program: DebuggedProgram,
        arguments: JsonObject,
    ): String {
        val action = arguments.choice("action", CONTINUE, ACTIONS)
        if (STOPS.any(arguments::has)) program.stopAt(stops(arguments))
        if (action == STOP) return answer(program, program.end(STOP_LIMIT) ?: Halt.End(null))
        if (action == PAUSE) {
            if (program.halted() == null) program.answer { pause(PauseArguments()) }
        } else if (program.halted() !is Halt.End && action != WAIT) {
            val stop = program.halted() as? Halt.Stop
            val fiber = arguments.integer("fiber", stop?.fiber ?: 0, 0..Int.MAX_VALUE)
            program.go {
                when (action) {
                    OVER -> next(NextArguments().apply { threadId = fiber })
                    INTO -> stepIn(StepInArguments().apply { threadId = fiber })
                    OUT -> stepOut(StepOutArguments().apply { threadId = fiber })
                    else -> continue_(ContinueArguments().apply { threadId = fiber })
                }
            }
        }
        return answer(program, program.haltWithin(wait))
    }

    /** Where [program] is, as [halt], or null while it runs, says, and what it printed since a call last read it. */
    private fun answer(
        program: DebuggedProgram,
        halt: Halt?,
    ): String {
        val name = program.module
        val where =
            when (halt) {
                null -> "`$name` still runs.\n"

                is Halt.End -> {
                    debugged.forget(program)
                    "`$name` ended${halt.exitCode?.let { " with the exit code $it" }.orEmpty()}.\n" +
                        program.failures().joinToString("") { (test, message) -> "✗ $test: ${message.cut(LINE_LIMIT)}\n" }
                }

                is Halt.Stop -> stopped(program, halt)
            }
        val breakpoints = program.installed().mapNotNull(::unlike).joinToString("") { "$it\n" }
        val printed = program.output.unread().trim()
        val output = if (printed.isEmpty()) "" else "\nOutput:\n$printed\n"
        val next =
            when (halt) {
                null ->
                    "\nCall $XTC_DEBUG with `debugId` `${program.id}`: `action` wait waits for it to stop, pause stops it, " +
                        "stop ends it.\n"

                is Halt.End -> ""

                is Halt.Stop -> "\nGo on with $XTC_DEBUG, or look around with $XTC_EVALUATE, with `debugId` `${program.id}`.\n"
            }
        return where + (if (breakpoints.isEmpty()) "" else "\n$breakpoints") + output + next
    }

    /** Where [program] stopped, as [stop] says: the lines around, the variables of its innermost frame, and its stack. */
    private fun stopped(
        program: DebuggedProgram,
        stop: Halt.Stop,
    ): String {
        val stack = program.stack(stop.fiber)
        val top = stack.firstOrNull()
        val how =
            when (stop.reason) {
                StoppedEventArgumentsReason.EXCEPTION -> "at an exception, ${stop.description?.cut(LINE_LIMIT)}"
                StoppedEventArgumentsReason.STEP -> "after the step"
                StoppedEventArgumentsReason.ENTRY -> "at its first line"
                StoppedEventArgumentsReason.PAUSE -> "as paused"
                else -> "at a ${stop.reason}"
            }
        val variables = top?.let { program.variables(it) }.orEmpty()
        val fibers = program.answer { threads() }.threads.filter { it.id != stop.fiber }
        return buildString {
            append("`${program.module}` stopped $how${top?.let { ", in ${it.shown(roots)}" }.orEmpty()}.\n")
            top?.let { append(excerpt(program.server, it)) }
            if (variables.isNotEmpty()) {
                append("\nVariables:\n")
                variables.take(VARIABLES).forEach { append("  ${it.shown()}\n") }
                if (variables.size > VARIABLES) append("  … ${variables.size - VARIABLES} more\n")
            }
            append("\nStack, by `frame`:\n")
            // the frames that called the program's first, as xunit's do a test, say nothing of the program
            val own = stack.indexOfLast { it.source?.path != null && it.library() == null } + 1
            val frames = stack.take(minOf(if (own == 0) stack.size else own, FRAMES))
            frames.forEachIndexed { index, frame -> append("  ${index + 1} ${frame.shown(roots)}\n") }
            if (stack.size > frames.size) append("  … ${stack.size - frames.size} more\n")
            if (fibers.isNotEmpty()) {
                val more = if (fibers.size > FIBERS) ", …" else ""
                append(
                    "\nStopped at `fiber` ${stop.fiber}; the others: ${fibers.take(
                        FIBERS,
                    ).joinToString { "${it.id} (${it.name})" }}$more\n",
                )
            }
        }
    }

    /** The source lines around where [frame] is, with a mark at its own. */
    private fun excerpt(
        server: XtcLanguageServer,
        frame: StackFrame,
    ): String {
        val lines =
            frame.source
                ?.path
                ?.let { server.sourceLines(server.uri(File(it).canonicalFile)) }
                .orEmpty()
        if (frame.line !in 1..lines.size) return ""
        val shown = maxOf(1, frame.line - AROUND)..minOf(lines.size, frame.line + AROUND)
        val width = shown.last.toString().length
        return "\n" +
            shown.joinToString("") { line ->
                "${if (line == frame.line) ">" else " "} ${line.toString().padStart(width)} | ${lines[line - 1].cut(LINE_LIMIT)}\n"
            }
    }

    /** What to say of [breakpoint] when the program didn't take it as asked: why not, or where it is instead. */
    private fun unlike(breakpoint: DebuggedProgram.Asked): String? {
        val asked = breakpoint.method?.let { "in `$it`" } ?: "at ${breakpoint.file?.let(roots::shown)}:${breakpoint.line}"
        val state = breakpoint.state
        return when {
            !state.isVerified -> "The breakpoint $asked stops nowhere: ${state.message ?: "it could not be installed"}"
            breakpoint.line != null && state.line != breakpoint.line -> "The breakpoint $asked stops at line ${state.line}."
            else -> null
        }
    }

    /** Where the call's [arguments] have the program stop: at an exception that nothing catches when they name none. */
    private fun stops(arguments: JsonObject): Stops {
        val given = arguments.get("breakpoints") ?: JsonArray()
        val items =
            (given as? JsonArray)?.map { it as? JsonObject ?: throw ToolError("A breakpoint is an object, not $it") }
                ?: throw ToolError("`breakpoints` is a list of breakpoints, not $given")
        items.forEach { item ->
            (item.keySet() - BREAKPOINT).firstOrNull()?.let { throw ToolError("A breakpoint has no `$it`: it takes $BREAKPOINT_MEMBERS.") }
            if (item.has("method") == item.has("path")) throw ToolError("A breakpoint is at a `path` and `line`, or in a `method`: $item")
        }
        val (methods, lines) = items.partition { it.has("method") }
        val exceptions = if (arguments.has("exceptions")) arguments.strings("exceptions") else listOf(XtcDebugServer.UNCAUGHT_EXCEPTIONS)
        val (kinds, classes) = exceptions.partition { it in KINDS }
        return Stops(
            lines =
                lines.groupBy({ roots.resolve(it.text("path")) }) { item ->
                    SourceBreakpoint().apply {
                        line = item.integer("line", 1..Int.MAX_VALUE)
                        condition = item.optional("condition")
                        hitCondition = item.optional("hits")
                        logMessage = item.optional("log")
                    }
                },
            methods =
                methods.map { item ->
                    if (item.has("log")) throw ToolError("A breakpoint in a `method` takes no `log`: give its `path` and `line`.")
                    FunctionBreakpoint().apply {
                        name = item.text("method")
                        condition = item.optional("condition")
                        hitCondition = item.optional("hits")
                    }
                },
            exceptions =
                buildList {
                    kinds.mapTo(this) { kind -> ExceptionFilterOptions().apply { filterId = kind } }
                    if (classes.isNotEmpty() && XtcDebugServer.ALL_EXCEPTIONS !in kinds) {
                        add(
                            ExceptionFilterOptions().apply {
                                filterId = XtcDebugServer.ALL_EXCEPTIONS
                                condition = classes.joinToString(", ")
                            },
                        )
                    }
                },
        )
    }

    private fun JsonObject.optional(name: String): String? = if (has(name)) text(name) else null
}

/** The stack of the stopped fiber [fiber], innermost frame first. */
internal fun DebuggedProgram.stack(fiber: Int): List<StackFrame> =
    answer { stackTrace(StackTraceArguments().apply { threadId = fiber }) }.stackFrames.toList()

/** The variables of the stopped [frame]. */
internal fun DebuggedProgram.variables(frame: StackFrame): List<Variable> =
    answer { scopes(ScopesArguments().apply { frameId = frame.id }) }.scopes.flatMap { children(it.variablesReference) }

/**
 * The fields or elements of the value that [reference] names, the first [limit] of many elements, but for those that
 * only code computes, as an object's `toString()`, which an editor runs once its user opens them.
 */
internal fun DebuggedProgram.children(
    reference: Int,
    limit: Int? = null,
): List<Variable> =
    answer {
        variables(
            VariablesArguments().apply {
                variablesReference = reference
                start = 0
                count = limit
            },
        )
    }.variables.filter { it.presentationHint?.lazy != true }

/** The frame as the tools show it: its method, and its place, if it has source, which for the XDK's is its library's. */
internal fun StackFrame.shown(roots: Roots): String {
    val file = library()?.let { "the XDK's $it" } ?: source?.path?.let { roots.shown(File(it)) }
    return "`$name`" + file?.let { ", $it:$line" }.orEmpty()
}

/** The path of the frame's source under its library, as `xunit/executor.x`, when it is in one of the XDK's. */
private fun StackFrame.library(): String? = source?.path?.let { XdkLibrarySources.pathOf(File(it)) }

/** The variable as the tools show it: its name, its type and its value. */
internal fun Variable.shown(): String = "$name: ${type?.let { "$it = " }.orEmpty()}$value".cut(LINE_LIMIT)

private const val CONTINUE = "continue"
private const val OVER = "over"
private const val INTO = "into"
private const val OUT = "out"
private const val PAUSE = "pause"
private const val WAIT = "wait"
private const val STOP = "stop"
private val ACTIONS = listOf(CONTINUE, OVER, INTO, OUT, PAUSE, WAIT, STOP)

/** The arguments that say where a program stops, which a new one and one that is debugged both take. */
private val STOPS = listOf("breakpoints", "exceptions")
private val START_ONLY = listOf("module", "method", "args", "tests", "stopOnEntry")
private val ACT_ONLY = listOf("action", "fiber")

private val BREAKPOINT = setOf("path", "line", "method", "condition", "hits", "log")
private val BREAKPOINT_MEMBERS = BREAKPOINT.joinToString { "`$it`" }

/** The exceptions that `exceptions` names by kind, not by class. */
private val KINDS = setOf(XtcDebugServer.UNCAUGHT_EXCEPTIONS, XtcDebugServer.ALL_EXCEPTIONS)

private const val DEFAULT_WAIT = 30
private const val MAX_WAIT = 3600

/** How long the end of a program that a call stops is waited for. */
private val STOP_LIMIT = 10.seconds

/** How many lines an answer shows before and after the one where the program stopped. */
private const val AROUND = 3
private const val VARIABLES = 40
private const val FRAMES = 15
private const val FIBERS = 10

/** The most characters of a line of an answer. */
private const val LINE_LIMIT = 300

private const val DESCRIPTION =
    "Runs a module of the workspace, or its `tests`, under the debugger: builds it, starts it with `breakpoints`, and " +
        "waits up to `wait` seconds for it to stop or end. By default it stops at an exception that nothing catches. A " +
        "stop's answer has the source lines, the variables, the stack and what the program printed, and a `debugId`. " +
        "Call again with that `debugId` and an `action`: continue (the default); over, into or out, to step; wait, for " +
        "one that still runs; pause, to stop it at its next line; stop, to end it. `breakpoints` and `exceptions` then " +
        "replace those before. $XTC_EVALUATE evaluates expressions at a stop. A test's failure is an exception that " +
        "xunit catches: name its class in `exceptions`, or give `all`, to stop where it is thrown. A program that no " +
        "call asks about for ${Programs.IDLE_MINUTES} minutes is stopped. It builds and runs the files as they are on disk."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "module": {
          "type": "string",
          "minLength": 1,
          "description": "The name of the module to debug, as $XTC_STATUS lists it."
        },
        "tests": {
          "type": "array",
          "items": {"type": "string"},
          "description": "Debug these tests of the module, by selector as $XTC_TEST takes them, not its entry method; [] for all."
        },
        "method": {
          "type": "string",
          "minLength": 1,
          "description": "The entry method, `run` by default."
        },
        "args": {
          "type": "array",
          "items": {"type": "string"},
          "description": "The arguments of the entry method."
        },
        "stopOnEntry": {
          "type": "boolean",
          "description": "Stop at the program's first line."
        },
        "breakpoints": {
          "type": "array",
          "items": {
            "type": "object",
            "properties": {
              "path": {"type": "string", "description": "The source file."},
              "line": {"type": "integer", "minimum": 1, "description": "The 1-based line."},
              "method": {"type": "string", "description": "In place of path and line: a method's name, as `move` or `Point.move`."},
              "condition": {"type": "string", "description": "Stop only when this expression is True, as `i > 3`."},
              "hits": {"type": "string", "description": "Stop at the Nth hit: `N`, `>= N`, `> N` or `% N`."},
              "log": {"type": "string", "description": "Print this instead of stopping, with each {expression} replaced by its value."}
            },
            "additionalProperties": false
          },
          "description": "Where to stop; with `debugId`, in place of all breakpoints before."
        },
        "exceptions": {
          "type": "array",
          "items": {"type": "string"},
          "description": "The exceptions to stop at: `uncaught` (the default), `all`, or classes, as `OutOfBounds`; [] for none."
        },
        "debugId": {
          "type": "string",
          "minLength": 1,
          "description": "A program that is debugged, as an earlier call said it, to act on instead of starting one."
        },
        "action": {
          "type": "string",
          "enum": ["continue", "over", "into", "out", "pause", "wait", "stop"],
          "description": "With `debugId`: what to do, continue by default."
        },
        "fiber": {
          "type": "integer",
          "minimum": 0,
          "description": "With `debugId`: the fiber to step, the one that stopped by default."
        },
        "wait": {
          "type": "integer",
          "minimum": 0,
          "maximum": 3600,
          "description": "How many seconds to wait for the program to stop or end; 30 by default."
        }
      },
      "additionalProperties": false
    }
    """.trimIndent()
