package org.xvm.compiler.ast.partial;

import java.util.List;
import java.util.Optional;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;
import org.xvm.compiler.ast.AstNode;
import org.xvm.compiler.ast.Context;
import org.xvm.compiler.ast.Expression;
import org.xvm.compiler.ast.LabeledExpression;
import org.xvm.compiler.ast.LambdaExpression;
import org.xvm.compiler.ast.NonBindingExpression;
import org.xvm.compiler.ast.Parameter;
import org.xvm.compiler.ast.PartialAst;
import org.xvm.compiler.ast.StageMgr;
import org.xvm.compiler.ast.bindings.CursorBinding;

import static org.xvm.asm.ErrorListener.Silence.PROBE;
import static org.xvm.asm.ErrorListener.in;
import static org.xvm.asm.ErrorListener.silent;

/**
 * Semantic entry points used by retained incomplete nodes. Contexts and bindings belong to the
 * current compilation attempt; embedding hosts consume its published results instead of calling
 * these operations. The ordinary compiler bridge supplies validation without widening AST member
 * visibility. No incomplete operation becomes an emittable value.
 */
final class PartialQueries {
    private PartialQueries() {}

    /**
     * Inspect intact children in their real context, without selecting the incomplete operation.
     *
     * @param site      the retained incomplete source site
     * @param ctx       the live compiler context that owns the query
     * @param required  the contextual required type, or null when unconstrained
     * @param errs      the diagnostic listener and abort policy for this operation
     */
    static void inspect(IncompleteStatement site, Context ctx, TypeConstant required, ErrorListener errs) {
        var bindings = ctx.getCursorBindings();
        bindings.begin(site);
        if (bindings.isEnabled() && !errs.isAbortDesired()) {
            var scope = CursorScope.capture(ctx)
                    .withEnclosingExpressions(CursorScope.enclosingValues(site, ctx, required, errs));
            bindings.record(site, site.isNameCompletion()
                    ? scope.withTypes(CursorScope.types(site, ctx, errs)) : scope);
        }
        site.getReceiver().ifPresent(receiver -> {
            Expression validated = PartialAst.validate(receiver, ctx, null, errs);
            if (validated != null) {
                AstNode owner = site.isCall() ? site.getTarget() : site;
                owner.replaceChild(receiver, validated);
            }
        });
        boolean partialTarget = site.isCall() && PartialSyntax.contains(site.getTarget());
        if (partialTarget && !errs.isAbortDesired()) {
            // A member prefix before existing arguments owns the original receiver. Inspect it
            // in place; a trial callee clone cannot supply bindings for the retained source site.
            PartialAst.validate(site.getTarget(), ctx, null, errs);
        }
        CursorBinding call = bindings.isEnabled() && site.isCall() && !partialTarget && !errs.isAbortDesired()
                ? PartialCallResolver.inspect(site, ctx, required, errs) : null;
        if (call != null) {
            bindings.record(site, call);
        }
        for (Expression argument : site.getArguments()) {
            if (errs.isAbortDesired()) {
                break;
            }
            // No single expected type is selected. Candidate fitting inspects trial copies above.
            Expression value = argument instanceof LabeledExpression labeled
                    ? labeled.getUnderlyingExpression() : argument;
            if (!(value instanceof NonBindingExpression || value instanceof LambdaExpression)) {
                Expression validated = PartialAst.validate(argument, ctx, null, errs);
                if (validated != null) {
                    site.replaceChild(argument, validated);
                }
            }
        }
        if (call != null && !errs.isAbortDesired()) {
            PartialSyntax.argument(site).ifPresent(argument -> bindings.record(argument.cursor(), call));
        }
    }

    /**
     * Resolve an unfinished header in its explicit lexical scope, without registering formals.
     *
     * @param site            the retained incomplete source site
     * @param scope           the enclosing lexical scope used to resolve the unfinished header
     * @param writtenFormals  written formal parameters that shadow outer names without
     *                        registering identities
     * @param errs            the diagnostic listener and abort policy for this operation
     *
     * @return visible type and formal facts, or empty when no enclosing class scope is available
     */
    static Optional<CursorBinding> declarationBinding(IncompleteStatement site, AstNode scope,
            List<Parameter> writtenFormals, ErrorListener errs) {
        return scope.getComponent() instanceof ClassStructure owner
                ? Optional.of(new CursorBinding(List.of(), owner.getFormalType(), false)
                        .withTypes(CursorScope.declarationTypes(site, scope, writtenFormals, errs))
                        .withFormals(CursorScope.declarationFormals(site, scope, writtenFormals, errs)))
                : Optional.empty();
    }

    /**
     * Record the facts that a declaration-header cursor's lexical scope gives it, then report the
     * cursor as an incomplete expression.
     *
     * @param mgr      the stage manager of the declaration that retains the cursor
     * @param site     the retained incomplete source site
     * @param scope    the enclosing lexical scope used to resolve the unfinished header
     * @param formals  written formal parameters that shadow outer names without
     *                 registering identities
     * @param source   the source of the declaration that retains the cursor
     * @param errs     the diagnostic listener and abort policy for this operation
     */
    static void declarationCursor(StageMgr mgr, IncompleteStatement site, AstNode scope,
                                  List<Parameter> formals, Source source, ErrorListener errs) {
        var bindings = mgr.getCursorBindings();
        bindings.begin(site);
        if (site.isTypeCompletion() && bindings.isEnabled() && !errs.isAbortDesired()) {
            declarationBinding(site, scope, formals, errs).ifPresent(binding -> bindings.record(site, binding));
        }
        errs.error(Parser.INCOMPLETE_EXPRESSION, in(source, site.getEndPosition(), site.getEndPosition()));
    }

    /**
     * A probe that keeps track of how serious its reports are, but publishes none of them, and
     * that is cancelled together with the provided listener.
     *
     * @param errs  the listener whose abort policy the probe follows
     *
     * @return the probe listener
     */
    static ErrorListener probe(ErrorListener errs) {
        return ErrorListener.cancellable(ErrorListener.collecting(silent(PROBE)::log), errs::isAbortDesired);
    }

    /**
     * A probe that discards its reports, and that is cancelled together with the provided listener.
     *
     * @param errs  the listener whose abort policy the probe follows
     *
     * @return the probe listener
     */
    static ErrorListener silentProbe(ErrorListener errs) {
        return ErrorListener.cancellable(silent(PROBE), errs::isAbortDesired);
    }
}
