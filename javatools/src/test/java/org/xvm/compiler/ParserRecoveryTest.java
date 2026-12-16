package org.xvm.compiler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import java.util.concurrent.atomic.AtomicInteger;

import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;

import org.xvm.compiler.ast.AstNode;
import org.xvm.compiler.ast.InvocationExpression;
import org.xvm.compiler.ast.MethodDeclarationStatement;
import org.xvm.compiler.ast.NamedTypeExpression;
import org.xvm.compiler.ast.NewExpression;
import org.xvm.compiler.ast.PropertyDeclarationStatement;
import org.xvm.compiler.ast.Statement;
import org.xvm.compiler.ast.StatementBlock;
import org.xvm.compiler.ast.ThrowExpression;
import org.xvm.compiler.ast.TypeCompositionStatement;
import org.xvm.compiler.ast.VariableDeclarationStatement;
import org.xvm.compiler.ast.partial.IncompleteDeclarationStatement;
import org.xvm.compiler.ast.partial.IncompleteStatement;
import org.xvm.compiler.ast.partial.IncompleteTypeCompositionStatement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Recovery retains real syntax without validating or inventing a replacement expression. A § marks
 * the cursor of a partial analysis in the source it parses.
 */
public class ParserRecoveryTest {
    /**
     * Statements on the line after a cursor at its line's end, of which each test takes each.
     */
    private static final List<String> LATER_LINES = List.of("Int after = 1;", "if (after()) {}", "after();");

