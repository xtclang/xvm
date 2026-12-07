package org.xvm.lsp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** How [TestParts] spreads the slow classes over the parts. */
class TestPartsTest {
    @Test
    fun `the slow classes go longest first, each into the part that has taken the least so far`() {
        val durations = mapOf("a" to 10.0, "b" to 6.0, "c" to 5.0, "d" to 4.0, "e" to 1.0)
        // a to 0 (10), b to 1 (6), c to 1 (11), d to 0 (14), e to 1 (12)
        assertThat(TestParts.spread(durations, 2)).isEqualTo(mapOf("a" to 0, "b" to 1, "c" to 1, "d" to 0, "e" to 1))
    }

    @Test
    fun `classes that took as long go by name, and ties between parts to the first, so every JVM of every part agrees`() {
        val durations = mapOf("c" to 3.0, "a" to 3.0, "b" to 3.0, "d" to 3.0)
        assertThat(TestParts.spread(durations, 3)).isEqualTo(mapOf("a" to 0, "b" to 1, "c" to 2, "d" to 0))
    }
}
