package org.xvm.lsp.protocol

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ServerLogLevelTest {
    private fun read(json: String) = ServerLogLevel.read(JsonParser.parseString(json))

    @Test
    fun `the levels go from the fewest lines to the most, and the cycle wraps from the most to the fewest`() {
        assertThat(ServerLogLevel.entries.map { it.name }).containsExactly("ERROR", "WARN", "INFO", "DEBUG", "TRACE")
        assertThat(ServerLogLevel.DEFAULT).isEqualTo(ServerLogLevel.INFO)
        assertThat(generateSequence(ServerLogLevel.DEFAULT) { it.next() }.take(6).toList())
            .containsExactly(
                ServerLogLevel.INFO,
                ServerLogLevel.DEBUG,
                ServerLogLevel.TRACE,
                ServerLogLevel.ERROR,
                ServerLogLevel.WARN,
                ServerLogLevel.INFO,
            )
    }

    @Test
    fun `an editor's setting is a level's name in any case, and a client without the setting sets none`() {
        assertThat(read("\"DEBUG\"")).isEqualTo(ServerLogLevel.DEBUG)
        assertThat(read("\" trace \"")).isEqualTo(ServerLogLevel.TRACE)
        assertThat(read("\"warn\"")).isEqualTo(ServerLogLevel.WARN)
        assertThat(read("null")).isNull()
        assertThat(read("{}")).isNull()
        assertThat(ServerLogLevel.read(null)).isNull()
    }

    @Test
    fun `anything else is refused, OFF too, which would silence the server's errors`() {
        for (json in listOf("\"OFF\"", "\"LOUD\"", "\"\"", "3", "true", "[\"DEBUG\"]", """{"level":"DEBUG"}""")) {
            assertThatThrownBy { read(json) }
                .describedAs(json)
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining(ConfigurationSections.LOG_LEVEL)
                .hasMessageContaining("ERROR, WARN, INFO, DEBUG, TRACE")
        }
    }

    @Test
    fun `the property overrides before the variable, as logback reads them, and a blank one is not set`() {
        assertThat(ServerLogLevel.override("debug", "TRACE")).isEqualTo(ServerLogLevel.Override("xtc.logLevel", "debug"))
        assertThat(ServerLogLevel.override(null, "TRACE")).isEqualTo(ServerLogLevel.Override("XTC_LOG_LEVEL", "TRACE"))
        assertThat(ServerLogLevel.override(" ", " TRACE ")).hasToString("XTC_LOG_LEVEL=TRACE")
        assertThat(ServerLogLevel.override(null, "")).isNull()
        assertThat(ServerLogLevel.override(null, null)).isNull()
    }
}
