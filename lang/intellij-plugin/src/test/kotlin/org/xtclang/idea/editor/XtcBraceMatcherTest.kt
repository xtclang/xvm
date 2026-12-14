package org.xtclang.idea.editor

import com.intellij.codeInsight.highlighting.BraceMatchingUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.xtclang.idea.LightEditor

/**
 * The braces that the caret highlights in an Ecstasy file, in an editor with TextMate's tokens: a block's braces
 * match each other, whatever brackets the comments, strings, operators and types in it have. Brackets that are
 * tokens of their own still stay as typed, unpaired.
 */
class XtcBraceMatcherTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @Test
    fun `a block's braces match past a comment that ends in parentheses`() {
        // as reported: with the caret at the brace after run(), the editor highlighted "() {" and this comment
        assertBlockBracesMatch("// the curlies are NOT matching ()")
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "// a )", "// a ]", "// a }", "// a >", "/*(a*/", "/**(a*/", "String s = \"(a\";", "Char c = '(';",
            "if (x > 0) {}", "List<Int> l = [];", "f(x -> x);",
        ],
    )
    fun `a block's braces match past the brackets of comments, strings, operators and types`(statement: String) {
        assertBlockBracesMatch(statement)
    }

    @Test
    fun `the parentheses of parameters and of a call, and the brackets of an index, match each other`() {
        val text = "module test {\n    Int run(Int x) {\n        return f(a[x]);\n    }\n}\n"
        listOf("(Int x)", "(a[x])", "[x]").forEach { brackets ->
            val open = text.indexOf(brackets)
            assertThat(braces(text, open)).describedAs(brackets).isEqualTo(open to open + brackets.length - 1)
        }
    }

    @Test
    fun `a closing bracket typed before the same one goes in beside it`() {
        val text = "module test {\n    Int run(Int x) {\n        if (x > 0) {}\n        return f(a[x]);\n    }\n}\n"
        listOf("Int x)", "{}", "a[x]", "x])").forEach { before ->
            val closing = text.indexOf(before) + before.length - 1
            editor.open("Typing.x", caretAt(text, closing)) {
                type(text[closing])
                assertThat(editor.document.text)
                    .describedAs(before)
                    .isEqualTo(text.substring(0, closing + 1) + text.substring(closing))
            }
        }
    }

    @Test
    fun `Backspace deletes an opening bracket, not the closing one after it`() {
        val text = "module test {\n    void run() {\n        if (x > 0) {}\n        f();\n        a[];\n    }\n}\n"
        listOf("{}", "f()", "a[]").forEach { before ->
            val opening = text.indexOf(before) + before.length - 2
            editor.open("Typing.x", caretAt(text, opening + 1)) {
                type('\b')
                assertThat(editor.document.text).describedAs(before).isEqualTo(text.removeRange(opening, opening + 1))
            }
        }
    }

    /** With the caret at either brace of `run`'s block, whose only statement is [statement], they match each other. */
    private fun assertBlockBracesMatch(statement: String) {
        val text = "module test {\n    void run() {\n        $statement\n    }\n}\n"
        val open = text.indexOf("run() {") + "run() ".length
        val close = text.indexOf("\n    }\n}") + "\n    ".length
        listOf(open, open + 1, close).forEach { caret ->
            assertThat(braces(text, caret)).describedAs("the caret at $caret").isEqualTo(open to close)
        }
    }

    /**
     * The offsets of the opening and the closing brace that the editor highlights in [text] with the caret at
     * [caret], or null if it highlights none.
     */
    private fun braces(
        text: String,
        caret: Int,
    ): Pair<Int, Int>? = editor.open("Braces.x", caretAt(text, caret)) { braces() }

    /** The offsets of the opening and the closing brace that the editor highlights at the caret, or null if none. */
    private fun CodeInsightTestFixture.braces(): Pair<Int, Int>? =
        BraceMatchingUtil.computeHighlightingAndNavigationContext(editor, file)?.run {
            // IntelliJ navigates from an opening brace past the closing one, from a closing brace to the opening one
            if (navigationOffset() > currentBraceOffset()) {
                currentBraceOffset() to navigationOffset() - 1
            } else {
                navigationOffset() to currentBraceOffset()
            }
        }

    /** [text] with the caret marker at [offset]. */
    private fun caretAt(
        text: String,
        offset: Int,
    ): String = text.substring(0, offset) + "<caret>" + text.substring(offset)
}
