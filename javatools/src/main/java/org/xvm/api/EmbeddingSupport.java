package org.xvm.api;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;

import java.time.Instant;

import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.FileStructure;
import org.xvm.asm.LinkedRepository;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.Version;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.compiler.InstantRepository;
import org.xvm.compiler.Source;

import org.xvm.compiler.ast.InvocationExpression;
import org.xvm.compiler.ast.NewExpression;
import org.xvm.compiler.ast.PropertyDeclarationStatement;
import org.xvm.compiler.ast.StatementBlock;
import org.xvm.compiler.ast.bindings.CursorBinding;
import org.xvm.compiler.ast.bindings.InitializerBinding;
import org.xvm.compiler.ast.bindings.InvocationBinding;
import org.xvm.compiler.ast.partial.IncompleteStatement;

import org.xvm.runtime.Debugger;
import org.xvm.runtime.SessionDebugger;

import org.xvm.tool.Console;
import org.xvm.tool.ModuleInfo;

import org.xvm.util.Severity;

import static java.util.Objects.requireNonNull;

import static org.xvm.asm.ErrorListener.NOWHERE;
import static org.xvm.asm.ErrorListener.at;
import static org.xvm.util.Handy.quoted;

/**
 * A class used to support embedding Ecstasy tools. This implementation uses the Connector API to
 * run a long-running Ecstasy application (in "Container Zero") that is responsible for spinning up
 * any number of child containers to "run()" modules. EmbeddingSupport is a singleton, but it does
 * require configuration; specifically, it requires a Module Repository from which to load the core
 * Ecstasy classes. Without configuration, EmbeddingSupport will attempt to locate the core Ecstasy
 * classes in the lib/ and javatools/ directories of the XDK that the "XDK_HOME" environment
 * variable names. That shared repository reports to the listener of the operation reading it.
 * Lookups outside such an operation use the system logger.
 *
 * <p>EmbeddingSupport is a singleton because running a module requires the interpreter, whose state
 * is shared by the whole JVM. For the same reason, its core repository can be configured only once,
 * and configuration must complete before compilation or execution begins.
 *
 * <p>Compiling does not need the interpreter. The compile methods here compile through a
 * {@link ModuleCompiler} over the configured core repository, so they take turns with the other
 * compilations over that repository object, as ModuleCompiler describes. To compile against
 * another core repository, create a ModuleCompiler for it.
 */
public class EmbeddingSupport {
    // ----- internal (construction etc.) ----------------------------------------------------------

    /**
     * Internal constructor.
     */
    EmbeddingSupport() {}

    /**
     * Internal singleton implementation.
     */
    private static class Singleton {
        static final EmbeddingSupport instance = new EmbeddingSupport();
    }

    private static final Object LOCK = new Object();

    private volatile boolean configured;
    private ModuleRepository cfgRepo;
    private ModuleCompiler   compiler;
    private String           cfgInjector;
    private Engine           engine;
    private Control          tests;

    /**
     * Build a read-only repository over whichever of the given directories exist. It is the one
     * that {@link #verifyConfigured} makes when no host configured one.
     *
     * @param errs  the ErrorListener to report a module file that cannot be read to
     * @param dirs  the directories, in search order
     *
     * @return the repository, or null if none of the directories exist
     */
    private static ModuleRepository repoOver(ErrorListener errs, File... dirs) {
        var list = Arrays.stream(dirs)
                .filter(File::isDirectory)
                .<ModuleRepository>map(dir -> new DirRepository(dir, true, errs))
                .toList();
        return switch (list.size()) {
            case 0  -> null;
            case 1  -> list.getFirst();
            default -> new LinkedRepository(list.toArray(ModuleRepository.NO_REPOS));
        };
    }

    /**
     * A snapshot of what the compiler is holding on to.
     *
     * <p>An embedding host that keeps a compiler alive across many compilations - a language server
     * is the obvious one - needs some way to see whether it is accumulating. These are the cheap
     * numbers: taking them costs a field read and a repository listing, so a host can log one per
     * compilation without measuring itself instead of the compiler.
     *
     * @param modules        how many modules the configured repository offers
     * @param constants      how many constants are interned in the current pool
     * @param invalidations  how many times cached type information has been invalidated
     * @param heapBytes      used heap, which is the JVM's figure and not the compiler's alone
     */
    public record Footprint(int modules, int constants, int invalidations, long heapBytes) {
        /**
         * @return the compiler's counts; the heap is left out, since a host that logs a compile
         *         logs the heap around it
         */
        @Override
        public String toString() {
            return "modules=" + modules + ", constants=" + constants +
                    ", invalidations=" + invalidations;
        }
    }

    /**
     * Take a {@link Footprint} without selecting a compilation's pool. This does not initialize
     * the runtime; pool counts are zero. Use {@link #footprint(Compilation)} for compiler counts.
     *
     * @return the snapshot; the counts are zero where nothing has been configured or built yet
     */
    public Footprint footprint() {
        return footprint(null);
    }

    /**
     * Take a passive snapshot of a compilation's pool and the configured repository.
     *
     * @param compilation  the compilation to measure, or null for repository and heap counts only
     *
     * @return the snapshot; pool counts are zero if no file structure was built
     */
    public Footprint footprint(Compilation compilation) {
        return footprint(compilation, active.orElse(LOG_WARNINGS));
    }

    /**
     * Take the same snapshot as {@link #footprint(Compilation)}, with a listener for warnings
     * encountered while listing the automatically configured XDK. Without an explicit listener,
     * these warnings go to the enclosing operation's listener or the system logger. A repository
     * supplied by the host always uses its own listener.
     *
     * @param compilation  the compilation to measure, or null for repository and heap counts only
     * @param errs         the listener for warnings from the automatic XDK
     *
     * @return the snapshot, without configuring the XDK or starting the runtime
     */
    public Footprint footprint(Compilation compilation, @NotNull ErrorListener errs) {
        requireNonNull(errs, "errs");
        var repo = getConfiguredRepository();
        int modules = repo == null ? 0 : ScopedValue.where(active, errs).call(() -> repo.getModuleNames().size());
        var pool = compilation == null ? null : compilation.pool();
        var runtime = Runtime.getRuntime();
        return new Footprint(modules, pool == null ? 0 : pool.size(), pool == null ? 0 : pool.getInvalidationCount(),
                runtime.totalMemory() - runtime.freeMemory());
    }

