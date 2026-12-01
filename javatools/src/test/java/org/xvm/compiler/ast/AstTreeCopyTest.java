package org.xvm.compiler.ast;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import org.xvm.compiler.Compiler.Stage;
import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;
import org.xvm.compiler.Token.Id;
import org.xvm.compiler.ast.partial.IncompleteDeclarationStatement;
import org.xvm.compiler.ast.partial.IncompleteExpression;
import org.xvm.compiler.ast.partial.IncompleteLocalDeclaration;
import org.xvm.compiler.ast.partial.IncompleteStatement;
import org.xvm.compiler.ast.partial.IncompleteTypeCompositionStatement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import static org.xvm.compiler.ast.AstFixtures.name;
import static org.xvm.compiler.ast.AstFixtures.token;

/**
 * Tree copying preserves syntax ownership through both new and compatibility entry points, for
 * ordinary trees and for those with nodes of incomplete source.
 */
class AstTreeCopyTest {
    /**
     * An ordinary tree, with no node of incomplete source in it, copies with its metadata, and its
     * copy owns copies of its children while the original keeps its own.
     */
    @Test
    void ordinaryCopiesKeepMetadataAndOwnTheirChildren() {
        var name = name("value");
        var original = new StatementBlock(List.of(new ExpressionStatement(name)));
        original.introduceParentage();
        original.setStage(Stage.Registered);

        for (StatementBlock copy : List.of(original.copyTree(), (StatementBlock) original.clone())) {
            assertTreeCopy(original, copy, null);
            var copiedStatement = assertInstanceOf(ExpressionStatement.class, copy.getStatements().getFirst());
            assertEquals(name.toString(), copiedStatement.getExpression().toString());
        }
    }

    @ParameterizedTest
    @MethodSource("recoveryNodes")
    void recoveryCopiesPreserveMetadataAndOwnChildrenInsideOrdinaryTrees(AstNode original) {
        var statement = original instanceof Statement node ? node
                : new ExpressionStatement((Expression) original);
        var parent = new StatementBlock(List.of(statement));
        parent.introduceParentage();
        original.setStage(Stage.Registered);

        for (var copy : List.of(original.copyTree(), original.clone())) {
            assertTreeCopy(original, copy, original.getParent());
            assertEquals(original.toDumpString(), copy.toDumpString());
        }
        // An ordinary node must dispatch to constructor copies for its recovery descendants.
        for (StatementBlock copy : List.of(parent.copyTree(), (StatementBlock) parent.clone())) {
            assertTreeCopy(parent, copy, null);
        }
    }

    @Test
    void callCopiesRetainCursorTokensAndKeepArgumentEditsIndependent() {
        var original = IncompleteStatement.forArgumentPrefix(name("call"), token(Id.L_PAREN),
                List.of(name("argument")), List.of(token(Id.COMMA)), 20, token("label"), token("prefix"));
        ((AstNode) original).introduceParentage();
        for (IncompleteStatement copy : List.of(original.copyTree(), (IncompleteStatement) original.clone())) {
            assertSame(original.getOperator(), copy.getOperator());
            assertEquals(original.getSeparators(), copy.getSeparators());
            assertEquals(original.getPendingArgumentName(), copy.getPendingArgumentName());
            assertEquals(original.getArgumentPrefix(), copy.getArgumentPrefix());
            var replacement = name("replacement");
            copy.replaceChild(copy.getArguments().getFirst(), replacement);
            assertSame(copy, replacement.getParent());
            assertSame(replacement, copy.getArguments().getFirst());
            assertEquals("argument", original.getArguments().getFirst().toString());
        }
    }

    @ParameterizedTest
    @MethodSource("recoveryHeaders")
    void copiedRecoveryHeadersKeepTheirChildListsImmutable(AstNode original) {
        for (var copy : List.of(original.copyTree(), original.clone())) {
            for (String field : List.of("cursors", "formals")) {
                var children = (List<?>) copy.getDumpChildren().get(field);
                assertThrows(UnsupportedOperationException.class, children::clear);
            }
        }
    }

    /**
     * @return a node of each kind of incomplete source, named by its class
     */
    static Stream<Named<AstNode>> recoveryNodes() {
        return Stream.of(site(), new IncompleteExpression(site()),
                new IncompleteLocalDeclaration(site(), name("initializer"), 30),
                new IncompleteDeclarationStatement(IncompleteDeclarationStatement.Kind.METHOD,
                        token("method"), 0, 30, List.of(site()), List.of(parameter("arg"))),
                new IncompleteTypeCompositionStatement(new Source("module Copy {}"), token(Id.MODULE),
                        token("Copy"), null, new StatementBlock(List.of(site())), 0, 30,
                        List.of(site()), List.of(parameter("typeArg"))))
                .map(node -> Named.of(node.getClass().getSimpleName(), node));
    }

    /**
     * @return the incomplete headers among {@link #recoveryNodes()}, which have lists of cursors
     *         and formals
     */
    static Stream<Named<AstNode>> recoveryHeaders() {
        return recoveryNodes().filter(node -> node.getPayload() instanceof IncompleteDeclarationStatement
                || node.getPayload() instanceof IncompleteTypeCompositionStatement);
    }

    private static void assertTreeCopy(AstNode original, AstNode copy, AstNode parent) {
        assertNotSame(original, copy);
        assertEquals(original.getClass(), copy.getClass());
        assertEquals(original.getStartPosition(), copy.getStartPosition());
        assertEquals(original.getEndPosition(), copy.getEndPosition());
        assertEquals(original.getStage(), copy.getStage());
        assertSame(parent, copy.getParent());
        var originalChildren = childrenWithoutAdoption(original);
        var copiedChildren = childrenWithoutAdoption(copy);
        assertEquals(originalChildren.size(), copiedChildren.size());
        for (int index = 0; index < originalChildren.size(); ++index) {
            assertSame(original, originalChildren.get(index).getParent());
            assertTreeCopy(originalChildren.get(index), copiedChildren.get(index), copy);
        }
    }

    private static List<AstNode> childrenWithoutAdoption(AstNode node) {
        // The normal child iterator adopts nodes; using it would hide broken copy parentage.
        return node.getDumpChildren().values().stream().flatMap(value -> switch (value) {
            case AstNode child -> Stream.of(child);
            case List<?> children -> children.stream().map(AstNode.class::cast);
            case null, default -> Stream.empty();
        }).toList();
    }

    private static IncompleteStatement site() {
        return new IncompleteStatement(token("prefix"), 20, Parser.INCOMPLETE_EXPRESSION);
    }

    private static Parameter parameter(String name) {
        var type = new NamedTypeExpression(null, List.of(token("String")), null, null, null, 6);
        return new Parameter(type, token(name));
    }
}
