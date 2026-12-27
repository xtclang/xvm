package org.xtclang.idea.mcp

import com.intellij.openapi.util.JDOMUtil
import com.intellij.util.xmlb.XmlSerializer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The coding agents' settings as IntelliJ keeps them: a choice that it does not write is lost at the next start. */
class AgentToolSettingsTest {
    @Test
    fun `the user's choices are written and read back, and without any the user is asked before code runs`() {
        listOf(
            AgentToolSettings.Options(setOf("debug", "explore"), ask = false),
            AgentToolSettings.Options(emptySet()),
            AgentToolSettings.Options(ask = false),
            AgentToolSettings.Options(),
        ).forEach { options ->
            val written = JDOMUtil.write(XmlSerializer.serialize(options))
            assertThat(read(written)).describedAs(written).isEqualTo(options)
        }
        assertThat(read("<Options />").ask).isTrue()
    }

    private fun read(xml: String) = XmlSerializer.deserialize(JDOMUtil.load(xml), AgentToolSettings.Options::class.java)
}
