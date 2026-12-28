package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes

/** The runs that outlive their tool calls ([Runs]), and what is kept of their output ([Output]). */
class RunsTest {
    @Test
    fun `a run is given up once its time passes with no call, not while one waits, nor when a later one came`() {
        // the actions that wait for the time to pass, which passes when the test does them
        val due = mutableListOf<() -> Unit>()
        val runs =
            Runs { delay, action ->
                assertThat(delay).isEqualTo(Programs.IDLE_MINUTES.minutes)
                due += action
            }
        val run = runs.start("Spin")
        var stops = 0

        fun ask(call: () -> Unit = {}) = runs.use(run, stop = { stops++ }, call)

        ask {
            ask()
            due.single()()
        }
        ask()
        due[1]()
        assertThat(stops).isZero()
        assertThat(runs.find(run.id)).isSameAs(run)

        due[2]()
        assertThat(stops).isEqualTo(1)
        listOf<() -> Unit>({ runs.find(run.id) }, { ask() }).forEach {
            assertThatThrownBy(it).isInstanceOf(ToolError::class.java).hasMessageStartingWith("No run has the ID `${run.id}`: ")
        }
    }

    @Test
    fun `a call reads on from where the last one stopped, and a long output keeps its head and its tail`() {
        val output = Output()
        output.append("one\n")
        assertThat(output.unread()).isEqualTo("one\n")
        output.append("two\n")
        assertThat(output.unread()).isEqualTo("two\n")
        assertThat(output.unread()).isEmpty()
        repeat(1000) { output.append("line $it\n") }
        assertThat(output.unread())
            .startsWith("line 0\nline 1\n")
            .containsPattern("\n… \\d+ characters left out …\nline \\d+\n")
            .endsWith("line 998\nline 999\n")
        assertThat(output.shown()).startsWith("one\ntwo\nline 0\n").endsWith("line 999\n").hasSizeLessThan(6_100)

        // one long line, which has no other line to go on at
        val line = Output()
        line.append("a".repeat(9_000) + "z\n")
        assertThat(line.shown()).isEqualTo("a".repeat(2_000) + "\n… 3002 characters left out …\n" + "a".repeat(3_998) + "z\n")
    }
}
