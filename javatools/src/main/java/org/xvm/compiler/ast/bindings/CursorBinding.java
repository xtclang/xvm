package org.xvm.compiler.ast.bindings;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.xvm.asm.Register;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.compiler.Token;
import org.xvm.compiler.ast.AstNode;
import org.xvm.compiler.ast.partial.IncompleteStatement;

/**
 * Facts captured at an explicit cursor while its real validation context is alive.
 *
 * @param variables             visible variables with their narrowed types and read permissions
 * @param thisType              the enclosing receiver type, or null when no receiver is available
 * @param instance              whether the current scope permits instance access
 * @param types                 compiler-resolved type names visible at the cursor
 * @param candidates            methods whose signatures fit the written arguments
 * @param callsInspected        whether call fitting ran, distinguishing rejection from an
 *                              uninspected call
 * @param functions             function signatures whose written arguments fit
 * @param argValues             readable variables whose insertion fits a call candidate
 * @param argProperties         property reads whose insertion fits a call candidate
 * @param formals               written formal names and constraints, without invented
 *                              declaration identities
 * @param argLiterals           literal spellings validated as candidate argument insertions
 * @param argExpressions        enclosing-instance expressions validated as candidate
 *                              argument insertions
 * @param enclosingExpressions  enclosing-instance expressions available in the current
 *                              value context
 * @param argTemplates          compiler-fitted source templates for the argument slot
 */
