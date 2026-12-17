package org.xvm.lsp.cli

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.xvm.debug.DebugStream
import org.xvm.lsp.run.DapStreamClient
import org.xvm.lsp.run.event
import org.xvm.lsp.run.requestJson
import org.xvm.lsp.run.response
import org.xvm.lsp.server.EmbeddedRuns
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.time.Duration

/**
 * The debug adapter's stdio mode serves a DAP session over a byte stream in DAP's framing: it answers `initialize` with
 * the capabilities that the language server's sessions advertise, and sends `initialized` after the answer; it refuses
 * a launch at once with why, as it only attaches; and the end of its input ends the session, once the requests read by
 * then have their answers, or once its limit for them has passed. A message that is not DAP fails the session, and so
 * does output that cannot be written, once the session ends. Its attach to a program that the launcher runs with
 * `--debug` is XtcDebugAgentTest's, which starts such programs; CommandLineJarTest's adapter ends once it has answered
 * `disconnect`, its input still open.
 */
class StdioDebugAdapterTest {
    @Test
    fun `it answers initialize with the capabilities, refuses a launch with why, and answers what it read before its input ended`() {
        EmbeddedRuns(adapter = null, client = { null }).use { runs ->
            val ended =
                DapStreamClient.stdio(runs) { client ->
                    client.request(1, "initialize", """{"adapterID": "xtc", "clientID": "script"}""")
                    val initialized = client.until { it.event == "initialized" }
                    val capabilities = initialized.single { it.response == "initialize" }["body"].asJsonObject
                    assertThat(capabilities["supportsConfigurationDoneRequest"].asBoolean).isTrue()
                    assertThat(capabilities["supportsTerminateRequest"].asBoolean).isTrue()
                    assertThat(capabilities["exceptionBreakpointFilters"].asJsonArray.map { it.asJsonObject["filter"].asString })
                        .containsExactly("uncaught", "all")
                    // the answer goes first, as a client waits for it before it takes the event
                    assertThat(initialized.map { it.response ?: it.event }).containsExactly("initialize", "initialized")

                    client.request(2, "launch", """{"module": "Demo"}""")
                    val launch = client.until { it.response == "launch" }
                    // nothing is built or run, nor said to be
                    assertThat(launch).hasSize(1)
                    assertThat(launch.single()["success"].asBoolean).isFalse()
                    assertThat(launch.single()["message"].asString).isEqualTo(ATTACH_ONLY)

                    // a client that ends its input right after its last request
                    client.request(3, "threads")
                    client.close()
                    client
                }
            assertThat(ended.rest().map { it.response }).containsExactly("threads")
            assertThat(runs.tracked()).isZero()
        }
    }

    @Test
    fun `the end of its input ends the session once the limit for the answers has passed, and a request still waiting fails`() {
        EmbeddedRuns(adapter = null, client = { null }).use { runs ->
            // an attach waits for the configuration to be done, which the client never says
            val ended =
                DapStreamClient.stdio(runs, answerLimit = Duration.ZERO) { client ->
                    client.request(1, "initialize", """{"adapterID": "xtc"}""")
                    client.request(2, "attach", """{"port": 1}""")
                    client.close()
                    client
                }
            val attach = ended.rest().single { it.response == "attach" }
            assertThat(attach["success"].asBoolean).isFalse()
            assertThat(attach["message"].asString).contains("configuration")
        }
    }

    @Test
    fun `a message that is not DAP, or output that cannot be written, fails the session`() {
        EmbeddedRuns(adapter = null, client = { null }).use { runs ->
            fun serve(
                messages: List<String>,
                output: OutputStream = OutputStream.nullOutputStream(),
            ) {
                val input =
                    ByteArrayOutputStream().also { wire ->
                        messages.forEach(DebugStream(InputStream.nullInputStream(), wire)::write)
                    }
                serveDebugAdapter(runs, ByteArrayInputStream(input.toByteArray()), output)
            }

            listOf("null", "{\"seq\": 1", "{}").forEach { message ->
                assertThatThrownBy { serve(listOf(message)) }
                    .isInstanceOf(IOException::class.java)
                    .hasMessageStartingWith("A message is not DAP")
            }
            val closed =
                object : OutputStream() {
                    override fun write(byte: Int) = throw IOException("Broken pipe")
                }
            assertThatThrownBy { serve(listOf(requestJson(1, "initialize", """{"adapterID": "xtc"}""")), closed) }
                .isInstanceOf(IOException::class.java)
                .hasMessage("A message could not be written: Broken pipe")
        }
    }
}
