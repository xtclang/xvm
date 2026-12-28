package org.xvm.lsp.mcp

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
    workspaceTool(XTC_DEBUG, "Ecstasy debugger", DESCRIPTION, DebugArguments, ToolHints.RUNS_CODE) { call ->
        val debugging = Debugging(workspace, roots, debugged, call[wait].seconds)
        val answer =
            when (val id = call[debugId]) {
                null -> {
                    actOnly
                        .firstOrNull(call::sets)
                        ?.let { throw ToolError("`${it.name}` goes with a program that is debugged: give its `debugId`.") }
                    debugging.start(call)
                }

                else -> {
                    startOnly.firstOrNull(call::sets)?.let { throw ToolError("`${it.name}` goes with a new program, not with `debugId`.") }
                    debugged.find(id).let { program -> debugged.use(program) { debugging.act(program, call) } }
                }
            }
        ToolResult.text(answer)
    }

/** One call's start of a debugged program of the [workspace], or its action on one; it waits up to [wait] for the program to halt. */
private class Debugging(
    val workspace: McpWorkspace,
    val roots: Roots,
    val debugged: Debugged,
    val wait: Duration,
) {
    /** Builds and starts the module that the [call] names, and says where it halts. */
    fun start(call: ToolCall): String {
        val module = call[DebugArguments.module] ?: throw missing(DebugArguments.module.name)
        val stops = stops(call)
        val server = workspace.ready(call)
        server.sourceModule(module)
        val launch =
            buildMap<String, Any> {
                put("module", module)
                put("args", call[DebugArguments.args])
                put("stopOnEntry", call[DebugArguments.stopOnEntry])
                call[DebugArguments.method]?.let { put("method", it) }
                call[DebugArguments.tests]?.let { selectors ->
                    val tests = server.moduleTests(module, roots)
                    val selected = selectors.map { selector(tests, it) }
                    put("tests", selected.map { mapOf("selector" to it.selector, "kind" to it.kind) })
                }
            }
        val program = debugged.open(server, module)
        // the client of a cancelled call never hears of the program
        call.onCancel { debugged.forget(program) }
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

    /** Does what [call] asks to [program], after setting its stops if they give some, and says where it halts. */
    fun act(
        program: DebuggedProgram,
        call: ToolCall,
    ): String {
        val action = call[DebugArguments.action]
        if (DebugArguments.stops.any(call::sets)) program.stopAt(stops(call))
        if (action == DebugAction.STOP) return answer(program, program.end(workspace.stopLimit) ?: Halt.End(null))
        if (action == DebugAction.PAUSE) {
            if (program.halted() == null) program.answer { pause(PauseArguments()) }
        } else if (program.halted() !is Halt.End && action != DebugAction.WAIT) {
            val stop = program.halted() as? Halt.Stop
            val fiber = call[DebugArguments.fiber] ?: stop?.fiber ?: 0
            program.go {
                when (action) {
                    DebugAction.OVER -> next(NextArguments().apply { threadId = fiber })
                    DebugAction.INTO -> stepIn(StepInArguments().apply { threadId = fiber })
                    DebugAction.OUT -> stepOut(StepOutArguments().apply { threadId = fiber })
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

    /** Where the [call] has the program stop: at an exception that nothing catches when it names none. */
    private fun stops(call: ToolCall): Stops {
        val at = BreakpointArguments
        val items = call[DebugArguments.breakpoints].orEmpty()
        items.firstOrNull { (it[at.method] == null) == (it[at.path] == null) }?.let {
            throw ToolError("A breakpoint is at a `path` and `line`, or in a `method`: $it")
        }
        val (methods, lines) = items.partition { it[at.method] != null }
        val exceptions = call[DebugArguments.exceptions] ?: listOf(XtcDebugServer.UNCAUGHT_EXCEPTIONS)
        val (kinds, classes) = exceptions.partition { it in KINDS }
        return Stops(
            lines =
                lines.groupBy({ roots.resolve(it[at.path] ?: throw missing(at.path.name)) }) { item ->
                    SourceBreakpoint().apply {
                        line = item[at.line] ?: throw missing(at.line.name)
                        condition = item[at.condition]
                        hitCondition = item[at.hits]
                        logMessage = item[at.log]
                    }
                },
            methods =
                methods.map { item ->
                    if (item[at.log] != null) throw ToolError("A breakpoint in a `method` takes no `log`: give its `path` and `line`.")
                    FunctionBreakpoint().apply {
                        name = item[at.method]
                        condition = item[at.condition]
                        hitCondition = item[at.hits]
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

/** The exceptions that `exceptions` names by kind, not by class. */
private val KINDS = setOf(XtcDebugServer.UNCAUGHT_EXCEPTIONS, XtcDebugServer.ALL_EXCEPTIONS)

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
        "Call again with that `debugId` and an `action`: continue; over, into or out, to step; wait, for " +
        "one that still runs; pause, to stop it at its next line; stop, to end it. `breakpoints` and `exceptions` then " +
        "replace those before. $XTC_EVALUATE evaluates expressions at a stop. A test's failure is an exception that " +
        "xunit catches: name its class in `exceptions`, or give `all`, to stop where it is thrown. A program that no " +
        "call asks about for ${Programs.IDLE_MINUTES} minutes is stopped. It builds and runs the files as they are on disk."

private object DebugArguments : ToolArguments() {
    val module by text("The name of the module to debug, as $XTC_STATUS lists it.").optional()
    val tests by strings(
        "Debug these tests of the module, by selector as $XTC_TEST takes them, not its entry method; [] for all.",
    ).optional()
    val method by text("The entry method; without it, `run`.").optional()
    val args by strings("The arguments of the entry method.").default(emptyList())
    val stopOnEntry by flag("Stop at the program's first line.").default(false)
    val breakpoints by objects(
        BreakpointArguments,
        "Where to stop; with `debugId`, in place of all breakpoints before.",
    ).optional()
    val exceptions by strings(
        "The exceptions to stop at: `${XtcDebugServer.UNCAUGHT_EXCEPTIONS}`, as without it, " +
            "`${XtcDebugServer.ALL_EXCEPTIONS}`, or classes, as `OutOfBounds`; [] for none.",
    ).optional()
    val debugId by text("A program that is debugged, as an earlier call said it, to act on instead of starting one.").optional()
    val action by choice<DebugAction>("With `debugId`: what to do.").default(DebugAction.CONTINUE)
    val fiber by integer(0..Int.MAX_VALUE, "With `debugId`: the fiber to step; without it, the one that stopped.").optional()
    val wait by integer(0..MAX_WAIT, "How many seconds to wait for the program to stop or end.").default(30)

    /** The arguments that say where a program stops, which a new one and one that is debugged both take. */
    val stops = listOf(breakpoints, exceptions)
    val startOnly = listOf(module, method, args, tests, stopOnEntry)
    val actOnly = listOf(action, fiber)
}

/** What each of `breakpoints` has: a place, or a method, and what else decides whether it stops. */
private object BreakpointArguments : ToolArguments() {
    val path by text("The source file.").optional()
    val line by integer(1..Int.MAX_VALUE, "The 1-based line.").optional()
    val method by text("In place of path and line: a method's name, as `move` or `Point.move`.").optional()
    val condition by text("Stop only when this expression is True, as `i > 3`.").optional()
    val hits by text("Stop at the Nth hit: `N`, `>= N`, `> N` or `% N`.").optional()
    val log by text("Print this instead of stopping, with each {expression} replaced by its value.").optional()
}

/** What a call does to a program that an earlier one started. */
private enum class DebugAction { CONTINUE, OVER, INTO, OUT, PAUSE, WAIT, STOP }
