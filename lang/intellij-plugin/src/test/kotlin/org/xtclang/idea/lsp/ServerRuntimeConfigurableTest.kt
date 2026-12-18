package org.xtclang.idea.lsp

import com.intellij.testFramework.runInEdtAndWait
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.UIUtil
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.xtclang.idea.LightEditor

/**
 * The Server Runtime and Logs page's field for the XDK of the folders without a Gradle build: an edit makes the page
 * modified, Apply saves it trimmed and shows what it saved, and Reset puts back what is saved.
 */
class ServerRuntimeConfigurableTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @Test
    fun `the XDK of the folders without a Gradle build is edited, applied and reset with the page`() {
        val settings = ServerRuntimeSettings.getInstance()
        val before = settings.state
        try {
            runInEdtAndWait {
                val page = ServerRuntimeConfigurable()
                val field =
                    UIUtil.findComponentsOfType(page.createComponent(), JBTextField::class.java).single { it.name == "xtcServer.folderXdk" }
                assertThat(field.text).isEqualTo(before.folderXdk)
                assertThat(page.isModified).isFalse()

                field.text = "  /opt/xdk  "
                assertThat(page.isModified).isTrue()
                page.apply()
                assertThat(settings.state).isEqualTo(before.copy(folderXdk = "/opt/xdk"))
                assertThat(field.text).isEqualTo("/opt/xdk")
                assertThat(page.isModified).isFalse()

                field.text = "/elsewhere"
                assertThat(page.isModified).isTrue()
                page.reset()
                assertThat(field.text).isEqualTo("/opt/xdk")
                assertThat(page.isModified).isFalse()
            }
        } finally {
            settings.install(settings.state, before)
        }
    }
}
