package org.xvm.compiler.grammar;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.xvm.asm.ErrorList;

import org.xvm.compiler.Lexer;
import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;
import org.xvm.compiler.Token;
import org.xvm.compiler.Token.Id;

import org.xvm.compiler.ast.AstNode;
import org.xvm.compiler.ast.FunctionTypeExpression;

import org.xvm.util.Severity;

/**
 * Checks sources against {@code doc/bnf.x}: the compiler's parser says whether a source is
 * Ecstasy, and an {@link Earley} recognizer over the syntax of {@code doc/bnf.x}, which reads the
 * tokens of javatools' own {@link Lexer}, whether the grammar agrees. A source must be a
 * {@value #START}, and each expression inside a template literal an {@value #TEMPLATE_START}.
 */
final class BnfCheck {
    /**
     * @param bnf  the grammar
     *
     * @throws IllegalArgumentException if a rule that the syntax reaches is not made of tokens
     */
    BnfCheck(BnfGrammar bnf) {
        grammar = TokenGrammar.compile(bnf, TOKEN_RULES, MIXED_RULES, List.of(START, TEMPLATE_START));
        if (!grammar.problems().isEmpty()) {
            throw new IllegalArgumentException(bnf.origin() + " is not made of tokens:\n"
                    + String.join("\n", grammar.problems()));
        }
        earley   = new Earley(grammar);
        unit     = grammar.nonterminal(START);
        template = grammar.nonterminal(TEMPLATE_START);
    }

    /**
     * @return the syntax of the grammar
     */
    TokenGrammar grammar() {
        return grammar;
    }

    /**
     * Check a source.
     *
     * @param source     makes the source; the parser and the lexer each read one
     * @param completed  collects the productions that match a part of a source that both the parser
     *                   and the grammar accept
     *
     * @return the outcome
     */
    Outcome check(Supplier<Source> source, BitSet completed) {
        ErrorList        errs        = new ErrorList(10);
        AstNode          root        = new Parser(source.get(), errs).parseSource();
        Optional<String> parserError = errs.getErrors().stream()
                .filter(error -> error.getSeverity().compareTo(Severity.ERROR) >= 0)
                .findFirst()
                .map(error -> (error.getLine() + 1) + ":" + (error.getOffset() + 1) + ": " + error.getMessageText());

        List<FunctionTypeExpression> functions = new ArrayList<>();
        collectFunctionTypes(root, functions);

        List<Token> tokens = new ArrayList<>();
        Lexer       lexer  = new Lexer(source.get(), new ErrorList(10));
        while (lexer.hasNext()) {
            tokens.add(lexer.next());
        }
        TokenPieces input = TokenPieces.of(tokens, functions);

        List<String> failures = new ArrayList<>();
        BitSet       matched  = new BitSet();
        recognize(unit, input.pieces(), matched, failures);
        for (List<Piece> expression : input.templates()) {
            recognize(template, expression, matched, failures);
        }
        if (parserError.isEmpty() && failures.isEmpty()) {
            completed.or(matched);
        }
        return new Outcome(parserError, failures, input.pieces().size());
    }

    private void recognize(int start, List<Piece> pieces, BitSet matched, List<String> failures) {
        Earley.Result result = earley.recognize(start, pieces);
        if (result.accepted()) {
            matched.or(result.completed());
        } else if (result.at() < pieces.size()) {
            Piece piece = pieces.get(result.at());
            long  pos   = piece.token().getStartPosition();
            failures.add((Source.calculateLine(pos) + 1) + ":" + (Source.calculateOffset(pos) + 1) + ": found "
                    + piece + ", expected " + result.expected());
        } else {
            failures.add("the input ends early, expected " + result.expected());
        }
    }

    private static void collectFunctionTypes(AstNode node, List<FunctionTypeExpression> functions) {
        if (node instanceof FunctionTypeExpression function) {
            functions.add(function);
        }
        node.childStream().forEach(child -> collectFunctionTypes(child, functions));
    }

    /**
     * The rule that a source is.
     */
    static final String START = "CompilationUnit";

