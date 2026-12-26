package org.xvm.debug

import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestSelector
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import kotlin.time.Duration

/**
 * What a debug session launches: the module to build and run, as the language server's `xtc/run` takes it.
 * [module] is a module name or a source URI of the module; [moduleName] still finds the module when that URI no
 * longer names one. [args] are passed to the entry method as given, and [injections], each `name=value`, are the
 * module's, as `xtc/run` takes them. With [tests], xunit runs the module's tests that they select instead, all of them
 * for an empty list, and the entry method and its arguments are not used.
 */
data class LaunchTarget(
    val module: String,
    val moduleName: String? = null,
    val method: String? = null,
    val args: List<String> = emptyList(),
    val workingDirectory: String? = null,
    val tests: List<TestSelector>? = null,
    val injections: List<String> = emptyList(),
)

/**
 * A program a debug session attaches to: one that the launcher runs with `--debug listen:<host>:<port>`, whose debugger
 * agent listens at [host] and [port] on this machine, with the [token] the program was given, if any.
 */
data class AttachTarget(
    val host: String,
    val port: Int,
    val token: String? = null,
)

/**
 * What the client runs for a launch whose program runs outside the language server, under the session's debugger: the
 * launch's [buildMode]. The client runs the module with the launcher's `--debug connect:`, and the program connects to
 * the session. [mode], [tool] and [task] name it in messages.
 */
enum class DebugTask(
    val buildMode: String,
    val mode: String,
    val tool: String,
    val task: String,
) {
    /** The module's Gradle task, `runXtc`. */
    GRADLE("gradle", "Gradle", "Gradle", "Gradle task"),

    /** `xtc run`, as the XDK's command line runs a module. */
    COMMAND_LINE("commandLine", "command-line", "xtc", "xtc command"),
    ;

    companion object {
        /** The task of a launch's `buildMode`, or null for a launch that the session builds and runs itself. */
        fun of(buildMode: Any?): DebugTask? = entries.firstOrNull { it.buildMode == buildMode }
    }
}

/**
 * A breakpoint a session asks for: its DAP ID, which the session chooses, its 1-based line, and how it stops, each
 * null when not given: a [condition], an expression whose Boolean value must be True; a [hitCondition], `N` for the
 * Nth hit, or `>= N`, `> N` or `% N`; and a [logMessage], which makes it a logpoint that logs the message, with each
 * `{expression}` in it replaced by that expression's value, and does not stop.
 */
data class BreakpointRequest(
    val id: Int,
    val line: Int,
    val condition: String? = null,
    val hitCondition: String? = null,
    val logMessage: String? = null,
)

/**
 * A function breakpoint a session asks for, which stops where a method of the program of that [name] is entered: its
 * DAP ID, which the session chooses, the method's name, alone, such as `twice`, or after its class's or module's, as
 * the call stack names it, such as `Point.move`, and a [condition] and a [hitCondition], as a [BreakpointRequest] has.
 */
data class FunctionBreakpointRequest(
    val id: Int,
    val name: String,
    val condition: String? = null,
    val hitCondition: String? = null,
)

/**
 * A data breakpoint a session asks for, which stops once the field that its [dataId] names has changed: its DAP ID,
 * which the session chooses, the data ID that [DebugRuns.dataBreakpointInfo] gave, and a [condition] and a
 * [hitCondition], as a [BreakpointRequest] has.
 */
data class DataBreakpointRequest(
    val id: Int,
    val dataId: String,
    val condition: String? = null,
    val hitCondition: String? = null,
)

/**
 * A variable as the target of a data breakpoint: the [dataId] that names the field, or null if it cannot be watched,
 * and what it is, such as `Counter.count`, or why it cannot be watched.
 */
data class DataInfoState(
    val dataId: String?,
    val description: String,
)

/** The breakpoints of one source file, by its path; none removes the file's breakpoints. */
data class SourceBreakpoints(
    val path: String,
    val breakpoints: List<BreakpointRequest>,
)

/**
 * A breakpoint as the program installed it: the line it is on, which may follow the requested line when that line
 * has no code of its own, whether it is installed, and if not, why. A function breakpoint's line is where the first
 * method of its name starts, in the source file at [path], or 0 and no path when no method has the name.
 */
