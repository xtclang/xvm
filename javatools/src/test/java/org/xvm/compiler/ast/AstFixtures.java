package org.xvm.compiler.ast;

import java.util.List;

import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import org.xvm.compiler.Token;
import org.xvm.compiler.Token.Id;

/**
 * The small pieces the AST's tests build trees from, and the views they read them through: identifier tokens and
 * names, and a node's children, which these views take without adopting them, as {@link AstNode#childNodes()} does.
 */
public final class AstFixtures {
    private AstFixtures() {
    }

    /**
     * @return an identifier token for the name, from the start of its source
     */
    public static Token token(String name) {
        return new Token(0, name.length(), Id.IDENTIFIER, name);
    }

    /**
     * @return a one-character token of the kind, such as a parenthesis or a keyword's
     */
    public static Token token(Id id) {
        return new Token(0, 1, id);
    }

    /**
     * @return a name expression of an identifier token for the name
     */
    public static NameExpression name(String name) {
        return new NameExpression(token(name));
    }

    /**
     * @return the children of a view, as they are now
     */
    public static List<AstNode> snapshot(Iterable<AstNode> children) {
        return StreamSupport.stream(children.spliterator(), false).toList();
    }

    /**
     * @return the node and every node below it, without adopting any of them
     */
    public static Stream<AstNode> descendants(AstNode node) {
        return Stream.concat(Stream.of(node), StreamSupport.stream(node.childNodes().spliterator(), false)
                .flatMap(AstFixtures::descendants));
    }
}
