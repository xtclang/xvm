package org.xtclang.idea.run

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CompletableFuture

class OneAfterAnotherTest {
    /** The requests that the asks started, in order, each answered when the test completes it. */
    private val started = mutableListOf<CompletableFuture<Int>>()
    private val requests = OneAfterAnother { CompletableFuture<Int>().also(started::add) }

    @Test
    fun `asks while a request is in flight share the one after it, which starts as it ends`() {
        val first = requests.ask()
        val burst = List(5) { requests.ask() }
        assertThat(started).hasSize(1)
        assertThat(burst).allSatisfy { assertThat(it).isNotSameAs(first).isNotDone() }

        started[0].complete(1)
        assertThat(first).isCompletedWithValue(1)
        assertThat(started).hasSize(2)
        assertThat(burst).allSatisfy { assertThat(it).isNotDone() }

        started[1].complete(2)
        assertThat(burst).allSatisfy { assertThat(it).isCompletedWithValue(2) }
    }

    @Test
    fun `an ask with none in flight starts its own request, also after a failed one`() {
        val failed = requests.ask()
        started[0].completeExceptionally(IllegalStateException("no server"))
        assertThat(failed).isCompletedExceptionally()

        val next = requests.ask()
        assertThat(started).hasSize(2)
        started[1].complete(3)
        assertThat(next).isCompletedWithValue(3)
    }

    @Test
    fun `the request after a failed one answers the asks that waited for it`() {
        requests.ask()
        val waiting = requests.ask()
        started[0].completeExceptionally(IllegalStateException("no server"))
        assertThat(waiting).isNotDone()
        started[1].complete(4)
        assertThat(waiting).isCompletedWithValue(4)
    }

    @Test
    fun `a request that answers at once leaves none in flight`() {
        val answered = OneAfterAnother { CompletableFuture.completedFuture(5) }
        assertThat(answered.ask()).isCompletedWithValue(5)
        assertThat(answered.ask()).isCompletedWithValue(5)
    }
}