data class BreakpointState(
    val id: Int,
    val line: Int,
    val verified: Boolean,
    val message: String? = null,
    val path: String? = null,
)

/** A fiber of the stopped program, by its ID and its service's name. */
data class ThreadState(
    val id: Int,
    val name: String,
)

/**
 * One frame of a stopped fiber's stack: its ID, the method's name, its source file if known, its 1-based line, the
 * module and source path within it that the source file is, for a library's source that is not on this machine, and
 * whether [DebugRuns.restartFrame] can restart it.
 */
data class FrameState(
    val id: Int,
    val name: String,
    val path: String?,
    val line: Int,
    val module: String? = null,
    val source: String? = null,
    val restartable: Boolean = false,
)

/**
 * A module of the program: its name, its version if it has one, the source directory it recorded, the source paths of its
 * classes within that directory, and whether it is the program's own, not a library's.
 */
data class ModuleState(
    val name: String,
    val version: String?,
    val sourceDir: String?,
    val sources: List<String>,
    val own: Boolean,
)

/** A call that the line of a stopped frame makes, which a step into it goes into: its ID, and what it calls. */
data class StepTargetState(
    val id: Int,
    val label: String,
)

/** A scope of a stopped frame: its name, and the reference its variables are read by. */
data class ScopeState(
    val name: String,
    val variablesReference: Int,
)

/**
 * A variable of a stopped program, or a field or element of one: its name, its value and type in words (the type
 * is empty when it is not known), and the reference its own fields or elements are read by, or 0 when it has none.
 * A [lazy] one, an object's computed property or its `toString()`, has a placeholder for its value and no type, and
 * reading its reference runs the code that computes the value, for at most a second, which answers with one variable
 * that has the value and its type. An array's has the number of its [elements], which can be read a part at a time.
 */
data class VariableState(
    val name: String,
    val value: String,
    val type: String,
    val variablesReference: Int,
    val lazy: Boolean = false,
    val elements: Int = 0,
)

/** A name that what is typed in a stopped frame can be completed with, and what it names: a variable, field, property or method. */
data class CompletionState(
    val label: String,
    val kind: String,
)

/**
 * The names that complete the name typed in a stopped frame: those that start with the [length] characters of it that
 * are typed, from the 0-based index [start] in the text, which they replace.
 */
data class CompletionsState(
    val start: Int,
    val length: Int,
    val items: List<CompletionState>,
)

/**
 * Which of a value's children a read gives, as DAP's `filter` names them: all, the named ones (a frame's locals, an
 * object's fields and lazy variables), or the indexed ones (an array's elements).
 */
enum class ChildFilter {
    ALL,
    NAMED,
    INDEXED,
}

/**
 * Which thrown exceptions stop a debugged program: every one, or those that no frame will catch, and for each, the
 * names of the exception classes it means, which stop it as they and the classes extending them are thrown, or none
 * for any.
 */
data class ExceptionStops(
    val all: Boolean = false,
    val uncaught: Boolean = false,
    val allTypes: List<String> = emptyList(),
    val uncaughtTypes: List<String> = emptyList(),
)

/** The exception a stopped fiber stopped the program at: its type, its text and stack trace if any, and whether no frame will catch it. */
data class ExceptionInfoState(
    val type: String,
    val text: String?,
    val stackTrace: String?,
    val uncaught: Boolean,
)

/**
 * What a debugged program starts with: the breakpoints installed before its first line, its exception stops, whether
 * it stops at its first line, its function breakpoints, and how long the code that computes a lazy variable's value
 * may run, [onDemand], the debugger's own limit when null.
 */
data class DebugSetup(
    val breakpoints: List<SourceBreakpoints>,
    val exceptions: ExceptionStops = ExceptionStops(),
    val stopOnEntry: Boolean = false,
    val functions: List<FunctionBreakpointRequest> = emptyList(),
    val onDemand: Duration? = null,
)

/** How a stopped fiber is stepped: over a call, into one, or out of the current method. */
enum class StepKind {
    OVER,
    IN,
    OUT,
}

