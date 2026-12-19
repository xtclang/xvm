package org.xtclang.idea

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.ex.util.LexerEditorHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.testFramework.LoggedErrorProcessor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * As the plugin unloads, IntelliJ gives each open Ecstasy editor a lexer editor highlighter of Ecstasy's syntax
 * highlighter, which cannot store TextMate's tokens; Ecstasy's highlighter is plain text's once the plugin unloads.
 */
class XtcSyntaxHighlighterFactoryTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @Test
    fun `an open editor's highlighter that IntelliJ rebuilds as the plugin unloads holds the file's tokens`() {
        editor.open("Unload.x", "module M {\n    String s = \"text\"; // a comment\n}\n") { psi ->
            val factory = XtcSyntaxHighlighterFactory()
            // as IntelliJ rebuilds the editor's highlighter once the plugin's editor highlighter provider is gone
            val rebuilt = {
                LexerEditorHighlighter(
                    factory.getSyntaxHighlighter(project, psi.virtualFile),
                    EditorColorsManager.getInstance().globalScheme,
                ).apply { setText(editor.document.immutableCharSequence) }
                    .createIterator(0)
            }
            // TextMate's tokens, which IntelliJ does not register: an error for each token type, as in the update
            val logged = mutableListOf<String>()
            LoggedErrorProcessor.executeWith<RuntimeException>(
                object : LoggedErrorProcessor() {
                    override fun processError(
                        category: String,
                        message: String,
                        details: Array<out String>,
                        t: Throwable?,
                    ): Set<Action> {
                        logged += message
                        return Action.NONE
                    }
                },
            ) { val _ = rebuilt() }
            assertThat(logged).isNotEmpty.allSatisfy { assertThat(it).contains("is not registered") }

            factory.unload()
            assertThat(rebuilt().tokenType).isNotNull()
        }
    }

    @Test
    fun `the plugin's unload reaches the factory that IntelliJ registered for Ecstasy`() {
        assertThat(
            SyntaxHighlighterFactory.getLanguageFactory().forLanguage(XtcIntelliJLanguage),
        ).isInstanceOf(XtcSyntaxHighlighterFactory::class.java)
    }
}