    private static final ErrorListener LOG_WARNINGS = err ->
            System.getLogger(EmbeddingSupport.class.getName()).log(System.Logger.Level.WARNING, err::getMessage);

    private final ScopedValue<ErrorListener> active = ScopedValue.newInstance();

    private void report(ErrorInfo report) {
        active.orElse(LOG_WARNINGS).log(report);
    }

    /**
     * Bind the caller only for this operation. A nested call restores its caller on return,
     * including when the operation or the listener throws.
     */
    private <T> T withRepository(ErrorListener errs, ScopedValue.CallableOp<T, RuntimeException> operation) {
        return ScopedValue.where(active, errs).call(() -> {
            verifyConfigured();
            return operation.call();
        });
    }

    private void verifyConfigured() {
        if (!configured) {
            // attempt to auto-configure, under the lock so that threads that find the instance
            // unconfigured at the same time configure it once; an XDK keeps its libraries in lib/
            // and the two modules the compiler bootstraps against - the turtle, mack.xtclang.org,
            // and the native bridge - in javatools/
            synchronized (LOCK) {
                String home = System.getenv("XDK_HOME");
                if (!configured && home != null) {
                    var dirHome = new File(home);
                    var repo = repoOver(this::report, new File(dirHome, "lib"),
                            new File(dirHome, "javatools"));
                    if (repo != null) {
                        configure(repo, null);
                    }
                }
            }

            if (!configured) {
                throw new IllegalStateException("EmbeddingSupport has not been configured, and the"
                        + " \"XDK_HOME\" environment variable is missing or invalid");
            }
        }
    }

    /**
     * @return true when the JIT implementation is complete and can be used by EmbeddingSupport
     */
    private boolean useJit() {
        return false;
    }

    /**
     * @return the Connector instance
     */
    public Connector ensureConnector() {
        return engine().connector();
    }

    /**
     * @return the engine that runs this instance's modules, which is started on first use
     */
    private Engine engine() {
        synchronized (LOCK) {
            if (engine == null) {
                if (tests != null) {
                    throw new IllegalStateException("Tests are running in this JVM");
                }
                engine = useJit() ? new JitEngine(cfgRepo) : new InterpreterEngine(cfgRepo);
            }
            return engine;
        }
    }

    /**
     * Create the connector of another runtime, for a run that cannot share the engine's.
     *
     * @param repository  the repository to load the runtime's modules and the program's from
     * @param debugger    (optional) the runtime's debugger; see {@link #checkDebugger}
     *
     * @return the connector, which is not started
     */
    private Connector createConnector(ModuleRepository repository, Debugger debugger) {
        return useJit()
                ? JitEngine.createConnector(repository)
                : InterpreterEngine.createConnector(repository, debugger == null ? Debugger.NONE : debugger);
    }

    /**
     * Refuse a debugger that the engine cannot run a program under.
     *
     * @param debugger  (optional) the debugger to run a program under
     */
    private void checkDebugger(Debugger debugger) {
        if (debugger != null && useJit()) {
            throw new UnsupportedOperationException("Debugging requires the interpreter");
        }
    }

    /**
     * Shut down this instance's runtime, if it has one, so that it can be collected; a later run
     * starts another. The singleton's runtime lasts as long as the JVM; this is for the tests,
     * which make instances of their own.
     */
    @TestOnly
    void shutdown() {
        synchronized (LOCK) {
            if (engine != null) {
                engine.connector().shutdown();
                engine = null;
            }
        }
    }

    /**
     * Diagnostics for a host that keeps the runtime across runs: the external consoles that runs
     * registered and that are still registered. A run releases its console when it ends, so this is
     * zero between runs; JIT runs register none.
     *
     * @return the number of registered external consoles
     */
    public int registeredConsoles() {
        synchronized (LOCK) {
            return engine == null ? 0 : engine.registeredConsoles();
        }
    }

    /**
     * Diagnostics for a host that keeps the runtime across runs: the threads of the runtime's own
     * pool, which runs share. The pool is fixed in size, so this is at most one thread per core.
     * A thread that a pool thread starts, such as the JDK's for a CompletableFuture's timeout,
     * joins the pool's thread group but is not one of these; JIT runs have no pool.
     *
     * @return the number of threads in the runtime's pool
     */
    public int runtimeThreads() {
        synchronized (LOCK) {
            return engine == null ? 0 : engine.runtimeThreads();
        }
    }

    // ----- API -----------------------------------------------------------------------------------

    /**
     * @return the singleton EmbeddingSupport instance
     */
    public static EmbeddingSupport instance() {
        return Singleton.instance;
    }

    /**
     * Provide configuration for the underlying Ecstasy tools and libraries before compiling or
     * running a module. Repeating the same configuration is allowed; a conflicting configuration
     * is rejected. Passive configuration and footprint queries do not require initialization.
     *
     * @param coreRepo        the ModuleRepository to load the core libraries from
     * @param customInjector  (optional) "module:class" name of a custom injector implementation to
     *                        use to provide injectable resources in lieu of the default injector
     *                        for this implementation
     *
     * @return this configured host support instance
     */
    public EmbeddingSupport configure(@NotNull ModuleRepository coreRepo, String customInjector) {
        requireNonNull(coreRepo, "coreRepo");
        synchronized (LOCK) {
            if (configured) {
                if (!(Objects.equals(coreRepo, cfgRepo) && Objects.equals(customInjector, cfgInjector))) {
                    throw new IllegalStateException("configuration has been performed, and cannot be modified");
                }
            } else {
                cfgRepo     = coreRepo;
                compiler    = new ModuleCompiler(coreRepo);
                cfgInjector = customInjector;
                configured  = true;
            }
        }
        return this;
    }