/** Why and where the program stopped: the reason, what stopped it in words, the fiber, and the breakpoints' IDs. */
data class StopState(
    val reason: String,
    val description: String?,
    val threadId: Int,
    val breakpointIds: List<Int>,
)

/** A launched program's events. */
interface ProgramEvents {
    fun output(text: String)

    /** An event of a run of tests, which its output reported, and which is not in [output]. */
    fun tested(event: TestEvent) {}

    /** The single exit: the entry method's exit code, or the reason it failed. */
    fun exited(
        code: Long?,
        error: String?,
    )

    /** The breakpoints of one file as installed when a debugged program starts. */
    fun breakpoints(
        path: String,
        states: List<BreakpointState>,
    ) {}

    /** The function breakpoints as installed when a debugged program starts. */
    fun functionBreakpoints(states: List<BreakpointState>) {}

    /** A debugged program stopped; it waits until it is resumed. */
    fun stopped(stop: StopState) {}

    /** A logpoint of a debugged program logged a message; the program runs on. */
    fun logged(text: String) {}

    /**
     * The session has left a program it attached to, which runs on: as asked, or for the [reason] given, as when the
     * connection to the program was lost. The last event, as the exit is.
     */
    fun detached(reason: String?): Unit = exited(null, reason ?: "Detached from the program")
}

/** A launch's outcome: the run's ID when the program was started, or what a failed build reported. */
data class LaunchResult(
    val runId: String?,
    val buildReport: String,
)

/**
 * The build and execution service a debug session launches through, which is the language server's embedded build
 * and run. A session never starts a runtime of its own.
 */
interface DebugRuns {
    /**
     * Why this host launches no program, which answers a launch at once, or null for one that launches: a host that
     * only attaches, as the debug adapter's stdio mode, has no workspace to build a program from.
     */
    val launchRefusal: String? get() = null

    /**
     * Builds [target] and, if the build succeeds, starts it under [runId] once [ready] completes. [ready]'s value is
     * the debugger's setup before the program's first line, or null to run it without a debugger. [events] receives
     * the program's output and its exit, also when it is stopped before it starts.
     */
    fun launch(
        runId: String,
        target: LaunchTarget,
        events: ProgramEvents,
        ready: CompletionStage<out DebugSetup?>,
    ): CompletableFuture<LaunchResult>

    /**
     * Attaches to a program that runs under the launcher's `--debug` once [ready] completes, with the debugger's setup,
     * under [runId], and answers with the program's module once it has taken the setup; fails with the reason when it
     * cannot. [events] receives its breakpoints and stops, and its exit or the detach; [stop] detaches, and the program
     * runs on. The program's console is its own.
     */
    fun attach(
        runId: String,
        target: AttachTarget,
        events: ProgramEvents,
        ready: CompletionStage<out DebugSetup>,
    ): CompletableFuture<String> = CompletableFuture.failedFuture(UnsupportedOperationException("Attaching is not available here"))

    /**
     * Has [target]'s module run by [task], its Gradle task or the xtc command, which the client runs with the
     * launcher's `--debug connect:`, and attaches to the program as [attach] does once it connects and [ready]
     * completes, under [runId]. Answers with the program's module once it has taken the setup; fails with the reason
     * when the task ends before the program connects. [events] receives what an attached program's do, the program's
     * exit last; [stop] ends the task, and the program with it. The program's console is the task's.
     */
    fun launchWithTask(
        runId: String,
        target: LaunchTarget,
        task: DebugTask,
        events: ProgramEvents,
        ready: CompletionStage<out DebugSetup>,
    ): CompletableFuture<String> =
        CompletableFuture.failedFuture(UnsupportedOperationException("Debugging a ${task.mode} run is not available here"))

    /** Console input for the run, with its line end. False when no such run is building or running. */
    fun input(
        runId: String,
        text: String,
    ): Boolean

    /**
     * Stops the run, or keeps it from starting if it is still building; detaches from an attached one, which runs on.
     * False when no such run is active.
     */
    fun stop(runId: String): Boolean