    @ParameterizedTest
    @ValueSource(strings = {" + 1", " < 1", " == 1", " ? 1 : 0", " ?: 1", " * 2"})
    public void selectedMembersBeforeOperatorsRetainBothOperandsAndFollowingStatements(String suffix) {
        var errors = new ErrorList();
        var parsed = PartialParse.of("module Recovery { void run(String text) { val value = text.si§ze" +
                suffix + "; Int after = 1; } }", errors);
        var sites  = nodes(parsed.tree(), IncompleteStatement.class).toList();
        assertEquals(1, sites.size());
        assertEquals("size", sites.getFirst().getMemberName().orElseThrow().getValueText());
        assertEquals(parsed.cursor(), sites.getFirst().getEndPosition());
        assertTrue(parsed.tree().toDumpString().contains("after"));
        assertOnlyIncomplete(errors);
        assertEquals(parsed.text(), parsed.source().toRawString());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            text.tr§()            | 0
            text.trim().tr§()     | 0
            text.ind§("a,b", 1)   | 2
            """)
    public void memberCursorsBeforeWrittenCallsRetainTheirArgumentsAndFollowingStatements(String expression,
                                                                                           int arguments) {
        var errors = new ErrorList();
        var parsed = PartialParse.of("module Recovery { void run(String text) { String value = " +
                expression + "; Int after = 1; } }", errors);
        assertNotNull(parsed.tree());
        assertTrue(parsed.tree().toDumpString().contains("after"));
        var call = nodes(parsed.tree(), IncompleteStatement.class).filter(IncompleteStatement::isCall)
                .findFirst().orElseThrow();
        assertEquals(arguments, call.getArguments().size());
        assertOnlyIncomplete(errors);
    }

    /**
     * @return each member cursor, with the member name it has written, if any, and each later line
     */
    static Stream<Arguments> memberCursorsAtLineEnds() {
        return withLaterLines(Stream.of(Arguments.of("text.§", null), Arguments.of("text.si§", "si"),
                Arguments.of("this.text.§", null)), LATER_LINES);
    }

    @ParameterizedTest
    @MethodSource("memberCursorsAtLineEnds")
    public void memberCursorsAtTheirLinesEndRetainTheStatementsOnLaterLines(String expression, String member,
                                                                            String next) {
        var errors = new ErrorList();
        var parsed = PartialParse.of("""
                module Recovery { String text; Boolean after() = True;
                    void run() {
                        %s
                        %s
                    }
                }""".formatted(expression, next), errors);
        var sites  = nodes(parsed.tree(), IncompleteStatement.class).toList();
        String label = errors.getErrors().toString();
        assertEquals(1, sites.size(), label);
        assertEquals(parsed.cursor(), sites.getFirst().getEndPosition(), label);
        if (member != null) {
            assertEquals(member, sites.getFirst().getMemberName().orElseThrow().getValueText(), label);
        }
        assertOnlyIncomplete(errors);
        assertEquals(parsed.text(), parsed.source().toRawString());
    }

    @Test
    public void aLineEndMemberCursorBeforeALaterLinesDotContinuesTheExpression() {
        var errors = new ErrorList();
        var parsed = PartialParse.of("""
                module Recovery { void run(String text) {
                        Int value = text.si§
                            .size;
                    }
                }""", errors);
        // the later line continues the access, so it does not end at the cursor
        assertTrue(nodes(parsed.tree(), IncompleteStatement.class).findAny().isEmpty());
        assertEquals(List.of(), errors.getErrors());
    }

    /**
     * @return each name or value cursor, with the prefix it has typed, and each later line
     */
    static Stream<Arguments> nameCursorsAtLineEnds() {
        return withLaterLines(Stream.of(Arguments.of("Sco§", "Sco"), Arguments.of("String value = te§", "te"),
                Arguments.of("String value = §", ""), Arguments.of("return te§", "te"), Arguments.of("§", "")),
                LATER_LINES);
    }

    @ParameterizedTest
    @MethodSource("nameCursorsAtLineEnds")
    public void namesAndValuesAtTheirLinesEndRetainTheStatementsOnLaterLines(String expression, String prefix,
                                                                             String next) {
        var errors = new ErrorList();
        var parsed = PartialParse.of("""
                module Recovery { String text; Boolean after() = True;
                    String run() {
                        %s
                        %s
                    }
                }""".formatted(expression, next), errors);
        var sites  = nodes(parsed.tree(), IncompleteStatement.class).toList();
        String label = errors.getErrors().toString();
        assertEquals(1, sites.size(), label);
        assertTrue(sites.getFirst().isNameCompletion(), label);
        assertEquals(parsed.cursor(), sites.getFirst().getEndPosition(), label);
        assertEquals(prefix, sites.getFirst().getCompletionPrefix(), label);
        // the next line's statement is retained as a statement of its own
        assertTrue(nodes(parsed.tree()).stream().anyMatch(node -> node instanceof Statement
                && Source.calculateLine(node.getStartPosition()) == 3), label);
        assertOnlyIncomplete(errors);
        assertEquals(parsed.text(), parsed.source().toRawString());
    }

    /**
     * @return each call, with the number of its written arguments, a typed prefix or named slot not
     *         among them, and each later line
     */
    static Stream<Arguments> callsAtLineEnds() {
        return withLaterLines(Stream.of(Arguments.of("after(§", 0), Arguments.of("work(1, §", 1),
                Arguments.of("work(fir§", 0), Arguments.of("work(1, text.si§", 2), Arguments.of("work(first = §", 0),
                Arguments.of("work(text.size()§", 1)), List.of("Int later = 1;", "if (after()) {}", "after();"));
    }

    /**
     * @return each case with each of the later lines added as its last argument
     */
    private static Stream<Arguments> withLaterLines(Stream<Arguments> cases, List<String> lines) {
        return cases.flatMap(arguments -> lines.stream().map(next -> {
            var all = new ArrayList<Object>(Arrays.asList(arguments.get()));
            all.add(next);
            return Arguments.of(all.toArray());
        }));
    }

    @ParameterizedTest
    @MethodSource("callsAtLineEnds")
    public void callArgumentsAtTheirLinesEndRetainTheStatementsOnLaterLines(String call, int arguments, String next) {
        var errors = new ErrorList();
        var parsed = PartialParse.of("""
                module Recovery { String text; Boolean after() = True;
                    Int work(Int first, Int second) = first;
                    void run() {
                        %s
                        %s
                    }
                }""".formatted(call, next), errors);
        String label = errors.getErrors().toString();
        var calls = nodes(parsed.tree(), IncompleteStatement.class).filter(IncompleteStatement::isCall).toList();
        assertEquals(1, calls.size(), label);
        assertEquals(parsed.cursor(), calls.getFirst().getEndPosition(), label);
        assertEquals(arguments, calls.getFirst().getArguments().size(), label);
        // the next line's statement is retained as a statement of its own
        assertTrue(nodes(parsed.tree()).stream().anyMatch(node -> node instanceof Statement
                && Source.calculateLine(node.getStartPosition()) == 4), label);
        assertOnlyIncomplete(errors);
        assertEquals(parsed.text(), parsed.source().toRawString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Int value = te§\n            .size;", "after(); // note§\n        Int later = 1;",
            "Int value = // note§\n            text.size;"})
    public void aLineEndCursorBeforeALaterLinesContinuationOrInACommentIsNoSite(String code) {
        var errors = new ErrorList();
        var parsed = PartialParse.of("""
                module Recovery { String text; Boolean after() = True;
                    void run() {
                        %s
                    }
                }""".formatted(code), errors);
        assertTrue(nodes(parsed.tree(), IncompleteStatement.class).findAny().isEmpty());
        assertEquals(List.of(), errors.getErrors());
    }

    @Test
    public void malformedStatementRetainsItsMethodAndFollowingDeclarations() {
        ErrorList errs = new ErrorList();
        StatementBlock tree = parse("""
                module Recovery {
                    void damaged() { console.; Int kept = 1; }
                    Int after = 2;
                }
                """, errs);
        assertTrue(errs.hasError(Parser.EXPECTED_TOKEN));
        assertEquals(List.of("Recovery", "damaged", "kept", "after"), names(tree));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "void run() {", "void run() { console."})
    public void missingBracesAndTrailingDotRetainCompletedHeadersAtActualSourceEnd(String suffix) {
        String text = "module Recovery {\n    " + suffix;
        ErrorList errs = new ErrorList();
        StatementBlock tree = parse(text, errs);
        assertTrue(errs.hasSeriousErrors());
        assertTrue(names(tree).contains("Recovery"));
        if (!suffix.isEmpty()) {
            assertTrue(names(tree).contains("run"));
        }
        assertEquals(1, Source.calculateLine(tree.getEndPosition()));
        assertEquals(4 + suffix.length(), Source.calculateOffset(tree.getEndPosition()));
        assertEquals(1, errs.getErrors().stream()
                .filter(err -> err.getCode().equals(Parser.UNEXPECTED_EOF)).count());
    }

    @Test
    public void malformedMemberDoesNotDiscardItsSiblings() {
        ErrorList errs = new ErrorList();
        StatementBlock tree = parse("""
                module Recovery {
                    Int before = 1;
                    Int broken = ;
                    Int after = 2;
                    class Nested { Int value = 3; }
                }
                """, errs);
        assertTrue(errs.hasSeriousErrors());
        assertEquals(List.of("Recovery", "before", "after", "Nested", "value"), names(tree));
    }

    @Test
    public void recoverySkipsBalancedBodiesAndAlwaysMakesProgress() {
        ErrorList errs = new ErrorList(ErrorList.UNLIMITED);
        StatementBlock tree = parse("""
                module Recovery {
                    void run() {
                        return ;
                        Int x = ;
                        if () { Int hidden = 1; }
                        Int kept = 2;
                    }
                    void after() {}
                }
                """, errs);
        assertTrue(errs.hasSeriousErrors());
        assertEquals(List.of("Recovery", "run", "kept", "after"), names(tree));
    }

    @Test
    public void aFailedSpeculationDoesNotRecoverOrPublishItsDiagnostics() {
        ErrorList errs = new ErrorList();
        Parser parser = new Parser(new Source("module Recovery { void run() { console.; } }"), errs);
        assertSpeculationFails(parser);
        assertFalse(errs.hasSeriousErrors());
        assertNotNull(PartialParse.parse(parser));
        assertTrue(errs.hasError(Parser.EXPECTED_TOKEN));
    }

    /**
     * An async argument list, "^(", closes with ")" as "(" does, so recovery skips it as a whole: a
     * malformed statement is dropped the same way whichever of the two it contains, and the throw
     * inside its arguments never becomes a statement of the method.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "Int broken = outer(f(), throw new Exception(););",
            "Int broken = outer(f^(), throw new Exception(););",
            "Int broken = f(1, throw new Exception(););",
            "Int broken = f^(1, throw new Exception(););",
            "(1, throw new Exception(););",
            "^(1, throw new Exception(););"})
    public void recoverySkipsAnAsyncArgumentListAsAWhole(String broken) {
        ErrorList errs = new ErrorList(ErrorList.UNLIMITED);
        StatementBlock tree = parse("module Recovery { void run() { " + broken + " Int kept = 1; } }", errs);
        assertTrue(errs.hasSeriousErrors());
        assertEquals(List.of("Recovery", "run", "kept"), names(tree));
        assertEquals(0, nodes(tree, ThrowExpression.class).count(), "the throw inside the skipped arguments");
    }

    /**
     * Only a call takes an async argument list; both parsers reject one anywhere else, where it
     * would mean nothing.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "class Child extends Base^(1) {}",
            "class Child incorporates Mix^(1) {}",
            "enum Color { Red^(1) }",
            "void run() { Object o = new Object^(); }"})
    public void onlyACallTakesAnAsyncArgumentList(String member) {
        String    text     = "module Recovery { " + member + " }";
        ErrorList ordinary = new ErrorList(ErrorList.UNLIMITED);
        ErrorList partial  = new ErrorList(ErrorList.UNLIMITED);
        parse(text, ordinary);
        PartialParse.parse(Parser.forPartialAnalysis(new Source(text), partial));
        assertTrue(ordinary.hasSeriousErrors(), "the ordinary parser");
        assertTrue(partial.hasSeriousErrors(), "the partial-analysis parser");
    }

    @Test
    public void aCallKeepsItsAsyncArgumentList() {
        String    text     = "module Recovery { void run() { f^(1); } }";
        ErrorList ordinary = new ErrorList(ErrorList.UNLIMITED);
        ErrorList partial  = new ErrorList(ErrorList.UNLIMITED);
        for (StatementBlock tree : List.of(parse(text, ordinary),
                PartialParse.parse(Parser.forPartialAnalysis(new Source(text), partial)))) {
            InvocationExpression call = nodes(tree, InvocationExpression.class).findFirst().orElseThrow();
            assertTrue(call.isAsync());
        }
        assertFalse(ordinary.hasSeriousErrors(), ordinary.getErrors()::toString);
        assertFalse(partial.hasSeriousErrors(), partial.getErrors()::toString);
    }

    @Test
    public void recoveryHonorsTheErrorBudget() {
        ErrorList errs = new ErrorList(ErrorList.FIRST_ERROR);
        assertThrows(CompilerException.class, () -> parse(
                "module Recovery { Int broken = ; Int alsoBroken = ; }", errs));
        assertEquals(1, errs.getSeriousErrorCount());
    }

    @Test
    public void validClosingBracesDoNotIncludeTrailingCommentsInTheirRanges() {
        ErrorList errs = new ErrorList();
        String text = "module Recovery { void run() {} }\n// trailing café 😀";
        StatementBlock tree = parse(text, errs);
        assertFalse(errs.hasSeriousErrors());
        assertEquals(0, Source.calculateLine(tree.getEndPosition()));
        assertEquals(text.indexOf('\n'), Source.calculateOffset(tree.getEndPosition()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"", "\"café 😀", "$\"", "$\"unfinished"})
    public void unterminatedStringsFinishAfterOneDiagnosticEvenWithoutAnAbortBudget(String text) {
        ErrorList errs = new ErrorList(ErrorList.UNLIMITED);
        AtomicInteger reports = new AtomicInteger();
        Lexer lexer = new Lexer(new Source(text), ErrorListener.collecting(error -> {
            // Fail on a repeat instead of leaving an infinite lexer running after a timeout.
            assertEquals(1, reports.incrementAndGet());
            errs.log(error);
        }));
        Token token = lexer.next();
        assertFalse(lexer.hasNext());
        assertEquals(text.length(), Source.calculateOffset(token.getEndPosition()));
        assertTrue(errs.hasError(Lexer.STRING_NO_TERM));
        assertEquals(1, reports.get());
    }

    @Test
    public void partialParsingIsOptInAndClonesOwnTheirIncompleteChildren() {
        String text = "module Recovery { void run() { console.print(1, ";
        StatementBlock ordinary = parse(text, new ErrorList());
        assertTrue(nodes(ordinary, IncompleteStatement.class).findAny().isEmpty());

        ErrorList errs = new ErrorList();
        StatementBlock partial = PartialParse.parse(Parser.forPartialAnalysis(new Source(text), errs));
        assertEquals(List.of(Parser.UNEXPECTED_EOF), errs.getErrors().stream().map(ErrorListener.ErrorInfo::getCode).toList());
        IncompleteStatement site = nodes(partial, IncompleteStatement.class).findFirst().orElseThrow();
        IncompleteStatement clone = (IncompleteStatement) site.clone();
        assertNotSame(site.getTarget(), clone.getTarget());
        assertNotSame(site.getReceiver().orElseThrow(), clone.getReceiver().orElseThrow());
        assertNotSame(site.getArguments().getFirst(), clone.getArguments().getFirst());
        assertEquals(site.getEndPosition(), clone.getEndPosition());
        assertEquals(site.getSeparators(), clone.getSeparators());
        assertFalse(clone.getReceiver().orElseThrow().isValidated());
    }

    @Test
    public void partialParserSpeculationCannotPublishAnIncompleteSite() {
        ErrorList errs = new ErrorList();
        Parser parser = Parser.forPartialAnalysis(new Source("module Recovery { void run() { console."), errs);
        assertSpeculationFails(parser);
        assertFalse(errs.hasSeriousErrors());
        assertEquals(1, nodes(PartialParse.parse(parser), IncompleteStatement.class).count());
    }

    @ParameterizedTest
    @ValueSource(strings = {"((value.si", "work((value.si", "values[value.si", "(1, value.si",
            "Tuple<Int,Int>:(1, value.si", "[value.si", "[1=value.si", "Map<Int,Int>:[1=value.si"})
    public void missingCursorDelimitersRetainOriginalRangesAndFollowingDeclarations(String expression) {
        String prefix = "module Recovery { Int run(String value) { return " + expression;
        ErrorList errs = new ErrorList();
        var parsed = PartialParse.of(prefix + "§; } Int later = 42; }", errs);
        StatementBlock tree = parsed.tree();
        assertTrue(names(tree).containsAll(List.of("Recovery", "run", "later")));
        assertOnlyIncomplete(errs);
        IncompleteStatement site = nodes(tree, IncompleteStatement.class).filter(node -> !node.isCall())
                .findFirst().orElseThrow();
        assertEquals(parsed.cursor(), site.getEndPosition());
        assertEquals(prefix.length() - 2, Source.calculateOffset(
                site.getMemberName().orElseThrow().getStartPosition()));
        assertEquals(parsed.text(), parsed.source().toRawString());

        ErrorList ordinary = new ErrorList();
        assertTrue(nodes(parse(parsed.text(), ordinary), IncompleteStatement.class).findAny().isEmpty());
        assertTrue(ordinary.hasSeriousErrors());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            work(1, te                          | ''
            work(first=1, second=te             | second
            new Box<String>(1, te               | ''
            new Box<String>(first=1, second=te  | second
            outer.new Child(1, te               | ''
            box.new(1, te                       | ''
            new @Tagged Box(1, te               | ''
            """)
    public void argumentPrefixesRetainCallSyntaxAndCloneOwnership(String call, String pending) {
        String prefix = "module Recovery { void run() { " + call;
        ErrorList errs = new ErrorList();
        var parsed = PartialParse.of(prefix + "§); } Int later = 42; }", errs);
        StatementBlock tree = parsed.tree();
        var sites = nodes(tree, IncompleteStatement.class).toList();
        assertEquals(1, sites.size());
        var site = sites.getFirst();
        assertTrue(site.isCall());
        assertEquals(1, site.getArguments().size());
        assertEquals(1, site.getSeparators().size());
        assertEquals("te", site.getArgPrefix().orElseThrow().getValueText());
        assertEquals(prefix.length() - 2, Source.calculateOffset(
                site.getArgPrefix().orElseThrow().getStartPosition()));
        assertEquals(pending, site.getPendingArgumentName().map(Token::getValueText).orElse(""));
        var clone = (IncompleteStatement) site.clone();
        assertNotSame(site.getTarget(), clone.getTarget());
        assertNotSame(site.getArguments().getFirst(), clone.getArguments().getFirst());
        assertEquals(site.getArgPrefix(), clone.getArgPrefix());
        assertEquals(site.getPendingArgumentName(), clone.getPendingArgumentName());
        assertTrue(names(tree).contains("later"));
        assertEquals(parsed.text(), parsed.source().toRawString());
        assertOnlyIncomplete(errs);
        ErrorList ordinary = new ErrorList();
        assertTrue(nodes(parse(parsed.text(), ordinary), IncompleteStatement.class).findAny().isEmpty());
        assertFalse(ordinary.hasSeriousErrors());
    }

