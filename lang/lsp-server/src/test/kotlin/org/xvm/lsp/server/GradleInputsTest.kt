package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.MakeInputsParams
import org.xvm.lsp.protocol.MakeInputsResult
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.notImplemented
import org.xvm.testing.awaited
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** An embedded build of a module that compiles a file which only Gradle makes, and of one beside it that has none. */
class GradleInputsTest {
    @TempDir lateinit var directory: Path

    private lateinit var adapter: XdkAdapter
    private val made: Path get() = directory.resolve("made").createDirectories()
    private val root: String get() = directory.toUri().toString()

    @BeforeEach
    fun workspace() {
        CompilerTestSupport.configure()
        adapter = XdkAdapter()
        adapter.initializeWorkspace(listOf(directory.toString()))
        adapter.replaceSourceModules(
            listOf(
                XdkSourceModule(
                    "Ui",
                    source("Ui.x", "module Ui { String page = $/page.txt; }"),
                    resourceRoots = listOf(made.toUri().toString()),
                ),
                XdkSourceModule("Plain", source("Plain.x", "module Plain {}")),
            ),
        )
    }

    @AfterEach
    fun close() = adapter.close()

    @Test
    fun `a build compiles what the client's Gradle has just made, and asks only for the modules that need it`() {
        var content = "first"
        val client =
            Client {
                // as Gradle leaves a file that is up to date: a file written again is a change, as a module has its time
                made.resolve("page.txt").takeUnless { it.exists() && it.readText() == content }?.writeText(content)
                CompletableFuture.completedFuture(MakeInputsResult(0))
            }
        val first = build(client, "Ui").awaited()
        assertThat(first.succeeded).describedAs(first.summary().toString()).isTrue()
        assertThat(client.asked).containsExactly(MakeInputsParams(root, listOf(TASK), listOf("Ui")))
        assertThat(first.summary()).startsWith("  Gradle ran $TASK for Ui")

        // what it makes next is compiled, and what it leaves as it was is not
        content = "second"
        assertThat(
            build(client, "Ui")
                .awaited()
                .modules
                .single()
                .reused,
        ).isFalse()
        assertThat(
            build(client, "Ui")
                .awaited()
                .modules
                .single()
                .reused,
        ).isTrue()

        client.asked.clear()
        assertThat(build(client, "Plain").awaited().notes).isEmpty()
        assertThat(client.asked).isEmpty()
    }

    @Test
    fun `a failed task fails the build with Gradle's message, and nothing is compiled from older files`() {
        made.resolve("page.txt").writeText("older")
        val client = Client { CompletableFuture.completedFuture(MakeInputsResult(1, "yarn: command not found")) }
        assertThatThrownBy { build(client, null).awaited() }
            .rootCause()
            .hasMessageContaining("$TASK for Ui failed with exit code 1, so nothing was compiled")
            .hasMessageContaining("yarn: command not found")
    }

    @Test
    fun `without a client that runs Gradle, the build uses the files that are there and says so`() {
        made.resolve("page.txt").writeText("there")
        listOf(null, Client { notImplemented() }).forEach { client ->
            val built = build(client, "Ui").awaited()
            assertThat(built.succeeded).isTrue()
            assertThat(built.notes).containsExactly("Gradle did not run $TASK for Ui: the build uses the files that are there")
        }
    }

    @Test
    fun `canceling the build cancels the client's Gradle`() {
        val gradle = CompletableFuture<MakeInputsResult>()
        val building = build(Client { gradle }, "Ui")
        building.cancel(true)
        assertThat(gradle).isCancelled()
    }

    @Test
    fun `the server's end cancels the Gradle that a build waits for`() {
        val gradle = CompletableFuture<MakeInputsResult>()
        runs(Client { gradle }).use { assertThat(it.build(BuildParams("Ui"))).isNotDone() }
        assertThat(gradle).isCancelled()
    }

    private fun runs(client: LanguageClient?) =
        EmbeddedRuns(adapter, { client }, inputTasks = { mapOf("Ui" to XdkBuildModel.InputTask(root, TASK, true, emptyList())) })

    private fun build(
        client: LanguageClient?,
        module: String?,
    ): CompletableFuture<BuildResponse> = runs(client).build(BuildParams(module))

    private fun source(
        name: String,
        text: String,
    ): String =
        directory
            .resolve(name)
            .apply { writeText(text) }
            .toUri()
            .toString()

    private class Client(
        private val gradle: () -> CompletableFuture<MakeInputsResult>,
    ) : XtcClientProtocol,
        LanguageClient by mock(LanguageClient::class.java) {
        val asked = CopyOnWriteArrayList<MakeInputsParams>()

        override fun makeInputs(params: MakeInputsParams): CompletableFuture<MakeInputsResult> {
            asked += params
            return gradle()
        }

        override fun runOutput(params: RunOutputParams) = Unit

        override fun runExited(params: RunExitedParams) = Unit
    }

    private companion object {
        const val TASK = ":ui:prepareXtcInputs"
    }
}
