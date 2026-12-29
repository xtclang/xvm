package org.xvm.compiler.grammar;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.xvm.compiler.Token;
import org.xvm.compiler.Token.Id;

import org.xvm.compiler.ast.FunctionTypeExpression;

/**
 * The pieces of a token stream, as the {@link Earley} recognizer reads them. Three things that the
 * parser does to the tokens, and that {@code doc/bnf.x} states in its comments, happen here:
 * <ul>
 * <li>a token that the parser can peel a {@code ">"} or a {@code "<"} off becomes its pieces (see
 *     {@link TokenGrammar#PEELABLE});</li>
 * <li>the line form of {@code TODO}, which holds the rest of its line, becomes the {@code TODO}, a
 *     piece of {@link Id#EOL_COMMENT} for the text, and the {@code ";"} that the parser pretends
 *     follows it;</li>
 * <li>a function type that states its name before its parameter types, such as
 *     {@code function Boolean process(Element)}, has that name moved after the parameter types,
 *     where the declaration that holds the type reads it.</li>
 * </ul>
 * Comments are dropped. Each template literal stays one piece; the expressions inside it are
 * inputs of their own.
 *
 * @param pieces     the pieces
 * @param templates  the pieces of the expressions of the template literals, in order, nested ones
 *                   included
 */
public record TokenPieces(List<Piece> pieces, List<List<Piece>> templates) {
    /**
     * @param tokens     the tokens of the lexer, comments included
     * @param functions  the function types that the parser found in the source of the tokens
     *
     * @return the pieces of the tokens
     */
    public static TokenPieces of(Collection<Token> tokens, Collection<FunctionTypeExpression> functions) {
        List<Piece>       pieces    = new ArrayList<>();
        List<List<Piece>> templates = new ArrayList<>();
        for (Token token : tokens) {
            Id id = token.getId();
            switch (id) {
            case EOL_COMMENT, ENC_COMMENT -> {}

            case TODO -> {
                pieces.add(Piece.of(token));
                if (token.getValue() != null) {
                    pieces.add(new Piece(Id.EOL_COMMENT, null, false, token));
                    pieces.add(new Piece(Id.SEMICOLON, null, false, token));
                }
            }

            case TEMPLATE -> {
                pieces.add(Piece.of(token));
                for (Object part : (Object[]) token.getValue()) {
                    if (part instanceof Token[] expression) {
                        TokenPieces inner = of(List.of(expression), functions);
                        templates.add(inner.pieces());
                        templates.addAll(inner.templates());
                    }
                }
            }

            default -> {
                List<Id> peeled = TokenGrammar.PEELABLE.get(id);
                if (peeled == null) {
                    pieces.add(Piece.of(token));
                } else {
                    for (int i = 0; i < peeled.size(); ++i) {
                        pieces.add(new Piece(peeled.get(i), null, i == 0 && token.hasLeadingWhitespace(), token));
                    }
                }
            }
            }
        }

        moveFunctionNames(pieces, functions);
        return new TokenPieces(pieces, templates);
    }

    /**
     * Move the name that a function type states before its parameter types to after them.
     */
    private static void moveFunctionNames(List<Piece> pieces, Collection<FunctionTypeExpression> functions) {
        // find every move before making any, so that nested function types see the original order
        List<Piece[]> moves = new ArrayList<>();
        for (FunctionTypeExpression function : functions) {
            int start = -1;
            for (int i = 0; i < pieces.size(); ++i) {
                Piece piece = pieces.get(i);
                if (piece.id() == Id.FUNCTION && piece.token().getStartPosition() == function.getStartPosition()) {
                    start = i;
                    break;
                }
            }
            if (start < 0) {
                continue;
            }

            int at = start + 1;
            if (pieces.get(at).id() == Id.CONDITIONAL) {
                ++at;
            }
            if (function.getReturnValues().isEmpty()) {
                ++at;                                       // "void"
            } else if (pieces.get(at).id() == Id.L_PAREN) {
                at = closing(pieces, at) + 1;               // a list of return types
            } else {
                long end = function.getReturnValues().getFirst().getType().getEndPosition();
                while (at < pieces.size() && pieces.get(at).token().getStartPosition() < end) {
                    ++at;
                }
            }

            if (at + 1 < pieces.size() && pieces.get(at).id() == Id.IDENTIFIER
                    && pieces.get(at + 1).id() == Id.L_PAREN) {
                moves.add(new Piece[] {pieces.get(at), pieces.get(closing(pieces, at + 1))});
            }
        }

        for (Piece[] move : moves) {
            pieces.remove(indexOf(pieces, move[0]));
            pieces.add(indexOf(pieces, move[1]) + 1, move[0]);
        }
    }

    /**
     * @return the index of the {@code ")"} that closes the {@code "("} at the given index
     */
    private static int closing(List<Piece> pieces, int open) {
        int depth = 0;
        for (int i = open; i < pieces.size(); ++i) {
            switch (pieces.get(i).id()) {
            case L_PAREN, ASYNC_PAREN -> ++depth;
            case R_PAREN -> {
                if (--depth == 0) {
                    return i;
                }
            }
            default -> {}
            }
        }
        throw new IllegalStateException("no closing parenthesis");
    }

    private static int indexOf(List<Piece> pieces, Piece piece) {
        for (int i = 0; i < pieces.size(); ++i) {
            if (pieces.get(i) == piece) {
                return i;
            }
        }
        throw new IllegalStateException("no such piece: " + piece);
    }
}
