package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.protocol.ModuleTests
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.TestEvent
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** What `xtc_test` says of a run from its events ([TestRun]), of the ends that a test of a real run doesn't come to. */
class TestReportTest {
    @TempDir lateinit var directory: File

    @Test
    fun `a run that ends early says why, and which tests had not finished, whatever has passed by then`() {
        val begun = listOf(started("m", container = true), started("a"), finished("a", "passed"), started("b"))
        assertThat(report(begun, RunExitedParams(error = "The worker stopped unexpectedly"))).isEqualTo(
            "Tests of `App`: 1 passed.\nThe run ended early, so some tests may not have run: The worker stopped unexpectedly\n" +
                "\n… b\n    had not finished when the run ended\n",
        )
        val passed = listOf(started("m", container = true), started("a"), finished("a", "passed"))
        assertThat(report(passed, RunExitedParams(exitCode = 1)))
            .contains("Tests of `App`: 1 passed.\nThe run ended early, ", ": its program ended with the exit code 1.\n")
        assertThat(report(passed + finished("m", "passed"), RunExitedParams(exitCode = 0))).isEqualTo("Tests of `App`: 1 passed.\n")
        assertThat(TestRun(tests, passed, RunExitedParams(exitCode = 1)).brokeOff).isTrue()
        assertThat(TestRun(tests, passed, RunExitedParams(exitCode = 0)).brokeOff).isFalse()
        // a failed test makes the exit code, so it is no early end
        val failed = begun + finished("b", "failed") + finished("m", "passed")
        assertThat(report(failed, RunExitedParams(exitCode = 1))).startsWith("Tests of `App`: 1 passed, 1 failed.\n\n✗ b\n")
        assertThat(TestRun(tests, begun, RunExitedParams(error = "Stopped"), stoppedAfter = 5.seconds).report(roots(), ROOM)).isEqualTo(
            "Tests of `App`: 1 passed; stopped, as `wait`, 5 s, ran out.\n\n… b\n    still ran when the run was stopped\n",
        )
    }

    @Test
    fun `a container that failed or was skipped as a whole is said, as xunit reports none of its tests`() {
        val events =
            listOf(
                started("m", container = true),
                started("a"),
                finished("a", "passed"),
                started("Broken", container = true),
                TestEvent(TestEvent.FINISHED, id = "Broken", status = "failed", message = "no setup", details = "no setup\nat x"),
                TestEvent(TestEvent.SKIPPED, id = "Off", selector = "Off", container = true, message = "not today"),
                TestEvent(TestEvent.SKIPPED, id = "c", selector = "c", container = false, message = "nor this"),
            )
        val report = report(events, RunExitedParams(exitCode = 1))
        assertThat(report)
            .startsWith("Tests of `App`: 1 passed, 1 skipped, 1 failed as a whole, 1 skipped as a whole.\n\n✗ Broken\n    as a whole, ")
            .contains("\n    no setup\n", "\n- Off\n    skipped as a whole: none of its tests ran\n    not today\n")
            .doesNotContain("ended early")
        // what has no room is counted
        assertThat(
            TestRun(tests, events, RunExitedParams(exitCode = 1)).report(roots(), 0),
        ).endsWith("\n2 more are not shown; run fewer with `tests` to see them.\n")
    }

    private fun report(
        events: List<TestEvent>,
        exit: RunExitedParams,
    ) = TestRun(tests, events, exit).report(roots(), ROOM)

    private fun roots() = Roots { listOf(directory) }

    private fun started(
        id: String,
        container: Boolean = false,
    ) = TestEvent(TestEvent.STARTED, id = id, parent = "m".takeIf { id != "m" }, selector = id, container = container)

    private fun finished(
        id: String,
        status: String,
    ) = TestEvent(TestEvent.FINISHED, id = id, status = status)

    private companion object {
        val tests = ModuleTests("App")

        const val ROOM = 10_000
    }
}
