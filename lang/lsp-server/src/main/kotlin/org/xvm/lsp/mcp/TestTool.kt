package org.xvm.lsp.mcp

import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.protocol.ModuleTests
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.ServerTest
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestLocation
import org.xvm.lsp.protocol.TestSelector
import org.xvm.lsp.server.XtcLanguageServer
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * `xtc_test`: the workspace's xunit tests, as an editor's Run Tests runs them, through the language server's embedded
 * run (`xtc/run` with tests), of the files as they are on disk: a module's, some of them by their selectors, or every
 * module's that has tests. It says how many passed, failed and were skipped, and each failure with its message, the
 * start of its stack and its test's place, from xunit's events ([Runs]). A run that `wait` leaves unfinished is stopped,
 * as a cancelled call's is.
 */
internal fun testTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_TEST, "Ecstasy tests", DESCRIPTION, SCHEMA, ToolHints.RUNS_CODE) { call ->
        val arguments = call.arguments
        val module = arguments.get("module")?.let { arguments.text("module") }
        val selected = arguments.strings("tests")
        if (selected.isNotEmpty() && module == null) throw ToolError("`tests` selects tests of one module: give `module`.")
        val wait = arguments.integer("wait", DEFAULT_WAIT, 1..MAX_WAIT).seconds
        val output = arguments.flag("output")
        val server = workspace.ready(call)
        val chosen =
            when (module) {
                null ->
                    server
                        .tests()
                        .answer()
                        .filter { it.tests.children.isNotEmpty() }
                        .sortedBy { it.module }

                else -> listOf(server.moduleTests(module))
            }
        if (chosen.isEmpty()) return@workspaceTool ToolResult.text("No module of the workspace has tests: $XUNIT_RUNS")
        val selectors = selected.map { selector(chosen.single(), it) }
        val testing = Testing(server, workspace.client, call, roots, wait, output)
        ToolResult.text(chosen.joinToString("\n") { testing.run(it, selectors) })
    }

/** The tests of [module]; a tool error when it has none, or is no module of the workspace. */
internal fun XtcLanguageServer.moduleTests(module: String): ModuleTests =
    tests().answer().firstOrNull { it.module == module } ?: run {
        sourceModule(module)
        throw ToolError("The module `$module` has no tests: $XUNIT_RUNS")
    }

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

/** This test and those under it, depth first. */
private fun ServerTest.flatten(): List<ServerTest> = listOf(this) + children.flatMap { it.flatten() }

/**
 * One call's runs of tests, each module's in turn, by the [server], which reports to [client]; all of them within
 * [wait], after which the tests that still run are stopped. Each module that starts to build and each test that
 * finishes is a step of the [call]'s progress.
 */
private class Testing(
    val server: XtcLanguageServer,
    val client: ToolsClient,
    val call: ToolCall,
    val roots: Roots,
    val wait: Duration,
    val output: Boolean,
) {
    private val runs = client.runs
    private val deadline = TimeSource.Monotonic.markNow() + wait
    private val steps = AtomicInteger()

    /** Runs the tests of [tests] that [selectors] select, all of them for none, and says how they went. */
    fun run(
        tests: ModuleTests,
        selectors: List<TestSelector>,
    ): String {
        val name = tests.module
        if (deadline.hasPassedNow()) return "The tests of `$name` did not run: `wait`, ${wait.inWholeSeconds} s, ran out first.\n"
        val run = runs.start(name) { test, finished -> step("${test.selector} ${finished.status}") }
        try {
            step("Building `$name` and running its tests")
            val response = server.run(RunParams(module = name, runId = run.id, moduleName = name, tests = selectors), client).answer()
            if (response.runId == null) return "The tests of `$name` did not run: its build failed.\n" + buildReport(response.build, roots)
            val exit = run.exit.within(-deadline.elapsedNow())
            val ended = exit ?: server.stopRun(StopRunParams(run.id)).let { run.exit.within(STOP_LIMIT) }
            return report(tests, run, ended, exit == null)
        } catch (interrupted: InterruptedException) {
            // a cancelled call stops its run, which ends before its program starts if it still builds
            server.stopRun(StopRunParams(run.id))
            throw interrupted
        } finally {
            runs.forget(run)
        }
    }

    private fun step(message: String) = call.progress(steps.incrementAndGet().toDouble(), message = message)

    /**
     * How the tests of [tests] went, from [run]'s events: the counts, then each failure, then each test that still ran
     * when the run was [stopped], then the output, if [output].
     */
    private fun report(
        tests: ModuleTests,
        run: Run,
        exit: RunExitedParams?,
        stopped: Boolean,
    ): String {
        val events = run.events()
        val started = events.filter { it.event == TestEvent.STARTED }.associateBy { it.id }
        val finished = events.filter { it.event == TestEvent.FINISHED }
        val name = tests.module
        if (started.isEmpty()) {
            val why =
                when {
                    stopped -> "`wait`, ${wait.inWholeSeconds} s, ran out first."
                    exit?.error != null -> exit.error
                    else -> "the run ended, with the exit code ${exit?.exitCode}, before one started."
                }
            return "No test of `$name` ran: $why\n" + output(run, true)
        }
        // a test that xunit skips may say so by its own event, without one that starts it
        val skipped = events.count { it.event == TestEvent.SKIPPED && it.container == false }
        val finishedTests = finished.filter { started[it.id]?.container == false }.groupingBy { it.status }.eachCount()
        val tally = finishedTests + (SKIPPED to (finishedTests[SKIPPED] ?: 0) + skipped)
        val counts =
            STATUSES
                .mapNotNull { status -> tally[status]?.takeIf { it > 0 }?.let { "$it $status" } }
                .joinToString()
                .ifEmpty { "none finished" }
        val took = finished.firstOrNull { started[it.id]?.parent == null }?.durationMillis?.milliseconds
        val end = if (stopped) "; stopped, as `wait`, ${wait.inWholeSeconds} s, ran out." else "."
        val header = "Tests of `$name`: $counts" + took?.let { ", in ${seconds(it)}" }.orEmpty() + end + "\n"
        val places = tests.tests.flatten().associate { it.selector to it.location }
        val failures = finished.filter { it.status == FAILED || it.status == ABORTED }
        val ended = finished.mapNotNull { it.id }.toSet()
        val running = started.values.filter { it.container == false && it.id !in ended }
        val blocks =
            failures.asSequence().map { failure(it, started[it.id], places) } +
                running.asSequence().map { block("…", it.selector.orEmpty(), places, listOf("still ran when the run was stopped")) }
        val shown = blocks.fitting(TEXT_LIMIT - header.length - OUTPUT_ROOM, length = String::length)
        val all = failures.size + running.size
        val left = if (shown.size < all) "\n${all - shown.size} more failed or still ran; give their selectors as `tests`.\n" else ""
        return header + shown.joinToString("") + left + output(run, output)
    }

    /** A failed or aborted test or container: its selector and place, its message, and the start of its stack. */
    private fun failure(
        finished: TestEvent,
        started: TestEvent?,
        places: Map<String, TestLocation?>,
    ): String {
        val selector = started?.selector ?: finished.selector ?: finished.id.orEmpty()
        val frames =
            finished.details
                .orEmpty()
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        // the stack down to the test itself, the last frame in its file; the rest says only how xunit called it
        val file = places[selector]?.let { XdkSources.file(it.uri)?.name }
        val test = frames.indexOfLast { file != null && "($file:" in it }
        val stack = (if (test < 0) frames else frames.take(test + 1)).take(DETAIL_LINES)
        val whole = if (started?.container == true) listOf("as a whole, not one of its tests") else emptyList()
        val lines = whole + listOfNotNull(finished.message?.takeIf { it.isNotBlank() }) + stack
        return block(if (finished.status == ABORTED) "!" else "✗", selector, places, lines)
    }

    /** A test's [mark], its selector and its place, then [lines], indented. */
    private fun block(
        mark: String,
        selector: String,
        places: Map<String, TestLocation?>,
        lines: List<String>,
    ): String {
        val place = places[selector]?.let { "  ${roots.shown(it.uri)}:${it.startLine + 1}" }.orEmpty()
        return "\n$mark ${selector.ifEmpty { "the module" }}$place\n" + lines.joinToString("") { "    ${it.cut(LINE_LIMIT)}\n" }
    }
}

