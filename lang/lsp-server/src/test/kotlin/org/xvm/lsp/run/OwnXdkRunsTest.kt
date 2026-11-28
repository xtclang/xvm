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
import org.xvm.lsp.adapter.xdk.ToolchainCompile
import org.xvm.lsp.adapter.xdk.ToolchainCompiled
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkDependency
import org.xvm.lsp.adapter.xdk.XdkToolchain
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestEventParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.server.EmbeddedRuns
import org.xvm.testing.awaited
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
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
        // as the server applies it: with the XDK on Gradle while it reads the XDK, then again once read
        val read = XdkBuildModel.read(listOf(model))
        read
            .resolve(own = true)
            .pending.values
            .forEach { it.join() }
        return read.resolve(own = true).also { assertThat(it.pending).isEmpty() }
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
                    // from the other XDK's compiler
                    assertThat(document.diagnostics.map { it.message }).anyMatch { it.contains(OwnXdk.MESSAGES) }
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
    fun `two builds of one folder at once each compile apart and leave one whole module, which runs`() {
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(root.resolve("app").path))
            adapter.replaceBuildInputs(inputs("App", "module App { void run() { @Inject Console console; console.print(\"App runs\"); } }"))
            RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
                EmbeddedRuns(adapter, { client }, workers).use { runs ->
                    val builds = List(2) { runs.build(BuildParams("App")) }
                    builds.map { it.awaited() }.forEach { assertThat(it.succeeded).describedAs(it.toString()).isTrue() }
                    // each compiled in a worker of its own, into a staging directory of its own, which is gone
                    val artifact = root.resolve("app/build/xtc/embedded/lib/App.xtc")
                    assertThat(XdkDependency.fromBinary(artifact.readBytes()).module).isEqualTo("App")
                    assertThat(root.resolve("app/build/xtc/embedded/.staging").listFiles().orEmpty()).isEmpty()
                    runs.run(RunParams(module = "App", moduleName = "App", runId = "after")).awaited()
                    assertThat(client.exits.awaited()!!.exitCode).isZero()
                    assertThat(client.output.toString()).contains("App runs")
                }
            }
        }
    }

    @Test
    fun `a build compiles into a staging directory of its own, and the folder's module is replaced only once it compiled`() {
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(root.resolve("app").path))
            adapter.replaceBuildInputs(inputs("App", "module App {}"))
            val lib = root.resolve("app/build/xtc/embedded/lib").apply { mkdirs() }
            val earlier = lib.resolve("App.xtc").apply { writeText("an earlier build's") }
            val asked = CompletableFuture<ToolchainCompile>()
            val compiled = CompletableFuture<List<ToolchainCompiled>>()
            adapter.useToolchainCompiler { _, request -> compiled.also { asked.complete(request) } }
            val build = adapter.buildAsync("App", false)
            val request = asked.awaited()
            // while it compiles, the folder's module is the earlier build's, which a run of that may be reading
            assertThat(request.output).isNotEqualTo(lib)
            assertThat(request.output.parentFile.name).isEqualTo(".staging")
            assertThat(earlier.readText()).isEqualTo("an earlier build's")
            val staged = request.output.resolve("App.xtc").apply { writeText("this build's") }
            compiled.complete(listOf(ToolchainCompiled("App", staged, "revision", emptyList())))
            assertThat(
                build
                    .awaited()
                    .modules
                    .single()
                    .artifact,
            ).isEqualTo(earlier.path)
            assertThat(earlier.readText()).isEqualTo("this build's")
            assertThat(request.output).doesNotExist()
        }
    }

    @Test
    fun `a run stopped while its module builds with that XDK cancels the compile, and its request and exit come`() {
        val client = RunClient()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf(root.resolve("app").path))
            adapter.replaceBuildInputs(inputs("App", "module App { void run() {} }"))
            RunWorkerProcess(limits = LIVELOCK_LIMITS).use { workers ->
                EmbeddedRuns(adapter, { client }, workers).use { runs ->
                    // a compile that never ends on its own, as a hung compiler's
                    val asked = CompletableFuture<Unit>()
                    val compiling = CompletableFuture<List<ToolchainCompiled>>()
                    adapter.useToolchainCompiler { _, _ -> compiling.also { asked.complete(Unit) } }
                    val run = runs.run(RunParams(module = "App", moduleName = "App", runId = "stopped"))
                    asked.awaited()
                    assertThat(runs.stop(StopRunParams("stopped"))).isTrue()
                    assertThat(run.awaited().runId).isEqualTo("stopped")
                    assertThat(compiling.isCancelled).isTrue()
                    val exit = client.exits.awaited()!!
                    assertThat(exit.runId).isEqualTo("stopped")
                    assertThat(exit.exitCode).isNull()
                    assertThat(runs.tracked()).isZero()
                }
            }
        }
    }

    @Test
    fun `xtc test runs from the XDK's javatools, with its libraries, for a module built with it`() {
        val toolchain = (XdkToolchain.resolve(OwnXdk.xdk(archive)) as XdkToolchain.Resolved.Own).toolchain
        val command = TestProcess.command("App.xtc", listOf("lib"), emptyList(), "out", null, toolchain = toolchain)
        assertThat(command.windowed(2).map { it[0] to it[1] })
            .contains("-cp" to toolchain.located().javatools.toString(), "-L" to toolchain.located().libraries.toString(), "-L" to "lib")
        // and from the server's own class path, with the bundled libraries, for one built with the bundled XDK
        assertThat(TestProcess.command("App.xtc", listOf("lib"), emptyList(), "out", null).windowed(2).map { it[0] to it[1] })
            .contains("-cp" to System.getProperty("java.class.path"))
    }
}