    /**
     * @return true iff EmbeddingSupport has been configured
     */
    public boolean isConfigured() {
        return configured;
    }

    /**
     * @return the configured repository, or null if EmbeddingSupport has not been configured
     */
    public ModuleRepository getConfiguredRepository() {
        return configured ? cfgRepo : null;
    }

    /**
     * @return the "modulename:classname" of the default injector to use for all "run()" containers,
     *         or null to use EmbeddingSupport's built-in default injector
     */
    public String getConfiguredInjector() {
        return configured ? cfgInjector : null;
    }

    // ----- compiler support ----------------------------------------------------------------------

    /**
     * Compile a module that is in a String, against the configured core repository.
     *
     * @param source  the source code for an entire module to compile
     * @param input   (optional) the module repository to read any required modules from
     * @param errs    the ErrorListener to log any compiler messages to
     *
     * @return the resulting ModuleStructure, or null if a compiler error occurred
     *
     * @see ModuleCompiler#compile(String, ModuleRepository, ErrorListener)
     */
    public ModuleStructure compile(String source, ModuleRepository input, @NotNull ErrorListener errs) {
        return compileModule(new Source(source), input, errs).module();
    }

    /**
     * The outcome of compiling a source or module source tree.
     *
     * <p>A failed compilation keeps everything the attempt built, which is most of what a host
     * wants when it fails: the structures a verification error was raised against still exist,
     * and the pool they were interned in is the only way to reach them - to ask a type what
     * building its TypeInfo had to say, for instance.
     *
     * <p>Recovered source trees have not entered compiler passes. Traverse their children using
     * each root's Source; child parent pointers may not yet be installed. Binding maps are
     * immutable identity snapshots: keys and values compare by reference, not structural equality.
     *
     * @param module               the compiled module, or null if the compilation did not
     *                             succeed, as after an error or a cancellation after emission
     * @param file                 the file structure that was built, or null if it did not get
     *                             that far
     * @param ast                  the assembled source tree, or null if loading/parsing failed;
     *                             linked member trees retain their original Sources and positions
     * @param sourceTrees          available per-source syntax, including recovered trees on parse
     *                             failure; these are structural facts, not a promise of semantic
     *                             validity
     * @param callBindings         immutable call facts keyed by surviving invocation identity;
     *                             compiler objects remain worker-owned and must be copied before
     *                             concurrent use
     * @param functionBindings     validated function signatures with no selected runtime method;
     *                             ownership is the same as for callBindings
     * @param constructorBindings  validated constructor and argument provenance; the same ownership
     *                             rules apply, with no additional state on the construction AST
     * @param initializerBindings  successful constant-initializer facts anchored to surviving
     *                             source properties; no speculative clone nodes or contexts are
     *                             retained
     */
    public record Compilation(ModuleStructure module, FileStructure file, StatementBlock ast,
                              List<StatementBlock> sourceTrees,
                              Map<InvocationExpression, InvocationBinding> callBindings,
                              Map<InvocationExpression, InvocationBinding.FunctionCall> functionBindings,
                              Map<NewExpression, InvocationBinding> constructorBindings,
                              Map<PropertyDeclarationStatement, InitializerBinding> initializerBindings) {
        public Compilation {
            sourceTrees         = List.copyOf(sourceTrees);
            callBindings        = identitySnapshot(callBindings);
            functionBindings    = identitySnapshot(functionBindings);
            constructorBindings = identitySnapshot(constructorBindings);
            initializerBindings = identitySnapshot(initializerBindings);
        }

        /**
         * Represent file structures without a successful module or retained source tree.
         *
         * @param file  the file structure produced so far
         *
         * @return a partial compilation
         */
        public static Compilation forFile(FileStructure file) {
            return new Compilation(null, requireNonNull(file, "file"), null, List.of(),
                    Map.of(), Map.of(), Map.of(), Map.of());
        }

        /**
         * @return true iff a module came out of it
         */
        public boolean succeeded() {
            return module != null;
        }

        /**
         * @return the pool this compilation interned into, or null if there was no compilation
         */
        public ConstantPool pool() {
            return file == null ? null : file.getConstantPool();
        }

        /**
         * Walk the assembled source after successful loading/parsing.
         *
         * <p>A host that wants to say where something is has to come through here: a
         * {@link org.xvm.asm.Component} knows its name, its kind and its children, and nothing
         * about the text it was written in. Only the AST carries positions.
         *
         * @return the assembled source root, or null after loading/parsing errors; use
         *         {@link #sourceTrees()} for available structural syntax in that case
         */
        public StatementBlock parsed() {
            return ast;
        }
    }

    /**
     * Compile a module held in memory, and answer with everything the attempt produced.
     *
     * <p>The source's name is part of the identity of each diagnostic from it. A host that compiles
     * several documents that are not on disk, such as an editor's unsaved buffers, must give each
     * one its own name, as in {@code new Source(text, uri)}. Otherwise two problems at the same
     * offset in different documents have the same identity, and a listener that deduplicates
     * diagnostics discards one of them.
     *
     * @param source  the source to compile, carrying whatever name it was created with
     * @param input   (optional) the module repository to read any required modules from
     * @param errs    the ErrorListener to log any compiler messages to
     *
     * @return the outcome; never null, though its parts may be
     */
    public Compilation compileModule(Source source, ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(source, "source");
        requireNonNull(errs, "errs");
        return withRepository(errs, () -> compiler.compileModule(source, input, errs));
    }