    @Test
    public void arrayDimensionsRemainOwnedSyntaxBeforeTrailingArguments() {
        var tree = PartialParse.of("module Recovery { void run() { new String[2](te§); } }", new ErrorList()).tree();
        var site = nodes(tree, IncompleteStatement.class).findFirst().orElseThrow();
        assertEquals(1, site.getLeadingArguments().size());
        assertTrue(site.getArguments().isEmpty());
        assertTrue(site.getSeparators().isEmpty());
        var clone = (IncompleteStatement) site.clone();
        assertNotSame(site.getLeadingArguments().getFirst(), clone.getLeadingArguments().getFirst());
        assertEquals("2", site.getLeadingArguments().getFirst().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"]", "", "](\"x\")"})
    public void dimensionCursorRetainsItsOwnerWithoutDuplicatingLookaheadDiagnostics(String suffix) {
        var reported = new ArrayList<String>();
        var parsed = PartialParse.of("module Recovery { void run(Int number) { new String[nu§" + suffix +
                "; } Int later = 1; }", ErrorListener.collecting(error -> reported.add(error.getCode())));
        var sites = nodes(parsed.tree(), IncompleteStatement.class).toList();
        assertEquals(List.of(Parser.INCOMPLETE_EXPRESSION), reported);
        assertEquals(1, sites.size());
        var site = sites.getFirst();
        assertTrue(site.isCall());
        assertEquals(Token.Id.L_SQUARE, site.getOperator().getId());
        assertInstanceOf(NewExpression.class, site.getTarget());
        assertTrue(site.getLeadingArguments().isEmpty());
        assertEquals("nu", site.getArgPrefix().orElseThrow().getValueText());
        assertEquals(parsed.cursor(), site.getEndPosition());
        var clone = (IncompleteStatement) site.clone();
        assertNotSame(site.getTarget(), clone.getTarget());
        assertEquals(site.getArgPrefix(), clone.getArgPrefix());
        assertTrue(names(parsed.tree()).contains("later"));
        assertEquals(parsed.text(), parsed.source().toRawString());
    }

