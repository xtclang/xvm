package org.xvm.lsp.server

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import com.google.gson.JsonPrimitive
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.ConfigurationParams
import org.eclipse.lsp4j.DidChangeConfigurationParams
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.lsp.protocol.ConfigurationSections
import org.xvm.lsp.protocol.ServerLogLevel
import org.xvm.lsp.run.RunWorkerProcess
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * The editor's `xtc.server.logLevel` sets the level of the server's own loggers while it runs: at the handshake and at
 * each `workspace/didChangeConfiguration`, from what `workspace/configuration` answers, unless `-Dxtc.logLevel` or
 * `XTC_LOG_LEVEL` keeps them at theirs. Each server here has a logger context of its own, as the test JVM's is shared.
 */
class ServerLoggersTest {
    /** A context with the server's loggers at INFO, and the trace's at a level of its own, as logback.xml starts them. */
    private fun context() =
        LoggerContext().apply {
            ServerLoggers.NAMES.forEach { getLogger(it).level = Level.INFO }
            getLogger("org.xvm.lsp.trace").level = Level.INFO
        }

    private fun LoggerContext.levels() = (ServerLoggers.NAMES + "org.xvm.lsp.server").map { getLogger(it).effectiveLevel.toString() }

    /** A client whose settings answer [setting] for the log level's section, and nothing for the others; [asked] has the sections it was asked for. */
    private fun client(
        setting: AtomicReference<Any?>,
        asked: MutableList<String>,
    ): LanguageClient =
        mock(LanguageClient::class.java).also { client ->
            `when`(client.configuration(any(ConfigurationParams::class.java))).thenAnswer { call ->
                val params = call.getArgument<ConfigurationParams>(0)
                CompletableFuture.completedFuture(
                    params.items.map { item ->
                        asked += item.section
                        if (item.section == ConfigurationSections.LOG_LEVEL) setting.get() else null
                    },
                )
            }
        }

    /** A server with [loggers], connected to [client], after its handshake, for [block]. */
    private fun <T> session(
        loggers: ServerLoggers,
        client: LanguageClient,
        block: (XtcLanguageServer) -> T,
    ): T =
        XtcLanguageServer(MockAdapter(), workerLimits = RunWorkerProcess.Limits(), loggers = loggers).use { server ->
            server.connect(client)
            server.initialize(editorInitializeParams()).join()
            server.initialized(InitializedParams())
            block(server)
        }

    @Suppress("UNCHECKED_CAST")
    private fun XtcLanguageServer.logLevelStatus() = languageServiceStatus().join()["logLevel"] as Map<String, String?>

    @Test
    fun `the editor's level applies at the handshake and at each change, to the server's and the debug adapter's loggers`() {
        val context = context()
        val setting = AtomicReference<Any?>("DEBUG")
        val asked = CopyOnWriteArrayList<String>()
        session(ServerLoggers(null, context), client(setting, asked)) { server ->
            assertThat(asked).contains(ConfigurationSections.LOG_LEVEL)
            assertThat(context.levels()).containsOnly("DEBUG")
            assertThat(server.logLevelStatus()).containsEntry("level", "DEBUG").containsEntry("override", null)

            // as the editors notify a change of the level, which asks again for it, and not for the compiler's section
            setting.set(JsonPrimitive("warn"))
            asked.clear()
            server.workspaceService.didChangeConfiguration(
                DidChangeConfigurationParams(
                    mapOf("xtc" to mapOf("server" to emptyMap<String, Any>())),
                ),
            )
            assertThat(asked).contains(ConfigurationSections.LOG_LEVEL).doesNotContain(ConfigurationSections.COMPILER)
            assertThat(context.levels()).containsOnly("WARN")
            // the trace has a level of its own, xtc.trace.level, which the setting leaves alone
            assertThat(context.getLogger("org.xvm.lsp.trace").level).isEqualTo(Level.INFO)
        }
    }

    @Test
    fun `a client without the setting, or with an invalid one, leaves the level as it is`() {
        val context = context()
        val setting = AtomicReference<Any?>(null)
        session(ServerLoggers(null, context), client(setting, CopyOnWriteArrayList())) { server ->
            assertThat(context.levels()).containsOnly("INFO")
            for (invalid in listOf("OFF", "LOUD", 3, emptyMap<String, Any>(), mapOf("level" to "DEBUG"))) {
                setting.set(invalid)
                server.workspaceService.didChangeConfiguration(DidChangeConfigurationParams(emptyMap<String, Any>()))
                assertThat(context.levels()).describedAs("$invalid").containsOnly("INFO")
            }
        }
    }

    @Test
    fun `an override keeps the level for the server's life, and the server does not ask for the editor's`() {
        val context = context()
        val asked = CopyOnWriteArrayList<String>()
        val override = ServerLogLevel.Override("XTC_LOG_LEVEL", "INFO")
        session(ServerLoggers(override, context), client(AtomicReference("TRACE"), asked)) { server ->
            server.workspaceService.didChangeConfiguration(DidChangeConfigurationParams(emptyMap<String, Any>()))
            assertThat(asked).doesNotContain(ConfigurationSections.LOG_LEVEL)
            assertThat(context.levels()).containsOnly("INFO")
            assertThat(server.logLevelStatus()).containsEntry("level", "INFO").containsEntry("override", "XTC_LOG_LEVEL=INFO")
        }
    }

    @Test
    fun `an answer to an earlier request is too late, and a change is told while INFO is enabled at either level`() {
        val context = context()
        val loggers = ServerLoggers(null, context)
        val told = mutableListOf<String>()
        val tell = { level: ServerLogLevel, before: String? ->
            told += "$before to $level, info ${context.getLogger("org.xvm.lsp.server").isInfoEnabled}"
        }
        val early = loggers.request()
        val late = loggers.request()
        loggers.accept(early, "TRACE", tell)
        assertThat(context.levels()).containsOnly("INFO")
        // to fewer lines: told before, while the loggers still log at INFO; to more lines, told after
        loggers.accept(late, "ERROR", tell)
        loggers.accept(late, "ERROR", tell)
        loggers.accept(loggers.request(), "DEBUG", tell)
        assertThat(told).containsExactly("INFO to ERROR, info true", "ERROR to DEBUG, info true")
        assertThat(context.levels()).containsOnly("DEBUG")
        assertThatThrownBy { loggers.accept(loggers.request(), "OFF", tell) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(context.levels()).containsOnly("DEBUG")
    }
}
