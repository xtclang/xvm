package org.xtclang.idea.run

import com.intellij.build.BuildDescriptor
import com.intellij.build.BuildProgressListener
import com.intellij.build.BuildViewManager
import com.intellij.build.DefaultBuildDescriptor
import com.intellij.build.events.BuildEvent
import com.intellij.build.events.EventResult
import com.intellij.build.events.FailureResult
import com.intellij.build.events.FileMessageEvent
import com.intellij.build.events.FinishBuildEvent
import com.intellij.build.events.MessageEvent
import com.intellij.build.events.OutputBuildEvent
import com.intellij.build.events.SkippedResult
import com.intellij.build.events.StartBuildEvent
import com.intellij.build.events.SuccessResult
import com.intellij.build.progress.BuildProgressDescriptor
import com.intellij.execution.process.ProcessOutputType
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.replaceService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.xtclang.idea.LightEditor
import org.xtclang.idea.lsp.ProjectErrors
import org.xvm.lsp.protocol.BuildDiagnostic
import org.xvm.lsp.protocol.BuildPosition
import org.xvm.lsp.protocol.BuildRange
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.BuiltModule
import org.xvm.lsp.protocol.DocumentDiagnostics
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * What an embedded build shows in the Build tool window, the events it sends to its view: a start with the build's title
 * and its settings link, its output, its diagnostics as messages that go to their file, and a finish with its result, for
 * a build that succeeds, fails or is cancelled; and that these are the events of the platform's BuildProgress, which is
 * experimental API (#1083), for the same build.
 */
class EmbeddedBuildTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @TempDir
    lateinit var sources: Path

    private val project: Project get() = editor.fixture.project

    @AfterEach
    fun clearProjectErrors() = ProjectErrors.getInstance(project).buildStarted()

    @Test
    fun `a successful build starts with its title and settings link, writes each module's outcome, and finishes successfully`() {
        val (result, events) =
            build(
                BuildResponse(succeeded = true, modules = listOf(BuiltModule("App", succeeded = true, artifact = "/out/App.xtc"))),
            )

        assertThat(result).isEqualTo(EmbeddedBuildResult.SUCCESS)
        assertThat(events.map { describe(it.second) }).containsExactly(
            "start running…: Build Ecstasy Modules",
            "output stdout: Building with the embedded compiler...\n",
            "output stdout:   ✓ App -> /out/App.xtc\n",
            "finish successful: finished",
        )
        val descriptor = (events.first().second as StartBuildEvent).buildDescriptor as DefaultBuildDescriptor
        assertThat(descriptor.workingDir).isEqualTo(project.basePath.orEmpty())
        assertThat(descriptor.executionFilters).containsExactly(BuildSettingsLink)
        // every event is the build's, and the output its own
        assertThat(events).allMatch { (buildId, _) -> buildId === descriptor.id }
        assertThat(events.map { it.second }.filterIsInstance<OutputBuildEvent>()).allMatch { it.parentId === descriptor.id }
        assertThat((events.last().second as FinishBuildEvent).id).isSameAs(descriptor.id)
    }

    @Test
    fun `a failed build's diagnostics are messages that go to their file, and the build finishes failed`() {
        val hand = source("Hand.x")
        val (result, events) =
            build(
                BuildResponse(
                    modules = listOf(BuiltModule("Hand"), BuiltModule("App", skipped = true)),
                    diagnostics =
                        listOf(
                            DocumentDiagnostics(
                                hand.uri,
                                listOf(diagnostic("Expected \";\"\nbefore }", 18, "COMPILER-12"), diagnostic("Unused", 3, severity = 2)),
                            ),
                            DocumentDiagnostics("x-unknown:App", listOf(diagnostic("No file", 0))),
                        ),
                ),
            )

        assertThat(result).isEqualTo(EmbeddedBuildResult.FAILURE)
        assertThat(events.map { describe(it.second) }).containsExactly(
            "start running…: Build Ecstasy Modules",
            "output stdout: Building with the embedded compiler...\n",
            "output stdout:   ✗ Hand\n",
            "output stdout:   - App (not built: a dependency failed)\n",
            "message ERROR: Hand.x:19:5: Expected \";\" -> Hand.x:18:4",
            "message WARNING: Hand.x:4:5: Unused -> Hand.x:3:4",
            // a diagnostic without a file to go to stays in the output
            "output stderr: x-unknown:App: No file\n",
            "finish failed: failed",
        )
        val message = events.map { it.second }.filterIsInstance<MessageEvent>().first()
        // a message, not a file message, which IntelliJ 2026.3 would copy into Project Errors beside the provider's
        assertThat(message).isNotInstanceOf(FileMessageEvent::class.java)
        assertThat(message.description).endsWith("Hand.x:19:5\nExpected \";\"\nbefore } [COMPILER-12]")
        assertThat(message.parentId).isSameAs((events.first().second as StartBuildEvent).buildDescriptor.id)
    }

    @Test
    fun `a build that can't reach the server writes why, and finishes failed`() {
        val (result, events) =
            build { CompletableFuture.failedFuture(IllegalStateException("The Ecstasy language server is not available")) }

        assertThat(result).isEqualTo(EmbeddedBuildResult.FAILURE)
        assertThat(events.map { describe(it.second) }).containsExactly(
            "start running…: Build Ecstasy Modules",
            "output stdout: Building with the embedded compiler...\n",
            "output stderr: Build failed: The Ecstasy language server is not available\n",
            "finish failed: failed",
        )
    }

    @Test
    fun `a cancelled build finishes cancelled, and Build Project hears it was aborted`() {
        val (result, events) = build(BuildResponse(cancelled = true))

        assertThat(result).isEqualTo(EmbeddedBuildResult.ABORTED)
        assertThat(result.isAborted() && !result.hasErrors()).isTrue()
        assertThat(events.map { describe(it.second) }).containsExactly(
            "start running…: Build Ecstasy Modules",
            "output stdout: Building with the embedded compiler...\n",
            "output stdout: Build cancelled.\n",
            "finish skipped: cancelled",
        )
    }

    @Test
    fun `a rebuild has its own title and first line`() {
        val (_, events) = build(BuildResponse(succeeded = true), rebuild = true)

        assertThat(events.map { describe(it.second) }.take(2)).containsExactly(
            "start running…: Rebuild Ecstasy Modules",
            "output stdout: Rebuilding with the embedded compiler...\n",
        )
    }

    @Test
    fun `the Build window gets the events that BuildProgress sent it, for each outcome`() {
        val target = OpenFileDescriptor(project, source("Hand.x").file, 18, 4)
        val platform = mutableListOf<Pair<Any, BuildEvent>>()
        project.replaceService(
            BuildViewManager::class.java,
            object : BuildViewManager(project) {
                override fun onEvent(
                    buildId: Any,
                    event: BuildEvent,
                ) {
                    platform += buildId to event
                }
            },
            editor.fixture.testRootDisposable,
        )
        for (outcome in EmbeddedBuildResult.entries) {
            val descriptor = DefaultBuildDescriptor(Any(), "Build Ecstasy Modules", "/project", 1L).withExecutionFilter(BuildSettingsLink)
            platform.clear()
            val progress = BuildViewManager.createBuildProgress(project).start(progressOf(descriptor))
            progress.output("out\n", ProcessOutputType.STDOUT).output("err\n", ProcessOutputType.STDERR)
            progress.message("Hand.x:19:5: error", "detail", MessageEvent.Kind.ERROR, target)
            progress.message("a warning", "elsewhere", MessageEvent.Kind.WARNING, null)
            when (outcome) {
                EmbeddedBuildResult.SUCCESS -> progress.finish()
                EmbeddedBuildResult.FAILURE -> progress.fail()
                EmbeddedBuildResult.ABORTED -> progress.cancel()
            }
            val ours =
                recorded { view ->
                    BuildWindow(view, descriptor).apply {
                        start()
                        output("out\n", ProcessOutputType.STDOUT)
                        output("err\n", ProcessOutputType.STDERR)
                        message("Hand.x:19:5: error", "detail", MessageEvent.Kind.ERROR, target)
                        message("a warning", "elsewhere", MessageEvent.Kind.WARNING, null)
                        finish(outcome)
                    }
                }

            assertThat(ours.map { details(descriptor, it) }).describedAs("$outcome").isEqualTo(platform.map { details(descriptor, it) })
            assertThat(ours).hasSize(6)
        }
    }

    /** Runs an embedded build whose server answers [response], and returns how it ended and the events it sent. */
    private fun build(
        response: BuildResponse,
        rebuild: Boolean = false,
    ) = build(rebuild) { CompletableFuture.completedFuture(response) }

    private fun build(
        rebuild: Boolean = false,
        server: () -> CompletableFuture<BuildResponse>,
    ): Pair<EmbeddedBuildResult, List<Pair<Any, BuildEvent>>> {
        var result: EmbeddedBuildResult? = null
        val events = recorded { view -> result = EmbeddedBuild(project, rebuild, view).start(server).get(10, TimeUnit.SECONDS) }
        return checkNotNull(result) to events
    }

    /** The events that [send] sends to a Build window, each with the build that it sent it for. */
    private fun recorded(send: (BuildProgressListener) -> Unit): List<Pair<Any, BuildEvent>> =
        buildList { send { buildId, event -> synchronized(this) { add(buildId to event) } } }

    /** An event as the Build window shows it: its kind, text and result, and where a message goes. */
    private fun describe(event: BuildEvent): String =
        when (event) {
            is StartBuildEvent -> "start ${event.message}: ${event.buildDescriptor.title}"

            is OutputBuildEvent -> "output ${if (event.outputType == ProcessOutputType.STDERR) "stderr" else "stdout"}: ${event.message}"

            is MessageEvent -> {
                val target = (event.getNavigatable(project) as? OpenFileDescriptor)?.let { " -> ${it.file.name}:${it.line}:${it.column}" }
                "message ${event.kind}: ${event.message}${target.orEmpty()}"
            }

            is FinishBuildEvent -> "finish ${outcome(event.result)}: ${event.message}"

            else -> "unexpected ${event.javaClass.name}"
        }

    private fun outcome(result: EventResult): String =
        when (result) {
            is SuccessResult -> if (result.isUpToDate) "up to date" else "successful"
            is FailureResult -> if (result.failures.isEmpty()) "failed" else "failed with ${result.failures.map { it.message }}"
            is SkippedResult -> "skipped"
            else -> "unexpected ${result.javaClass.name}"
        }

    /** Everything of [sent] that the Build window reads but its time and the IDs that each new event makes for itself. */
    private fun details(
        descriptor: BuildDescriptor,
        sent: Pair<Any, BuildEvent>,
    ): List<Any?> {
        val (buildId, event) = sent
        val result = (event as? FinishBuildEvent)?.result
        return listOf(
            event.javaClass.name,
            buildId === descriptor.id,
            event.id === descriptor.id,
            event.parentId?.let { it === descriptor.id },
            event.message,
            event.hint,
            event.description,
            (event as? StartBuildEvent)?.buildDescriptor,
            (event as? OutputBuildEvent)?.outputType,
            (event as? MessageEvent)?.let { listOf(it.kind, it.group, it.getNavigatable(project), it.result.kind, it.result.details) },
            result?.javaClass?.name,
            result?.let(::outcome),
        )
    }

    private fun progressOf(descriptor: BuildDescriptor) =
        object : BuildProgressDescriptor {
            override fun getTitle() = descriptor.title

            override fun getBuildDescriptor() = descriptor
        }

    /** A source file on the local file system, as the embedded build names it, by its `file:` URI. */
    private fun source(name: String): Source {
        val path = Files.writeString(sources.resolve(name), "module ${name.substringBefore('.')} {}\n")
        return Source(path.toUri().toString(), checkNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)))
    }

    private data class Source(
        val uri: String,
        val file: VirtualFile,
    )

    private fun diagnostic(
        message: String,
        line: Int,
        code: String? = null,
        severity: Int = 1,
    ) = BuildDiagnostic(BuildRange(BuildPosition(line, 4), BuildPosition(line, 10)), severity, message = message, code = code)
}