    @Test
    public void missingDelimiterRecoveryHonorsBudgetsCancellationAndSpeculation() {
        String prefix = "module Recovery { Int run(String value) { return ((value.";
        String text = prefix + "; } }";
        Source source = new Source(prefix);
        prefix.chars().forEach(_ -> source.next());
        long cursor = source.getPosition();
        ErrorList budget = new ErrorList(ErrorList.FIRST_ERROR);
        assertThrows(CompilerException.class, () ->
                PartialParse.parse(Parser.forPartialAnalysis(new Source(text), cursor, budget)));
        assertEquals(1, budget.getSeriousErrorCount());

        ErrorListener canceled = ErrorListener.cancellable(new ErrorList(), () -> true);
        assertThrows(CompilerException.class, () ->
                PartialParse.parse(Parser.forPartialAnalysis(new Source(text), cursor, canceled)));

        ErrorList errs = new ErrorList();
        Parser parser = Parser.forPartialAnalysis(new Source(text), cursor, errs);
        assertSpeculationFails(parser);
        assertFalse(errs.hasSeriousErrors());
        assertEquals(1, nodes(PartialParse.parse(parser), IncompleteStatement.class).count());
    }

    @ParameterizedTest
    @ValueSource(strings = {"void damaged(Int)", "void damaged(Int value", "void damaged("})
    public void malformedHeadersRetainWrittenNamesButDoNotExposeTheirBodiesAsMembers(String header) {
        var errs = new ErrorList();
        var tree = parse("module Recovery { " + header + " { Int hidden=1; } Int later=2; }", errs);
        assertTrue(errs.hasSeriousErrors());
        var declaration = nodes(tree, IncompleteDeclarationStatement.class).findFirst().orElseThrow();
        assertEquals("damaged", declaration.getNameToken().orElseThrow().getValueText());
        assertEquals(IncompleteDeclarationStatement.Kind.METHOD, declaration.getKind());
        assertEquals(List.of("Recovery", "later"), names(tree));
        assertFalse(declaration.children().hasNext());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            void damaged(Str§ value) {}               | true
            void damaged(§) {}                        | true
            void damaged(Int first, §) {}             | true
            Str§ property;                            | true
            Str§ damaged() {}                         | true
            Str§;                                     | false
            void damaged(ecstasy.text.Str§ value) {}  | true
            ecstasy.text.Str§ property;               | true
            ecstasy.text.Str§ damaged() {}            | true
            """)
    public void declarationTypeCursorIsOwnedSyntaxWithOneDiagnosticAndIndependentClones(String header, boolean named) {
        var reports = new ArrayList<String>();
        var parsed = PartialParse.of("module Recovery { " + header + " Int later=1; }",
                ErrorListener.collecting(error -> reports.add(error.getCode())));
        assertEquals(List.of(Parser.INCOMPLETE_EXPRESSION), reports, header);
        var declaration = nodes(parsed.tree(), IncompleteDeclarationStatement.class).findFirst().orElseThrow();
        var site = assertInstanceOf(IncompleteStatement.class, declaration.children().next());
        assertEquals(parsed.cursor(), site.getEndPosition());
        var clone = declaration.copyTree();
        var clonedSite = assertInstanceOf(IncompleteStatement.class, clone.children().next());
        assertNotSame(site, clonedSite);
        assertNotSame(site.getTarget(), clonedSite.getTarget());
        assertSame(clone, clonedSite.getParent());
        assertSame(clonedSite, clonedSite.getTarget().getParent());
        assertTrue(clonedSite.isTypeCompletion());
        assertEquals(declaration.getNameToken(), clone.getNameToken());
        assertEquals(named, declaration.getNameToken().isPresent());
        assertTrue(names(parsed.tree()).contains("later"));
        assertEquals(parsed.text(), parsed.source().toRawString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"void damaged(Li§st<String> value) {}", "void damaged(Map<Int, Li§st<String>> value) {}"})
    public void genericBaseCursorKeepsWrittenArgumentsWithIndependentCloning(String header) {
        var parsed = PartialParse.of("module Recovery { " + header + " Int later=1; }", new ErrorList());
        var tree = (StatementBlock) parsed.tree().clone();
        var site = nodes(tree, IncompleteStatement.class).findFirst().orElseThrow();
        var type = assertInstanceOf(NamedTypeExpression.class, site.getTarget());
        assertEquals("List", type.getName());
        assertEquals(1, type.getParamTypes().size());
        assertEquals("Li", site.getCompletionPrefix());
        var copy = (IncompleteStatement) site.clone();
        var copied = assertInstanceOf(NamedTypeExpression.class, copy.getTarget());
        assertNotSame(type.getParamTypes().getFirst(), copied.getParamTypes().getFirst());
        assertSame(copied, copied.getParamTypes().getFirst().getParent());
        assertEquals(parsed.text(), parsed.source().toRawString());
        assertTrue(names(tree).contains("later"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"void damaged(ecstasy.text.§ value) {}", "void damaged(ecstasy.te§xt.String value) {}",
            "void damaged(Int | § value) {}", "void damaged(List<(Int | §)> value) {}",
            "(Int, Str§) damaged() {}", "(Int count, Str§ text) damaged() {}",
            "<T> (T first, Str§ second,) damaged(T value) {}",
            "<T> void damaged(Str§ value) {}", "<T> Str§ damaged(T value) {}",
            "<T extends Str§> void damaged(T value) {}"})
    public void headerSlotsAndGenericDeclarationsHaveOneOwnedCursor(String header) {
        var reports = new ArrayList<String>();
        var parsed = PartialParse.of("module Recovery { " + header + " Int later=1; }",
                ErrorListener.collecting(error -> reports.add(error.getCode())));
        assertEquals(List.of(Parser.INCOMPLETE_EXPRESSION), reports, header);
        var copy = (StatementBlock) parsed.tree().clone();
        var original = nodes(parsed.tree(), IncompleteStatement.class).findFirst().orElseThrow();
        var site = nodes(copy, IncompleteStatement.class).findFirst().orElseThrow();
        assertNotSame(original.getTarget(), site.getTarget());
        assertSame(site, site.getTarget().getParent());
        assertTrue(site.isTypeCompletion());
        assertEquals(List.of("Recovery", "later"), names(copy));
        assertEquals(parsed.text(), parsed.source().toRawString());
        var ordinary = new ErrorList();
        parse(parsed.text(), ordinary);
        assertFalse(ordinary.getErrors().stream().anyMatch(error -> error.getCode().equals(Parser.INCOMPLETE_EXPRESSION)));
    }

    /**
     * @return each compound header, and whether it misses a closing delimiter, so that it does not
     *         parse without its cursor either
     */
    static Stream<Arguments> compoundHeaders() {
        return Stream.of(
                Arguments.of("void damaged(Map<Int, List<Str§>> value) {}", false),
                Arguments.of("void damaged(Map<Str§, Int> value) {}", false),
                Arguments.of("void damaged(List<(Int | Str§)> value) {}", false),
                Arguments.of("void damaged(List<ecstasy.text.Str§> value) {}", false),
                Arguments.of("List<Str§> property;", false),
                Arguments.of("List<Str§> damaged() {}", false),
                Arguments.of("void damaged(List<Str§ value) {}", true),
                Arguments.of("void damaged(Map<Int, List<Str§ value) {}", true),
                Arguments.of("void damaged(List<(Int | Str§ value) {}", true),
                Arguments.of("void damaged(function Str§(Int) value) {}", false),
                Arguments.of("void damaged(function void(Str§) value) {}", false),
                Arguments.of("void damaged(function (Int, Str§)(Int) value) {}", false),
                Arguments.of("void damaged(Function<<Str§>, <Int>> value) {}", false),
                Arguments.of("void damaged(function void(List<Str§>) value) {}", false),
                Arguments.of("void damaged(function void(Str§ value) {}", true),
                Arguments.of("void damaged(Function<<Str§ value) {}", true));
    }

    @ParameterizedTest
    @MethodSource("compoundHeaders")
    public void compoundHeadersRetainOnlyTheSelectedLeafWithIndependentOwnership(String header, boolean unclosed) {
        var reports = new ArrayList<String>();
        var parsed = PartialParse.of("module Recovery { " + header + " Int later=1; }",
                ErrorListener.collecting(error -> reports.add(error.getCode())));
        assertEquals(List.of(Parser.INCOMPLETE_EXPRESSION), reports, header);
        var declaration = nodes(parsed.tree(), IncompleteDeclarationStatement.class).findFirst().orElseThrow();
        var site = assertInstanceOf(IncompleteStatement.class, declaration.children().next());
        assertFalse(site.getTarget().children().hasNext());
        assertEquals(parsed.cursor(), site.getTarget().getEndPosition());
        var clone = declaration.copyTree();
        var clonedSite = assertInstanceOf(IncompleteStatement.class, clone.children().next());
        assertTrue(clonedSite.isTypeCompletion(), header);
        assertSame(clone, clonedSite.getParent());
        assertNotSame(site.getTarget(), clonedSite.getTarget());
        assertSame(clonedSite, clonedSite.getTarget().getParent());
        assertEquals(List.of("Recovery", "later"), names(parsed.tree()));
        assertEquals(parsed.text(), parsed.source().toRawString());
        var ordinary = new ErrorList();
        parse(parsed.text(), ordinary);
        assertFalse(ordinary.getErrors().stream().anyMatch(error -> error.getCode().equals(Parser.INCOMPLETE_EXPRESSION)));
        assertEquals(unclosed, ordinary.hasSeriousErrors(), header);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            List<§>                    | ''  | ''
            Map<§, Int>                | ''  | ''
            Map<Int, §>                | ''  | ''
            Str§ing                    | Str | String
            Owner<String>.Ite§m        | Ite | Item
            Owner<List<String>>.Ite§m  | Ite | Item
            """)
    public void genericHeaderCursorsKeepWholeTokensAndIndependentQualifierChildren(String type, String prefix,
                                                                                    String token) {
        var reports = new ArrayList<String>();
        var parsed = PartialParse.of("module Recovery { void damaged(" + type + " value) {} Int later=1; }",
                ErrorListener.collecting(error -> reports.add(error.getCode())));
        assertEquals(List.of(Parser.INCOMPLETE_EXPRESSION), reports, type);
        // Cloning adopts the raw parser children, providing their normal source ancestry.
        var tree = (StatementBlock) parsed.tree().clone();
        var site = nodes(tree, IncompleteStatement.class).findFirst().orElseThrow();
        assertEquals(prefix, site.getCompletionPrefix());
        assertEquals(token, site.getMemberName().orElseThrow().getValueText());
        var clone = (IncompleteStatement) site.clone();
        assertEquals(site.getCompletionPrefix(), clone.getCompletionPrefix());
        var originalNodes = nodes(site);
        var clonedNodes = nodes(clone);
        assertEquals(originalNodes.size(), clonedNodes.size());
        IntStream.range(0, originalNodes.size())
                .forEach(i -> assertNotSame(originalNodes.get(i), clonedNodes.get(i)));
        assertSame(clone, clone.getTarget().getParent());
        assertEquals(List.of("Recovery", "later"), names(tree));
        assertEquals(parsed.text(), parsed.source().toRawString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"class Damaged extends Ba§", "interface Damaged extends Ba§",
            "class Damaged implements List<Str§>", "class Damaged implements List<Str§",
            "mixin Damaged into Ba§", "class Damaged extends §"})
    public void typeHeadersKeepTheirBodyAndCloneTheirCursorIndependently(String header) {
        var reports = new ArrayList<String>();
        var parsed = PartialParse.of("module Recovery { " + header + " { Int inside=1; } Int later=2; }",
                ErrorListener.collecting(error -> reports.add(error.getCode())));
        assertEquals(List.of(Parser.INCOMPLETE_EXPRESSION), reports, header);
        var declaration = nodes(parsed.tree(), IncompleteTypeCompositionStatement.class).findFirst().orElseThrow();
        var clone = declaration.copyTree();
        var site = nodes(declaration, IncompleteStatement.class).findFirst().orElseThrow();
        var clonedSite = nodes(clone, IncompleteStatement.class).findFirst().orElseThrow();
        assertNotSame(site, clonedSite);
        assertSame(clone, clonedSite.getParent());
        assertTrue(clonedSite.isTypeCompletion());
        var cursorChildren = declaration.children();
        var body = assertInstanceOf(StatementBlock.class, cursorChildren.next());
        var clonedBody = assertInstanceOf(StatementBlock.class, clone.children().next());
        assertNotSame(body, clonedBody);
        assertNotSame(body.children().next(), clonedBody.children().next());
        assertSame(clone, clonedBody.getParent());
        assertSame(site, cursorChildren.next());
        assertThrows(UnsupportedOperationException.class, cursorChildren::remove);
        assertEquals(parsed.cursor(), clonedSite.getEndPosition());
        assertEquals(List.of("Recovery", "Damaged", "inside", "later"), names(parsed.tree()));
        assertEquals(List.of("Damaged", "inside"), names(clone));
        assertEquals(parsed.text(), parsed.source().toRawString());
    }

