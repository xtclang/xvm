package org.xvm.compiler.grammar;

import org.xvm.compiler.Token;
import org.xvm.compiler.Token.Id;

/**
 * One unit of input to the {@link Earley} recognizer: a token of the lexer, or a part of one.
 *
 * <p>The parser can peel a {@code ">"} off the front of {@code ">>"}, {@code ">>>"}, {@code ">="},
 * {@code ">>="} and {@code ">>>="}, and a {@code "<"} off the front of {@code "<<"} and
 * {@code "<<="}, so that {@code List<List<Int>>} closes two type argument lists. The recognizer
 * reads those tokens as their single-character parts, and the grammar's terminal {@code ">>"} as
 * two parts with no whitespace between them.
 *
 * @param id      the token's identity; {@link Id#EOL_COMMENT} stands for the rest of the line that
 *                the line form of {@code TODO} holds
 * @param word    the name, for an {@link Id#IDENTIFIER}; otherwise null
 * @param spaced  true iff whitespace comes before this piece
 * @param token   the token that this piece comes from
 */
public record Piece(Id id, String word, boolean spaced, Token token) {
    /**
     * @param token  a token of the lexer that is not split
     *
     * @return the piece for the token
     */
    static Piece of(Token token) {
        return new Piece(token.getId(), token.getId() == Id.IDENTIFIER ? (String) token.getValue() : null,
                token.hasLeadingWhitespace(), token);
    }

    @Override
    public String toString() {
        return word == null ? id.toString() : "name:" + word;
    }
}
