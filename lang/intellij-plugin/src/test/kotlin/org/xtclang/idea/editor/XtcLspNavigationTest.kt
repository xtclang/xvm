package org.xtclang.idea.editor

import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.xtclang.idea.LightEditor
import org.xtclang.idea.StubLanguageServer
import org.xtclang.idea.lsp.pressKey
import org.xvm.testing.awaitUntil
import java.nio.file.Path

/**
 * IntelliJ's Go to Type Declaration and Go to Implementation keys, which find nothing in an Ecstasy file's flat PSI, ask
 * the language server in an Ecstasy editor, and leave other files to IntelliJ's actions.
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
        assertThat(runInEdtAndGet { pressKey(editor.fixture.project, intellij) }).contains(ecstasy).doesNotContain(intellij)
        awaitUntil(request) { request in editor.server.requests }
        // the stub's answer is the start of the file
        awaitUntil("the caret at the answer") { runInEdtAndGet { text.caretModel.offset } == 0 }
    }

    @Test
    fun `IntelliJ's key outside an Ecstasy editor runs IntelliJ's action`() {
        editor.open("Notes.txt", "some <caret>notes") {
            assertThat(pressKey(project, "GotoTypeDeclaration")).containsExactly("GotoTypeDeclaration")
        }
    }
}