    /** Replaces the exception stops of a debugged program that runs. False when no such run is active. */
    fun setExceptionStops(
        runId: String,
        stops: ExceptionStops,
    ): Boolean

    /** Replaces one file's breakpoints in a debugged program that runs. */
    fun setBreakpoints(
        runId: String,
        breakpoints: SourceBreakpoints,
    ): CompletableFuture<List<BreakpointState>>

    /**
     * Names a variable of the stopped program as a data breakpoint's target: a field of a mutable object, by the
     * reference to the object's fields and the field's name; a local, an element or a computed property cannot be.
     */
    fun dataBreakpointInfo(
        runId: String,
        reference: Int,
        name: String,
    ): CompletableFuture<DataInfoState>

    /**
     * Replaces the data breakpoints of a debugged program that runs; none removes them. Each stops the program, with
     * the reason `data breakpoint`, at the next line of the field's service once the field's value has changed.
     */
    fun setDataBreakpoints(
        runId: String,
        breakpoints: List<DataBreakpointRequest>,
    ): CompletableFuture<List<BreakpointState>>

    /** Replaces the function breakpoints of a debugged program that runs; none removes them. */
    fun setFunctionBreakpoints(
        runId: String,
        breakpoints: List<FunctionBreakpointRequest>,
    ): CompletableFuture<List<BreakpointState>>

    /** The fibers of the stopped program; none while it runs. */
    fun threads(runId: String): CompletableFuture<List<ThreadState>>

    /** A stopped fiber's stack, innermost frame first. */
    fun stackTrace(
        runId: String,
        threadId: Int,
    ): CompletableFuture<List<FrameState>>

    /** The scopes of a stopped frame, which are its local variables; none for a frame whose variables are not read. */
    fun scopes(
        runId: String,
        frameId: Int,
    ): CompletableFuture<List<ScopeState>>

    /**
     * The variables of a scope, or the fields or elements of a variable, by its reference; none for a reference
     * from before the program last resumed. A lazy variable's reference runs its code, and fails, with the reason as
     * its message, if the code throws or does not end within a second. With [hex], integers are in hexadecimal, such as
     * `0x1F`, and a negative one of a type of fixed size in its two's complement. Only the children [filter] takes are
     * read, from the one at [start], [count] of them, or all from there for 0; an array's are read only for that part,
     * and all of a large one from [start] are its first 100 and how many more there are.
     */
    fun variables(
        runId: String,
        reference: Int,
        hex: Boolean,
        filter: ChildFilter,
        start: Int,
        count: Int,
    ): CompletableFuture<List<VariableState>>

    /**
     * Evaluates an expression, such as `point.x + 1` or `ints[i] > 0`, in a stopped frame, without running the
     * program's code: the value as a variable named by the expression, an integer in hexadecimal with [hex]. Fails,
     * with the reason as its message, if it cannot.
     */
    fun evaluate(
        runId: String,
        frameId: Int,
        expression: String,
        hex: Boolean,
    ): CompletableFuture<VariableState>

    /**
     * Changes a variable of the stopped program, a frame's local, an object's field or an array's element, by the
     * [reference] that read it and its [name], to the value of [expression], which is evaluated without running the
     * program's code; a literal takes the variable's type. Answers with the variable and its new value, an integer
     * in hexadecimal with [hex]; fails, with the reason as its message, if the variable cannot take the value, as one
     * of another type, or a field of an immutable object.
     */
    fun setVariable(
        runId: String,
        reference: Int,
        name: String,
        expression: String,
        hex: Boolean,
    ): CompletableFuture<VariableState>

    /**
     * The names that complete the name typed in a stopped frame, which ends at the 0-based [offset] in [text]: after a
     * dot, the members of the value before it, which is evaluated without running the program's code, otherwise the
     * frame's variables, `this`, and the members of `this`; none if what is before the dot cannot be evaluated. Fails,
     * with the reason as its message, if the frame is not one of the stopped program's.
     */
    fun completions(
        runId: String,
        frameId: Int,
        text: String,
        offset: Int,
    ): CompletableFuture<CompletionsState>

