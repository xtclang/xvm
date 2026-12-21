package org.xtclang.idea.playbook

import com.intellij.driver.sdk.StepsProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader

/**
 * Checks that the driver takes [PlaybookSteps] for its steps, which in a run go whole to the run's file, and of which
 * the console gets only a failing step's first line; outside a run, the console gets the driver's own lines.
 */
@Tag(HARNESS)
class PlaybookStepsTest {
    @Test fun `the driver takes the playbook's provider`() {
        assertInstanceOf(PlaybookSteps::class.java, ServiceLoader.load(StepsProvider::class.java).findFirst().get())
    }

    @Test fun `a run's steps go whole to its file and only a failing one to the console`(
        @TempDir run: Path,
    ) {
        val console = mutableListOf<String>()
        val steps = PlaybookSteps(console::add)
        val log = run.resolve("driver-steps.log")
        val failure = IllegalStateException("no such component")

        PlaybookSteps.recordedIn(log) {
            steps.step("Set text 'module App {\n    Int x;\n}'") { steps.step("Invoke action Undo") {} }
            val thrown = assertThrows(IllegalStateException::class.java) { steps.step("Click 'one\ntwo'") { throw failure } }
            assertSame(failure, thrown)
        }

        assertEquals(
            listOf(
                "Step 'Set text 'module App {",
                "    Int x;",
                "}'' is started",
                "Step 'Invoke action Undo' is started",
                "Step 'Invoke action Undo' is finished",
                "Step 'Set text 'module App {",
                "    Int x;",
                "}'' is finished",
                "Step 'Click 'one",
                "two'' is started",
                "Step 'Click 'one",
                "two'' failed: $failure",
            ),
            Files.readAllLines(log).map { it.replace(TIME, "").replace(TOOK, "") },
        )
        assertEquals(
            listOf("Step 'Click 'one…' failed: $failure; the run's steps are in $log"),
            console.map { it.replace(TOOK, "") },
        )
    }

    @Test fun `outside a run the console gets the driver's lines`() {
        val console = mutableListOf<String>()
        PlaybookSteps(console::add).step("Invoke action Undo") {}
        assertEquals(listOf("Step 'Invoke action Undo' is started", "Step 'Invoke action Undo' is finished"), console)
    }

    private companion object {
        /** The time before each line of a run's file. */
        val TIME = Regex("^\\d{2}:\\d{2}:\\d{2}(\\.\\d+)? ")

        /** How long a step took, which varies. */
        val TOOK = Regex(" (in|after) \\d+ ms")
    }
}
