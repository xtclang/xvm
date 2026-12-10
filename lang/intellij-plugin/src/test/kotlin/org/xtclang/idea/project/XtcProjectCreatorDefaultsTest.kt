package org.xtclang.idea.project

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.xvm.tool.XtcProjectCreator
import java.util.Properties

/**
 * The plugin compiles its own copy of XtcProjectCreator, so the copy's defaults must come from what the plugin
 * bundles, not from javatools: the XTC version that the plugin's build writes, and the Gradle wrapper it copies.
 */
class XtcProjectCreatorDefaultsTest {
    private val creator = XtcProjectCreator::class.java

    private fun bundled(resource: String) =
        Properties().apply {
            creator.getResourceAsStream(resource).use { load(requireNotNull(it) { "the plugin bundles no $resource" }) }
        }

    @Test
    fun `the copy and its resources are the plugin's own`() {
        // a class from a directory can have no code source location; its own resource always names where it came from
        assertThat(creator.getResource("XtcProjectCreator.class").toString()).contains("/intellij-plugin/")
        assertThat(creator.getResource("xtc-project.properties").toString()).contains("/intellij-plugin/")
        assertThat(creator.getResource("/gradle-wrapper/gradle/wrapper/gradle-wrapper.properties").toString())
            .contains("/intellij-plugin/")
    }

    @Test
    fun `the copy's XTC version is the version that the plugin's LSP server was built with`() {
        assertThat(XtcProjectCreator.DEFAULT_XTC_VERSION).isEqualTo(bundled("/lsp-version.properties").getProperty("lsp.version"))
        assertThat(XtcProjectCreator.isValidXtcVersion(XtcProjectCreator.DEFAULT_XTC_VERSION)).isTrue()
    }

    @Test
    fun `the copy's Gradle version is the bundled wrapper's`() {
        assertThat(bundled("/gradle-wrapper/gradle/wrapper/gradle-wrapper.properties").getProperty("distributionUrl"))
            .endsWith("/gradle-${XtcProjectCreator.DEFAULT_GRADLE_VERSION}-bin.zip")
    }
}
