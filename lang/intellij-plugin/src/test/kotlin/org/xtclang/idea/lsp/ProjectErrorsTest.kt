package org.xtclang.idea.lsp

import com.intellij.analysis.problemsView.FileProblem
import com.intellij.analysis.problemsView.ProblemsCollector
import com.intellij.build.DefaultBuildDescriptor
import com.intellij.build.events.BuildEvent
import com.intellij.build.events.FileMessageEvent
import com.intellij.build.events.MessageEvent
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.xtclang.idea.LightEditor
import org.xtclang.idea.run.BuildWindow
import org.xtclang.idea.run.EmbeddedBuild
import org.xvm.lsp.protocol.BuildDiagnostic
import org.xvm.lsp.protocol.BuildPosition
import org.xvm.lsp.protocol.BuildRange
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.DocumentDiagnostics
import java.nio.file.Files
import java.nio.file.Path

/**
 * The embedded build's errors in the Problems window's Project Errors, which IntelliJ fills from no BuildViewManager
 * build: each error that has a file, in that file, until the next build starts.
 */
class ProjectErrorsTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @TempDir
    lateinit var sources: Path

    @Test
    fun `a failed build's errors are in Project Errors, each in its own file, until the next build clears them`() {
        val eights = source("Eights.x")
        val hand = source("Hand.x")
        val project = editor.fixture.project
        val problems = ProjectErrors.getInstance(project)
        val collector = ProblemsCollector.getInstance(project)

        problems.buildStarted()
        problems.built(
            BuildResponse(
                diagnostics =
                    listOf(
                        DocumentDiagnostics(eights.uri, listOf(error("Could not find \"popCrd\"\nfor type Hand", 64, "COMPILER-56"))),
                        DocumentDiagnostics(hand.uri, listOf(error("Expected \";\"", 18), warning("Unused local"))),
                    ),
            ),
        )

        val inEights = collector.getFileProblems(eights.file)
        assertThat(inEights.map { it.text }).containsExactly("Could not find \"popCrd\"")
        assertThat(inEights.map { (it as FileProblem).line }).containsExactly(64)
        assertThat(inEights.map { it.description }).containsExactly("Could not find \"popCrd\"\nfor type Hand [COMPILER-56]")
        // the second file's error is its own, and a warning is no Project Error
        assertThat(collector.getFileProblems(hand.file).map { it.text }).containsExactly("Expected \";\"")

        // the next build, which succeeds, starts without them
        problems.buildStarted()
        problems.built(BuildResponse(succeeded = true))
        assertThat(collector.getFileProblems(eights.file)).isEmpty()
        assertThat(collector.getFileProblems(hand.file)).isEmpty()
    }

    @Test
    fun `a build's error goes to the Build window as a message to its file and line, and to Project Errors once`() {
        val hand = source("Hand.x")
        val project = editor.fixture.project
        val build =
            BuildResponse(diagnostics = listOf(DocumentDiagnostics(hand.uri, listOf(error("Expected \";\"\nbefore }", 18, "COMPILER-12")))))
        val descriptor = DefaultBuildDescriptor(Any(), "Build Ecstasy Modules", project.basePath.orEmpty(), 0L)
        val events =
            buildList<BuildEvent> { EmbeddedBuild(project, false).report(BuildWindow({ _, event -> add(event) }, descriptor), build) }

        // a message, not a file message, which IntelliJ 2026.3 would copy into Project Errors beside the provider's
        val message = events.filterIsInstance<MessageEvent>().single()
        assertThat(message).isNotInstanceOf(FileMessageEvent::class.java)
        assertThat(message.message).isEqualTo("Hand.x:19:5: Expected \";\"")
        assertThat(message.description).endsWith("Hand.x:19:5\nExpected \";\"\nbefore } [COMPILER-12]")
        assertThat(message.kind).isEqualTo(MessageEvent.Kind.ERROR)
        val target = message.getNavigatable(project) as OpenFileDescriptor
        assertThat(listOf(target.file, target.line, target.column)).containsExactly(hand.file, 18, 4)
        assertThat(ProblemsCollector.getInstance(project).getFileProblems(hand.file).map { it.text }).containsExactly("Expected \";\"")

        ProjectErrors.getInstance(project).buildStarted()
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

    private fun error(
        message: String,
        line: Int,
        code: String? = null,
    ) = BuildDiagnostic(BuildRange(BuildPosition(line, 4), BuildPosition(line, 10)), 1, message = message, code = code)

    private fun warning(message: String) = BuildDiagnostic(BuildRange(), 2, message = message)
}
