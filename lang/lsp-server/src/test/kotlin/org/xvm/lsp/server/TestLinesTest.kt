package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.xvm.debug.ProgramEvents
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.run.RunWorker

/** [TestLines] reads xunit's events from a run's output however the worker's batches cut its lines. */
class TestLinesTest {
    /** What [TestLines] passes on, in order. */
    private class Heard : ProgramEvents {
        val heard = mutableListOf<String>()

        override fun output(text: String) {
            heard += "output $text"
        }

        override fun tested(event: TestEvent) {
            heard += "tested ${event.event} ${event.id}"
        }

        override fun exited(
            code: Long?,
            error: String?,
        ) {
            heard += "exited $code $error"
        }
    }

    @Test
    fun `an event cut across batches is heard once, apart from the output, whose text after its last line's end comes before the exit`() {
        val heard = Heard()
        val lines = TestLines(heard)
        val event = TestEvent(TestEvent.STARTED, id = "App:void adds()", name = "adds").line()

        lines.output(event.take(10))
        lines.output(event.drop(10) + "plain\npar")
        lines.output("tial")
        lines.exited(RunWorker.STOPPED, null)

        assertThat(heard.heard).containsExactly(
            "tested started App:void adds()",
            "output plain\n",
            "output partial",
            "exited null ${EmbeddedRuns.STOPPED}",
        )
    }

    @Test
    fun `an exit other than a stop, or a stop with an error, passes as it is`() {
        val heard = Heard()

        TestLines(heard).exited(1, null)
        TestLines(heard).exited(RunWorker.STOPPED, "The execution worker stopped unexpectedly")

        assertThat(heard.heard).containsExactly(
            "exited 1 null",
            "exited ${RunWorker.STOPPED} The execution worker stopped unexpectedly",
        )
    }
}