    /**
     * The rule that an expression inside a template literal is.
     */
    static final String TEMPLATE_START = "Expression";

    /**
     * The token rules: the rules of {@code doc/bnf.x} that describe the characters of single
     * tokens, with the identities of the tokens that the lexer produces for them. Some are defined
     * by the Ecstasy spec instead of {@code doc/bnf.x}.
     */
    static final Map<String, Set<Id>> TOKEN_RULES;

    static {
        Map<String, Set<Id>> rules = new LinkedHashMap<>();
        rules.put("Name",             Set.of(Id.IDENTIFIER));
        rules.put("IntLiteral",       Set.of(Id.LIT_INT));
        rules.put("FPDecimalLiteral", Set.of(Id.LIT_DEC));
        rules.put("FPBinaryLiteral",  Set.of(Id.LIT_FLOAT));
        rules.put("CharLiteral",      Set.of(Id.LIT_CHAR));
        rules.put("StringLiteral",    Set.of(Id.LIT_STRING, Id.TEMPLATE));
        rules.put("BinaryLiteral",    Set.of(Id.LIT_BINSTR));
        rules.put("TypedNumericLiteral", EnumSet.of(Id.LIT_BIT, Id.LIT_NIBBLE,
                Id.LIT_INT8, Id.LIT_INT16, Id.LIT_INT32, Id.LIT_INT64, Id.LIT_INT128, Id.LIT_INTN,
                Id.LIT_UINT8, Id.LIT_UINT16, Id.LIT_UINT32, Id.LIT_UINT64, Id.LIT_UINT128, Id.LIT_UINTN,
                Id.LIT_DECA, Id.LIT_DEC32, Id.LIT_DEC64, Id.LIT_DEC128, Id.LIT_DECN,
                Id.LIT_FLOAT8E4, Id.LIT_FLOAT8E5, Id.LIT_BFLOAT16, Id.LIT_FLOAT16, Id.LIT_FLOAT32,
                Id.LIT_FLOAT64, Id.LIT_FLOAT128, Id.LIT_FLOATN));
        rules.put("VersionLiteral",   Set.of(Id.LIT_VERSION));
        rules.put("DateLiteral",      Set.of(Id.LIT_DATE));
        rules.put("TimeOfDayLiteral", Set.of(Id.LIT_TIMEOFDAY));
        rules.put("TimeLiteral",      Set.of(Id.LIT_TIME));
        rules.put("TimeZoneLiteral",  Set.of(Id.LIT_TIMEZONE));
        rules.put("DurationLiteral",  Set.of(Id.LIT_DURATION));
        // the rest of the line after "TODO"
        rules.put("TodoFinish",       Set.of(Id.EOL_COMMENT));
        // a part of a file name: the parser reads any word, a keyword included, as a name in a path
        Set<Id> words = EnumSet.of(Id.IDENTIFIER);
        for (Id id : Id.values()) {
            if (id.TEXT != null && id.TEXT.matches("[a-z]+") && Id.valueByText(id.TEXT) == id) {
                words.add(id);
            }
        }
        rules.put("PathNamePart", words);
        TOKEN_RULES = Map.copyOf(rules);
    }

    /**
     * The token rules that also have alternatives made of several tokens: a string or binary
     * literal of a file's contents, and the parenthesized form of {@code TODO}.
     */
    static final Set<String> MIXED_RULES = Set.of("StringLiteral", "BinaryLiteral", "TodoFinish");

    private final TokenGrammar grammar;
    private final Earley       earley;
    private final int          unit;
    private final int          template;

    /**
     * The outcome of checking a source.
     *
     * @param parserError  the first error that the parser reports, if any
     * @param failures     where the grammar rejects the source, with what it expected there
     * @param pieces       how many pieces the recognizer read
     */
    record Outcome(Optional<String> parserError, List<String> failures, int pieces) {
        /**
         * @return true iff the parser and the grammar both accept the source
         */
        boolean accepted() {
            return parserError.isEmpty() && failures.isEmpty();
        }
    }
}
