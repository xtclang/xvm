package org.xvm.lsp.server

import com.google.gson.Gson
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.ConfigurationParams
import org.eclipse.lsp4j.DidChangeConfigurationParams
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.WorkspaceClientCapabilities
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.xvm.lsp.protocol.ConfigurationSections
import org.xvm.lsp.protocol.ServerLogLevel
import org.xvm.testing.awaitAsserted
import org.xvm.testing.awaited
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * The packaged server, with its own logback.xml, sets the level of its loggers to the editor's `xtc.server.logLevel`
 * while it runs, and says so in server.log; started with `XTC_LOG_LEVEL`, it keeps that level and does not ask.
 */
@Tag("compiler-stdio")
// each test runs its own server process in its own directory, so they run side by side (compilerStdioTest)
@Execution(ExecutionMode.CONCURRENT)
class ServerLogLevelProcessTest {
    @TempDir lateinit var directory: Path

    /** The packaged server with the mock adapter, in the environment [variable] gives it, with [client] as its client. */
    private fun packaged(
        client: NoOpLanguageClient,
        variable: String?,
    ) = PackagedServer(
        XdkStdioTest.ServiceStatusServer::class.java,
        client,
        directory.resolve("stderr.log"),
        listOf(
            "-Xmx${requireNotNull(System.getProperty("xtc.lsp.serverHeap")) { "Run compilerStdioTest" }}",
            "-Duser.home=$directory",
            "-Dxtc.lsp.adapter=mock",
        ),
    ) {
        directory(directory.toFile())
        environment().remove(ServerLogLevel.VARIABLE)
        variable?.let { environment()[ServerLogLevel.VARIABLE] = it }
    }

    /** A client whose settings answer [setting] for the log level's section; [asked] has each section it was asked for. */
    private fun client(
        setting: AtomicReference<String>,
        asked: MutableList<String>,
    ) = object : NoOpLanguageClient() {
        override fun configuration(params: ConfigurationParams): CompletableFuture<List<Any>> =
            CompletableFuture.completedFuture(
                params.items.map { item ->
                    asked += item.section
                    if (item.section == ConfigurationSections.LOG_LEVEL) setting.get() else emptyMap<String, Any>()
                },
            )
    }

    private fun PackagedServer<XdkStdioTest.ServiceStatusServer>.handshake() {
        server
            .initialize(
                InitializeParams().apply {
                    capabilities = ClientCapabilities().apply { workspace = WorkspaceClientCapabilities().apply { configuration = true } }
                },
            ).awaited()
        server.initialized(InitializedParams())
    }

    /** The level and the override of the server's `xtc/languageServiceStatus`, the override as `none` without one. */
    private fun PackagedServer<XdkStdioTest.ServiceStatusServer>.logLevel(): List<String> =
        Gson()
            .toJsonTree(server.languageServiceStatus().awaited())
            .asJsonObject["logLevel"]
            .asJsonObject
            .let { status -> listOf("level", "override").map { status[it]?.takeUnless { value -> value.isJsonNull }?.asString ?: "none" } }

    /** The server's log, which the banner on stderr names by its `file:` URI. */
    private fun serverLog(): String =
        Files.readString(
            Path.of(
                URI(
                    Files
                        .readString(directory.resolve("stderr.log"))
                        .substringAfter("log file: ")
                        .substringBefore('\n')
                        .trim(),
                ),
            ),
        )

    @Test
    fun `the editor's level applies at the handshake and at each change, and server log says so`() {
        val setting = AtomicReference("DEBUG")
        val asked = CopyOnWriteArrayList<String>()
        packaged(client(setting, asked), null).use { packaged ->
            packaged.handshake()
            awaitAsserted("the server logs at DEBUG") {
                assertThat(packaged.logLevel()).containsExactly("DEBUG", "none")
            }
            setting.set("WARN")
            packaged.server.workspaceService.didChangeConfiguration(
                DidChangeConfigurationParams(mapOf("xtc" to mapOf("server" to emptyMap<String, Any>()))),
            )
            awaitAsserted("the server logs at WARN") {
                assertThat(packaged.logLevel()).containsExactly("WARN", "none")
            }
            assertThat(serverLog())
                .contains("log level DEBUG, as the editor sets it; it was INFO")
                .contains("log level WARN, as the editor sets it; it was DEBUG")
            assertThat(asked).contains(ConfigurationSections.LOG_LEVEL)
        }
    }

    @Test
    fun `XTC_LOG_LEVEL keeps the server at its level, and the server does not ask for the editor's`() {
        val asked = CopyOnWriteArrayList<String>()
        packaged(client(AtomicReference("TRACE"), asked), "debug").use { packaged ->
            packaged.handshake()
            packaged.server.workspaceService.didChangeConfiguration(DidChangeConfigurationParams(emptyMap<String, Any>()))
            assertThat(packaged.logLevel()).containsExactly("DEBUG", "XTC_LOG_LEVEL=debug")
            assertThat(asked).doesNotContain(ConfigurationSections.LOG_LEVEL)
            assertThat(serverLog()).contains("log level DEBUG, as XTC_LOG_LEVEL=debug sets it")
        }
    }
}
