package org.xvm.lsp.mcp

import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.protocol.ModuleTests
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.ServerTest
import org.xvm.lsp.protocol.TestEvent
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * What came of one run of the [tests] of a module: xunit's [events], in the order they came, and the run's [exit], null
 * for one that has not ended; [stoppedAfter] is the time after which a call stopped it, null for one that ended itself.
 */
internal data class TestRun(
    val tests: ModuleTests,
    val events: List<TestEvent>,
    val exit: RunExitedParams?,
    val stoppedAfter: Duration? = null,
) {
    private val started = events.filter { it.event == TestEvent.STARTED }.associateBy { it.id }
    private val finished = events.filter { it.event == TestEvent.FINISHED }

    /** The tests and the containers of tests that xunit skipped without starting them. */
    private val skipped = events.filter { it.event == TestEvent.SKIPPED }

    private val places = tests.tests.flatten().associate { it.selector to it.location }

    private val failures = finished.filter { it.status == FAILED || it.status == ABORTED }

    /** Whether xunit got as far as a test or a container of tests. */
    private val began = started.isNotEmpty() || skipped.isNotEmpty()

    /** Why the run ended before xunit was through, or null when it was, or was stopped: a failed test makes the exit code too. */
    private val early: String? =
        when {
            stoppedAfter != null -> null
            exit?.error != null -> exit.error
            else -> exit?.exitCode?.takeIf { it != 0L && failures.isEmpty() }?.let { "its program ended with the exit code $it." }
        }

    /** Whether the run broke off, so that its output may say more of why. */
    val brokeOff: Boolean get() = !began || early != null

    /**
     * How the tests went: how many passed, failed, were aborted and were skipped, and why the run ended early, if it
     * did; then, as far as they fit in [room], each failure, each container of tests that was skipped as a whole, and
     * each test that had not finished.
     */
    fun report(
        roots: Roots,
        room: Int,
    ): String {
        val name = tests.module
        if (!began) return "No test of `$name` ran: ${whyNone()}\n"
        val (wholes, single) = finished.filter { it.id in started }.partition { started[it.id]?.container == true }
        val left = wholes.filter { it.status == SKIPPED } + skipped.filter { it.container == true }
        val running = started.values.filter { test -> test.container == false && finished.none { it.id == test.id } }

        val tally = (single.map { it.status } + skipped.filter { it.container == false }.map { SKIPPED }).groupingBy { it }.eachCount()
        val counts =
            STATUSES.map { it to (tally[it] ?: 0) } +
                ("failed as a whole" to wholes.count { it in failures }) +
                ("skipped as a whole" to left.size)
        val said = counts.filter { (_, count) -> count > 0 }.joinToString { (what, count) -> "$count $what" }.ifEmpty { "none finished" }
        val took = finished.firstOrNull { started[it.id]?.parent == null }?.durationMillis?.milliseconds
        val header =
            "Tests of `$name`: $said" + took?.let { ", in ${seconds(it)}" }.orEmpty() +
                (stoppedAfter?.let { "; stopped, as `wait`, ${it.inWholeSeconds} s, ran out.\n" } ?: ".\n") +
                early?.let { "The run ended early, so some tests may not have run: $it\n" }.orEmpty()

        val unfinished = if (stoppedAfter == null) "had not finished when the run ended" else "still ran when the run was stopped"
        val blocks =
            failures.asSequence().map { failure(it, roots) } +
                left.asSequence().map {
                    block(
                        "-",
                        selector(it),
                        roots,
                        listOfNotNull("skipped as a whole: none of its tests ran", it.message),
                    )
                } +
                running.asSequence().map { block("…", selector(it), roots, listOf(unfinished)) }
        val shown = blocks.fitting(room - header.length, length = String::length)
        val more = failures.size + left.size + running.size - shown.size
        return header + shown.joinToString("") + if (more > 0) "\n$more more are not shown; run fewer with `tests` to see them.\n" else ""
    }

    private fun whyNone(): String =
        when {
            stoppedAfter != null -> "`wait`, ${stoppedAfter.inWholeSeconds} s, ran out first."
            exit?.error != null -> exit.error.orEmpty()
            else -> "the run ended, with the exit code ${exit?.exitCode}, before one started."
        }

    private fun selector(event: TestEvent): String = event.selector ?: started[event.id]?.selector ?: event.id.orEmpty()

    /** A failed or aborted test or container: its selector and place, its message, and the start of its stack. */
    private fun failure(
        failed: TestEvent,
        roots: Roots,
    ): String {
        val selector = selector(failed)
        val frames =
            failed.details
                .orEmpty()
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        // the stack down to the test itself, the last frame in its file; the rest says only how xunit called it, but for
        // what the failure suppressed
        val file = places[selector]?.let { XdkSources.file(it.uri)?.name }
        val test = frames.indexOfLast { file != null && "($file:" in it }
        val own = if (test < 0) frames else frames.take(test + 1)
        val stack = own.take(DETAIL_LINES) + frames.drop(own.size).filter { it.startsWith("Suppressed: ") }
        val container = started[failed.id]?.container == true
        val whole = "as a whole, not one of its tests; those that the counts leave out did not run".takeIf { container }
        val lines = listOfNotNull(whole, failed.message?.takeIf { it.isNotBlank() }) + stack
        return block(if (failed.status == ABORTED) "!" else "✗", selector, roots, lines)
    }

    /** A test's [mark], its selector and its place, as [roots] shows it, then [lines], indented. */
    private fun block(
        mark: String,
        selector: String,
        roots: Roots,
        lines: List<String>,
    ): String {
        val place = places[selector]?.let { "  ${roots.shown(it.uri)}:${it.startLine + 1}" }.orEmpty()
        return "\n$mark ${selector.ifEmpty { "the module" }}$place\n" + lines.joinToString("") { "    ${it.cut(LINE_LIMIT)}\n" }
    }
}

/** This test and those under it, depth first. */
internal fun ServerTest.flatten(): List<ServerTest> = listOf(this) + children.flatMap { it.flatten() }

private fun seconds(duration: Duration): String = "%.1f s".format(duration.inWholeMilliseconds / 1000.0)

private const val PASSED = "passed"
private const val FAILED = "failed"
private const val ABORTED = "aborted"
private const val SKIPPED = "skipped"

/** The statuses of xunit's finished tests, in the order the counts say them. */
private val STATUSES = listOf(PASSED, FAILED, ABORTED, SKIPPED)

private const val DETAIL_LINES = 12
private const val LINE_LIMIT = 200
