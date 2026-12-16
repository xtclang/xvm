package org.xvm.compiler;

import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;

import org.xvm.compiler.ast.AstNode;
import org.xvm.compiler.ast.StatementBlock;
import org.xvm.compiler.ast.partial.IncompleteDeclarationStatement;
import org.xvm.compiler.ast.partial.IncompleteLocalDeclaration;
import org.xvm.compiler.ast.partial.IncompleteStatement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A missing name is a syntax slot, never a fabricated declaration or a type-completion query.
 */
public class ParserDeclarationNameTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            String §;                                     | String
            List<String> § = [];                          | List
            ecstasy.text.StringBuffer §;                  | StringBuffer
            void run(String §) {}                         | String
            void run(Int count, List<String> § = []) {}   | List
            construct(String §) {}                        | String
            class Item(String §) {}                       | String
            """)
    public void explicitNameSlotsRetainWrittenTypesAndFollowingDeclarations(String header, String type) {
        var parsed = parse("module Names { " + header + " Int later = 1; }");
        var slot = slots(parsed.tree()).findFirst().orElseThrow();
        assertEquals(type, slot.getDeclarationNameType().orElseThrow().getValueText());
        assertTrue(parsed.errors().hasError(Parser.INCOMPLETE_EXPRESSION));
        assertEquals(1, parsed.errors().getSeriousErrorCount(), header);
        assertTrue(parsed.tree().toDumpString().contains("later"));
        assertTrue(slot.getMemberName().isEmpty());
        assertTrue(slot.getReceiver().isEmpty());
        assertFalse(slot.isTypeCompletion());
        assertFalse(slot.isNameCompletion());
        assertEquals(parsed.cursor(), slot.getEndPosition());
        assertEquals(parsed.text(), parsed.source().toRawString());

        var copy = (StatementBlock) parsed.tree().clone();
        var copiedSlot = slots(copy).findFirst().orElseThrow();
        assertNotSame(slot, copiedSlot);
        assertNotSame(slot.getTarget(), copiedSlot.getTarget());
        assertSame(copiedSlot, copiedSlot.getTarget().getParent());
        assertEquals(slot.getDeclarationNameType(), copiedSlot.getDeclarationNameType());
        assertFalse(copiedSlot.isTypeCompletion());
        assertTrue(copiedSlot.getEndPosition() <= copiedSlot.getParent().getEndPosition());

        var ordinary = new ErrorList();
        var tree = PartialParse.parse(new Parser(new Source(parsed.text()), ordinary));
        assertTrue(ordinary.hasSeriousErrors());
        assertEquals(0, slots(tree).count());
        assertFalse(ordinary.hasError(Parser.INCOMPLETE_EXPRESSION));
    }

    @ParameterizedTest
    @ValueSource(strings = {"module Names { String §", "module Names { void run(String §",
            "module Names { class Item(String §"})
    public void eofSlotIncludesTrailingWhitespaceWithoutAcquiringANameOrEmission(String marked) {
        var parsed = parse(marked);
        var slot = slots(parsed.tree()).findFirst().orElseThrow();
        var copy = (StatementBlock) parsed.tree().clone();
        var copiedSlot = slots(copy).findFirst().orElseThrow();
        assertEquals(parsed.cursor(), slot.getEndPosition());
        assertTrue(copiedSlot.getEndPosition() <= copiedSlot.getParent().getEndPosition());
        assertTrue(nodes(copy).filter(IncompleteDeclarationStatement.class::isInstance)
                .map(IncompleteDeclarationStatement.class::cast)
                .allMatch(declaration -> declaration.getKind() != IncompleteDeclarationStatement.Kind.PROPERTY
                        || declaration.getNameToken().isEmpty()));
        assertThrows(IllegalStateException.class, () -> copiedSlot.getParent().generateCode(null, new ErrorList()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"String? § = Null;", "String[] § = [];", "immutable String §;",
            "void run((String | Int) §) {}", "void run(function String(Int)? §) {}",
            "class Item(Element?[] §) {}", "void run(@RO String §) {}"})
    public void wrappedTypesRemainIndependentSyntaxWithoutRegisteringDeclarations(String header) {
        var parsed = parse("module Names { " + header + " Int later = 1; }");
        var slot = slots(parsed.tree()).findFirst().orElseThrow(() ->
                new AssertionError(header + ": " + parsed.tree().toDumpString() + parsed.errors()));
        var copy = slots((StatementBlock) parsed.tree().clone()).findFirst().orElseThrow();
        assertTrue(slot.getDeclarationType().isPresent(), header);
        assertNotSame(slot.getTarget(), copy.getTarget());
        assertEquals(slot.getDeclarationType().orElseThrow().toString(),
                copy.getDeclarationType().orElseThrow().toString());
        assertTrue(slot.getReceiver().isEmpty());
        assertFalse(slot.isTypeCompletion());
        assertFalse(slot.isCall());
        assertTrue(parsed.tree().toDumpString().contains("later"));
        assertEquals(1, parsed.errors().getSeriousErrorCount(), header);
    }

    @ParameterizedTest
    @ValueSource(strings = {"val § = \"hello\";", "var § = new StringBuffer();"})
    public void missingInferredLocalsRetainInitializerAndIndependentChildren(String declaration) {
        var parsed = parse("module Names { void run() { " + declaration + " Int later = 1; } }");
        var slot = slots(parsed.tree()).findFirst().orElseThrow();
        var local = nodes(parsed.tree()).filter(IncompleteLocalDeclaration.class::isInstance)
                .map(IncompleteLocalDeclaration.class::cast).findFirst().orElseThrow();
        var copy = local.copyTree();
        assertNotSame(local.getInitializer(), copy.getInitializer());
        assertSame(copy, copy.getInitializer().getParent());
        assertTrue(parsed.tree().toDumpString().contains("later"));
        assertTrue(slot.getDeclarationType().isPresent());
        assertEquals(1, parsed.errors().getSeriousErrorCount());
        assertTrue(local.getEndPosition() > slot.getEndPosition());
    }

    @ParameterizedTest
    @ValueSource(strings = {"String§;", "String §already;", "List<§> value;", "List<String §;",
            "void run(String §already) {}", "void run() { String §; }",
            "void run(String value) { value §; }", "void run() { call(String §); }",
            "String text = \"String §\";", "String /* § */ value;"})
    public void nonNameContextsDoNotAcquireSlots(String header) {
        assertEquals(0, slots(parse("module Names { " + header + " }").tree()).count());
    }

    @Test
    public void slotsRespectErrorBudgetsCancellationAndSpeculation() {
        var source = new Source("module Names { String ; }");
        "module Names { String ".chars().forEach(_ -> source.next());
        long cursor = source.getPosition();
        source.reset();
        assertThrows(CompilerException.class, () -> PartialParse.parse(Parser.forPartialAnalysis(source.clone(), cursor,
                new ErrorList(ErrorList.FIRST_ERROR))));
        assertThrows(CompilerException.class, () -> PartialParse.parse(Parser.forPartialAnalysis(source.clone(), cursor,
                ErrorListener.cancellable(new ErrorList(), () -> true))));
        var errors = new ErrorList();
        var parser = Parser.forPartialAnalysis(source, cursor, errors);
        assertThrows(CompilerException.class, () -> {
            try (var _ = parser.attempt()) {
                parser.parseTypeCompositionStatement();
            }
        });
        assertFalse(errors.hasSeriousErrors());
        assertEquals(1, slots(PartialParse.parse(parser)).count());
    }

    private static Parsed parse(String marked) {
        var errors = new ErrorList();
        var parse  = PartialParse.of(marked, errors);
        return new Parsed(parse.tree(), parse.text(), parse.source(), parse.cursor(), errors);
    }

    private static Stream<AstNode> nodes(AstNode node) {
        return Stream.concat(Stream.of(node), StreamSupport.stream(node.children().spliterator(), false)
                .flatMap(ParserDeclarationNameTest::nodes));
    }

    private static Stream<IncompleteStatement> slots(AstNode root) {
        return nodes(root).filter(IncompleteStatement.class::isInstance).map(IncompleteStatement.class::cast)
                .filter(site -> site.getDeclarationType().isPresent());
    }

    /**
     * Retains the recovered tree, cursor and diagnostics together for declaration-name assertions.
     */
    private record Parsed(StatementBlock tree, String text, Source source, long cursor, ErrorList errors) {}
}
