package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.ConfigurationParams
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.MessageActionItem
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.ShowMessageRequestParams
import org.eclipse.lsp4j.WorkspaceFolder
import org.eclipse.lsp4j.jsonrpc.Launcher
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.OwnXdk
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.XtcServerProtocol
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

/**
 * The packaged server's own-XDK mode, over stdio: the server's jar has the bundled javatools merged into it, which the
 * tests' class path has as a jar of its own, so only the packaged server shows that a worker started from a project's
 * own XDK takes that XDK's javatools rather than the server's copy: a module of a project on another XDK ([OwnXdk])
 * builds in that worker and runs in it, as the editors have the server do, and a module with a type error has the
 * other XDK's compiler's message ([OwnXdk.MESSAGES]), which the server's own javatools does not have.
 */
@Tag("compiler-stdio")
class OwnXdkStdioTest {
    @TempDir lateinit var directory: Path

    /** The runs' output and exits, the notifications of the server's that the test reads. */
    class Runs {
        val output = StringBuffer()
        val exits = LinkedBlockingQueue<RunExitedParams>()

        @JsonNotification("xtc/runOutput")
        fun runOutput(params: RunOutputParams) {
            output.append(params.text)
        }

        @JsonNotification("xtc/runExited")
        fun runExited(params: RunExitedParams) {
            exits.add(params)
        }
    }

    /** The client's part of the protocol that the server asks for: no settings, and nothing to show. */
    private val client =
        object : LanguageClient {
            override fun publishDiagnostics(params: PublishDiagnosticsParams) = Unit

            override fun telemetryEvent(value: Any?) = Unit

            override fun showMessage(params: MessageParams) = Unit

            override fun showMessageRequest(params: ShowMessageRequestParams): CompletableFuture<MessageActionItem> =
                CompletableFuture.completedFuture(null)

            override fun logMessage(params: MessageParams) = Unit

            override fun configuration(params: ConfigurationParams): CompletableFuture<List<Any>> =
                CompletableFuture.completedFuture(params.items.map { emptyMap<String, Any>() })
        }

    @Test
    fun `the packaged server builds and runs a module of a project on another XDK with that XDK in the own-XDK mode`() {
        val jar = File(requireNotNull(System.getProperty("xtc.lsp.jar")) { "Run the compilerStdioTest Gradle task" })
        val root = directory.toRealPath().toFile()
        val archive = OwnXdk.distribution(root.resolve("repository/xdk-0.9.0.zip"), OwnXdk.javatools(root.resolve("other/javatools.jar")))
        val project = root.resolve("app")
        val source =
            project.resolve("src/main/x/App.x").apply {
                parentFile.mkdirs()
                writeText("module App { void run() { @Inject Console console; console.print(\"App runs with its own XDK\"); } }")
            }
        val broken =
            project.resolve("src/main/x/Broken.x").apply {
                writeText("module Broken {\n    void run() {\n        Int x = \"text\";\n    }\n}\n")
            }
        val model =
            mapOf(
                "schemaVersion" to 1,
                "sourceSets" to
                    listOf(
                        mapOf(
                            "projectId" to "app",
                            "sourceSet" to "main",
                            "sourceFiles" to listOf(source.toURI().toString(), broken.toURI().toString()),
                            "moduleRoots" to listOf(source.toURI().toString(), broken.toURI().toString()),
                            "resourceRoots" to emptyList<String>(),
                            "projectDependencies" to emptyList<String>(),
                            "modulePath" to emptyList<String>(),
                            "xdk" to OwnXdk.entry(archive, project.resolve("build/xtc/xdk/lib")),
                        ),
                    ),
            )
        val process =
            ProcessBuilder(
                ProcessHandle
                    .current()
                    .info()
                    .command()
                    .orElseThrow(),
                "-Duser.home=$root",
                "-Dxtc.lsp.ownXdk=true",
                "-jar",
                jar.path,
            ).directory(root)
                .redirectError(root.resolve("stderr.log"))
                .start()
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        val runs = Runs()
        try {
            val launcher =
                Launcher
                    .Builder<XtcServerProtocol>()
                    .setLocalServices(listOf(client, runs))
                    .setClassLoader(OwnXdkStdioTest::class.java.classLoader)
                    .setRemoteInterface(XtcServerProtocol::class.java)
                    .setInput(process.inputStream)
                    .setOutput(process.outputStream)
                    .setExecutorService(executor)
                    .create()
            launcher.startListening()
            val server = launcher.remoteProxy
            server
                .initialize(
                    InitializeParams().apply {
                        capabilities = ClientCapabilities()
                        workspaceFolders = listOf(WorkspaceFolder(project.toURI().toString(), "app"))
                        initializationOptions = mapOf("xtcCompiler" to mapOf("buildModels" to listOf(model)))
                    },
                ).awaited()
            server.initialized(InitializedParams())
            // once the server has read the XDK, which it does off its message reader, with the folder on Gradle meanwhile
            awaitUntil("the folder builds with its own XDK") {
                (server.languageServiceStatus().awaited()["ownXdkFolders"] as Map<*, *>).keys == setOf(project.toURI().toString())
            }
            assertThat(server.languageServiceStatus().awaited()["gradleFolders"] as Map<*, *>).isEmpty()
            val failed = server.build(BuildParams("Broken")).awaited()
            assertThat(failed.succeeded).isFalse()
            assertThat(failed.diagnostics.flatMap { it.diagnostics }.map { it.message }).anyMatch { it.contains(OwnXdk.MESSAGES) }

            val built = server.build(BuildParams("App")).awaited()
            assertThat(built.succeeded).describedAs(built.toString()).isTrue()
            assertThat(project.resolve("build/xtc/embedded/lib/App.xtc")).isFile()
            assertThat(server.run(RunParams(module = "App", moduleName = "App", runId = "own")).awaited().runId).isEqualTo("own")
            val exit = runs.exits.awaited()!!
            assertThat(exit.error).describedAs(runs.output.toString()).isNull()
            assertThat(exit.exitCode).isZero()
            assertThat(runs.output.toString())
                .startsWith("Built and run with the project's own XDK 0.9.0, from $archive.\n")
                .contains("App runs with its own XDK")
            server.shutdown().awaited()
            server.exit()
            assertThat(process.onExit().awaited().exitValue()).isZero()
        } finally {
            process.destroyForcibly()
            executor.shutdownNow()
        }
    }
}
