package org.xvm.compiler;

import static java.util.Objects.requireNonNull;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.FileStructure;
import org.xvm.asm.ModuleRepository;

import org.xvm.asm.constants.ModuleConstant;

import org.xvm.compiler.ast.StageMgr;
import org.xvm.compiler.ast.TypeCompositionStatement;
import org.xvm.compiler.ast.bindings.CursorBinding;
import org.xvm.compiler.ast.bindings.InvocationBinding;

/**
 * A module compiler for Ecstasy code.
 *
 * <p>The compiler is a multi-step state machine. This design is the result of the compiler for one
 * module needing to be able to be coordinated with compilers for other modules that are
 * co-dependent, i.e. that have dependencies on each other that need to be jointly resolved.
 */
public class Compiler {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a module compiler.
     *
     * @param stmtModule  the statement representing all of the code in the module
     * @param errs        the listener to log any errors to during the various phases of compilation
     */
    public Compiler(TypeCompositionStatement stmtModule, ErrorListener errs) {
        this(stmtModule, errs, InvocationBinding.Collector.NONE);
    }

    /**
     * Construct a compiler that records call facts in the supplied attempt-owned collector.
     *
     * @param stmtModule  the assembled module declaration to compile
     * @param errs        the diagnostic listener and abort policy for this operation
     * @param bindings    the attempt-owned call-fact collector, or its NONE instance to disable collection
     */
    public Compiler(TypeCompositionStatement stmtModule, ErrorListener errs, InvocationBinding.Collector bindings) {
        this(stmtModule, errs, bindings, CursorBinding.Collector.NONE);
    }

    /**
     * Construct a module compiler using the supplied attempt-owned fact collectors.
     *
     * @param stmtModule  the assembled module declaration to compile
     * @param errs        the diagnostic listener and abort policy for this operation
     * @param bindings    the attempt-owned call-fact collector, or its NONE instance to disable collection
     * @param cursors     the attempt-owned cursor-fact collector, or its NONE instance to disable collection
     */
    public Compiler(TypeCompositionStatement stmtModule, ErrorListener errs, InvocationBinding.Collector bindings, CursorBinding.Collector cursors) {
        if (stmtModule == null) {
            throw new IllegalArgumentException("AST node for module required");
        }
        if (stmtModule.getCategory().getId() != Token.Id.MODULE) {
            throw new IllegalArgumentException("AST node for module is not a module statement");
        }
        m_stmtModule = stmtModule;
        f_errs       = requireNonNull(errs, "errs");
        f_bindings   = requireNonNull(bindings, "bindings");
        f_cursors    = requireNonNull(cursors, "cursors");
    }

    // ----- accessors -----------------------------------------------------------------------------

    /**
     * @return the TypeCompositionStatement for the module
     */
    public TypeCompositionStatement getModuleStatement() {
        validateCompiler();
        return m_stmtModule;
    }

    /**
     * @return the listener that the compiler reports errors to
     */
    public ErrorListener getErrorListener() {
        validateCompiler();
        return f_errs;
    }

    /**
     * @return the FileStructure if it has been created
     */
    public FileStructure getFileStructure() {
        validateCompiler();
        return m_structFile;
    }

    /**
     * @return the current stage of the compiler
     */
    public Stage getStage() {
        return m_stage;
    }

    /**
     * Test if the compiler has reached the specified stage.
     *
     * @param stage  the compiler stage to test for
     *
     * @return true if the compiler has already reached or passed the specified stage
     */
    public boolean alreadyReached(Stage stage) {
        validateCompiler();
        assert stage != null;
        return getStage().compareTo(stage) >= 0;
    }

    /**
     * @return true if the compiler has decided to abort the process
     */
    public boolean isAbortDesired() {
        return f_errs.isAbortDesired();
    }

    // ----- public API ----------------------------------------------------------------------------

    /**
     * First pass: Create a FileStructure that represents the module, its packages, their classes,
     * their nested classes (recursively), plus the names of properties and methods within each of
     * those.
     *
     * <p>This method is not permitted to use the ModuleRepository.
     *
     * <p>Any error results are logged to the ErrorListener.
     *
     * @return the initial file structure
     */
    public FileStructure generateInitialFileStructure() {
        validateCompiler();

        // idempotent: allow this to be called more than necessary without any errors/side effects
        if (getStage() == Stage.Initial) {
            setStage(Stage.Registering);

            StageMgr mgr = new StageMgr(m_stmtModule, Stage.Registered, f_errs, f_bindings, f_cursors);
            if (!mgr.processComplete()) {
                if (f_errs.hasSeriousErrors() || f_errs.isAbortDesired()) {
                    return null;
                }
                throw new CompilerException("failed to create module");
            }
            m_structFile = m_stmtModule.getComponent().getFileStructure();
            setStage(Stage.Registered);
        }

        return m_structFile;
    }

    /**
     * Second pass: Link the modules together based on their declared dependencies.
     *
     * @param repo  the module repository to use
     *
     * @return an id of a first missing module, if any
     */
    public ModuleConstant linkModules(ModuleRepository repo) {
        validateCompiler();
        ensureReached(Stage.Registered);

        // idempotent: allow this to be called more than necessary without any errors/side effects
        if (alreadyReached(Stage.Loaded)) {
            return null;
        }

        try (var _ = ConstantPool.withPool(m_structFile.getConstantPool())) {
            // first time through, load any module dependencies
            setStage(Stage.Loading);
            ModuleConstant idMissing = m_structFile.linkModules(repo, false);

            if (idMissing == null) {
                setStage(Stage.Loaded);
            }

            return idMissing;
        }
    }