public record CursorBinding(List<Variable> variables, TypeConstant thisType, boolean instance,
                            List<NamedType> types, List<Candidate> candidates, boolean callsInspected,
                            List<FunctionCandidate> functions, List<Variable> argValues,
                            List<Property> argProperties, List<Formal> formals,
                            List<String> argLiterals, List<String> argExpressions, List<String> enclosingExpressions,
                            List<String> argTemplates) {
    public CursorBinding {
        variables = List.copyOf(variables);
        types = List.copyOf(types);
        candidates = List.copyOf(candidates);
        functions = List.copyOf(functions);
        argValues = List.copyOf(argValues);
        argProperties = List.copyOf(argProperties);
        formals = List.copyOf(formals);
        argLiterals = List.copyOf(argLiterals);
        argExpressions = List.copyOf(argExpressions);
        enclosingExpressions = List.copyOf(enclosingExpressions);
        argTemplates = List.copyOf(argTemplates);
    }

    /**
     * Replace argument templates while preserving scope and other candidate facts.
     *
     * @param templates  replacement compiler-fitted argument templates
     *
     * @return a new binding containing the replacement templates
     */
    public CursorBinding withArgTemplates(List<String> templates) {
        return new CursorBinding(variables, thisType, instance, types, candidates, callsInspected,
                functions, argValues, argProperties, formals, argLiterals, argExpressions,
                enclosingExpressions, templates);
    }

    /**
     * Replace enclosing-instance value proposals while preserving call facts.
     *
     * @param expressions  replacement compiler-validated enclosing-instance expressions
     *
     * @return a new binding containing the replacement enclosing-instance expressions
     */
    public CursorBinding withEnclosingExpressions(List<String> expressions) {
        return new CursorBinding(variables, thisType, instance, types, candidates, callsInspected,
                functions, argValues, argProperties, formals, argLiterals, argExpressions, expressions, argTemplates);
    }

    /**
     * A written formal, not an invented declaration identity. A recursive written constraint has
     * no resolved type until its declaration exists; only that case supplies text instead.
     *
     * @param name               the written formal name token
     * @param constraint         the resolved constraint, or null when only its recursive source
     *                           spelling is available
     * @param writtenConstraint  the recursive source spelling, or null when the constraint
     *                           is resolved
     */
    public record Formal(Token name, TypeConstant constraint, String writtenConstraint) {
        /**
         * Capture a written formal with a resolved constraint.
         *
         * @param name        the written formal name token
         * @param constraint  the resolved formal constraint
         */
        public Formal(Token name, TypeConstant constraint) {
            this(name, constraint, null);
        }

        public Formal {
            if ((constraint == null) == (writtenConstraint == null)) {
                throw new IllegalArgumentException("A formal needs either a resolved or a written constraint");
            }
        }
    }

    /**
     * Replace written formals while preserving scope and call facts.
     *
     * @param formals  written formal names and constraints, without invented declaration identities
     *
     * @return a new binding containing the replacement written formals
     */
    public CursorBinding withFormals(List<Formal> formals) {
        return new CursorBinding(variables, thisType, instance, types, candidates, callsInspected,
                functions, argValues, argProperties, formals, argLiterals, argExpressions,
                enclosingExpressions, argTemplates);
    }

    /**
     * Capture visible variables and receiver context without inspecting calls.
     *
     * @param variables  visible variables with their narrowed types and read permissions
     * @param thisType   the enclosing receiver type, or null when no receiver is available
     * @param instance   whether the current scope permits instance access
     */
    public CursorBinding(List<Variable> variables, TypeConstant thisType, boolean instance) {
        this(variables, thisType, instance, List.of(), List.of(), false, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of());
    }

    /**
     * A grouped immutable view; no context, mutable operation or AST child is introduced.
     *
     * @return an immutable grouped view of the current call candidates and insertion facts
     */
    public CallFacts callFacts() {
        return new CallFacts(candidates, callsInspected, functions,
                argValues, argProperties, argLiterals, argExpressions);
    }

    private CursorBinding withCallFacts(CallFacts calls) {
        return new CursorBinding(variables, thisType, instance, types, calls.candidates(), calls.inspected(),
                calls.functions(), calls.argValues(), calls.argProperties(), formals,
                calls.argLiterals(), calls.argExpressions(), enclosingExpressions, argTemplates);
    }

    /**
     * Replace method candidates and mark the call as inspected.
     *
     * @param candidates  methods whose signatures fit the written arguments
     *
     * @return a new binding with the replacement methods and call inspection recorded
     */
    public CursorBinding withCandidates(List<Candidate> candidates) {
        return withCallFacts(callFacts().withCandidates(candidates));
    }

    /**
     * Replace function candidates and mark the call as inspected.
     *
     * @param functions  function signatures whose written arguments fit
     *
     * @return a new binding with the replacement functions and call inspection recorded
     */
    public CursorBinding withFunctions(List<FunctionCandidate> functions) {
        return withCallFacts(callFacts().withFunctions(functions));
    }

    /**
     * Replace visible type names while preserving scope and call facts.
     *
     * @param types  compiler-resolved type names visible at the cursor
     *
     * @return a new binding containing the replacement visible type names
     */
    public CursorBinding withTypes(List<NamedType> types) {
        return new CursorBinding(variables, thisType, instance, types, candidates, callsInspected, functions,
                argValues, argProperties, formals, argLiterals, argExpressions,
                enclosingExpressions, argTemplates);
    }

    /**
     * Readable source variables whose proposed insertion fits at least one
     * incomplete-call candidate.
     *
     * @param values  replacement readable variable insertions that fit a call candidate
     *
     * @return a new binding containing the replacement variable insertions
     */
    public CursorBinding withArgValues(List<Variable> values) {
        return withCallFacts(callFacts().withArgValues(values));
    }

    /**
     * Implicit property/constant reads whose insertion fits at least one incomplete-call candidate.
     *
     * @param properties  replacement property insertions that fit a call candidate
     *
     * @return a new binding containing the replacement property insertions
     */
    public CursorBinding withArgProperties(List<Property> properties) {
        return withCallFacts(callFacts().withArgProperties(properties));
    }

    /**
     * Literal source spellings whose insertion fits and validates with the other written arguments.
     *
     * @param literals  replacement validated literal source spellings
     *
     * @return a new binding containing the replacement literal insertions
     */
    public CursorBinding withArgLiterals(List<String> literals) {
        return withCallFacts(callFacts().withArgLiterals(literals));
    }

    /**
     * Compiler-validated enclosing-instance source expressions, distinct from literals.
     *
     * @param expressions  replacement compiler-validated enclosing-instance expressions
     *
     * @return a new binding containing the replacement expression insertions
     */
    public CursorBinding withArgExpressions(List<String> expressions) {
        return withCallFacts(callFacts().withArgExpressions(expressions));
    }

    /**
     * Call inspection and insertion facts, separate from visible scope and syntax selection.
     * An inspected empty candidate list means rejection, not absence of inspection. Updating
     * argument values, properties or literals preserves that distinction.
     *
     * @param candidates      methods whose signatures fit the written arguments
     * @param inspected       whether call fitting ran, distinguishing rejection from an
     *                        uninspected call
     * @param functions       function signatures whose written arguments fit
     * @param argValues       readable variables whose insertion fits a call candidate
     * @param argProperties   property reads whose insertion fits a call candidate
     * @param argLiterals     literal spellings validated as candidate argument insertions
     * @param argExpressions  enclosing-instance expressions validated as candidate
     *                        argument insertions
     */
    public record CallFacts(List<Candidate> candidates, boolean inspected,
                            List<FunctionCandidate> functions, List<Variable> argValues,
                            List<Property> argProperties, List<String> argLiterals, List<String> argExpressions) {
        public CallFacts {
            candidates = List.copyOf(candidates);
            functions = List.copyOf(functions);
            argValues = List.copyOf(argValues);
            argProperties = List.copyOf(argProperties);
            argLiterals = List.copyOf(argLiterals);
            argExpressions = List.copyOf(argExpressions);
        }

        /**
         * Replace method candidates and mark the call as inspected.
         *
         * @param candidates  methods whose signatures fit the written arguments
         *
         * @return new call facts with the replacement methods and inspection recorded
         */
        public CallFacts withCandidates(List<Candidate> candidates) {
            return new CallFacts(candidates, true, functions, argValues, argProperties, argLiterals, argExpressions);
        }

        /**
         * Replace function candidates and mark the call as inspected.
         *
         * @param functions  function signatures whose written arguments fit
         *
         * @return new call facts with the replacement functions and inspection recorded
         */
        public CallFacts withFunctions(List<FunctionCandidate> functions) {
            return new CallFacts(candidates, true, functions, argValues, argProperties, argLiterals, argExpressions);
        }

        /**
         * Replace variable insertions without changing whether the call was inspected.
         *
         * @param values  replacement readable variable insertions that fit a call candidate
         *
         * @return new call facts containing the replacement variable insertions
         */
        public CallFacts withArgValues(List<Variable> values) {
            return new CallFacts(candidates, inspected, functions, values, argProperties, argLiterals, argExpressions);
        }

        /**
         * Replace property insertions without changing whether the call was inspected.
         *
         * @param properties  replacement property insertions that fit a call candidate
         *
         * @return new call facts containing the replacement property insertions
         */
        public CallFacts withArgProperties(List<Property> properties) {
            return new CallFacts(candidates, inspected, functions, argValues, properties, argLiterals, argExpressions);
        }

        /**
         * Replace literal insertions without changing whether the call was inspected.
         *
         * @param literals  replacement validated literal source spellings
         *
         * @return new call facts containing the replacement literal insertions
         */
        public CallFacts withArgLiterals(List<String> literals) {
            return new CallFacts(candidates, inspected, functions, argValues, argProperties, literals, argExpressions);
        }

        /**
         * Replace enclosing-instance insertions without changing whether the call was inspected.
         *
         * @param expressions  replacement compiler-validated enclosing-instance expressions
         *
         * @return new call facts containing the replacement expression insertions
         */
        public CallFacts withArgExpressions(List<String> expressions) {
            return new CallFacts(candidates, inspected, functions, argValues, argProperties, argLiterals, expressions);
        }
    }

    /**
     * A compiler-resolved type name; type preserves parameterized qualifier substitution.
     */
    public record NamedType(String name, IdentityConstant identity, TypeConstant type) {
        /**
         * Capture a type name using its declaration's own type without qualifier substitution.
         *
         * @param name      the source-visible type name
         * @param identity  the compiler-resolved declaration identity
         */
        public NamedType(String name, IdentityConstant identity) {
            this(name, identity, identity.getType());
        }
    }

    /**
     * Fits the written arguments; missing arguments cannot establish a selected overload.
     *
     * @param method            the compiler-selected method identity
     * @param signature         the instantiated signature fitted at this source site
     * @param arguments         written argument spans associated with visible parameter indices
     * @param converting        whether fitting requires argument conversion
     * @param receiverArgument  whether the explicit receiver occupies an argument slot
     */
    public record Candidate(MethodConstant method, SignatureConstant signature,
                            List<InvocationBinding.Argument> arguments, boolean converting, boolean receiverArgument) {
        public Candidate {
            arguments = List.copyOf(arguments);
        }

        /**
         * Capture a fitted method candidate without a receiver argument.
         *
         * @param method      the compiler-selected method identity
         * @param signature   the instantiated signature fitted at this source site
         * @param arguments   source-to-parameter associations for the written arguments
         * @param converting  whether fitting requires argument conversion
         */
        public Candidate(MethodConstant method, SignatureConstant signature,
                         List<InvocationBinding.Argument> arguments, boolean converting) {
            this(method, signature, arguments, converting, false);
        }

        /**
         * Mark the receiver as occupying a call argument slot.
         *
         * @return a new candidate whose receiver occupies an argument slot
         */
        public Candidate withReceiverArgument() {
            return new Candidate(method, signature, arguments, converting, true);
        }
    }

    /**
     * A function type whose written arguments fit; there is no selected method or parameter names.
     *
     * @param type       the compiler-resolved value or function type
     * @param arguments  written argument spans associated with visible parameter indices
     */
    public record FunctionCandidate(TypeConstant type, List<InvocationBinding.Argument> arguments) {
        public FunctionCandidate {
            arguments = List.copyOf(arguments);
        }
    }

    /**
     * A visible variable and its narrowed type; unreadable variables still shadow outer names.
     */
    public record Variable(String name, Register register, TypeConstant type, boolean readable) {}

    /**
     * A property read, resolved in the cursor's context, and its validated value type.
     */
    public record Property(String name, PropertyConstant identity, TypeConstant type) {}

    /**
     * Attempt-owned scratch space; no context or collector is stored on a syntax node.
     */
    public static final class Collector {
        public static final Collector NONE = new Collector(false);

        private final boolean enabled;

        private final Map<IncompleteStatement, CursorBinding> bindings = new IdentityHashMap<>();

        /**
         * Create an enabled cursor-fact collector for one compilation attempt.
         */
        public Collector() {
            this(true);
        }

        private Collector(boolean enabled) {
            this.enabled = enabled;
        }

        /**
         * Determine whether this attempt requests cursor facts.
         *
         * @return whether this collector records cursor facts
         */
        public boolean isEnabled() {
            return enabled;
        }

        /**
         * A validation retry must not retain facts from its earlier attempt.
         *
         * @param site  the retained incomplete source site
         */
        public void begin(IncompleteStatement site) {
            if (enabled) {
                bindings.remove(site);
            }
        }

        /**
         * Retain the facts captured for this incomplete source site.
         *
         * @param site     the retained incomplete source site
         * @param binding  the successfully established facts for this source node
         */
        public void record(IncompleteStatement site, CursorBinding binding) {
            if (enabled) {
                bindings.put(site, binding);
            }
        }

        /**
         * Discard trial clones and release scratch entries when publishing surviving syntax.
         *
         * @param roots  the surviving source roots to publish facts for
         *
         * @return immutable facts keyed by surviving site identity; scratch entries are cleared
         */
        public Map<IncompleteStatement, CursorBinding> finish(List<? extends AstNode> roots) {
            var result = new IdentityHashMap<IncompleteStatement, CursorBinding>();
            AstNode.breadthFirst(roots).stream()
                    .filter(IncompleteStatement.class::isInstance)
                    .map(IncompleteStatement.class::cast)
                    .filter(bindings::containsKey)
                    .forEach(site -> result.put(site, bindings.get(site)));
            bindings.clear();
            return Collections.unmodifiableMap(result);
        }
    }
}