    /**
     * Compile a module's source tree using the same discovery, resource association and parse-tree
     * assembly as the CLI. The returned AST includes the member files with their original Sources.
     * Hosts may subclass {@link ModuleInfo} and override its protected {@code readSource(File)}
     * and {@code sourceEntries(File)} hooks to supply a consistent snapshot of unsaved text and
     * source membership. The default provider discovers and reads files from disk.
     *
     * @param sources  a fresh ModuleInfo for this attempt; do not reuse a previously parsed tree
     * @param input    the optional repository of compiled dependencies
     * @param errs     the listener for this compilation
     *
     * @return the outcome, including the linked AST when source loading succeeded
     */
    public Compilation compileModule(ModuleInfo sources, ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(sources, "sources");
        requireNonNull(errs, "errs");
        return withRepository(errs, () -> compiler.compileModule(sources, input, errs));
    }

    /**
     * A successfully resolved declaration graph, before expression validation and code generation.
     * It contains no executable artifact. The calling worker exclusively owns these structures and
     * may inspect TypeInfo with its listener; ordinary compilation still validates every body.
     *
     * @param file         the file structure containing the resolved declarations
     * @param ast          the assembled source tree
     * @param sourceTrees  the available per-source trees, retained in source order
     */
    public record DeclarationAnalysis(FileStructure file, StatementBlock ast, List<StatementBlock> sourceTrees) {
        public DeclarationAnalysis {
            requireNonNull(file, "file");
            requireNonNull(ast, "ast");
            sourceTrees = List.copyOf(sourceTrees);
        }

        /**
         * Obtain the pool that owns these resolved declarations.
         *
         * @return the constant pool owned by this declaration analysis
         */
        public ConstantPool pool() {
            return file.getConstantPool();
        }
    }

    /**
     * Resolve one source's declarations in a fresh attempt. Body errors are outside this
     * operation's scope; syntax, linkage, declaration errors and cancellation prevent a result.
     *
     * @param source  the source to parse
     * @param input   optional compiled dependencies
     * @param errs    the host listener
     * @return resolved declarations, never a compiled module
     */
    public Optional<DeclarationAnalysis> analyzeDeclarations(Source source, ModuleRepository input,
                                                             @NotNull ErrorListener errs) {
        requireNonNull(source, "source");
        requireNonNull(errs, "errs");
        return withRepository(errs, () -> compiler.analyzeDeclarations(source, input, errs));
    }

    /**
     * Resolve a module tree's declarations using the same source/resource overlay contract as
     * {@link #compileModule(ModuleInfo, ModuleRepository, ErrorListener)}. Use a fresh ModuleInfo.
     *
     * @param sources  the module's source tree
     * @param input    optional compiled dependencies
     * @param errs     the host listener
     * @return resolved declarations, empty after any declaration failure or cancellation
     */
    public Optional<DeclarationAnalysis> analyzeDeclarations(ModuleInfo sources, ModuleRepository input,
                                                             @NotNull ErrorListener errs) {
        requireNonNull(sources, "sources");
        requireNonNull(errs, "errs");
        return withRepository(errs, () -> compiler.analyzeDeclarations(sources, input, errs));
    }

    /**
     * Facts retained by an explicit incomplete-source analysis, never a compiled module.
     *
     * <p>The available source syntax and sites may be unvalidated. A child expression supplies a
     * semantic fact only if validation succeeded (isValidated and a fitting TypeFit) and its
     * resolved target/type is available. Failed validation can leave placeholder types. An absent
     * pool means semantic analysis did not start. Cursor bindings copy visible scope and candidate
     * signatures/mappings fitted to written arguments; they never select the incomplete operation
     * or invent a missing argument/result. Consumers must copy facts while exclusively
     * owning the attempt, as with Compilation; ASTs and pools are not concurrent query objects.
     * Binding maps preserve reference identity for both keys and values and reject null entries.
     *
     * @param sourceTrees       available source syntax, including unvalidated recovered trees
     * @param sites             incomplete source sites retained by this attempt
     * @param pool              the attempt's constant pool, or null if semantic analysis did
     *                          not start
     * @param callBindings      validated method calls keyed by source invocation identity
     * @param cursorBindings    visible scope and candidate facts keyed by incomplete site identity
     * @param functionBindings  validated function signatures keyed by source invocation identity
     */
    public record PartialAnalysis(List<StatementBlock> sourceTrees, List<IncompleteStatement> sites,
                                  @Nullable ConstantPool pool,
                                  Map<InvocationExpression, InvocationBinding> callBindings,
                                  Map<IncompleteStatement, CursorBinding> cursorBindings,
                                  Map<InvocationExpression, InvocationBinding.FunctionCall> functionBindings) {
        /**
         * No facts: no source syntax and no sites, and no semantic analysis.
         */
        static final PartialAnalysis NONE = syntaxOnly(List.of());

        public PartialAnalysis {
            sourceTrees      = List.copyOf(sourceTrees);
            sites            = List.copyOf(sites);
            cursorBindings   = identitySnapshot(cursorBindings);
            callBindings     = identitySnapshot(callBindings);
            functionBindings = identitySnapshot(functionBindings);
        }

        /**
         * @param sourceTrees  the available per-source syntax trees, including recovered trees
         *
         * @return the syntax alone, without sites and without semantic analysis
         */
        static PartialAnalysis syntaxOnly(List<StatementBlock> sourceTrees) {
            return new PartialAnalysis(sourceTrees, List.of(), null, Map.of(), Map.of(), Map.of());
        }
    }

    /**
     * Analyze the intact prefix of one trailing incomplete expression statement at the end of a
     * single source module: a member-access dot or an unfinished call. Complete input has no
     * incomplete site and is not compiled, and other syntax errors prevent semantic analysis.
     * What the analysis supports, and how its diagnostics reach the host, is described in
     * javatools/lsp-compiler.md, under "Declaration analysis and unfinished source".
     *
     * @param source  a fresh named source for this attempt
     * @param input   the optional repository of compiled dependencies
     * @param errs    the host's diagnostic listener
     *
     * @return partial facts with no success/module artifact contract
     */
    public PartialAnalysis analyzeIncomplete(Source source, ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(source, "source");
        requireNonNull(errs, "errs");
        return withRepository(errs, () -> compiler.analyzeIncomplete(source, input, errs));
    }

