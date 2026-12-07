package org.xtclang.idea.lsp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.util.Properties

/** The startup notice names the server's build: its version, when it was built, and the commit and branch it came from. */
class ServerBuildDetailsTest {
    private fun properties(vararg entries: Pair<String, String>) =
        Properties().apply { entries.forEach { (key, value) -> setProperty(key, value) } }

    @Test
    fun `a build names its time in the editor's zone and its short commit with its branch`() {
        val details =
            buildDetails(
                properties(
                    "lsp.version" to "0.4.4-SNAPSHOT",
                    "lsp.build.time" to "2026-12-07T20:10:22.002222627Z",
                    "lsp.commit" to "2f68164aa2c0ffee0123456789abcdef01234567",
                    "lsp.branch" to "lagergren/errs",
                ),
                ZoneId.of("Europe/Stockholm"),
            )
        assertThat(details).containsExactly(
            "Version" to "0.4.4-SNAPSHOT",
            "Built" to "2026-12-07 21:10",
            "Commit" to "2f68164aa2 (lagergren/errs)",
        )
    }

    @Test
    fun `a detached build names its commit alone, and a build that names nothing says so`() {
        val detached =
            properties("lsp.build.time" to "2026-12-07T20:10:22Z", "lsp.commit" to "2f68164aa2c0ffee", "lsp.branch" to "HEAD")
        assertThat(buildDetails(detached, ZoneId.of("UTC"))).contains("Built" to "2026-12-07 20:10", "Commit" to "2f68164aa2")
        // an older build's file, without the commit, and a time that is not one
        assertThat(buildDetails(properties("lsp.build.time" to "?"), ZoneId.of("UTC")))
            .containsExactly("Version" to "?", "Built" to "?", "Commit" to "?")
    }
}
