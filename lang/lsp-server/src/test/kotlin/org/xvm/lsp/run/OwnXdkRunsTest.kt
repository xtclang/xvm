package org.xvm.lsp.run

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock
import org.xvm.lsp.Slow
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.OwnXdk
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkToolchain
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestEventParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.server.EmbeddedRuns
import org.xvm.testing.awaited
import java.io.File
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue

/**
 * Embedded builds, runs and test runs of a module whose Gradle build has another XDK, in the own-XDK mode: the build
 * compiles with that XDK in a worker started from it, the run runs in it, the tests run with that XDK's launcher, and
 * each run says so ahead of the program's output. The other XDK is the bundled one with another javatools ([OwnXdk]).
 */
@Slow
class OwnXdkRunsTest {
    @TempDir lateinit var directory: Path

    private lateinit var root: File
    private lateinit var archive: File

    @BeforeEach
    fun xdk() {
        CompilerTestSupport.configure()
        root = directory.toRealPath().toFile()
        archive = OwnXdk.distribution(root.resolve("repository/xdk-0.9.0.zip"), OwnXdk.javatools(root.resolve("other/javatools.jar")))
    }

    private class RunClient :
        XtcClientProtocol,
        LanguageClient by mock(LanguageClient::class.java) {
        val output = StringBuffer()
        val exits = LinkedBlockingQueue<RunExitedParams>()
        val tested = ConcurrentLinkedQueue<TestEvent>()

        override fun runOutput(params: RunOutputParams) {
            output.append(params.text)
        }

        override fun testEvent(params: TestEventParams) {
            params.event?.let(tested::add)
        }

        override fun runExited(params: RunExitedParams) {
            exits.add(params)
        }
    }

    /** The adapter's inputs, in the own-XDK mode, for one project, `app`, of [module] with [text], on the other XDK. */
    private fun inputs(
        module: String,
        text: String,
    ): XdkBuildModel.Inputs {
        val source =
            root.resolve("app/src/main/x/$module.x").apply {
                parentFile.mkdirs()
                writeText(text)
            }
        val entry =
            mapOf(
                "projectId" to "app",
                "sourceSet" to "main",
                "sourceFiles" to listOf(source.toURI().toString()),
                "moduleRoots" to listOf(source.toURI().toString()),
                "resourceRoots" to emptyList<String>(),
                "projectDependencies" to emptyList<String>(),
                "modulePath" to emptyList<String>(),
                "xdk" to OwnXdk.entry(archive, root.resolve("app/build/xtc/xdk/lib")),
            )
        val model =
            JsonObject().apply {
                addProperty("schemaVersion", 1)
                add("sourceSets", Gson().toJsonTree(listOf(entry)))
            }
        return XdkBuildModel.read(listOf(model)).resolve(own = true)
    }

    @Test
    fun `a module on another XDK builds with that XDK, runs with it, and its run says so`() {
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(root.resolve("app").path))
            adapter.replaceBuildInputs(
                inputs("App", "module App { void run() { @Inject Console console; console.print(\"App runs with its own XDK\"); } }"),
            )
            val toolchain = adapter.toolchainFolders().values.single()
            assertThat(toolchain).isEqualTo("XDK 0.9.0 from $archive")
            RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
                EmbeddedRuns(adapter, { client }, workers).use { runs ->
                    val built = runs.build(BuildParams("App")).awaited()
                    assertThat(built.succeeded).describedAs(built.toString()).isTrue()
                    val artifact = root.resolve("app/build/xtc/embedded/lib/App.xtc")
                    assertThat(built.modules.single().artifact).isEqualTo(artifact.path)
                    assertThat(built.outputDirectory).isEqualTo(artifact.parent)
                    // the build's manifest names the XDK it was built with
                    val manifest = JsonParser.parseString(root.resolve("app/build/xtc/embedded/manifest.json").readText()).asJsonObject
                    assertThat(manifest["xdk"].asJsonObject["version"].asString).isEqualTo("0.9.0")
                    assertThat(manifest["xdk"].asJsonObject["source"].asString).isEqualTo(archive.path)

                    runs.run(RunParams(module = "App", moduleName = "App", runId = "own")).awaited()
                    val exit = client.exits.awaited()!!
                    assertThat(exit.error).isNull()
                    assertThat(exit.exitCode).isZero()
                    assertThat(client.output.toString())
                        .startsWith("Built and run with the project's own XDK 0.9.0, from $archive.\n")
                        .contains("App runs with its own XDK")
                    // the worker that built it ran it: one, started from the other XDK
                    assertThat(runs.workerCommands().values.single()).contains(ToolchainWorker::class.java.name)
                }
            }
        }
    }

    @Test
    fun `a build with that XDK says where its errors are, in the module's documents, and its run does not start`() {
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(root.resolve("app").path))
            adapter.replaceBuildInputs(inputs("Broken", "module Broken {\n    void run() {\n        Int x = \"text\";\n    }\n}\n"))
            RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
                EmbeddedRuns(adapter, { client }, workers).use { runs ->
                    val built = runs.build(BuildParams("Broken")).awaited()
                    assertThat(built.succeeded).isFalse()
                    val document = built.diagnostics.single { it.uri == root.resolve("app/src/main/x/Broken.x").toURI().toString() }
                    assertThat(document.diagnostics.map { it.range.start.line }).contains(2)
                    val run = runs.run(RunParams(module = "Broken", moduleName = "Broken", runId = "broken")).awaited()
                    assertThat(run.runId).isNull()
                    assertThat(run.build.succeeded).isFalse()
                }
            }
        }
    }

    @Test
    fun `a module's tests run with that XDK's launcher, and their run says so`() {
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(root.resolve("app").path))
            adapter.replaceBuildInputs(
                inputs(
                    "Checks",
                    "module Checks {\n    @Test\n    void adds() {\n        assert 1 + 1 == 2;\n    }\n}\n",
                ),
            )
            RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
                EmbeddedRuns(adapter, { client }, workers).use { runs ->
                    runs.run(RunParams(module = "Checks", moduleName = "Checks", runId = "tests", tests = emptyList())).awaited()
                    val exit = client.exits.awaited()!!
                    assertThat(exit.error).describedAs(client.output.toString()).isNull()
                    assertThat(exit.exitCode).describedAs(client.output.toString()).isZero()
                    assertThat(client.output.toString()).startsWith("Built and run with the project's own XDK 0.9.0, from $archive.\n")
                    val finished = client.tested.filter { it.event == TestEvent.FINISHED }.associateBy { it.id }
                    assertThat(finished.getValue("Checks:void adds()").status).isEqualTo("passed")
                }
            }
        }
    }

    @Test
    fun `xtc test runs from the XDK's javatools, with its libraries, for a module built with it`() {
        val toolchain = (XdkToolchain.resolve(OwnXdk.xdk(archive)) as XdkToolchain.Resolved.Own).toolchain
        val command = TestProcess.command("App.xtc", listOf("lib"), emptyList(), "out", null, toolchain = toolchain)
        assertThat(command.windowed(2).map { it[0] to it[1] })
            .contains("-cp" to toolchain.javatools.path, "-L" to toolchain.libraries.path, "-L" to "lib")
        // and from the server's own class path, with the bundled libraries, for one built with the bundled XDK
        assertThat(TestProcess.command("App.xtc", listOf("lib"), emptyList(), "out", null).windowed(2).map { it[0] to it[1] })
            .contains("-cp" to System.getProperty("java.class.path"))
    }
}