    /**
     * Third pass: Resolve all of the globally-visible dependencies and names. This pass does not
     * recurse into methods.
     *
     * <p>This method uses the ModuleRepository.
     *
     * <p>Any error results are logged to the ErrorListener.
     *
     * <p>The caller is responsible for calling this method until it returns true.
     *
     * @param  fLastAttempt  true iff this is the last attempt to resolve names; any deferral will be
     *                       reported as an error
     *
     * @return true iff the pass is complete; false indicates that this method MUST be called again
     */
    public boolean resolveNames(boolean fLastAttempt) {
        validateCompiler();
        ensureReached(Stage.Registered);

        // idempotent: allow this to be called more than necessary without any errors/side effects
        if (alreadyReached(Stage.Resolved)) {
            return true;
        }

        try (var _ = ConstantPool.withPool(m_structFile.getConstantPool())) {
            // recursively resolve all of the unresolved global names, and if anything couldn't get done
            // in one pass, then store it off in a list to tackle next time
            if (!alreadyReached(Stage.Resolving)) {
                // first time through: resolve starting from the module, and recurse down
                setStage(Stage.Resolving);
                m_mgr = new StageMgr(m_stmtModule, Stage.Resolved, f_errs, f_bindings, f_cursors);
            }

            if (fLastAttempt) {
                m_mgr.markLastAttempt();
            }

            if (m_mgr.processComplete()) {
                setStage(Stage.Resolved);
            }
        }

        return m_mgr.isComplete();
    }

    /**
     * Fourth pass: Resolve all types and constants. This does recurse to the full depth of the AST
     * tree.
     *
     * <p>This method uses the ModuleRepository.
     *
     * <p>Any error results are logged to the ErrorListener.
     *
     * <p>The caller is responsible for calling this method until it returns true.
     *
     * @param  fLastAttempt  true iff this is the last attempt to validate expressions; any deferral
     *                       will be reported as an error
     * @return true iff the pass is complete; false indicates that this method MUST be called again
     */
    public boolean validateExpressions(boolean fLastAttempt) {
        validateCompiler();
        ensureReached(Stage.Resolved);

        // idempotent: allow this to be called more than necessary without any errors/side effects
        if (alreadyReached(Stage.Validated)) {
            return true;
        }

        try (var _ = ConstantPool.withPool(m_structFile.getConstantPool())) {
            // recursively resolve all of the unresolved global names, and if anything couldn't get done
            // in one pass, the manager will keep track of what remains to be done
            if (!alreadyReached(Stage.Validating)) {
                // first time through: resolve starting from the module, and recurse down
                setStage(Stage.Validating);
                m_mgr = new StageMgr(m_stmtModule, Stage.Validated, f_errs, f_bindings, f_cursors);
            }

            if (fLastAttempt) {
                m_mgr.markLastAttempt();
            }

            if (m_mgr.processComplete()) {
                setStage(Stage.Validated);
            }
        }

        return m_mgr.isComplete();
    }

    /**
     * This stage finishes the compilation by emitting any necessary code and any remaining
     * structures.
     *
     * <p>This method uses the ModuleRepository.
     *
     * <p>Any error results are logged to the ErrorListener.
     *
     * <p>The caller is responsible for calling this method until it returns true.
     *
     * @param  fLastAttempt  true iff this is the last attempt to generate code; any deferral will be
     *                       reported as an error
     * @return true iff the pass is complete; false indicates that this method MUST be called again
     */
    public boolean generateCode(boolean fLastAttempt) {
        validateCompiler();
        ensureReached(Stage.Validated);

        // idempotent: allow this to be called more than necessary without any errors/side effects
        if (alreadyReached(Stage.Emitted)) {
            return true;
        }

        try (var _ = ConstantPool.withPool(m_structFile.getConstantPool())) {
            // recursively resolve all of the unresolved global names, and if anything couldn't get done
            // in one pass, then store it off in a list to tackle next time
            if (!alreadyReached(Stage.Emitting)) {
                // first time through: resolve starting from the module, and recurse down
                setStage(Stage.Emitting);
                m_mgr = new StageMgr(m_stmtModule, Stage.Emitted, f_errs, f_bindings, f_cursors);
            }

            if (fLastAttempt) {
                m_mgr.markLastAttempt();
            }

            if (m_mgr.processComplete()) {
                setStage(Stage.Emitted);

                if (!f_errs.hasSeriousErrors()) {
                    // "purge" the constant pool and do a final validation on the entire module
                    // structure
                    m_structFile.reregisterConstants(true);
                    m_structFile.validate(f_errs);
                }
            }
        }

        return m_mgr.isComplete();
    }

    /**
     * After a certain number of attempts to resolve names by invoking {@link #resolveNames}, this
     * method will report any unresolved names as fatal errors.
     */
    public void logRemainingDeferredAsErrors() {
        if (!f_errs.hasSeriousErrors()) {
            m_mgr.logDeferredAsErrors(f_errs);
        }
    }