/**
 * The run's output, its head and tail, when [shown], under a line that says so; else how many lines it has, as xunit's
 * own report of each test makes most of it. Nothing for none.
 */
private fun output(
    run: Run,
    shown: Boolean,
): String {
    val text = run.output.shown().trimEnd()
    val lines = counted(text.lines().size, "line")
    return when {
        text.isEmpty() -> ""
        shown -> "\nOutput:\n$text\n"
        else -> "\nThe run's output, xunit's report with what the tests print, has $lines; `output` gives it.\n"
    }
}

private fun seconds(duration: Duration): String = "%.1f s".format(duration.inWholeMilliseconds / 1000.0)

private const val PASSED = "passed"
private const val FAILED = "failed"
private const val ABORTED = "aborted"
private const val SKIPPED = "skipped"

/** The statuses of xunit's finished tests, in the order the counts say them. */
private val STATUSES = listOf(PASSED, FAILED, ABORTED, SKIPPED)

private const val XUNIT_RUNS = "xunit runs a module's methods annotated @Test."

private const val DEFAULT_WAIT = 600
private const val MAX_WAIT = 3600

/** How long a stopped run's exit is waited for. */
private val STOP_LIMIT = 10.seconds

private const val SELECTOR_LIMIT = 30
private const val DETAIL_LINES = 12
private const val LINE_LIMIT = 200

/** The room that the output's head and tail may take. */
private const val OUTPUT_ROOM = 6_500

private const val DESCRIPTION =
    "Runs the workspace's xunit tests, as an editor's Run Tests does: builds the module, runs its tests, and says how " +
        "many passed, failed and were skipped, and each failure with its message, the start of its stack and its " +
        "test's path:line. `output` adds the run's output, its head and tail. `module` runs a module's tests, as " +
        "$XTC_STATUS lists it; without it, every module's that has tests. `tests` selects some of the module's tests by " +
        "their selectors: a test method's (MathTest.adds), a class's (MathTest) or a package's. `wait` bounds the build " +
        "and the run, in seconds (600 by default): tests that still run then are stopped. It builds and runs the files " +
        "as they are on disk."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "module": {
          "type": "string",
          "minLength": 1,
          "description": "A module's name, as $XTC_STATUS lists it, whose tests run."
        },
        "tests": {
          "type": "array",
          "items": {"type": "string", "minLength": 1},
          "description": "The selectors of the module's tests, classes or packages that run, such as MathTest.adds; all of them by default."
        },
        "output": {
          "type": "boolean",
          "description": "Give the run's output too, xunit's report and what the tests print; false by default."
        },
        "wait": {
          "type": "integer",
          "minimum": 1,
          "maximum": 3600,
          "description": "How many seconds the build and the tests may take before the tests are stopped; 600 by default."
        }
      },
      "additionalProperties": false
    }
    """.trimIndent()
