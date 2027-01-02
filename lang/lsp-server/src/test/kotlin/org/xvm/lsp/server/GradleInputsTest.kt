package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.MayRunGradleParams
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.notImplemented
import org.xvm.testing.awaitAsserted
import org.xvm.testing.awaited
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** An embedded build of a module that compiles a file which only Gradle makes, and of one beside it that has none. */
class GradleInputsTest {
    @TempDir lateinit var directory: Path

    private lateinit var adapter: XdkAdapter
    private lateinit var gradleRuns: GradleRuns
    private val made: Path get() = directory.resolve("made").createDirectories()
    private val root: String get() = directory.toUri().toString()

    /** The tasks of each run of Gradle. */
    private val ran = CopyOnWriteArrayList<List<String>>()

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
    fun `a build compiles what Gradle has just made, and runs it only for the modules that need it`() {
        var content = "first"
        val gradle =
            gradle {
                // as Gradle leaves a file that is up to date: a file written again is a change, as a module has its time
                made.resolve("page.txt").takeUnless { it.exists() && it.readText() == content }?.writeText(content)
                CompletableFuture.completedFuture("")
            }
        val first = build(gradle, "Ui").awaited()
        assertThat(first.succeeded).describedAs(first.summary().toString()).isTrue()
        assertThat(ran).containsExactly(listOf(TASK))
        assertThat(first.summary()).startsWith("  Gradle ran $TASK for Ui")

        // what it makes next is compiled, and what it leaves as it was is not
        content = "second"
        assertThat(reused(gradle)).isFalse()
        assertThat(reused(gradle)).isTrue()

        ran.clear()
        assertThat(build(gradle, "Plain").awaited().notes).isEmpty()
        assertThat(ran).isEmpty()
    }

    @Test
    fun `what Gradle makes, changes and removes is reported before the modules are compiled, and nothing else`() {
        val kept = made.resolve("new/kept.txt")
        val removed = made.resolve("new/removed.txt")
        val steps =
            listOf(
                {
                    kept.parent.createDirectories()
                    listOf(kept, removed).forEach { it.writeText("made") }
                },
                {
                    kept.writeText("made again")
                    removed.deleteExisting()
                    error("a failed run's changes count too")
                },
                {},
            ).iterator()
        val events = mutableListOf<List<FileEvent>>()
        val gradle =
            gradle {
                runCatching(steps.next())
                    .fold({ CompletableFuture.completedFuture("") }, { CompletableFuture.failedFuture(it) })
            }
        val client = Client { CompletableFuture.completedFuture(true) }
        val task = XdkBuildModel.InputTask(root, TASK, true, listOf(made.toFile()))
        val inputs = GradleInputs(GradleRuns({ client }, gradle = gradle), changed = { events += it }) { mapOf("Ui" to task) }
        repeat(3) { inputs.make(listOf("Ui")).outcome().awaited() }

        fun event(
            file: Path,
            type: FileChangeType,
        ) = FileEvent(file.toUri().toString(), type)
        assertThat(events).hasSize(2)
        assertThat(events[0])
            .containsExactlyInAnyOrder(event(kept, FileChangeType.Created), event(removed, FileChangeType.Created))
        assertThat(events[1])
            .containsExactlyInAnyOrder(event(kept, FileChangeType.Changed), event(removed, FileChangeType.Deleted))
    }

    @Test
    fun `the files that a stopped run made are reported after the next one`() {
        val page = made.resolve("page.txt")
        val stopped = CompletableFuture<String>()
        val runs =
            listOf(
                {
                    page.writeText("made")
                    stopped
                },
                { CompletableFuture.completedFuture("") },
            ).iterator()
        val events = mutableListOf<List<FileEvent>>()
        val task = XdkBuildModel.InputTask(root, TASK, true, listOf(made.toFile()))
        val client = Client { CompletableFuture.completedFuture(true) }
        val inputs = GradleInputs(GradleRuns({ client }, gradle = gradle { runs.next()() }), { events += it }) { mapOf("Ui" to task) }
        val first = inputs.make(listOf("Ui"))
        awaitAsserted { assertThat(page).exists() }
        first.cancel(true)
        inputs.make(listOf("Ui")).awaited()
        assertThat(events.flatten()).containsExactly(FileEvent(page.toUri().toString(), FileChangeType.Created))
    }

    @Test
    fun `without a client that lets Gradle run, the build uses the files that are there and says so`() {
        made.resolve("page.txt").writeText("there")
        listOf(null, Client { notImplemented() }).forEach { client ->
            val built = build(unused, "Ui", client).awaited()
            assertThat(built.succeeded).isTrue()
            assertThat(built.notes).containsExactly("Gradle did not run $TASK for Ui: the build uses the files that are there")
        }
    }

    @Test
    fun `in a project that is not trusted, Gradle does not run and nothing is compiled`() {
        val untrusted = Client { CompletableFuture.completedFuture(false) }
        assertThatThrownBy {
            build(unused, "Ui", untrusted).awaited()
        }.rootCause().hasMessageContaining("so nothing was compiled: Gradle may not run in")
        assertThat(ran).isEmpty()
    }