    /**
     * Runs code, such as a call, in a stopped frame, on the fiber that waits there, for at most [limit]: the value as
     * a variable named by the expression, whose value is the value's `toString()`. What the code changes stays
     * changed, and the program stays stopped. Fails, with the reason as its message, if the code does not compile,
     * throws, or does not end within [limit]. Cancelling the answer ends the run. With [program], the program's other
     * fibers run meanwhile too, without stopping, and wait again at their next line once the run ends, so the stop's
     * threads, stacks and variables may have changed. With [hex], an integer value is in hexadecimal instead.
     */
    fun run(
        runId: String,
        frameId: Int,
        expression: String,
        limit: Duration,
        program: Boolean,
        hex: Boolean,
    ): CompletableFuture<VariableState>

    /** The exception that the stopped fiber stopped the program at; null when it stopped it for another reason. */
    fun exceptionInfo(
        runId: String,
        threadId: Int,
    ): CompletableFuture<ExceptionInfoState?>

    /**
     * Resumes the stopped program, stepping one of its fibers: it stops again, with the reason `step`, where the step
     * ends. [alone], only that fiber runs, with the fibers of other services it calls, while the others stay stopped.
     * False when that fiber does not wait; the program then stays stopped.
     */
    fun step(
        runId: String,
        threadId: Int,
        kind: StepKind,
        alone: Boolean,
    ): CompletableFuture<Boolean>

    /**
     * Pauses the running program: it stops, with the reason `pause`, at the next line any of its fibers reaches, or,
     * while a fiber runs alone, at the next line that fiber reaches. False when no such run is active.
     */
    fun pause(runId: String): Boolean

    /** Resumes the stopped program. False when no such run is active. */
    fun resume(runId: String): Boolean

    /**
     * Resumes one fiber of the stopped program alone, with the fibers of other services it calls, while the others stay
     * stopped, until it stops again, which is the program's stop again; if it ends first, the program stops at another
     * fiber, with the reason `pause`. False when that fiber does not wait.
     */
    fun resumeAlone(
        runId: String,
        threadId: Int,
    ): CompletableFuture<Boolean> = CompletableFuture.completedFuture(false)

    /**
     * The file with the bundled source of a library's source [path] in its [module], for a frame of that library's code,
     * or null when the module is not one of the bundled libraries. A library records the source directory it was built
     * in, which this machine need not have, and the bundled source is the one its code was compiled from.
     */
    fun librarySource(
        module: String,
        path: String,
    ): String? = null

    /**
     * The 1-based line where [librarySource]'s file for a library's source [path] in its [module] declares the method
     * [name], as a frame names it, `Class.method`: for a frame of that library's code that has no line of its own, such
     * as a native method's. Null when the module is not one of the bundled libraries, or its source does not declare
     * exactly one such method.
     */
    fun libraryLine(
        module: String,
        path: String,
        name: String,
    ): Int? = null

    /** The modules of the debugged program, its own and the libraries it uses; none before it starts. */
    fun modules(runId: String): CompletableFuture<List<ModuleState>> = CompletableFuture.completedFuture(emptyList())

    /** The calls that the line of a stopped frame makes, in the order of its code; none for a frame that is not the first. */
    fun stepInTargets(
        runId: String,
        frameId: Int,
    ): CompletableFuture<List<StepTargetState>> = CompletableFuture.completedFuture(emptyList())

    /**
     * Steps the stopped fiber into one of the calls of its line, which [stepInTargets] gave: the program stops again in
     * that call's code, or at the next line if the line does not make it; [alone], as [step] steps. False when no such
     * fiber or call waits.
     */
    fun stepInto(
        runId: String,
        threadId: Int,
        targetId: Int,
        alone: Boolean,
    ): CompletableFuture<Boolean> = CompletableFuture.completedFuture(false)

    /**
     * Restarts a stopped frame that can restart: its fiber leaves it and the frames above it, and its caller makes the
     * call again; the program stops again, with the reason `restart`, at the call's first line. False when no such
     * frame waits, or it cannot restart.
     */
    fun restartFrame(
        runId: String,
        frameId: Int,
    ): CompletableFuture<Boolean> = CompletableFuture.completedFuture(false)
}
