package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit.MINUTES
import kotlin.time.Duration

/** The programs that outlive their tool calls ([Programs]). */
class ProgramsTest {
    @Test
    fun `a program is stopped and forgotten once no call asks about it, and not while one still waits`() {
        val programs = Programs<Run>("run", idle = Duration.ZERO)
        val run = programs.add(Run("Spin") { _, _ -> })
        val stopped = CompletableFuture<Unit>()

        fun <T> asking(call: () -> T): T = programs.use(run, stop = { stopped.complete(Unit) }, call)

        asking {
            // another call comes and goes while this one waits
            asking { }
            assertThat(stopped).isNotDone()
            assertThat(programs.find(run.id)).isSameAs(run)
        }
        stopped.get(1, MINUTES)
        assertThatThrownBy {
            programs.find(
                run.id,
            )
        }.isInstanceOf(ToolError::class.java).hasMessageStartingWith("No run has the ID `${run.id}`: ")
    }
}
