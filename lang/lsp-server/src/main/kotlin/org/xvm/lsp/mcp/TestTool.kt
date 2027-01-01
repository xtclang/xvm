package org.xvm.lsp.mcp

import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.ModuleTests
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestSelector
import org.xvm.lsp.server.XtcLanguageServer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * `xtc_test`: the workspace's xunit tests, as an editor's Run Tests runs them, through the language server's embedded
 * run (`xtc/run` with tests), of the files as they are on disk: a module's, some of them by their selectors, or every
 * module's that has tests. It says how they went from xunit's events ([TestRun]). A run that `wait` leaves unfinished is
 * stopped, as a cancelled call's is.
 */
internal fun testTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_TEST, "Ecstasy tests", DESCRIPTION, TestArguments, ToolHints.RUNS_CODE) { call ->
        val module = call[module]
        val selected = call[tests]
        if (selected.isNotEmpty() && module == null) throw ToolError("`tests` selects tests of one module: give `module`.")
        val wait = call[wait].seconds
        val output = call[output]
        val server = workspace.ready(call)
        server.checkCompiled()
        val testing = Testing(server, workspace, call, roots, wait, output)
        ToolResult.text(
            if (module == null) {
                testing.runAll()
            } else {
                val tests = server.moduleTests(module, roots)
                testing.run(tests, selected.map { selector(tests, it) })
            },
        )
    }

/**
 * The tests of [module]; a tool error when it has none, is no module of the workspace, or does not compile so far that
 * the server knows its tests, with its build's errors.
 */
internal fun XtcLanguageServer.moduleTests(
    module: String,
    roots: Roots,
): ModuleTests {
    tests().answer().firstOrNull { it.module == module }?.let { return it }
    sourceModule(module)
    if (module in notCompiling()) {
        val build = build(BuildParams(module)).answer()
        if (!build.succeeded) throw ToolError("The tests of `$module`, if it has any, can't run.\n" + buildReport(build, roots))
    }
    throw ToolError("The module `$module` has no tests: $XUNIT_RUNS")
}

/** The modules that do not compile, or import one that does not, as any search of the workspace says which it left out. */
private fun XtcLanguageServer.notCompiling(): List<String> = symbols("xunit", exact = true).answer().unasked

/** The test, class or package of [tests] whose selector is [selector]; a tool error lists the selectors it has. */
internal fun selector(
    tests: ModuleTests,
    selector: String,
): TestSelector {
    val all = tests.tests.flatten().filter { it.selector.isNotEmpty() }
    val test =
        all.firstOrNull { it.selector == selector }
            ?: throw ToolError(
                "No test of `${tests.module}` has the selector `$selector`; its selectors: " +
                    all.take(SELECTOR_LIMIT).joinToString { it.selector } + if (all.size > SELECTOR_LIMIT) ", …" else ".",
            )
    return TestSelector(test.selector, test.kind)
}

/**
 * One call's runs of tests, each module's in turn, by the [server] of the [workspace], whose runs' reports they are made
 * of. A test that still runs once [wait] is over is stopped; a build is not cut short, so its tests are stopped after it.
 * Each module that starts to build and each test that finishes is a step of the [call]'s progress.
 */