    /**
     * Analyze an incomplete member access, call, construction or declaration at an explicit source
     * position, including before existing closing braces or a semicolon. The source text is
     * unchanged and later declarations keep their positions; the cursor must come from
     * {@link Source#getPosition()} for this exact text. The editing contexts this supports, and
     * what recovery retains and what it doesn't, are described in javatools/lsp-compiler.md, under
     * "Declaration analysis and unfinished source".
     *
     * @param source  a fresh named source whose text remains unchanged during this attempt
     * @param cursor  the encoded source position at which to inspect incomplete syntax
     * @param input   compiled dependencies, or null to use only the configured core repository
     * @param errs    the host's diagnostic listener and abort policy
     *
     * @return retained source trees and available cursor/binding facts, without an
     *         executable module
     */
    public PartialAnalysis analyzeIncomplete(Source source, long cursor, ModuleRepository input,
                                             @NotNull ErrorListener errs) {
        requireNonNull(source, "source");
        requireNonNull(errs, "errs");
        return withRepository(errs, () -> compiler.analyzeIncomplete(source, cursor, input, errs));
    }

    /**
     * Analyze an explicit cursor in one file of a module snapshot. Uses the same source loading,
     * overlay and resource contract as
     * {@link #compileModule(ModuleInfo, ModuleRepository, ErrorListener)}. The cursor refers to the
     * selected file's snapshot, which may contain unsaved text. Neither this ModuleInfo nor its
     * parsed trees may be reused for another attempt or normal compilation. Only the recognized
     * cursor diagnostic is deferred during assembly; other source errors abort it.
     *
     * @param sources     a fresh module source snapshot for this attempt
     * @param sourceFile  the file in that snapshot containing the cursor
     * @param cursor      the selected position in the owning Source snapshot
     * @param input       the optional repository of compiled dependencies
     * @param errs        the diagnostic listener and abort policy for this operation
     *
     * @return retained syntax and any facts proved at the cursor; never a compiled module
     */
    public PartialAnalysis analyzeIncomplete(ModuleInfo sources, File sourceFile, long cursor,
                                            ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(sources, "sources");
        requireNonNull(errs, "errs");
        requireNonNull(sourceFile, "sourceFile");
        return withRepository(errs, () -> compiler.analyzeIncomplete(sources, sourceFile, cursor, input, errs));
    }

