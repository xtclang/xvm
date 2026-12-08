package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.TimeUnit.SECONDS

/** A client's pull of the workspace's diagnostics waits only while it has the reports and nothing changed since. */
class WorkspacePullsTest {
    private var now = 0L
    private val pulls = WorkspacePulls(SECONDS.toNanos(30)) { now }

    /** A pull that starts and is answered, as the server answers one. */
    private fun answer() = pulls.answered(pulls.start())

    @Test
    fun `a first pull, and one from a client without reports, start at once`() {
        assertThat(pulls.hold(known = true)).isDone()
        answer()
        assertThat(pulls.hold(known = false)).isDone()
    }

    @Test
    fun `a pull of reports the client has waits until the diagnostics change, and the next one starts at once`() {
        answer()
        val held = pulls.hold(known = true)
        assertThat(held).isNotDone()
        assertThat(pulls.held).isEqualTo(1)
        pulls.changed()
        assertThat(held).succeedsWithin(Duration.ofMinutes(1))
        assertThat(pulls.held).isZero()
        assertThat(pulls.hold(known = true)).isDone()
    }

    @Test
    fun `a pull starts at once once the interval since the last answer has passed`() {
        answer()
        now += SECONDS.toNanos(29)
        assertThat(pulls.hold(known = true)).isNotDone()
        now += SECONDS.toNanos(1)
        assertThat(pulls.hold(known = true)).isDone()
    }

    @Test
    fun `an answer that a change overtook as it was made holds no pull`() {
        val start = pulls.start()
        pulls.changed()
        pulls.answered(start)
        assertThat(pulls.hold(known = true)).isDone()
        answer()
        assertThat(pulls.hold(known = true)).isNotDone()
    }

    @Test
    fun `a pull that the client cancels as it waits waits no more`() {
        answer()
        val held = pulls.hold(known = true)
        held.cancel(false)
        assertThat(pulls.held).isZero()
    }
}