private class Testing(
    val server: XtcLanguageServer,
    val workspace: McpWorkspace,
    val call: ToolCall,
    val roots: Roots,
    val wait: Duration,
    val output: Boolean,
) {
    private val runs = workspace.runs
    private val deadline = TimeSource.Monotonic.markNow() + wait
    private val steps = AtomicInteger()

    /** The selectors of the tests that have started, by their IDs. */
    private val selectors = ConcurrentHashMap<String, String>()

    /**
     * Runs the tests of every module that has some, and says how they went, and which modules may have tests that did not
     * run: one that the server refuses to build keeps no other's from running.
     */
    fun runAll(): String {
        val tested =
            server
                .tests()
                .answer()
                .filter { it.tests.children.isNotEmpty() }
                .sortedBy { it.module }
        val left = server.notSearched(server.notCompiling() - tested.map { it.module }.toSet(), roots, "Not run, if they have tests")
        if (tested.isEmpty()) {
            val which = if (left.isEmpty()) "of the workspace" else "that compiles"
            return "No module $which has tests: $XUNIT_RUNS\n$left"
        }
        return buildString {
            tested.forEach { tests ->
                if (isNotEmpty()) append('\n')
                val report =
                    try {
                        run(tests, emptyList(), TEXT_LIMIT - length - left.length)
                    } catch (refused: ToolError) {
                        "The tests of `${tests.module}` did not run: ${refused.message}\n"
                    }
                append(report)
            }
            if (left.isNotEmpty()) append('\n').append(left)
        }
    }

    /**
     * Runs the tests of [tests] that [selectors] select, all of them for none, and says how they went, in about [room]
     * characters; a run that broke off has its output besides, which may say why.
     */
    fun run(
        tests: ModuleTests,
        selectors: List<TestSelector>,
        room: Int = TEXT_LIMIT,
    ): String {
        val name = tests.module
        if (deadline.hasPassedNow()) return "The tests of `$name` did not run: `wait`, ${wait.inWholeSeconds} s, ran out first.\n"
        val run = runs.start(name) { event -> heard(event) }
        try {
            step("Building `$name` and running its tests")
            val response = server.run(RunParams(module = name, runId = run.id, moduleName = name, tests = selectors)).answer()
            if (response.runId == null) return "The tests of `$name` did not run: its build failed.\n" + buildReport(response.build, roots)
            val exit = run.exit.within(-deadline.elapsedNow())
            val ended = exit ?: server.stopRun(StopRunParams(run.id)).let { run.exit.within(workspace.stopLimit) }
            val result = TestRun(tests, run.events(), ended, wait.takeIf { exit == null })
            val report = result.report(roots, room - OUTPUT_ROOM)
            val shown = result.brokeOff || (output && report.length <= room - OUTPUT_ROOM)
            // the run's output starts with the build's notes
            val notes = if (shown) "" else response.build.notes.joinToString("") { "$it.\n" }
            return notes + report + output(run, shown)
        } catch (interrupted: InterruptedException) {
            // a cancelled call stops its run, which ends before its program starts if it still builds
            server.stopRun(StopRunParams(run.id))
            throw interrupted
        } finally {
            runs.forget(run)
        }
    }

    /** A test that finishes, not a container of tests, is a step. */
    private fun heard(event: TestEvent) {
        when (event.event) {
            TestEvent.STARTED -> if (event.container == false) event.id?.let { selectors[it] = event.selector.orEmpty() }
            TestEvent.FINISHED -> event.id?.let(selectors::get)?.let { step("$it ${event.status}") }
        }
    }

    private fun step(message: String) = call.progress(steps.incrementAndGet().toDouble(), message = message)
}

/**
 * The run's output, its head and tail, when [shown], under a line that says so; else that there is some, most of it
 * xunit's own report of each test. Nothing for none.
 */
private fun output(
    run: Run,
    shown: Boolean,
): String {
    val text = run.output.shown().trimEnd()
    return when {
        text.isEmpty() -> ""
        shown -> "\nOutput:\n$text\n"
        else -> "\nThe run's output, xunit's report with what the tests print, is left out; `output` gives its head and tail.\n"
    }
}

private const val XUNIT_RUNS = "xunit runs a module's methods annotated @Test."

private const val SELECTOR_LIMIT = 30

/** The room that the output's head and tail may take. */
private const val OUTPUT_ROOM = 6_500

private const val DESCRIPTION =
    "Runs the workspace's xunit tests, as an editor's Run Tests does: builds the module, runs its tests, and says how " +
        "many passed, failed and were skipped, and each failure with its message, the start of its stack and its " +
        "test's path:line. `output` adds the run's output, its head and tail. `module` runs a module's tests, as " +
        "$XTC_STATUS lists it; without it, every module's that has tests. `tests` selects some of the module's tests by " +
        "their selectors: a test method's (MathTest.adds), a class's (MathTest) or a package's. `wait` is how many " +
        "seconds the builds and the tests may take together: tests that still run then are stopped, and a build is not " +
        "cut short. It builds and runs the files as they are on disk."

private object TestArguments : ToolArguments() {
    val module by text("A module's name, as $XTC_STATUS lists it, whose tests run; without it, every module's.").optional()
    val tests by strings(
        "The selectors of the module's tests, classes or packages that run, such as MathTest.adds; all of them when it is empty.",
    ).default(emptyList())
    val output by flag("Give the run's output too, xunit's report and what the tests print.").default(false)
    val wait by integer(
        1..MAX_WAIT,
        "How many seconds the builds and the tests may take together before the tests are stopped; a build is not cut short.",
    ).default(600)
}
