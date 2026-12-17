package org.xtclang.idea.editor

import com.intellij.codeInsight.navigation.actions.GotoDeclarationOrUsageHandler2
import com.intellij.openapi.application.ReadAction
import com.intellij.psi.PsiManager
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.xtclang.idea.LightEditor
import org.xtclang.idea.StubLanguageServer
import org.xtclang.idea.lsp.pressKey
import org.xvm.testing.awaitUntil
import java.nio.file.Path

/**
 * IntelliJ's Go to Type Declaration and Go to Implementation keys, which find nothing in an Ecstasy file's flat PSI, ask
 * the language server in an Ecstasy editor, and leave other files to IntelliJ's actions. A word that the language
 * server has no definition of is no link, and Go to Declaration on it goes nowhere, which LSP4IJ's target element
 * evaluator, registered for Ecstasy, would change (UP107).
 */
class XtcLspNavigationTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor(StubLanguageServer(navigation = true))

    @TempDir
    lateinit var directory: Path

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        "GotoTypeDeclaration, xtc.gotoTypeDeclaration, textDocument/typeDefinition",
        "GotoImplementation, xtc.gotoImplementation, textDocument/implementation",
    )
    fun `IntelliJ's key in an Ecstasy editor goes where the language server answers`(
        intellij: String,
        ecstasy: String,
        request: String,
    ) {
        val file = editor.file(directory, "Keys.x", "module Keys {\n    Int count = 1;\n}\n")
        editor.openConnected(file)
        val text = editor.fixture.editor
        runInEdtAndWait { text.caretModel.moveToOffset(text.document.getLineStartOffset(1) + 8) }
        // TODO LSP4IJ: UP107 — the key runs the plugin's action, not IntelliJ's, which reaches the language server
        // only through LSP4IJ's target element evaluator, and that makes every word of an Ecstasy file a link
        assertThat(runInEdtAndGet { pressKey(editor.fixture.project, intellij) }).contains(ecstasy).doesNotContain(intellij)
        awaitUntil(request) { request in editor.server.requests }
        // the stub's answer is the start of the file
        awaitUntil("the caret at the answer") { runInEdtAndGet { text.caretModel.offset } == 0 }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["module", "return", "1", "comment", "text"])
    fun `a word without a definition is no link, and Go to Declaration on it goes nowhere`(word: String) {
        val source =
            """
            module Words {
                Int count = 1;
                // a comment
                String s = "text";
                void f() {
                    return;
                }
            }
            """.trimIndent()
        val file = editor.file(directory, "Words.x", source)
        editor.openConnected(file)
        val text = editor.fixture.editor
        val psi = runInEdtAndGet { checkNotNull(PsiManager.getInstance(editor.fixture.project).findFile(file)) }
        val at = source.indexOf(word) + word.length / 2
        // the stub has no definition provider, so LSP4IJ's Go to Declaration handler finds nothing, and IntelliJ looks
        // for a reference in the PSI, as it does wherever the real server has no definition
        ReadAction.computeBlocking<Unit, RuntimeException> {
            // Ctrl+hover underlines a link only where there is somewhere to go
            assertThat(GotoDeclarationOrUsageHandler2.getCtrlMouseData(text, psi, at)?.isNavigatable)
                .describedAs("Ctrl+hover's link on $word")
                .isNotEqualTo(true)
            // Ctrl+B and Ctrl+click find nothing, rather than go to the word itself or show its usages
            assertThat(GotoDeclarationOrUsageHandler2.testGTDUOutcome(text, psi, at))
                .describedAs("Go to Declaration on $word")
                .isNull()
        }
    }

    @Test
    fun `IntelliJ's key outside an Ecstasy editor runs IntelliJ's action`() {
        editor.open("Notes.txt", "some <caret>notes") {
            assertThat(pressKey(project, "GotoTypeDeclaration")).containsExactly("GotoTypeDeclaration")
        }
    }
}