    /**
     * Discard the compiler. This invalidates the compiler; any further attempts to use the compiler
     * will result in an exception.
     */
    public void invalidate() {
        setStage(Stage.Discarded);
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public String toString() {
        return "Compiler (Module=" + m_stmtModule.getName() + ", Stage=" + getStage() + ")";
    }

    // ----- internal helpers ----------------------------------------------------------------------

    /**
     * Verify that the compiler has not been invalidated.
     *
     * @throws IllegalStateException  if the compiler has been invalidated
     */
    private void validateCompiler() {
        if (getStage() == Stage.Discarded) {
            throw new IllegalStateException();
        }
    }

    /**
     * Verify that the compiler has reached the specified stage.
     *
     * @param stage  the stage that the compiler must have already reached
     *
     * @throws IllegalStateException  if the compiler has not reached the specified stage
     */
    private void ensureReached(Stage stage) {
        if (!alreadyReached(stage)) {
            throw new IllegalStateException("Stage=" + getStage() + " (expected: " + stage + ")");
        }
    }

    /**
     * Update the stage to the specified stage, if the specified stage is later than the current
     * stage.
     *
     * @param stage  the suggested stage
     */
    private void setStage(Stage stage) {
        // stage is a "one way" attribute
        if (stage != null && stage.compareTo(m_stage) > 0) {
            m_stage = stage;
        }
    }

    // ----- data members --------------------------------------------------------------------------

    /**
     * Current compilation stage.
     */
    private Stage m_stage = Stage.Initial;

    /**
     * The TypeCompositionStatement for the module being compiled. This is an object returned from
     * the Parser, or one assembled from multiple objects returned from the Parser.
     */
    private final TypeCompositionStatement m_stmtModule;

    /**
     * The ErrorListener to report errors to.
     */
    private final ErrorListener f_errs;

    /** Optional tooling output, confined to this compiler attempt. */
    private final InvocationBinding.Collector f_bindings;
    private final CursorBinding.Collector     f_cursors;

    /**
     * The FileStructure that this compiler is putting together in a series of passes.
     */
    private FileStructure m_structFile;

    /**
     * Within a compiler stage that may not complete in a single pass, a manager is responsible for
     * getting all of the nodes to complete that stage.
     */
    private StageMgr m_mgr;

    // ----- inner class: Stage enumeration --------------------------------------------------------

    /**
     * The stages of compilation.
     */
    public enum Stage {
        Initial,
        Registering,
        Registered,
        Loading,
        Loaded,
        Resolving,
        Resolved,
        Validating,
        Validated,
        Emitting,
        Emitted,
        Discarded;

        /**
         * @return true if this stage is a "target-able" stage, i.e. a stage that a node can be
         *         asked to process towards
         */
        public boolean isTargetable() {
            ensureValid();

            // the even ordinals are targets
            int n = ordinal();
            return (n & 0x1) == 0 && n > 0;
        }

        /**
         * @return true if this stage is an intermediate stage, i.e. indicating that a node is in
         *         the process of moving towards a target-able stage
         */
        public boolean isTransition() {
            ensureValid();

            // the odd ordinals are intermediates
            return (ordinal() & 0x1) == 1;
        }

        /**
         * @return the transition stage related to this stage
         */
        public Stage getTransitionStage() {
            ensureValid();
            return isTransition()
                    ? this
                    : prev();
        }

        /**
         * Determine if this stage is at least as far along as that stage.
         *
         * @param that  another Stage
         *
         * @return true iff this Stage is at least as advanced as that stage
         */
        public boolean isAtLeast(Stage that) {
            ensureValid();
            return this.compareTo(that) >= 0;
        }

        /**
         * Make sure that the stage is not Discarded.
         */
        public void ensureValid() {
            if (this == Discarded) {
                throw new IllegalStateException();
            }
        }

        /**
         * @return the Stage that comes before this Stage
         */
        public Stage prev() {
            ensureValid();
            return Stage.valueOf(this.ordinal() - 1);
        }

        /**
         * @return the Stage that comes after this Stage
         */
        public Stage next() {
            ensureValid();
            return Stage.valueOf(this.ordinal() + 1);
        }

        /**
         * @return the first "target-able" Stage that comes before this Stage
         */
        public Stage prevTarget() {
            Stage that = prev();
            while (!that.isTargetable()) {
                that = that.prev();
            }
            return that;
        }

        /**
         * @return the first "target-able" Stage that comes after this Stage
         */
        public Stage nextTarget() {
            Stage that = next();
            while (!that.isTargetable()) {
                that = that.next();
            }
            return that;
        }

        /**
         * Look up a Stage enum by its ordinal.
         *
         * @param i  the ordinal
         *
         * @return the Stage enum for the specified ordinal
         */
        public static Stage valueOf(int i) {
            if (i >= 0 && i < STAGES.length) {
                return STAGES[i];
            }

            throw new IllegalArgumentException("no such stage ordinal: " + i);
        }

        /**
         * All of the Stage enums.
         */
        private static final Stage[] STAGES = Stage.values();
    }

    // ----- compiler errors -----------------------------------------------------------------------

    /**
     * Unknown fatal error. {0}
     */
    public static final String FATAL_ERROR                        = "COMPILER-01";
    /**
     * Cannot nest a module.
     */
    public static final String MODULE_UNEXPECTED                  = "COMPILER-02";
    /**
     * Cannot nest a package.
     */
    public static final String PACKAGE_UNEXPECTED                 = "COMPILER-03";
    /**
     * Cannot nest a class etc.
     */
    public static final String CLASS_UNEXPECTED                   = "COMPILER-04";
    /**
     * Property {0} is a duplicate.
     */
    public static final String PROP_DUPLICATE                     = "COMPILER-05";
    /**
     * Property {0} cannot be nested under {1}.
     */
    public static final String PROP_UNEXPECTED                    = "COMPILER-06";
    /**
     * Illegal module name.
     */
    public static final String MODULE_BAD_NAME                    = "COMPILER-07";
    /**
     * Duplicate modifier.
     */
    public static final String DUPLICATE_MODIFIER                 = "COMPILER-08";
    /**
     * Illegal modifier.
     */
    public static final String ILLEGAL_MODIFIER                   = "COMPILER-09";
    /**
     * Conflicting modifier.
     */
    public static final String CONFLICTING_MODIFIER               = "COMPILER-10";
    /**
     * More than one "extends" clause.
     */
    public static final String MULTIPLE_EXTEND_CLAUSES            = "COMPILER-11";
    /**
     * Illegal / unexpected type parameters.
     */
    public static final String TYPE_PARAMS_UNEXPECTED             = "COMPILER-12";
    /**
     * Validator parameters are not allowed.
     */
    public static final String VALIDATOR_PARAMS_UNEXPECTED        = "COMPILER-13";
    /**
     * Constructor parameters must have default values.
     */
    public static final String CONSTRUCTOR_PARAM_DEFAULT_REQUIRED = "COMPILER-14";
    /**
     * Unexpected keyword.
     */
    public static final String KEYWORD_UNEXPECTED                 = "COMPILER-15";
    /**
     * Inner const class must be declared static if its outer class is not a const.
     */
    public static final String INNER_CONST_NOT_STATIC             = "COMPILER-16";
    /**
     * Inner service class must be declared static if its outer class is not a const or service.
     */
    public static final String INNER_SERVICE_NOT_STATIC           = "COMPILER-17";
    /**
     * Wrong number of type parameter values.
     */
    public static final String TYPE_PARAMS_MISMATCH               = "COMPILER-18";
    /**
     * Type parameter name {0} is a duplicate.
     */
    public static final String DUPLICATE_TYPE_PARAM               = "COMPILER-19";
    /**
     * More than one "import" clause.
     */
    public static final String MULTIPLE_IMPORT_CLAUSES            = "COMPILER-20";
    /**
     * More than one "into" clause.
     */
    public static final String MULTIPLE_INTO_CLAUSES              = "COMPILER-21";
    /**
     * Package cannot have both body and "import" clause.
     */
    public static final String IMPURE_MODULE_IMPORT               = "COMPILER-22";
    /**
     * A conditional is not allowed on this structure.
     */
    public static final String CONDITIONAL_NOT_ALLOWED            = "COMPILER-23";
    /**
     * Cannot find a module {0}.
     */
    public static final String MODULE_MISSING                     = "COMPILER-24";
    /**
     * Conflicting version clauses.
     */
    public static final String CONFLICTING_VERSIONS               = "COMPILER-25";
    /**
     * An import of the primary module cannot specify import modifiers or versions.
     */
    public static final String ILLEGAL_SELF_IMPORT                = "COMPILER-26";
    /**
     * Illegal link-time conditional.
     */
    public static final String ILLEGAL_CONDITIONAL                = "COMPILER-27";
    /**
     * Duplicate import with the same alias: {0}.
     */
    public static final String DUPLICATE_IMPORT                   = "COMPILER-28";
    /**
     * Import cannot be conditional; condition ignored.
     */
    public static final String CONDITIONAL_IMPORT                 = "COMPILER-29";
    /**
     * Unresolvable name "{0}".
     */
    public static final String INFINITE_RESOLVE_LOOP              = "COMPILER-30";
    /**
     * Name collision: {0}.
     */
    public static final String NAME_COLLISION                     = "COMPILER-31";
    /**
     * Not a class type: "{0}".
     */
    public static final String NOT_CLASS_TYPE                     = "COMPILER-32";
    /**
     * Method "{0}" cannot be nested under "{1}".
     */
    public static final String METHOD_UNEXPECTED                  = "COMPILER-33";
    /**
     * Typedef "{0}" cannot be nested under "{1}".
     */
    public static final String TYPEDEF_UNEXPECTED                 = "COMPILER-34";
    /**
     * Cannot have an annotation here.
     */
    public static final String ANNOTATION_UNEXPECTED              = "COMPILER-35";
    /**
     * Could not find name "{0}" within "{1}".
     */
    public static final String NAME_MISSING                       = "COMPILER-36";
    /**
     * Name "{0}" is ambiguous.
     */
    public static final String NAME_AMBIGUOUS                     = "COMPILER-37";
    /**
     * Name "{0}" is unresolvable.
     */
    public static final String NAME_UNRESOLVABLE                  = "COMPILER-38";
    /**
     * Name "{0}" is unhideable; attempt to hide "{1}" is an error.
     */
    public static final String NAME_UNHIDEABLE                    = "COMPILER-39";
    /**
     * Return is supposed to be void.
     */
    public static final String RETURN_VOID                        = "COMPILER-40";
    /**
     * Return is supposed to be non-void.
     */
    public static final String RETURN_EXPECTED                    = "COMPILER-41";
    /**
     * Return has the wrong number of arguments: {0} expected, {1} found.
     */
    public static final String RETURN_WRONG_COUNT                 = "COMPILER-42";
    /**
     * Type mismatch: {0} expected, {1} found.
     */
    public static final String WRONG_TYPE                         = "COMPILER-43";
    /**
     * Wrong number of values: {0} expected, {1} found.
     */
    public static final String WRONG_TYPE_ARITY                   = "COMPILER-44";
    /**
     * Value of type {0} is out of range: {1}.
     */
    public static final String VALUE_OUT_OF_RANGE                 = "COMPILER-45";
    /**
     * Statement is not reachable.
     */
    public static final String NOT_REACHABLE                      = "COMPILER-46";
    /**
     * Expression does not evaluate to a constant value.
     */
    public static final String CONSTANT_REQUIRED                  = "COMPILER-47";
    /**
     * An l-value is required.
     */
    public static final String LVALUE_REQUIRED                    = "COMPILER-48";
    /**
     * Return is missing.
     */
    public static final String RETURN_REQUIRED                    = "COMPILER-49";
    /**
     * Could not find an operation on {0} and {1} resulting in {2} type.
     */
    public static final String INVALID_OPERATION                  = "COMPILER-50";
    /**
     * Variable {0} is already defined.
     */
    public static final String VAR_DEFINED                        = "COMPILER-51";
    /**
     * There is no "this".
     */
    public static final String NO_THIS                            = "COMPILER-52";
    /**
     * No "super" method is available.
     */
    public static final String NO_SUPER                           = "COMPILER-53";
    /**
     * The contribution type {0} must be parameterized.
     */
    public static final String MISSING_TYPE_PARAMETERS            = "COMPILER-54";
    /**
     * Method or function type requires complete parameter and return type information.
     */
    public static final String MISSING_PARAM_INFORMATION          = "COMPILER-55";
    /**
     * Could not find a matching method or function "{0}" for type "{1}".
     */
    public static final String MISSING_METHOD                     = "COMPILER-56";
    /**
     * Could not find an "outer this" named "{0}".
     */
    public static final String MISSING_RELATIVE                   = "COMPILER-57";
    /**
     * Incompatible target type {0} for the method {1}.
     */
    public static final String INVALID_METHOD_TARGET              = "COMPILER-58";
    /**
     * The "this." prefix must be followed by a parent class or parent property identity.
     */
    public static final String INVALID_OUTER_THIS                 = "COMPILER-59";
    /**
     * Because a previous argument specified a parameter name, the argument {0} must specify a
     * parameter name.
     */
    public static final String ARG_NAME_REQUIRED                  = "COMPILER-60";
    /**
     * Variable declaration cannot use conditional assignment.
     */
    public static final String VAR_DECL_COND_ASN_ILLEGAL          = "COMPILER-61";
    /**
     * No-parameter constructor required for {0}.
     */
    public static final String DEFAULT_CONSTRUCTOR_REQUIRED       = "COMPILER-62";
    /**
     * Signature {0} is ambiguous.
     */
    public static final String SIGNATURE_AMBIGUOUS                = "COMPILER-63";
    /**
     * Type {0} has more than one default value for the type.
     */
    public static final String DUPLICATE_DEFAULT_VALUE            = "COMPILER-64";
    /**
     * Could not find a matching constructor for type "{0}".
     */
    public static final String MISSING_CONSTRUCTOR                = "COMPILER-65";
    /**
     * Tuple type has an unexpected number of field types; {0} expected, {1} found.
     */
    public static final String TUPLE_TYPE_WRONG_ARITY             = "COMPILER-66";
    /**
     * Expression yields the type "{1}" that does not support the "{0}" operator.
     */
    public static final String MISSING_OPERATOR                   = "COMPILER-67";
    /**
     * Expression yields the type "{1}" that does not support the "{0}" operator with the {2}
     * specified parameters.
     */
    public static final String MISSING_OPERATOR_SIGNATURE         = "COMPILER-68";
    /**
     * The use of the "{0}" operator does not resolve to a single, unambiguous operator
     * implementation on the type "{1}".
     */
    public static final String AMBIGUOUS_OPERATOR_SIGNATURE       = "COMPILER-69";
    /**
     * The expression cannot be assigned to.
     */
    public static final String ASSIGNABLE_REQUIRED                = "COMPILER-70";
    /**
     * The left-hand-side of the Elvis expression is not nullable.
     */
    public static final String ELVIS_NOT_NULLABLE                 = "COMPILER-71";
    /**
     * The left-hand-side of the Elvis expression is only nullable.
     */
    public static final String ELVIS_ONLY_NULLABLE                = "COMPILER-72";
    /**
     * Short-circuiting expressions are not allowed in this context.
     */
    public static final String SHORT_CIRCUIT_ILLEGAL              = "COMPILER-73";
    /**
     * The expression on the left-hand-side of the colon does not have the potential to use the
     * expression on the right-hand-side.
     */
    public static final String SHORT_CIRCUIT_REQUIRED             = "COMPILER-74";
    /**
     * A "switch" can only contain one "default" statement.
     */
    public static final String SWITCH_DEFAULT_DUPLICATE           = "COMPILER-75";
    /**
     * A "switch" expression must contain a "default" statement.
     */
    public static final String SWITCH_DEFAULT_REQUIRED            = "COMPILER-76";
    /**
     * The "switch" contains more than one "case" statement for the value: {0}.
     */
    public static final String SWITCH_CASE_DUPLICATE              = "COMPILER-77";
    /**
     * A "switch" requires a constant value for the "case" statement.
     */
    public static final String SWITCH_CASE_CONSTANT_REQUIRED      = "COMPILER-78";
    /**
     * A "switch" must begin with a "case" statement.
     */
    public static final String SWITCH_CASE_EXPECTED               = "COMPILER-79";
    /**
     * A "switch" cannot end with a "case" statement.
     */
    public static final String SWITCH_CASE_DANGLING               = "COMPILER-80";
    /**
     * The variable {0} is not definitely assigned.
     */
    public static final String VAR_UNASSIGNED                     = "COMPILER-81";
    /**
     * The variable {0} cannot be assigned to.
     */
    public static final String VAR_ASSIGNMENT_ILLEGAL             = "COMPILER-82";
    /**
     * Name required.
     */
    public static final String NAME_REQUIRED                      = "COMPILER-83";
    /**
     * Wrong number of arguments: {0} expected, {1} found.
     */
    public static final String ARGUMENT_WRONG_COUNT               = "COMPILER-84";
    /**
     * Parameter name is a duplicate: {0}.
     */
    public static final String DUPLICATE_PARAMETER                = "COMPILER-85";
    /**
     * Parameter types must be specified.
     */
    public static final String PARAMETER_TYPES_REQUIRED           = "COMPILER-86";
    /**
     * Auto-narrowing override ('!') is not allowed.
     */
    public static final String AUTO_NARROWING_ILLEGAL             = "COMPILER-87";
    /**
     * Could not find the specified label "{0}".
     */
    public static final String MISSING_GOTO_LABEL                 = "COMPILER-88";
    /**
     * Could not find an enclosing "for", "do", "while", or "switch" statement.
     */
    public static final String MISSING_GOTO_TARGET                = "COMPILER-89";
    /**
     * A "continue" statement can only be applied to a "for", "do", "while", or "switch" statement.
     */
    public static final String ILLEGAL_CONTINUE_TARGET            = "COMPILER-90";
    /**
     * The expression type is not nullable: "{0}".
     */
    public static final String EXPRESSION_NOT_NULLABLE            = "COMPILER-91";
    /**
     * The types "{0}" and "{1}" are not comparable.
     */
    public static final String TYPES_NOT_COMPARABLE               = "COMPILER-92";
    /**
     * A duplicate name is used for a label: "{0}"
     */
    public static final String DUPLICATE_LABEL                    = "COMPILER-93";
    /**
     * The specified label variable "{0}" is not available for label "{1}".
     */
    public static final String LABEL_VARIABLE_ILLEGAL             = "COMPILER-94";
    /**
     * Unexpected number of assignments; minimum is {0} and maximum is {1}.
     */
    public static final String INVALID_LVALUE_COUNT               = "COMPILER-95";
    /**
     * Index value {0} out-of-range; must be between {1} and {2} (inclusive).
     */
    public static final String INVALID_INDEX                      = "COMPILER-95";
    /**
     * The anonymous inner class is of an invalid type.
     */
    public static final String INVALID_ANON_CLASS_TYPE            = "COMPILER-96";
    /**
     * Anonymous inner class cannot extend both {0} and {1}.
     */
    public static final String ANON_CLASS_EXTENDS_MULTI           = "COMPILER-97";
    /**
     * Anonymous inner class cannot extend a class of the {0} category.
     */
    public static final String ANON_CLASS_EXTENDS_ILLEGAL         = "COMPILER-98";
    /**
     * Anonymous inner class is declared such that it must be both mutable and immutable.
     */
    public static final String ANON_CLASS_MUTABILITY_CONFUSED     = "COMPILER-99";
    /**
     * An anonymous inner class may not specify a union type.
     */
    public static final String ANON_CLASS_EXTENDS_UNION           = "COMPILER-100";
    /**
     * The initialization of the property {0} is implied by a constructor parameter, but the
     * property does not exist or is not settable.
     */
    public static final String IMPLICIT_PROP_MISSING              = "COMPILER-101";
    /**
     * The initialization of the property {0} is implied by a constructor parameter, but the
     * property type does not match; the expected type is {1} but the property is of type {2}.
     */
    public static final String IMPLICIT_PROP_WRONG_TYPE           = "COMPILER-102";
    /**
     * The implicit super class constructor from {0} does not exist on the class {1}.
     */
    public static final String IMPLICIT_SUPER_CONSTRUCTOR_MISSING = "COMPILER-103";
    /**
     * The "super" function has been used as if it were a normal object reference;
     * it is normally used as a "super(...)" function call.
     */
    public static final String INVALID_SUPER_REFERENCE            = "COMPILER-104";
    /**
     * The import name {0} is the same as the name of an existing variable.
     */
    public static final String IMPORT_NAME_COLLISION              = "COMPILER-105";
    /**
     * The import {0} does not refer to an identity.
     */
    public static final String IMPORT_NOT_IDENTITY                = "COMPILER-106";
    /**
     * A "this" reference is required to access the {0} property of the {1} type.
     */
    public static final String NO_THIS_PROPERTY                   = "COMPILER-107";
    /**
     * A "this" reference is required to access the {0} method of the {1} type.
     */
    public static final String NO_THIS_METHOD                     = "COMPILER-108";
    /**
     * Missing @Override annotation on {0}: This virtual child has a super virtual child.
     */
    public static final String VIRTUAL_CHILD_OVERRIDE_MISSING     = "COMPILER-109";
    /**
     * Invalid @Override annotation on {0}: This virtual child does not have a super virtual child.
     */
    public static final String VIRTUAL_CHILD_OVERRIDE_ILLEGAL     = "COMPILER-110";
    /**
     * Illegal "extends" clause on {0}: This virtual child has a super virtual child.
     */
    public static final String VIRTUAL_CHILD_EXTENDS_ILLEGAL      = "COMPILER-111";
    /**
     * Illegal "extends" clause on interface {0}: A super virtual child class exists with the same name.
     */
    public static final String VIRTUAL_CHILD_EXTENDS_CLASS        = "COMPILER-112";
    /**
     * Illegal explicit "extends" clause on {0}: The virtual child super is implicit.
     */
    public static final String VIRTUAL_CHILD_EXTENDS_IMPLICIT     = "COMPILER-113";
    /**
     * A super virtual child interface exists of the same name {0}, and a class may not extend an interface.
     */
    public static final String VIRTUAL_CHILD_EXTENDS_INTERFACE    = "COMPILER-114";
    /**
     * Multiple super virtual child classes exists of the same name {0}, and a class may not extend
     * multiple classes.
     */
    public static final String VIRTUAL_CHILD_EXTENDS_MULTIPLE     = "COMPILER-115";
    /**
     * The "case" statement has an illegal number of values.
     */
    public static final String SWITCH_CASE_ILLEGAL_ARITY          = "COMPILER-116";
    /**
     * Expected either a "break" (to exit the switch) or "continue" (to fall through); a block within
     * a "switch" statement must not complete normally.
     */
    public static final String SWITCH_BREAK_OR_CONTINUE_EXPECTED  = "COMPILER-117";
    /**
     * The "catch" clause for {0} is unreachable because {1} was caught by a previous "catch" clause.
     */
    public static final String CATCH_TYPE_ALREADY_CAUGHT          = "COMPILER-118";
    /**
     * No access can be specified for the static property {0} in the method {1}.
     */
    public static final String STATIC_PROP_IN_METHOD_HAS_ACCESS   = "COMPILER-119";
    /**
     * Only private access can be specified for the property {0} in the method {1}.
     */
    public static final String PROP_IN_METHOD_NOT_PRIVATE         = "COMPILER-120";
    /**
     * The "set" access must not be specified on the static property {0} on {1}.
     */
    public static final String STATIC_PROP_HAS_SETTER_ACCESS      = "COMPILER-121";
    /**
     * The "set" access is more accessible than the "get" access for property {0} on {1}.
     */
    public static final String PROP_SETTER_ACCESS_TOO_ACCESSIBLE  = "COMPILER-122";
    /**
     * Type {0} doesn't have a default value. Use {@code new Array<Element>(...)} instead.
     */
    public static final String NO_DEFAULT_VALUE                   = "COMPILER-123";
    /**
     * Name is reserved: {0}.
     */
    public static final String NAME_RESERVED                      = "COMPILER-124";
    /**
     * Function is not allowed: {0}.
     */
    public static final String FUNCTION_NOT_ALLOWED               = "COMPILER-125";
    /**
     * Function cannot be abstract: {0}.
     */
    public static final String FUNCTION_BODY_MISSING              = "COMPILER-126";
    /**
     * Abstract function cannot be called directly: {0}.
     */
    public static final String ILLEGAL_FUNKY_CALL                 = "COMPILER-127";
    /**
     * The condition for a "while" loop must not evaluate to a constant "False".
     */
    public static final String ILLEGAL_WHILE_CONDITION            = "COMPILER-128";
    /**
     * The name {0} is not a function.
     */
    public static final String ILLEGAL_INVOCATION                 = "COMPILER-129";
    /**
     * The short-circuited expression is always "Null".
     */
    public static final String SHORT_CIRCUIT_ALWAYS_NULL          = "COMPILER-130";
    /**
     * The delegation property {0} does not exist.
     */
    public static final String DELEGATE_PROP_MISSING              = "COMPILER-131";
    /**
     * The delegation type for the property {0} does not match; the expected type is {1},
     * but the property is of type {2}.
     */
    public static final String DELEGATE_PROP_WRONG_TYPE           = "COMPILER-132";
    /**
     * Method {0} already exists.
     */
    public static final String DUPLICATE_METHOD                   = "COMPILER-133";
    /**
     * The evaluating expression {0} has a type of "ecstasy.Type"; it cannot match type {1}.
     */
    public static final String NOT_TYPE_OF_TYPE                   = "COMPILER-134";
    /**
     * A simple formal type is expected.
     */
    public static final String INVALID_FORMAL_TYPE_IDENTITY       = "COMPILER-135";
    /**
     * Dynamic type parameters are not supported.
     */
    public static final String UNSUPPORTED_DYNAMIC_TYPE_PARAMS    = "COMPILER-136";
    /**
     * The evaluating expression {0} has a type of {1}; it always matches type {2}.
     */
    public static final String TYPE_MATCHES_ALWAYS                = "COMPILER-137";
    /**
     * Possible name collision: an attempt to use function {0} defined at {1} as an invocation target.
     */
    public static final String SUSPICIOUS_FUNCTION_USE            = "COMPILER-138";
    /**
     * Illegal usage of the method {0} with a conditional return type.
     */
    public static final String CONDITIONAL_RETURN_NOT_ALLOWED      = "COMPILER-139";
    /**
     * Annotation {0} is not applicable to {1}.
     */
    public static final String ANNOTATION_NOT_APPLICABLE           = "COMPILER-140";
    /**
     * The argument name is not allowed.
     */
    public static final String ILLEGAL_ARG_NAME                    = "COMPILER-141";
    /**
     * Method name {0} collides with a property of the same name on class {1}.
     */
    public static final String METHOD_NAME_COLLISION               = "COMPILER-142";
    /**
     * Property name {0} collides with a method of the same name on class {1}.
     */
    public static final String PROPERTY_NAME_COLLISION             = "COMPILER-143";
    /**
     * Function {0} refers to a generic type {1}.
     */
    public static final String GENERIC_FUNCTION_TYPE_NOT_ALLOWED   = "COMPILER-144";
    /**
     * Unresolvable type parameter(s): {0}.
     */
    public static final String TYPE_PARAMS_UNRESOLVABLE            = "COMPILER-145";
    /**
     * Property reference ({@code &}) is invalid.
     */
    public static final String INVALID_PROPERTY_REF                = "COMPILER-146";
    /**
     * Validator cannot be abstract.
     */
    public static final String VALIDATOR_BODY_MISSING              = "COMPILER-147";
    /**
     * A duplicate name is used for a class or package: {0}
     */
    public static final String DUPLICATE_NAME                      = "COMPILER-148";
    /**
     * Virtual child {0} cannot be new'ed until after the parent has been constructed.
     */
    public static final String PARENT_NOT_CONSTRUCTED              = "COMPILER-149";
    /**
     * Parameter {0} ({1}) type mismatch for method {2}; required {3}, actual {4}.
     */
    public static final String INCOMPATIBLE_PARAMETER_TYPE         = "COMPILER-150";
    /**
     * Return type mismatch for method {0}; required {1}, actual {2}.
     */
    public static final String INCOMPATIBLE_RETURN_TYPE            = "COMPILER-151";
    /**
     * Return count mismatch for method {0}; required {1}, actual {2}.
     */
    public static final String INCOMPATIBLE_RETURN_COUNT           = "COMPILER-152";
    /**
     * Argument {0} must have a default value.
     */
    public static final String DEFAULT_VALUE_REQUIRED              = "COMPILER-153";
    /**
     * The Map constant contains duplicate keys: {0}.
     */
    public static final String MAP_KEYS_DUPLICATE                  = "COMPILER-154";
    /**
     * Non-terminating loop.
     */
    public static final String INFINITE_LOOP                       = "COMPILER-155";
    /**
     * Construct target {0} is not in the inheritance chain.
     */
    public static final String INVALID_CONSTRUCT_TARGET            = "COMPILER-156";
    /**
     * Super class constructor is skipped.
     */
    public static final String SUPER_CONSTRUCTOR_SKIPPED           = "COMPILER-157";
    /**
     * An assertion used as an expression must throw (must not complete).
     */
    public static final String ASSERT_EXPRESSION_MUST_THROW        = "COMPILER-158";
    /**
     * An "outer" reference to {0} is required to access the {1} property.
     */
    public static final String NO_OUTER_PROPERTY                   = "COMPILER-159";
    /**
     * An "outer" reference to {0} is required to access the {1} method.
     */
    public static final String NO_OUTER_METHOD                     = "COMPILER-160";
    /**
     * Virtual constructor must be public and abstract.
     */
    public static final String ILLEGAL_VIRTUAL_CONSTRUCTOR         = "COMPILER-161";
    /**
     * Property {0} on the {1} type is not accessible.
     */
    public static final String PROPERTY_INACCESSIBLE               = "COMPILER-162";
    /**
     * Illegal literal value: {0}.
     */
    public static final String BAD_LITERAL                         = "COMPILER-163";
    /**
     * The Set constant contains duplicate values: {0}.
     */
    public static final String SET_VALUES_DUPLICATE                = "COMPILER-164";
    /**
     * Injection cannot be combined with any other Ref annotations.
     */
    public static final String ANNOTATED_INJECTION                 = "COMPILER-165";
    /**
     * Constant {0} refers to a generic type {1}.
     */
    public static final String GENERIC_PROPERTY_TYPE_NOT_ALLOWED   = "COMPILER-166";
    /**
     * An explicitly asynchronous invocation "^()" is indicated, but an invocation is not actually
     * being performed.
     */
    public static final String ASYNC_NOT_ALLOWED                   = "COMPILER-167";
    /**
     * Switch expression return types are not uniform.
     */
    public static final String SWITCH_TYPES_NONUNIFORM             = "COMPILER-168";
    /**
     * {0} is not an instantiable abstract type.
     */
    public static final String NEW_ABSTRACT_TYPE                   = "COMPILER-169";
    /**
     * {0} is not an instantiable abstract type.
     */
    public static final String NEW_SINGLETON_TYPE                  = "COMPILER-170";
    /**
     * {0} is not an instantiable type because it contains an abstract property {1}.
     */
    public static final String NEW_ABSTRACT_PROPERTY               = "COMPILER-171";
    /**
     * {0} is not an instantiable type because it contains an abstract method {1}.
     */
    public static final String NEW_ABSTRACT_METHOD                 = "COMPILER-172";
    /**
     * {0} is not an instantiable type because its child {1} contains an abstract property {2}.
     */
    public static final String NEW_ABSTRACT_CHILD_PROPERTY         = "COMPILER-173";
    /**
     * {0} is not an instantiable type because its child {1} contains an abstract method {2}.
     */
    public static final String NEW_ABSTRACT_CHILD_METHOD           = "COMPILER-174";
    /**
     * {0} is not a virtual child to the provided parent type {1}.
     */
    public static final String NEW_UNRELATED_PARENT                = "COMPILER-175";
    /**
     * The method {0} cannot be called from within construct() because "this" is a reference to the
     * struct, and not to the object.
     */
    public static final String INVALID_CALL_FROM_CONSTRUCT         = "COMPILER-176";
    /**
     * Method {0} on the {1} type is not accessible.
     */
    public static final String METHOD_INACCESSIBLE                 = "COMPILER-177";
    /**
     * Possible name collision: an attempt to use property {0} defined at {1} as a function.
     */
    public static final String SUSPICIOUS_PROPERTY_USE             = "COMPILER-178";
    /**
     * Type parameter {0} inaccessible from static child class {1}.
     */
    public static final String TYPE_PARAMS_INACCESSIBLE            = "COMPILER-179";
    /**
     * The form of the expression cannot be used as a statement.
     */
    public static final String EXPRESSION_NOT_STATEMENT            = "COMPILER-180";
    /**
     * Too many conditions for an "is" switch.
     */
    public static final String SWITCH_OVERFLOW                     = "COMPILER-181";
    /**
     * Method on a singleton class cannot be abstract: {0}.
     */
    public static final String METHOD_BODY_MISSING                 = "COMPILER-182";
    /**
     * {0} is a formal type; use "new {0}(...)" instead of "{0}.new(...)".
     */
    public static final String NEW_INVALID_FORMAL                  = "COMPILER-183";
    /**
     * The literal path expression type is ambiguous; specify a literal type prefix, such as "Path:",
     * "FileStore:", "Directory:", or "Path:".
     */
    public static final String AMBIGUOUS_PATH_TYPE                 = "COMPILER-184";
    /**
     * Circular value initializer for property {0}.
     */
    public static final String CIRCULAR_INITIALIZER                = "COMPILER-185";
    /**
     * The "super" function is not defined within a non-virtual constructor.
     */
    public static final String NON_VIRTUAL_SUPER                   = "COMPILER-186";
    /**
     * The evaluating expression {0} of type {1} can never match type {2}.
     */
    public static final String TYPE_MATCHES_NEVER                  = "COMPILER-187";
    /**
     * The specified arguments for the constructor of the contribution are unused.
     */
    public static final String CONTRIBUTION_PARAMS_UNEXPECTED      = "COMPILER-188";
    /**
     * Property {0} is reserved and cannot be overridden.
     */
    public static final String PROPERTY_NAME_RESERVED              = "COMPILER-189";
    /**
     * Property {0} collides with a property of the same name but different type on {1}.
     */
    public static final String PROPERTY_TYPE_COLLISION             = "COMPILER-190";
    /**
     * A "switch" cannot end with a "continue" statement.
     */
    public static final String SWITCH_CONTINUE_NOT_EXPECTED        = "COMPILER-191";
    /**
     * Singleton type required.
     */
    public static final String SINGLETON_REQUIRED                  = "COMPILER-192";
    /**
     * The "using" clause must specify an implementation of the ResourceProvider interface.
     */
    public static final String INJECTOR_REQUIRED                   = "COMPILER-193";
    /**
     * The delegation target must be a property.
     */
    public static final String DELEGATE_INVALID                    = "COMPILER-194";
    /**
     * A super method indicated by @Override cannot be found.
     */
    public static final String SUPER_MISSING                       = "COMPILER-195";
    /**
     * A "try" must have either "catch" or "finally" block.
     */
    public static final String TRY_WITHOUT_CATCH                   = "COMPILER-196";
    /**
     * Attempt to mutate the captured variable {0}. (If intended, add the "@Volatile" annotation.)
     */
    public static final String WRITEABLE_CAPTURE                   = "COMPILER-197";
    /**
     * Invalid annotation combination: {0} and {1} are incompatible.
     */
    public static final String INVALID_ANNOTATIONS_COMBO           = "COMPILER-198";
    /**
     * A resource (file or directory) is missing.
     */
    public static final String MISSING_RESOURCE                    = "COMPILER-199";
    /**
     * Parameter {0} ({1}) points to a missing resource {2}.
     */
    public static final String MISSING_PARAM_RESOURCE              = "COMPILER-200";
    /**
     * Property {0} is assigned to itself.
     */
    public static final String PROP_SELF_ASSIGNED                  = "COMPILER-201";
    /**
     * Read-only property {0} cannot be initialized.
     */
    public static final String PROP_READONLY_INIT                  = "COMPILER-202";
    /**
     * Virtual child {0} construction requires a parent instance.
     */
    public static final String PARENT_MISSING                      = "COMPILER-203";
    /**
     * Only interfaces or const objects can be injected.
     */
    public static final String INVALID_INJECTION_TYPE              = "COMPILER-204";
    /**
     * The "{0}" operator is not supported for a Nullable type.
     */
    public static final String OPERATOR_NOT_NULLABLE               = "COMPILER-205";
    /**
     * The static property "{0}" cannot be assigned to; static properties are constant once
     * initialized.
     */
    public static final String STATIC_PROP_NOT_ASSIGNABLE          = "COMPILER-206";
    /**
     * The "switch" conditions produce {0} results, but the case arity is only {1}. The parenthesis
     * around the case values might be missing.
     */
    public static final String SWITCH_CONDITION_ILLEGAL_ARITY      = "COMPILER-207";
    /**
     * As the result of a short-circuiting conditional operator, the expression is unreachable. This
     * may indicate an operator precedence error in the expression, and parenthesis may be required
     * to enforce the desired precedence.
     */
    public static String EXPRESSION_UNREACHABLE                    = "COMPILER-208";
    /**
     * The "construct" call can only be made from within a constructor.
     */
    public static final String INVALID_CONSTRUCT_CALL              = "COMPILER-209";
    /**
     * The "{0}" contribution specifies constructor arguments, but no shorthand constructor
     * parameters exist for "{1}".
     */
    public static final String CONTRIBUTION_PARAMS_UNAVAILABLE     = "COMPILER-210";
    /**
     * The shorthand default for "{0}" is unused because the explicit constructor has no matching
     * default.
     */
    public static final String CONSTRUCTOR_PARAM_DEFAULT_MISMATCH  = "COMPILER-211";
    /**
     * The explicit constructor does not specify a default value for "{0}", but the shorthand
     * constructor specifies the value "{1}".
     */
    public static final String CONSTRUCTOR_PARAM_DEFAULT_INVALID  = "COMPILER-212";
    /**
     * {0} is not yet implemented.
     */
    public static final String NOT_IMPLEMENTED                     = "COMPILER-NI";
}
