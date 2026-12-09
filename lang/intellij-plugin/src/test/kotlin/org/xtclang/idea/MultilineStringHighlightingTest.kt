package org.xtclang.idea

import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A multiline string runs from `$|` or `\|` to the end of its line, and on through each next line that starts with
 * `|`. A quote in it is text, so TextMate's grammar must know where it ends: it once took each quote in a multiline
 * template for the start or the end of a string, and the code after it was highlighted as strings, the strings as code.
 */
class MultilineStringHighlightingTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @Test
    fun `a multiline template with quotes in it ends where its lines end`() {
        editor.open("Template.x", TEMPLATE) {
            assertThat(scopesAt("\\\"{event}")).contains("string.interpolated.xtc", "constant.character.escape.xtc")
            assertThat(scopesAt("event}\\\"")).contains("variable.other.interpolated.xtc")
            assertThat(scopesAt("after")).contains("string.interpolated.xtc")
            assertThat(scopesAt("return")).noneMatch { it.startsWith("string.") }
            assertThat(scopesAt("module TestFiles")).contains("string.quoted.double.xtc")
            assertThat(scopesAt("size")).noneMatch { it.startsWith("string.") }
        }
    }

    @Test
    fun `a multiline string with quotes in it ends where its lines end, past a blank line`() {
        editor.open("Raw.x", RAW) {
            assertThat(scopesAt("quoted")).contains("string.unquoted.xtc")
            assertThat(scopesAt("another")).contains("string.unquoted.xtc")
            assertThat(scopesAt("Int")).noneMatch { it.startsWith("string.") }
            assertThat(scopesAt("\"text\"")).contains("string.quoted.double.xtc")
        }
    }

    /** The scopes of TextMate's token at the start of [text]'s only occurrence in the editor, innermost last. */
    private fun CodeInsightTestFixture.scopesAt(text: String): List<String> {
        val document = editor.document.text
        val offset = document.indexOf(text)
        assertThat(offset).describedAs(text).isNotNegative().isEqualTo(document.lastIndexOf(text))
        val token = (editor as EditorEx).highlighter.createIterator(offset).tokenType
        assertThat(token).describedAs(text).isInstanceOf(TextMateElementType::class.java)
        return generateSequence((token as TextMateElementType).scope) { it.parent }
            .map { it.scopeName.toString() }
            .filter { it.isNotEmpty() }
            .toList()
            .asReversed()
    }

    companion object {
        /** As in manualTests' files.x, where the template's quotes turned the highlighting inside out. */
        private val TEMPLATE =
            """
            module Template {
                Boolean onEvent(Event event, File file) {
                    console.print($|[{this:service}]: File event: \"{event}\" {file.name}\
                                     | after {timer.elapsed.seconds} sec
                                    );
                    return False;
                }

                Int to = "module TestFiles".size;
            }
            """.trimIndent()

        private val RAW =
            """
            module Raw {
                String raw = \|a "quoted" word

                             |and "another
                             ;
                Int count = "text".size;
            }
            """.trimIndent()
    }
}