    /**
     * Compile a set of source modules against the configured core repository, and compile every
     * one of them, as {@link ModuleCompiler#compileModuleSet(ModuleSet)} does.
     *
     * @param set  the modules, each with the listener for its diagnostics, and the options
     *
     * @return each module's outcome, with the file of each module that compiled or was reused
     *
     * @throws IllegalStateException if not configured
     */
    public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set) {
        return compileModuleSet(set, ModuleSet.Planner.COMPILE_ALL);
    }

    /**
     * Compile a set of source modules against the configured core repository, as
     * {@link ModuleCompiler#compileModuleSet(ModuleSet, ModuleSet.Planner)} does. A warning about
     * the automatically configured XDK belongs to no module of the set, so each listener of the
     * set hears it once, unless the set's options suppress warnings.
     *
     * @param set      the modules, each with the listener for its diagnostics, and the options
     * @param planner  what the host decides of each module before it compiles, and hears of it
     *                 after
     *
     * @return each module's outcome, in build order, with the file of each module that compiled or
     *         was reused
     *
     * @throws IllegalStateException if not configured
     */
    public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set, @NotNull ModuleSet.Planner planner) {
        requireNonNull(set, "set");
        requireNonNull(planner, "planner");
        return withRepository(everyListener(set), () -> compiler.compileModuleSet(set, planner));
    }

    /**
     * @param set  the modules, each with its listener
     *
     * @return a listener that passes a diagnostic to each listener of the set once
     */
    private static ErrorListener everyListener(ModuleSet set) {
        List<ErrorListener> listeners = set.modules().stream().map(ModuleSet.SourceModule::errs).distinct().toList();
        boolean suppress = set.options().warnings() == ModuleSet.Warnings.SUPPRESS;
        return err -> {
            if (!suppress || err.getSeverity() != Severity.WARNING) {
                listeners.forEach(errs -> errs.log(err));
            }
        };
    }

    /**
     * Preserve node identity, reject null entries and detach from the collector.
     */
    private static <K, V> Map<K, V> identitySnapshot(Map<K, V> source) {
        var copy = new IdentityHashMap<K, V>();
        source.forEach((key, value) -> copy.put(requireNonNull(key), requireNonNull(value)));
        return Collections.unmodifiableMap(copy);
    }

    /**
     * The host's input for an embedded application's console.
     */
    @FunctionalInterface
    public interface ConsoleInput {
        /**
         * Input for a console that has none: reading a line is unsupported.
         */
        ConsoleInput NONE = _ -> {
            throw new UnsupportedOperationException("The console has no input");
        };

        /**
         * Read the next line. The runtime calls this on one of its IO threads, so it may block
         * until the host has a line.
         *
         * @param suppressEcho  true when the application asks that the line not be shown as it is
         *                      typed, as for a password; how to honor that is up to the host
         *
         * @return the line, or null at the end of the input
         *
         * @throws UnsupportedOperationException if this console has no input, as for {@link #NONE}
         */
        String readLine(boolean suppressEcho) throws IOException;

        /**
         * @return input that reads lines from the specified reader and ignores "suppressEcho"
         */
        static ConsoleInput of(BufferedReader reader) {
            requireNonNull(reader, "reader");
            return _ -> reader.readLine();
        }
    }

    /**
     * The entry method and arguments requested by the caller.
     *
     * @param name  the name of the entry method, conventionally "run"
     * @param args  the arguments for the entry method; never shell-parsed
     */
    public record EntryPoint(String name, List<String> args) {
        /**
         * The conventional entry point: "run", with no arguments.
         */
        public static final EntryPoint RUN = new EntryPoint("run");

        public EntryPoint {
            requireNonNull(name, "name");
            args = List.copyOf(args);
        }

        /**
         * Create an entry point for the specified method and arguments.
         */
        public EntryPoint(String name, String... args) {
            this(name, List.of(args));
        }
    }

    /**
     * Represents management and monitoring information about a running Ecstasy module.
     */
    public interface Control
            extends AutoCloseable {
        /**
         * @return the execution entry point requested by the caller (including its arguments)
         *
         * @see EmbeddingSupport#WARN_ARGUMENTS_IGNORED
         */
        EntryPoint entryPoint();

        /**
         * @return true if the module is still running: until its entry method has returned and,
         *         as on the command line, its services have nothing left to do, none of them at
         *         work or waiting and nothing pending that keeps it alive, such as a "keepAlive"
         *         alarm or an HTTP server
         */
        boolean running();

        /**
         * Wait for the module to finish running, as {@link #running()} defines it.
         *
         * @throws IllegalStateException if called from this run's end report, which must
         *                               return before the run can finish
         */
        void join();

        /**
         * @return the Java Instant when the app was started up
         */
        Instant whenStarted();

        /**
         * @return if running() is false, this is the Java Instant when the app stopped running,
         *         otherwise null
         */
        Instant whenStopped();

        /**
         * @return the Ecstasy Int exit code from the module's run() method, provided as a Java
         *         "Long"; null otherwise
         */
        Long result();

        /**
         * Stop the app if necessary, wait for it to terminate, and release all of its resources.
         * Closing again, also from another thread while the first close is in progress, returns
         * once the first close is done.
         *
         * @throws IllegalStateException if called from the report of this run's end, such as its
         *                               error listener: the close would wait for the report
         */
        @Override
        void close();
    }

    // ----- run support ---------------------------------------------------------------------------

    /**
     * Create a runtime container and execute the provided module.
     *
     * A limited set of injections are made available to the module, including the console, clock,
     * and other "safe" injectable types. The FileSystem is provided as detailed by the "rootDir"
     * parameter.
     *
     * @param module      the module to execute
     * @param console     (optional) the PrintWriter for the executing application
     * @param rootDir     (optional) the root directory for the application's file system; supplied
     *                    directories are caller-owned and are not deleted; null selects a
     *                    task-specific directory under "./.runner" that is deleted when the
     *                    returned Control is closed
     * @param injections  (optional) additional "String" and "String[]" injections
     * @param errs        a means for the container to report uncaught exceptions and other errors
     *
     * @return a Control object for the running module
     */
    public Control run(
            ModuleStructure           module,
            PrintWriter               console,
            File                      rootDir,
            Map<String, List<String>> injections,
            @NotNull ErrorListener    errs) {
        return run(new InstantRepository(module), module.getName(), module.getVersion(),
                console, rootDir, injections, null, errs);
    }

    /**
     * Create a runtime container and execute the specified module.
     *
     * The "customInjector" option allows the caller to indicate an Ecstasy Injector class that
     * will be loaded into its own container, and provided with the full set of injectable resources
     * that Ecstasy supports, also including any provided String injections; in turn, that
     * implementation provides the injections that will be available to the specified module within
     * its own container.
     *
     * @param input           the ModuleRepository providing any necessary modules
     * @param moduleName      the module name to execute; must be loadable from "input"
     * @param version         (optional) the version of the module to load
     * @param console         (optional) the PrintWriter for the executing application
     * @param rootDir         (optional) the root directory for the application's file system;
     *                        supplied directories are caller-owned and are not deleted; null
     *                        selects a task-specific directory under "./.runner" that is deleted
     *                        when the returned Control is closed
     * @param injections      (optional) additional "String" and "String[]" injections
     * @param customInjector  (optional) "module:class" name of a custom injector implementation to
     *                        use to provide injectable resources; when used, the "rootDir" value is
     *                        ignored
     * @param errs            a means for the container to report uncaught exceptions
     *                        and other errors
     *
     * @return a Control object for the running module, or null if it could not be started, in
     *         which case the reason is reported to "errs"
     */
    public Control run(
            ModuleRepository          input,
            String                    moduleName,
            Version                   version,
            PrintWriter               console,
            File                      rootDir,
            Map<String, List<String>> injections,
            String                    customInjector,
            @NotNull ErrorListener    errs) {
        if (injections != null && !injections.isEmpty() || customInjector != null) {
            throw new UnsupportedOperationException("Custom injectors are not implemented yet");
        }
        return runMethod(input, moduleName, version, EntryPoint.RUN, console, ConsoleInput.NONE,
                rootDir, errs);
    }

    /**
     * Create a runtime container and invoke the specified entry method of a module.
     *
     * <p>The method is selected the way the command-line runner selects it, as described for
     * {@link #entryMethod} and {@link #passesArguments}. A method that cannot be an entry point is
     * reported as {@link #ERR_ENTRY_METHOD}, with the command-line runner's message.
     *
     * @param input       the ModuleRepository providing any necessary modules
     * @param moduleName  the module name to execute; must be loadable from "input"
     * @param version     (optional) the version of the module to load
     * @param entry       the entry method to invoke and its arguments, such as
     *                    {@link EntryPoint#RUN}
     * @param console     (optional) the PrintWriter for the executing application
     * @param consoleIn   the input for the application's console, or {@link ConsoleInput#NONE}:
     *                    each {@code Console.readLine()} reads one line from it, and its end reads
     *                    as an empty line. Used only with a console
     * @param rootDir     (optional) the root directory for the application's file system, as
     *                    described for {@link #run(ModuleStructure, PrintWriter, File, Map, ErrorListener)}
     * @param errs        a means for the container to report uncaught exceptions and other errors
     *
     * @return a Control object for the running module, or null if it could not be started, in
     *         which case the reason is reported to "errs"
     */
    public Control runMethod(
            ModuleRepository       input,
            String                 moduleName,
            Version                version,
            EntryPoint             entry,
            PrintWriter            console,
            ConsoleInput           consoleIn,
            File                   rootDir,
            @NotNull ErrorListener errs) {
        return runMethod(input, moduleName, version, entry, console, consoleIn, rootDir, null, errs);
    }

    /**
     * Create a runtime container and invoke the specified entry method of a module, as
     * {@link #runMethod(ModuleRepository, String, Version, EntryPoint, PrintWriter, ConsoleInput, File, ErrorListener)}
     * does, under a debugger.
     *
     * <p>The debugger, such as a {@link SessionDebugger}, is set on the runtime before the module
     * starts, and replaced by {@link Debugger#NONE} when the run ends or is closed, which releases
     * a program it holds stopped. Every run of this EmbeddingSupport shares that runtime, so a run
     * with a debugger is meant to be its only run. Debugging needs the interpreter.
     *
     * @param debugger  (optional) the debugger for this run, or null to run without one
     *
     * @return a Control object for the running module, or null if it could not be started, in
     *         which case the reason is reported to "errs"
     *
     * @throws UnsupportedOperationException  if a debugger is given and the JIT is used
     */
    public Control runMethod(
            ModuleRepository       input,
            String                 moduleName,
            Version                version,
            EntryPoint             entry,
            PrintWriter            console,
            ConsoleInput           consoleIn,
            File                   rootDir,
            Debugger               debugger,
            @NotNull ErrorListener errs) {
        checkDebugger(debugger);
        requireNonNull(entry, "entry");
        requireNonNull(consoleIn, "consoleIn");
        requireNonNull(errs, "errs");
        return withRepository(errs, () -> {
            ModuleRepository repository = new LinkedRepository(input, cfgRepo);
            ModuleStructure module = version == null
                    ? repository.loadModule(moduleName)
                    : repository.loadModule(moduleName, version, true);
            if (module == null) {
                errs.error(version == null ? ERR_NO_APP_MODULE : ERR_NO_APP_MODULE_VER, NOWHERE, moduleName, version);
                return null;
            }

            if (cfgInjector != null) {
                throw new UnsupportedOperationException("Custom injectors are not implemented yet");
            }

            try {
                return engine().run(module, repository, entry, console, consoleIn, rootDir, debugger,
                        errs);
            } catch (RuntimeException | AssertionError e) {
                // an AssertionError is an Error, so the RuntimeException guard alone let a tripped
                // assertion in the structure code past this report and out to the host. Errors are
                // not caught wholesale: a VirtualMachineError says the JVM is in trouble, not that
                // this module failed to start, and handling one is not something to rely on
                errs.error(ERR_CREATE_APP_CONTAINER, at(module), e, "Unable to start " + moduleName);
                return null;
            }
        });
    }

    /**
     * Run the xunit tests of a module, as {@code xtc test} does: with xunit's engine as the main
     * program, so that the tests have what they have on the command line. Unlike {@link #runMethod},
     * this does not confine the module to a root directory.
     *
     * <p>The tests take a runtime of their own, and this JVM can have one at a time. They are refused
     * once {@link #run}, {@link #runMethod} or {@link #ensureConnector} has started the one that runs
     * modules, which lasts as long as the JVM, or while other tests run; and those are refused while
     * the tests run. They are refused under a custom injector too, as it would not apply to them.
     *
     * <p>They have the JVM's working directory, standard output and standard input. They cannot be
     * stopped within the JVM: {@link Control#close} waits for their end, so a host that has to stop
     * them runs them in a process of its own, and ends that. xunit's engine compiles against the
     * configured repository's modules, so a host that also compiles against them must serialize the
     * two, as {@link ModuleCompiler} describes.
     *
     * @param input       the ModuleRepository providing the module and any modules it needs, other
     *                    than the configured repository's; those it needs must have been read from
     *                    their files or bytes, as a module fresh from the compiler cannot run
     * @param moduleName  the name of the tests' module; must be loadable from "input"
     * @param injections  what the run injects by name, as the command line's {@code -I} gives it, and
     *                    xunit's own settings, such as the selected tests, under TestRunner's names;
     *                    its output directory is a path from the JVM's working directory
     * @param debugger    (optional) the debugger for this run, or null to run without one
     * @param errs        an ErrorListener for the reason why the tests did not start, or for a
     *                    failure of the run itself; a test's failure is in the tests' own output
     *
     * @return a Control object for the run, whose result is 0 if every test passed, or null if it
     *         could not be started, in which case the reason is reported to "errs"
     */
    public Control runTests(
            ModuleRepository          input,
            String                    moduleName,
            Map<String, List<String>> injections,
            Debugger                  debugger,
            @NotNull ErrorListener    errs) {
        checkDebugger(debugger);
        requireNonNull(injections, "injections");
        requireNonNull(errs, "errs");
        return withRepository(errs, () -> {
            if (cfgInjector != null) {
                throw new UnsupportedOperationException("Custom injectors are not implemented yet");
            }

            ModuleStructure module = input.loadModule(moduleName);
            if (module == null) {
                errs.error(ERR_NO_APP_MODULE, NOWHERE, moduleName, null);
                return null;
            }

            synchronized (LOCK) {
                try {
                    if (engine != null || tests != null) {
                        throw new IllegalStateException("This JVM already runs other modules or tests");
                    }
                    ModuleRepository repository = EmbeddedTests.repository(module, input, cfgRepo, errs);
                    Connector        connector  = createConnector(repository, debugger);
                    tests = EmbeddedTests.start(connector, module, injections, errs, () -> {
                        synchronized (LOCK) {
                            tests = null;
                        }
                    });
                    return tests;
                } catch (RuntimeException | AssertionError e) {
                    errs.error(ERR_CREATE_APP_CONTAINER, at(module), e, "Unable to start the tests of " + moduleName);
                    return null;
                }
            }
        });
    }

    /**
     * Copy a module to run it: the runtime changes the modules that it runs, and one that the
     * compiler just made cannot run until it is written and read back.
     *
     * @param module  the module, which is left as it is
     *
     * @return the module as it is when read from its file
     */
    static ModuleStructure copyOf(ModuleStructure module) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            module.getFileStructure().writeTo(bytes);
            return new FileStructure(
                    new ByteArrayInputStream(bytes.toByteArray()), true, false).getModule();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to prepare module " + module.getName(), e);
        }
    }

    /**
     * Find the entry method of a module, as the command-line runner does: exactly one method of
     * that name must exist on the module type, including the methods its annotations contribute.
     * Functions are not entry points. The module must be linked: {@link FileStructure#isLinked()}
     * must be true for {@code module.getFileStructure()}, since the methods of its type depend on
     * its dependencies.
     *
     * @param module  the linked module to run
     * @param entry   the entry method's name and the supplied arguments
     *
     * @return the entry method; {@link #passesArguments} tells whether it is passed the arguments
     *
     * @throws IllegalStateException     if the module is not linked
     * @throws IllegalArgumentException  if the method is missing or ambiguous, or if it cannot be
     *                                   called with the arguments
     */
    static MethodStructure entryMethod(ModuleStructure module, EntryPoint entry) {
        if (!module.getFileStructure().isLinked()) {
            throw new IllegalStateException("Module " + module.getName() + " is not linked");
        }

        String       methodName = entry.name();
        ConstantPool pool       = module.getConstantPool();
        try (var _ = ConstantPool.withPool(pool)) {
            Set<MethodStructure> methods = Connector.findMethods(module.getIdentityConstant(), methodName);
            if (methods.size() != 1) {
                throw new IllegalArgumentException((methods.isEmpty() ? "Missing" : "Ambiguous")
                        + " method " + quoted(methodName) + " in module " + module.getName());
            }

            MethodStructure method = methods.iterator().next();
            if (method.getRequiredParamCount() > 1) {
                throw new IllegalArgumentException("Unsupported arguments for method " + quoted(methodName)
                        + ": " + method.getIdentityConstant().getSignature().getValueString());
            }

            // as for the command-line runner, the parameter may be of any type a String[] can be
            // passed as, such as Object or List<String>
            if (passesArguments(method, entry)) {
                TypeConstant typeArg = method.getParam(0).getType();
                if (!pool.ensureArrayType(pool.typeString()).isA(typeArg)) {
                    throw new IllegalArgumentException("Unsupported argument type "
                            + typeArg.getValueString() + " for method " + quoted(methodName));
                }
            }
            return method;
        }
    }

    /**
     * Decide whether an entry method is passed the supplied arguments, as the command-line runner
     * does. The arguments are a single value, an array for the first parameter, so any further
     * parameters must have default values. The array is passed when the method requires it, or
     * when it is not empty and the method has a parameter. Otherwise nothing is passed, and a
     * default value of the parameter applies. Arguments for a method without parameters are
     * dropped, and {@link #runMethod} reports {@link #WARN_ARGUMENTS_IGNORED}, as the command-line
     * runner warns of them.
     *
     * @param method  the entry method, as found by {@link #entryMethod}
     * @param entry   the entry method's name and the supplied arguments
     *
     * @return true to pass the arguments as an array; false to pass nothing
     */
    static boolean passesArguments(MethodStructure method, EntryPoint entry) {
        return method.getRequiredParamCount() == 1
                || !entry.args().isEmpty() && method.getParamCount() > 0;
    }

    // ----- constants -----------------------------------------------------------------------------

    /**
     * "%1" - name of missing app module
     * "%2" - version of missing app module
     */
    public static final String ERR_NO_APP_MODULE        = "EMB-1";
    /**
     * "%1" - name of missing app module
     * "%2" - version of missing app module
     */
    public static final String ERR_NO_APP_MODULE_VER    = "EMB-2";
    /**
     * "%1" - exception (may be null)
     * "%2" - additional description (may be null)
     */
    public static final String ERR_CREATE_APP_CONTAINER = "EMB-3";
    /**
     * "%1" - exception
     */
    public static final String ERR_UNHANDLED_EXCEPTION  = "EMB-4";
    /**
     * "%1" - exception (may be null)
     * "%2" - additional description (may be null)
     */
    public static final String ERR_INTERNAL             = "EMB-5";
    /**
     * "%1" - name of the entry method
     */
    public static final String WARN_ARGUMENTS_IGNORED   = "EMB-6";
    /**
     * "%1" - why the module's entry method cannot be run, as the command-line runner reports it
     */
    public static final String ERR_ENTRY_METHOD         = "EMB-7";
    /**
     * The source does not contain a module declaration.
     */
    public static final String ERR_MODULE_SOURCE        = "EMB-8";
    /**
     * "%1" - name of the module of a module set that was not compiled
     * "%2" - the modules of the set that it needs and that did not compile
     * "%3" - where their failure began, if not with them: " because %modules% did not", or empty
     */
    public static final String ERR_DEPENDENCY_FAILED    = "EMB-9";
    /**
     * "%1" - a module name that more than one module of a module set has
     */
    public static final String ERR_DUPLICATE_MODULE     = "EMB-10";
    /**
     * "%1" - name of a module of a module set whose group stopped at a warning, as warnings are
     *        errors
     */
    public static final String ERR_WARNINGS_AS_ERRORS   = "EMB-11";
    /**
     * "%1" - name of the module of a module set for which no source file was found
     * "%2" - the file specification that the module was given by
     */
    public static final String ERR_SOURCE_MISSING       = "EMB-12";
    /**
     * "%1" - name of the module of a module set that the host's plan reuses
     * "%2" - the name of the module that the plan gave to reuse
     */
    public static final String ERR_REUSED_NAME          = "EMB-13";
    /**
     * "%1" - name of the module of a module set whose sources changed during the call
     * "%2" - how they changed: what the module imports, or its name, now and when the set was ordered
     */
    public static final String ERR_SOURCES_CHANGED      = "EMB-14";
    /**
     * "%1" - name of the module of a module set that imports a module it may not see
     * "%2" - the module it imports, which the set or the input repository holds
     */
    public static final String ERR_NOT_VISIBLE          = "EMB-15";
}