    @Test
    public void malformedTypeHeadersRetainStructureAndHonorStopping() {
        String text = "module Recovery { class Damaged extends { Int inside=1; } Int later=2; }";
        var errors = new ErrorList();
        assertEquals(List.of("Recovery", "Damaged", "inside", "later"), names(parse(text, errors)));
        assertTrue(errors.hasSeriousErrors());
        assertThrows(CompilerException.class, () -> parse(text, new ErrorList(ErrorList.FIRST_ERROR)));
        assertThrows(CompilerException.class, () -> PartialParse.parse(new Parser(new Source(text),
                ErrorListener.cancellable(new ErrorList(), () -> true))));
        var strict = new Parser(new Source("class Damaged extends { Int inside=1; }"), new ErrorList());
        assertSpeculationFails(strict);
    }

    @Test
    public void declarationRecoveryHonorsBudgetsCancellationAndSpeculation() {
        String text = "module Recovery { void damaged(Int) {} Int later=1; }";
        var budget = new ErrorList(ErrorList.FIRST_ERROR);
        assertThrows(CompilerException.class, () -> parse(text, budget));
        assertEquals(1, budget.getSeriousErrorCount());
        assertThrows(CompilerException.class, () -> PartialParse.parse(new Parser(new Source(text),
                ErrorListener.cancellable(new ErrorList(), () -> true))));
        var errs = new ErrorList();
        var parser = new Parser(new Source(text), errs);
        assertSpeculationFails(parser);
        assertFalse(errs.hasSeriousErrors());
        assertEquals(1, nodes(PartialParse.parse(parser), IncompleteDeclarationStatement.class).count());

        String largeBody = "module Recovery { void damaged(Int) { " + "Int hidden=1; ".repeat(1000) + "} }";
        Source source = new Source(largeBody);
        assertThrows(CompilerException.class, () -> PartialParse.parse(new Parser(source, ErrorListener.cancellable(
                new ErrorList(), () -> Source.calculateOffset(source.getPosition()) > 200))));
        assertTrue(Source.calculateOffset(source.getPosition()) < 300, "Cancellation must stop inside the skipped body");
    }

