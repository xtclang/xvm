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
import org.xvm.lsp.run.TESTS_STOPPED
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
): McpTool =
    workspaceTool(XTC_DEBUG, "Ecstasy debugger", DESCRIPTION, DebugArguments, ToolHints.RUNS_CODE) { call ->
        val debugged = workspace.debugged
        val debugging = Debugging(workspace, roots, call, call[wait].seconds)
        val answer =
            when (val id = call[debugId]) {
                null -> {
                    actOnly
                        .firstOrNull(call::sets)
                        ?.let { throw ToolError("`${it.name}` goes with a program that is debugged: give its `debugId`.") }
                    debugging.start()
                }

                else -> {
                    startOnly.firstOrNull(call::sets)?.let { throw ToolError("`${it.name}` goes with a new program, not with `debugId`.") }
                    debugged.find(id).let { program -> debugged.use(program) { debugging.act(program) } }
                }
            }
        ToolResult.text(answer)
    }

/**
 * One [call]'s start of a debugged program of the [workspace], or its action on one; it waits up to [wait] for the
 * program to halt.
 */
private class Debugging(
    val workspace: McpWorkspace,
    val roots: Roots,
    val call: ToolCall,
    val wait: Duration,
) {
    private val debugged = workspace.debugged

    /** Builds and starts the module that the call names, and says where it halts. */
    fun start(): String {
        val module = call[DebugArguments.module] ?: throw missing(DebugArguments.module.name)
        val selectors = call[DebugArguments.tests]
        if (selectors != null) {
            DebugArguments.entryOnly.firstOrNull(call::sets)?.let {
                throw ToolError("`${it.name}` goes with the module's entry method, which `tests` runs instead of.")
            }
        }
        val places = places() ?: Places()
        val exceptions = exceptions() ?: listOf(filter(XtcDebugServer.UNCAUGHT_EXCEPTIONS))
        val server = workspace.ready(call)
        server.checkCompiled()
        server.sourceModule(module)
        val unknown = unknownExceptions(server)
        val source = workspace.known()
        val tests = selectors?.let { server.moduleTests(module, roots) }
        val launch =
            buildMap<String, Any> {
                put("module", module)
                put("args", call[DebugArguments.args])
                put("stopOnEntry", call[DebugArguments.stopOnEntry])
                call[DebugArguments.method]?.let { put("method", it) }
                if (tests != null) {
                    val selected = selectors.map { selector(tests, it) }
                    put("tests", selected.map { mapOf("selector" to it.selector, "kind" to it.kind) })
                }
            }
        val program = debugged.open(server, module, source, tests)
        // the client of a cancelled call never hears of the program
        call.onCancel { debugged.forget(program) }
        return debugged.use(program) { launch(program, launch, places, exceptions) } + unknown
    }

    private fun launch(
        program: DebuggedProgram,
        launch: Map<String, Any>,
        places: Places,
        exceptions: List<ExceptionFilterOptions>,
    ): String {
        val module = program.module
        try {
            call.progress(1.0, message = "Building `$module` and starting it under the debugger")
            program.launch(launch, places, exceptions)
            return answer(program, program.haltWithin(wait))
        } catch (failure: Exception) {
            // a cancelled or failed call stops its program
            debugged.forget(program)
            if ((failure as? ToolError)?.message != XtcDebugServer.BUILD_FAILED) throw failure
            return "`$module` did not run: its build failed.\n\n${program.problems.unread().trim()}\n$XTC_BUILD says more.\n"
        }
    }

    /**
     * Does what the call asks to [program], after setting where it stops if it gives that, and says where it halts. A stop
     * that no call has said yet is said first, and the program stays there: it came after an answer that the program runs.
     */
    fun act(program: DebuggedProgram): String {
        val action = call[DebugArguments.action]
        val steps = action in STEPS
        if (!steps && call.sets(DebugArguments.fiber)) throw ToolError("`fiber` goes with a step: `action` over, into or out.")
        // before anything happens to the program, as a change of the workspace may overtake it
        val unknown = unknownExceptions(program.server)
        val halted = program.halted()
        places()?.let(program::stopAt)
        exceptions()?.let(program::stopAt)
        val fiber = call[DebugArguments.fiber] ?: (halted as? Halt.Stop)?.fiber ?: 0
        when {
            action == DebugAction.STOP -> Unit
            action == DebugAction.PAUSE -> if (halted == null) program.answer { pause(PauseArguments()) }
            action == DebugAction.WAIT || (halted == null && !steps) || (halted is Halt.Stop && !halted.said) -> Unit
            action == DebugAction.OVER -> program.go { next(NextArguments().apply { threadId = fiber }) }
            action == DebugAction.INTO -> program.go { stepIn(StepInArguments().apply { threadId = fiber }) }
            action == DebugAction.OUT -> program.go { stepOut(StepOutArguments().apply { threadId = fiber }) }
            else -> program.go { continue_(ContinueArguments().apply { threadId = fiber }) }
        }
        val halt = if (action == DebugAction.STOP) program.end(workspace.stopLimit) else program.haltWithin(wait)
        return answer(program, halt, action.takeIf { halted !is Halt.End }) + unknown
    }

    /**
     * Where [program] is, as [halt] says, or null while it runs, as it may a while after this call's [action], and what it
     * printed since a call last read it.
     */
    private fun answer(
        program: DebuggedProgram,
        halt: Halt?,
        action: DebugAction? = null,
    ): String {
        val name = program.module
        val where =
            when (halt) {
                null ->
                    when (action) {
                        DebugAction.STOP -> "`$name` was asked to stop, and has not ended yet.\n"

                        DebugAction.PAUSE ->
                            "`$name` still runs: it stops once it reaches a line, which it does not while it waits, as for " +
                                "console input, of which $XTC_DEBUG gives none.\n"

                        else -> "`$name` still runs.\n"
                    }

                is Halt.End -> {
                    debugged.forget(program)
                    ended(program, halt, stopped = action == DebugAction.STOP)
                }

                is Halt.Stop -> stopped(program, halt)
            }
        val breakpoints = program.installed().mapNotNull { unlike(program, it) }.joinToString("") { "$it\n" }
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

    /** How [program] came to its [end], for which a call may have [stopped] it, and how its tests went, if it ran any. */
    private fun ended(
        program: DebuggedProgram,
        end: Halt.End,
        stopped: Boolean,
    ): String {
        val name = program.module
        val how =
            when {
                stopped && end.problem == TESTS_STOPPED -> "`$name` was stopped.\n"
                end.problem != null -> "`$name` ended: ${end.problem}\n"
                stopped -> "`$name` was stopped, and ended with the exit code ${end.exitCode}.\n"
                else -> "`$name` ended with the exit code ${end.exitCode}.\n"
            }
        return how + program.testRun(end)?.let { "\n" + it.report(roots, TESTS_LIMIT) }.orEmpty()
    }

    /** Where [program] stopped, as [stop] says: the lines around, the variables of its innermost frame, and its stack. */
    private fun stopped(
        program: DebuggedProgram,
        stop: Halt.Stop,
    ): String {
        stop.said = true
        val stack = program.stack(stop.fiber)
        val top = stack.firstOrNull()
        val how =
            when (stop.reason) {
                StoppedEventArgumentsReason.EXCEPTION -> "at an exception, ${stop.description?.cut(DEBUG_LINE_LIMIT)}"
                StoppedEventArgumentsReason.STEP -> "after the step"
                StoppedEventArgumentsReason.ENTRY -> "at its first line"
                StoppedEventArgumentsReason.PAUSE -> "as paused"
                else -> "at a ${stop.reason}" + stop.description?.let { " ($it)".cut(DEBUG_LINE_LIMIT) }.orEmpty()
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
            val changed =
                frames
                    .mapNotNull { it.source?.path }
                    .distinct()
                    .map(::File)
                    .filterNot(program.source::unchanged)
            if (changed.isNotEmpty()) {
                append(
                    "\nChanged since the program was built, which still runs the code from before: " +
                        "${changed.joinToString(transform = roots::shown)}. Stop it, and debug it again to run the new code.\n",
                )
            }
            if (fibers.isNotEmpty()) {
                val others = fibers.take(FIBERS).joinToString { "${it.id} (${it.name})" } + if (fibers.size > FIBERS) ", …" else ""
                append("\nStopped at `fiber` ${stop.fiber}; the others: $others\n")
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
                ?.let { server.sourceLines(File(it).canonicalFile.toURI().toString()) }
                .orEmpty()
        if (frame.line !in 1..lines.size) return ""
        val shown = maxOf(1, frame.line - AROUND)..minOf(lines.size, frame.line + AROUND)
        val width = shown.last.toString().length
        return "\n" +
            shown.joinToString("") { line ->
                "${if (line == frame.line) ">" else " "} ${line.toString().padStart(width)} | ${lines[line - 1].cut(DEBUG_LINE_LIMIT)}\n"
            }
    }

    /** What to say of [breakpoint] when [program] didn't take it as asked: why not, or where it is instead. */
    private fun unlike(
        program: DebuggedProgram,
        breakpoint: DebuggedProgram.Asked,
    ): String? {
        val asked = breakpoint.method?.let { "in `$it`" } ?: "at ${breakpoint.file?.let(roots::shown)}:${breakpoint.line}"
        val state = breakpoint.state
        return when {
            !state.isVerified -> "The breakpoint $asked stops nowhere: ${state.message ?: "it could not be installed"}"
            program.shadowed(breakpoint) -> "The breakpoint $asked has no effect: line ${state.line} has one that was given before it."
            breakpoint.line != null && state.line != breakpoint.line -> "The breakpoint $asked stops at line ${state.line}."
            else -> null
        }
    }

    /** The breakpoints that the call gives, or null when it leaves them as they are. */
    private fun places(): Places? {
        val at = BreakpointArguments
        val items = call[DebugArguments.breakpoints] ?: return null
        items.firstOrNull { (it[at.method] == null) == (it[at.path] == null) || (it[at.method] != null && it[at.line] != null) }?.let {
            throw ToolError("A breakpoint is at a `path` and `line`, or in a `method`: $it")
        }
        val (methods, lines) = items.partition { it[at.method] != null }
        return Places(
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
        )
    }

    /** The classes that `exceptions` names; a tool error for one that is no simple name, before anything builds. */
    private fun exceptionClasses(): List<String> {
        val classes = call[DebugArguments.exceptions].orEmpty().filterNot { it in KINDS }
        classes.firstOrNull { !SIMPLE_NAME.matches(it) }?.let {
            throw ToolError("`exceptions` takes a class by its simple name, as `OutOfBounds`, not \"$it\"")
        }
        return classes
    }

    /** The exceptions that the call has the program stop at, or null when it leaves them as they are. */
    private fun exceptions(): List<ExceptionFilterOptions>? {
        val named = call[DebugArguments.exceptions] ?: return null
        val classes = exceptionClasses()
        val kinds = named.filter { it in KINDS }.distinct()
        val some = classes.isNotEmpty() && XtcDebugServer.ALL_EXCEPTIONS !in kinds
        return kinds.map(::filter) + if (some) listOf(filter(XtcDebugServer.ALL_EXCEPTIONS, classes)) else emptyList()
    }

    private fun filter(
        kind: String,
        classes: List<String> = emptyList(),
    ) = ExceptionFilterOptions().apply {
        filterId = kind
        condition = classes.joinToString(", ").ifEmpty { null }
    }

    /**
     * Says which of the classes that `exceptions` names are none that [server] finds in the workspace or its libraries, as a
     * program never stops for a name that is not Ecstasy's. Nothing is said where a module could not be searched.
     */
    private fun unknownExceptions(server: XtcLanguageServer): String =
        exceptionClasses().joinToString("") { name ->
            val found = server.symbols(name, exact = true).answer()
            if (found.items.isEmpty() && found.unasked.isEmpty()) {
                "\nNo class of the workspace or its libraries is named `$name`, so no exception stops the program as one.\n"
            } else {
                ""
            }
        }
}

/** The stack of the stopped fiber [fiber], innermost frame first. */
internal fun DebuggedProgram.stack(fiber: Int): List<StackFrame> =
    answer { stackTrace(StackTraceArguments().apply { threadId = fiber }) }.stackFrames.toList()

/** The variables of the stopped [frame], or null for one whose variables can't be read, as it is not of the fiber that stopped. */
internal fun DebuggedProgram.variables(frame: StackFrame): List<Variable>? =
    answer { scopes(ScopesArguments().apply { frameId = frame.id }) }
        .scopes
        .takeIf { it.isNotEmpty() }
        ?.flatMap { children(it.variablesReference) }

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
internal fun Variable.shown(): String = "${name.cut(NAME_LIMIT)}: ${type?.let { "$it = " }.orEmpty()}$value".cut(DEBUG_LINE_LIMIT)

/** The exceptions that `exceptions` names by kind, not by class. */
private val KINDS = setOf(XtcDebugServer.UNCAUGHT_EXCEPTIONS, XtcDebugServer.ALL_EXCEPTIONS)

/** A class's name without its module or the class around it, by which the debugger knows an exception. */
private val SIMPLE_NAME = Regex("[A-Za-z_]\\w*")

/** The actions that step the fiber that stopped, or another. */
private val STEPS = setOf(DebugAction.OVER, DebugAction.INTO, DebugAction.OUT)

/** How long code that `xtc_evaluate` runs may take: longer than at an editor's console, as an agent waits for its answer. */
internal val EVALUATION_LIMIT = 30.seconds

/** How many lines an answer shows before and after the one where the program stopped. */
private const val AROUND = 3
private const val VARIABLES = 40
private const val FRAMES = 15
private const val FIBERS = 10

/** The most characters of what an answer says of a run of tests. */
private const val TESTS_LIMIT = TEXT_LIMIT / 2

/** The most characters of a line of the debugging tools' answers. */
internal const val DEBUG_LINE_LIMIT = 300

/** The most characters of the name of a value in its line, which may be a long expression. */
internal const val NAME_LIMIT = 100

private const val DESCRIPTION =
    "Runs a module of the workspace, or its `tests`, under the debugger: builds it, starts it with `breakpoints`, and " +
        "waits up to `wait` seconds for it to stop or end. By default it stops at an exception that nothing catches. A " +
        "stop's answer has the source lines, the variables, the stack and the output, and a `debugId`. " +
        "Call again with that `debugId` and an `action`: continue; over, into or out, to step; wait, for " +
        "one that still runs; pause, to stop it at its next line; stop, to end it. `breakpoints` then replaces the " +
        "breakpoints before, and `exceptions` the exceptions. $XTC_EVALUATE evaluates expressions at a stop. A test's " +
        "failure is an exception that xunit catches: name its class in `exceptions`, or give `all`, to stop where it is " +
        "thrown. The program gets no console input: one that reads it waits until it is stopped. A program that no call " +
        "asks about for ${Programs.IDLE_MINUTES} minutes is stopped. It builds and runs the files as they are on disk."

private object DebugArguments : ToolArguments() {
    val module by text("The name of the module to debug, as $XTC_STATUS lists it.").optional()
    val tests by strings(
        "Debug these tests of the module, by selector as $XTC_TEST takes them, not its entry method; [] for all.",
    ).optional()
    val method by text("The entry method; without it, `run`, or the one that the module's Gradle project runs.").optional()
    val args by strings(
        "The arguments of the entry method, which takes them as a String[]; when it is empty, those that the module's " +
            "Gradle project gives, if any.",
    ).default(emptyList())
    val stopOnEntry by flag("Stop at the program's first line.").default(false)
    val breakpoints by objects(
        BreakpointArguments,
        "Where to stop; with `debugId`, in place of all breakpoints before.",
    ).optional()
    val exceptions by strings(
        "The exceptions to stop at: `${XtcDebugServer.UNCAUGHT_EXCEPTIONS}`, as without it, " +
            "`${XtcDebugServer.ALL_EXCEPTIONS}`, or classes by their simple names, as `OutOfBounds`, with those that extend " +
            "them; [] for none.",
    ).optional()
    val debugId by text("A program that is debugged, as an earlier call said it, to act on instead of starting one.").optional()
    val action by choice<DebugAction>("With `debugId`: what to do.").default(DebugAction.CONTINUE)
    val fiber by integer(0..Int.MAX_VALUE, "With `debugId`: the fiber to step; without it, the one that stopped.").optional()
    val wait by integer(0..MAX_WAIT, "How many seconds to wait for the program to stop or end.").default(30)

    val entryOnly = listOf(method, args)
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
