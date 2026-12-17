package org.xtclang.idea.lsp

import com.intellij.lang.documentation.ide.IdeDocumentationTargetProvider
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.impl.computeDocumentationAsync
import com.intellij.platform.backend.documentation.impl.computeDocumentationBlocking
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.runInEdtAndGet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.MarkupContent
import org.eclipse.lsp4j.MarkupKind
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.xtclang.idea.LightEditor
import org.xtclang.idea.StubLanguageServer
import java.util.concurrent.CompletableFuture

/**
 * Quick Documentation (Ctrl+Q) in an Ecstasy file shows the server's hover however long the server takes to answer:
 * LSP4IJ waits 500 ms for it, and since 0.30.2 (redhat-developer/lsp4ij#2130, UP82) shows a later answer once it comes,
 * in a file whose languages register no documentation provider, as Ecstasy's don't. The documentation shows once.
 */
class LateHoverTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor(StubLanguageServer(hover = true))

    @Test
    fun `Quick Documentation shows a hover that the server answers only after LSP4IJ stopped waiting`() {
        // the server answers when the test says, which is after LSP4IJ's provider has stopped waiting
        val answer = CompletableFuture<Hover?>()
        editor.server.hovers = { answer }
        val targets = editor.open("Late.x", SOURCE) { file -> documentationTargets(file) }
        assertThat(targets)
            .describedAs("the targets %s", targets.map { it.javaClass.name })
            .singleElement()
        answer.complete(hover())
        assertThat(documentation(targets)).singleElement().asString().contains(DOCUMENTATION)
    }

    @Test
    fun `Quick Documentation that IntelliJ cancels while it waits shows the hover at the next one`() {
        // the server answers when the test says, after IntelliJ has canceled the documentation that waited for it: the
        // cancellation leaves LSP4IJ's request in place, and the next Quick Documentation here takes that request again,
        // or asks again if the start of a language server, such as this test's, has made it out of date in between
        // (redhat-developer/lsp4ij#2208), so the server answers every request
        val answer = CompletableFuture<Hover?>()
        editor.server.hovers = { answer }
        val targets = editor.open("Late.x", SOURCE) { file -> documentationTargets(file) }
        runBlocking(Dispatchers.Default) {
            val computing = computeDocumentationAsync(targets.single().createPointer())
            editor.await("the documentation waits for the hover") { waitingForHover() }
            // as IntelliJ cancels it, such as when the popup closes
            computing.cancelAndJoin()
        }
        answer.complete(hover())
        val next = runInEdtAndGet { editor.fixture.documentationTargets(editor.fixture.file) }
        assertThat(documentation(next))
            .describedAs("the documentation of the next targets %s", next.map { it.javaClass.name })
            .singleElement()
            .asString()
            .contains(DOCUMENTATION)
    }

    @Test
    fun `Quick Documentation shows a hover that the server answers at once only once`() {
        editor.server.hovers = { CompletableFuture.completedFuture(hover()) }
        val targets = editor.open("Late.x", SOURCE) { file -> documentationTargets(file) }
        assertThat(documentation(targets))
            .describedAs("the documentation of the targets %s", targets.map { it.javaClass.name })
            .singleElement()
            .asString()
            .contains(DOCUMENTATION)
    }

    private fun CodeInsightTestFixture.documentationTargets(file: PsiFile): List<DocumentationTarget> =
        IdeDocumentationTargetProvider.getInstance(project).documentationTargets(editor, file, editor.caretModel.offset)

    // a thread waits for the hover at LSP4IJ's own wait, LSPDocumentationTargetProvider.await, as its pending target's
    // documentation does: read for a test only, as nothing else tells that the documentation has started to wait
    private fun waitingForHover() =
        Thread.getAllStackTraces().values.any { stack ->
            stack.any { it.className == LSP4IJ_DOCUMENTATION_PROVIDER && it.methodName == "await" }
        }

    private fun documentation(targets: List<DocumentationTarget>) =
        targets.mapNotNull { computeDocumentationBlocking(it.createPointer())?.html }

    private fun hover() = Hover(MarkupContent(MarkupKind.MARKDOWN, DOCUMENTATION))

    companion object {
        private const val LSP4IJ_DOCUMENTATION_PROVIDER = "com.redhat.devtools.lsp4ij.features.documentation.LSPDocumentationTargetProvider"
        private const val DOCUMENTATION = "The deck of cards."
        private const val SOURCE = "module M {\n    void run() {\n        Int <caret>count = 0;\n    }\n}\n"
    }
}
