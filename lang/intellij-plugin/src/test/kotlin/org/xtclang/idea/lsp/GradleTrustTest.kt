package org.xtclang.idea.lsp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories

/** A build in the project runs without a question, and one that includes the project's does not. */
class GradleTrustTest {
    @Test
    fun `only a build in one of the project's folders is the project's`(
        @TempDir directory: Path,
    ) {
        val inner = directory.resolve("outer/inner").createDirectories()
        val part = inner.resolve("part").createDirectories()
        assertThat(GradleTrust.isIn(inner, listOf(inner))).isTrue()
        assertThat(GradleTrust.isIn(part, listOf(inner))).isTrue()
        assertThat(GradleTrust.isIn(part, listOf(inner.resolve("part/..")))).isTrue()
        assertThat(GradleTrust.isIn(inner.parent, listOf(inner))).isFalse()
    }
}
