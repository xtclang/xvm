package org.xtclang.idea.editor

import com.intellij.openapi.editor.highlighter.HighlighterIterator
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.tree.IElementType
import org.jetbrains.plugins.textmate.editor.TextMateBraceMatcher
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateScope

/**
 * TextMate's brace matching for an Ecstasy file, of the brackets that the Ecstasy grammar gives tokens of their own,
 * without pairing a typed bracket.
 *
 * TextMate's matcher takes any token that starts with an opening bracket for an opening brace, and any that ends with
 * a closing bracket for a closing one, and pairs any two: to it, a line comment that ends in `()` closes the block
 * that it is in, as does an operator or a type that ends in `>`, and a string that starts with `(` opens a brace.
 * This matcher takes only the grammar's bracket tokens, scoped `punctuation.section`, which no comment, string,
 * operator or type is.
 *
 * An Ecstasy file has the language's flat PSI, so IntelliJ pairs a typed `(` or `[` as it does in a language of
 * its own, with this matcher. Plain text pairs nothing, as an Ecstasy file did before its PSI, and neither does this
 * matcher; it still finds the braces that the caret highlights. A `)` typed before another is inserted beside it, not
 * over it: IntelliJ looks for the `(` that the next one closes by the identity of the token type that
 * [getOppositeBraceTokenType] names, and the types of the editor's tokens are instances of its own.
 */
class XtcBraceMatcher : TextMateBraceMatcher() {
    override fun isLBraceToken(
        iterator: HighlighterIterator,
        fileText: CharSequence,
        fileType: FileType,
    ): Boolean = bracket(iterator.tokenType) != null && super.isLBraceToken(iterator, fileText, fileType)

    override fun isRBraceToken(
        iterator: HighlighterIterator,
        fileText: CharSequence,
        fileType: FileType,
    ): Boolean = bracket(iterator.tokenType) != null && super.isRBraceToken(iterator, fileText, fileType)

    /**
     * The token type of the bracket that pairs with one of [type]. TextMate's matcher names none, which IntelliJ,
     * typing a closing bracket before one that is a token of its own, passes on where it must not be null: typing `)`
     * before the `)` of a parameter list threw.
     */
    override fun getOppositeBraceTokenType(type: IElementType): IElementType? =
        bracket(type)?.let { scope ->
            val name = scope.scopeName.toString()
            val opposite = if (".begin." in name) name.replace(".begin.", ".end.") else name.replace(".end.", ".begin.")
            TextMateElementType(TextMateScope(opposite, scope.parent))
        }

    override fun isPairedBracesAllowedBeforeType(
        lbraceType: IElementType,
        contextType: IElementType?,
    ): Boolean = false
}

/** The scope of a [type] of a bracket of the code, which the Ecstasy grammar scopes `punctuation.section`, or null. */
private fun bracket(type: IElementType?): TextMateScope? =
    (type as? TextMateElementType)?.scope?.takeIf { it.scopeName?.startsWith("punctuation.section.") == true }