    @Test
    fun `the end of the build or of the server stops Gradle`() {
        listOf<(CompletableFuture<*>) -> Unit>({ it.cancel(true) }, { gradleRuns.close() }).forEach { end ->
            val started = CompletableFuture<Unit>()
            val run = CompletableFuture<String>()
            val build = build(gradle { run.also { started.complete(Unit) } }, "Ui")
            started.awaited()
            end(build)
            awaitAsserted { assertThat(run).isCancelled() }
        }
    }

    @Test
    @Tag("slow")
    fun `a real Gradle makes the input, fails with its own message, and stops when it is canceled`() {
        gradleBuild()
        val threads = CopyOnWriteArrayList<Thread>()
        val gradle = ToolingGradle { run -> Thread.ofVirtual().unstarted(run).also(threads::add) }
        val first = build(gradle, "Ui").awaited()
        assertThat(first.succeeded).describedAs(first.summary().toString()).isTrue()
        assertThat(made.resolve("page.txt")).hasContent("made")

        directory.resolve("page.in").writeText("broken")
        assertThatThrownBy { build(gradle, "Ui").awaited() }
            .rootCause()
            .hasMessageContaining("$TASK for Ui failed, so nothing was compiled")
            .hasMessageContaining("the page cannot be made: åäö")

        directory.resolve("page.in").writeText("wait")
        val waiting = CompletableFuture<Unit>()
        val run = gradle.run(directory.toFile(), listOf(TASK)) { if (it == TASK) waiting.complete(Unit) }
        waiting.awaited()
        awaitAsserted { assertThat(directory.resolve("waits")).exists() }
        run.cancel(true)
        awaitAsserted { assertThat(directory.resolve("stopped")).exists() }
        // Gradle still uses the directory after its task has stopped
        awaitAsserted { assertThat(threads).noneMatch(Thread::isAlive) }
    }

    /** A build in the workspace with this repository's Gradle, whose task makes the page, or fails or waits, as its input says. */
    private fun gradleBuild() {
        useRepositoryGradle(directory)
        directory.resolve("settings.gradle.kts").writeText("include(\"ui\")\n")
        directory.resolve("page.in").writeText("made")
        directory.resolve("ui").createDirectories().resolve("build.gradle.kts").writeText(
            """
            tasks.register("prepareXtcInputs") {
                val root = rootDir
                inputs.file(root.resolve("page.in"))
                outputs.file(root.resolve("made/page.txt"))
                doLast {
                    when (val text = root.resolve("page.in").readText()) {
                        "broken" -> throw GradleException("the page cannot be made: åäö")
                        "wait" -> try {
                            root.resolve("waits").writeText("")
                            Thread.sleep(Long.MAX_VALUE)
                        } finally {
                            root.resolve("stopped").writeText("")
                        }
                        else -> root.resolve("made/page.txt").writeText(text)
                    }
                }
            }
            """.trimIndent(),
        )
    }

    private fun gradle(result: () -> CompletableFuture<String>) =
        object : Gradle {
            override fun run(
                root: File,
                tasks: List<String>,
                started: (String) -> Unit,
            ): CompletableFuture<String> {
                assertThat(root).isEqualTo(directory.toRealPath().toFile())
                ran += tasks
                return result()
            }

            override fun find(
                root: File,
                name: String,
            ): CompletableFuture<GradleTasks> = error("no build looks for tasks")

            override fun command(
                root: File,
                arguments: List<String>,
                console: GradleConsole,
                stop: CompletableFuture<*>,
            ): CompletableFuture<Unit> = error("no build runs a command")
        }

    private val unused = gradle { error("Gradle ran") }

    private fun runs(
        gradle: Gradle,
        client: LanguageClient? = Client { CompletableFuture.completedFuture(true) },
    ): EmbeddedRuns {
        val task = XdkBuildModel.InputTask(root, TASK, true, emptyList())
        gradleRuns = GradleRuns({ client }, gradle = gradle)
        return EmbeddedRuns(adapter, { client }, makeInputs = GradleInputs(gradleRuns, changed = {}) { mapOf("Ui" to task) }::make)
    }

    private fun build(
        gradle: Gradle,
        module: String?,
        client: LanguageClient? = Client { CompletableFuture.completedFuture(true) },
    ): CompletableFuture<BuildResponse> = runs(gradle, client).build(BuildParams(module))

    private fun reused(gradle: Gradle): Boolean =
        build(gradle, "Ui")
            .awaited()
            .modules
            .single()
            .reused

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
        private val allowed: () -> CompletableFuture<Boolean>,
    ) : XtcClientProtocol,
        LanguageClient by mock(LanguageClient::class.java) {
        override fun mayRunGradle(params: MayRunGradleParams): CompletableFuture<Boolean> = allowed()

        override fun runOutput(params: RunOutputParams) = Unit

        override fun runExited(params: RunExitedParams) = Unit
    }

    private companion object {
        const val TASK = ":ui:prepareXtcInputs"
    }
}