    /**
     * @return the node and every node below it, through the cursor of {@link AstNode#children()},
     *         which adopts them, as a compilation does
     */
    private static List<AstNode> nodes(AstNode root) {
        var nodes = new ArrayList<AstNode>(List.of(root));
        for (int i = 0; i < nodes.size(); ++i) {
            nodes.get(i).children().forEachRemaining(nodes::add);
        }
        return nodes;
    }

    /**
     * @return the nodes of the type, in the order of {@link #nodes(AstNode)}
     */
    private static <T> Stream<T> nodes(AstNode root, Class<T> type) {
        return nodes(root).stream().filter(type::isInstance).map(type::cast);
    }

    private StatementBlock parse(String text, ErrorList errs) {
        return PartialParse.parse(new Parser(new Source(text, "Recovery.x"), errs));
    }

    /**
     * Assert that every diagnostic is a cursor's incomplete expression; none at all passes too.
     */
    private static void assertOnlyIncomplete(ErrorList errors) {
        assertEquals(List.of(), errors.getErrors().stream().map(ErrorListener.ErrorInfo::getCode)
                .filter(code -> !code.equals(Parser.INCOMPLETE_EXPRESSION)).toList(), errors.getErrors()::toString);
    }

    /**
     * Assert that a type composition parsed inside an attempt fails, as a guess that cannot recover
     * does.
     */
    private static void assertSpeculationFails(Parser parser) {
        assertThrows(CompilerException.class, () -> {
            try (Parser.Attempt _ = parser.attempt()) {
                parser.parseTypeCompositionStatement();
            }
        });
    }

    private List<String> names(AstNode node) {
        var names = new ArrayList<String>();
        switch (node) {
        case TypeCompositionStatement type -> names.add(type.getName());
        case MethodDeclarationStatement method -> names.add(method.getName());
        case PropertyDeclarationStatement property -> names.add(property.getName());
        case VariableDeclarationStatement variable -> names.add(variable.getNameToken().getValueText());
        default -> {}
        }
        node.children().forEachRemaining(child -> names.addAll(names(child)));
        return names;
    }
}
