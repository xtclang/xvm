package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.ConfigurationParams
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.MessageActionItem
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.ShowMessageRequestParams
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.WorkspaceFolder
import org.eclipse.lsp4j.jsonrpc.messages.CancelParams
import org.eclipse.lsp4j.launch.LSPLauncher
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

/** Runs the production launcher in child JVMs; fallback cleanup must not hide a failure to exit. */
@Tag("compiler-stdio")
// each case runs its own server process in its own directory, so they run side by side (compilerStdioTest)
@Execution(ExecutionMode.CONCURRENT)
class LspProcessLifecycleTest {
    @TempDir lateinit var directory: Path

    enum class Termination {
        EOF_BEFORE_INITIALIZE,
        EOF_AFTER_OPEN,
        SHUTDOWN_THEN_EOF,
        EXIT_WITHOUT_SHUTDOWN,
        SHUTDOWN_AND_EXIT,
    }

    @ParameterizedTest(name = "{displayName} [{index}] {0}: {1}")
    @MethodSource("terminations")
    fun `server terminates when its client disconnects`(
        backend: String,
        termination: Termination,
    ) {
        val jar =
            Path.of(requireNotNull(System.getProperty("xtc.lsp.jar")) { "Run compilerStdioTest" })
        // Exercise the same runtime override used by IDE adapter switching, from one packaged JAR.
        val workspace = Files.createDirectory(directory.resolve("workspace"))
        val source = "module Lifecycle { Int value = 1; }"
        val file = Files.writeString(workspace.resolve("Lifecycle.x"), source)
        val stderr = directory.resolve("stderr.log")
        val process =
            ProcessBuilder(
                ProcessHandle
                    .current()
                    .info()
                    .command()
                    .orElseThrow(),
                "--enable-native-access=ALL-UNNAMED",
                "-Xmx${requireNotNull(System.getProperty("xtc.lsp.serverHeap")) { "Run compilerStdioTest" }}",
                "-Duser.home=$directory",
                "-Dxtc.lsp.adapter=$backend",
                "-jar",
                jar.toString(),
            ).redirectError(stderr.toFile())
                .start()
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        val diagnostics = LinkedBlockingQueue<PublishDiagnosticsParams>()
        val client =
            object : LanguageClient {
                override fun publishDiagnostics(params: PublishDiagnosticsParams) {
                    diagnostics.add(params)
                }

                override fun telemetryEvent(value: Any?) = Unit

                override fun showMessage(params: MessageParams) = Unit

                override fun showMessageRequest(params: ShowMessageRequestParams): CompletableFuture<MessageActionItem> =
                    CompletableFuture.completedFuture(null)

                override fun logMessage(params: MessageParams) = Unit

                override fun configuration(params: ConfigurationParams): CompletableFuture<List<Any>> =
                    CompletableFuture.completedFuture(params.items.map { emptyMap<String, Any>() })
            }
        try {
            val launcher =
                LSPLauncher.createClientLauncher(
                    client,
                    process.inputStream,
                    process.outputStream,
                    executor,
                ) {
                    it
                }
            launcher.startListening()
            val server = launcher.remoteProxy
            if (termination != Termination.EOF_BEFORE_INITIALIZE) {
                server
                    .initialize(
                        InitializeParams().apply {
                            capabilities = ClientCapabilities()
                            workspaceFolders =
                                listOf(WorkspaceFolder(workspace.toUri().toString(), "Lifecycle"))
                        },
                    ).awaited()
                server.initialized(InitializedParams())
                // a cancel that crossed the answer to its request, as an editor sends routinely: lsp4j logs that it
                // matched no request, which neither stderr nor server.log takes
                launcher.remoteEndpoint.notify("\$/cancelRequest", CancelParams().apply { id = "answered" })
                server.textDocumentService.didOpen(
                    DidOpenTextDocumentParams(
                        TextDocumentItem(file.toUri().toString(), "xtc", 1, source),
                    ),
                )
                assertThat(diagnostics.awaited())
                    .describedAs("Server must have processed the document")
                    .isNotNull()
            }
            val shutdown =
                termination in setOf(Termination.SHUTDOWN_THEN_EOF, Termination.SHUTDOWN_AND_EXIT)
            if (shutdown) server.shutdown().awaited()
            when (termination) {
                Termination.EXIT_WITHOUT_SHUTDOWN,
                Termination.SHUTDOWN_AND_EXIT,
                -> server.exit()

                else -> process.outputStream.close()
            }
            assertThat(process.awaited())
                .describedAs(
                    "$backend survived $termination; pid=${process.pid()}\n${Files.readString(stderr)}",
                ).isTrue()
            assertThat(process.exitValue()).isEqualTo(if (shutdown) 0 else 1)
            assertThat(Files.readString(stderr)).doesNotContain("falling back to mock")
            assertThat(Files.readString(stderr)).contains("backend: ${AdapterBackend.fromSetting(backend).displayName}")
            // stderr, the editor's console, has the banner but no INFO of what the server does; server.log, which the
            // banner names, has that
            if (termination != Termination.EOF_BEFORE_INITIALIZE) {
                val log =
                    Path.of(
                        Files
                            .readString(stderr)
                            .substringAfter("log file: ")
                            .substringBefore('\n')
                            .trim(),
                    )
                assertThat(Files.readString(stderr)).doesNotContain(INITIALIZED, UNMATCHED_CANCEL)
                assertThat(Files.readString(log)).contains(INITIALIZED).doesNotContain(UNMATCHED_CANCEL)
            }
        } finally {
            // Only after the exit assertion: never count forcibly reaping a leaked child as
            // success.
            if (process.isAlive) process.destroyForcibly()
            check(process.awaited()) { "Could not reap test server ${process.pid()}" }
            process.outputStream.close()
            process.inputStream.close()
            executor.shutdownNow()
        }
    }

    companion object {
        /** The Tree-sitter backend's cases, which compilerStdioTest leaves out unless -PlspTreeSitterTests=true. */
        private val TREE_SITTER_CASES = System.getProperty("xtc.lsp.treeSitterTests") != "false"

        /** What the server logs at INFO once it has initialized. */
        private const val INITIALIZED = "initialize: Ecstasy Language Server initialized"

        /** What lsp4j logs at WARNING of a cancel that matches no request. */
        private const val UNMATCHED_CANCEL = "Unmatched cancel notification"

        @JvmStatic
        fun terminations(): List<Arguments> =
            listOfNotNull("treesitter".takeIf { TREE_SITTER_CASES }, "compiler", "mock").flatMap { backend ->
                Termination.entries.map { Arguments.of(backend, it) }
            }
    }
}
