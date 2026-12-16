package org.xvm.compiler.ast.partial;

import java.util.ArrayList;
import java.util.List;

import org.xvm.compiler.ast.AstNode;
import org.xvm.compiler.ast.Expression;
import org.xvm.compiler.ast.LabeledExpression;
import org.xvm.compiler.ast.NonBindingExpression;
import org.xvm.compiler.ast.PartialAst;
import org.xvm.compiler.ast.partial.PartialSyntax.ArgumentCursor;

/**
 * Builds disposable argument lists for incomplete-call candidate fitting. The ordinary compiler
 * bridge supplies lexical parentage without installing proposals into the retained source tree.
 */
final class PartialArgument {
    private PartialArgument() {}

    /**
     * Candidate enumeration uses the compiler's ordinary unbound-parameter marker, never a type.
     */
    static List<Expression> unbound(IncompleteStatement call, ArgumentCursor argument) {
        var written = call.getArguments().get(argument.index());
        Expression hole = new NonBindingExpression(written.getStartPosition(), written.getEndPosition(), null);
        if (written instanceof LabeledExpression label) {
            hole = new LabeledExpression(label.getNameToken(), hole);
        }
        return replace(call, argument.index(), hole);
    }

    static List<Expression> proposed(IncompleteStatement call, ArgumentCursor argument, Expression value) {
        return replace(call, argument.index(), substitute(call.getArguments().get(argument.index()), value));
    }

    private static List<Expression> replace(IncompleteStatement call, int index, Expression value) {
        PartialAst.parentTree(value, call);
        var arguments = new ArrayList<>(call.getArguments());
        arguments.set(index, value);
        return List.copyOf(arguments);
    }

    private static Expression substitute(Expression written, Expression value) {
        if (written instanceof IncompleteExpression) {
            return value;
        }
        var copy = written.copyTree();
        for (AstNode child : copy.childStream().toList()) {
            if (child instanceof Expression expression && PartialSyntax.valueCursor(expression).isPresent()) {
                copy.replaceChild(expression, substitute(expression, value));
            }
        }
        return copy;
    }
}
