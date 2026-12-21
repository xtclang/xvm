package org.xvm.api;

import java.io.File;
import java.io.IOException;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import java.util.function.Function;

import java.util.stream.Stream;

import org.jetbrains.annotations.NotNull;

import org.xvm.api.EmbeddingSupport.Compilation;
import org.xvm.api.EmbeddingSupport.DeclarationAnalysis;
import org.xvm.api.EmbeddingSupport.PartialAnalysis;

import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.FileStructure;
import org.xvm.asm.LinkedRepository;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.compiler.BuildRepository;
import org.xvm.compiler.Compiler;
import org.xvm.compiler.CompilerException;
import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;

import org.xvm.compiler.Token.Id;
import org.xvm.compiler.ast.AstNode;
import org.xvm.compiler.ast.StatementBlock;
import org.xvm.compiler.ast.TypeCompositionStatement;
import org.xvm.compiler.ast.bindings.BindingCollectors;
import org.xvm.compiler.ast.bindings.CursorBinding;
import org.xvm.compiler.ast.bindings.InvocationBinding;
import org.xvm.compiler.ast.partial.IncompleteStatement;
import org.xvm.compiler.ast.partial.PartialSyntax;

import org.xvm.tool.Console;
import org.xvm.tool.Launcher.LauncherException;
import org.xvm.tool.LauncherOptions.CompilerOptions;
import org.xvm.tool.ModuleInfo;
import org.xvm.tool.ModuleInfo.Node;

import org.xvm.util.Hasher;

import org.xvm.util.concurrent.ConcurrentWeakHasherMap;

import static java.util.Objects.requireNonNull;

import static org.xvm.api.EmbeddingSupport.ERR_INTERNAL;
import static org.xvm.api.EmbeddingSupport.ERR_MODULE_SOURCE;

import static org.xvm.asm.ErrorListener.NOWHERE;
import static org.xvm.asm.ErrorListener.at;

import static org.xvm.util.Handy.readFileChars;
import static org.xvm.util.Handy.resolveFile;
import static org.xvm.util.Severity.ERROR;

/**
 * Compiles Ecstasy modules from source against a repository of core libraries.
 *
 * <p>Unlike {@link EmbeddingSupport}, a ModuleCompiler is an ordinary object that needs no
 * configuration: compiling does not start the runtime, so it does not depend on the runtime's
 * JVM-wide state (see {@link EmbeddingSupport}), and any number of ModuleCompiler instances, each
 * with its own core repository, can exist in one JVM. Each call to compile has its own attempt.
 *
 * <p>Compilations over one core repository object run one at a time, whichever ModuleCompiler runs
 * them, the one behind {@link EmbeddingSupport}'s compile methods included; compilers over
 * different core repository objects compile concurrently. The compilations over a core repository
 * share the modules that it loads, so two repository objects that share loaded modules, such as two
 * LinkedRepository objects over one DirRepository, must either be the same object or have their
 * compilations serialized by the host. The lock covers the core repository alone: the host must
 * also serialize compilations over different core repositories that share an input or output
 * repository, or that use one compilation's core repository as another's input or output. A host
 * that reads the structures of a finished compilation while it compiles over the same repository
 * on another thread must serialize the two.
 *
 * <p>The compile methods report the same errors as the command-line compiler: every error found in
 * a compiler stage, with the compilation stopping at the end of the first stage that found any.
 */
public class ModuleCompiler {
    /**
     * The console of the compiles that run here: what the command line prints goes nowhere, and
     * the diagnostics go to the caller's listeners.
     */
    static final Console SILENT_CONSOLE = new Console() {
        @Override
        public String out(Object value) {
            return String.valueOf(value);
        }

        @Override
        public String err(Object value) {
            return String.valueOf(value);
        }
    };

    /**
     * The compile locks, one for each core repository object: compared by identity, and held
     * weakly.
     */
    private static final Map<ModuleRepository, Object> COMPILE_LOCKS =
            new ConcurrentWeakHasherMap<>(Hasher.identity());

    private final ModuleRepository coreRepo;

    /**
     * The compile lock of the core repository object, which every compiler over it shares.
     */
    private final Object compileLock;

    /**
     * Construct a ModuleCompiler.
     *
     * @param coreRepo  the ModuleRepository to load the core libraries from
     */
    public ModuleCompiler(@NotNull ModuleRepository coreRepo) {
        this.coreRepo    = requireNonNull(coreRepo, "coreRepo");
        this.compileLock = COMPILE_LOCKS.computeIfAbsent(coreRepo, _ -> new Object());
    }

    /**
     * Construct a ModuleCompiler for a module path, as the command line's {@code -L} gives one: the
     * core libraries come from the path's directories and {@code .xtc} files, searched in order.
     *
     * @param path  the module path; each entry must exist
     * @param errs  the ErrorListener to report a module file of the path that cannot be read to
     *
     * @return a new compiler for that module path
     *
     * @throws IllegalArgumentException if the path is empty or an entry does not exist
     */
    public static ModuleCompiler forModulePath(@NotNull List<File> path, @NotNull ErrorListener errs) {
        requireNonNull(path, "path");
        requireNonNull(errs, "errs");
        if (path.isEmpty()) {
            throw new IllegalArgumentException("The module path is empty");
        }
        path.stream().filter(file -> !file.exists()).findFirst().ifPresent(file -> {
            throw new IllegalArgumentException("The module path entry " + file + " does not exist");
        });
        var repos = path.stream()
                .map(file -> ModuleRepository.of(file, true, errs))
                .toArray(ModuleRepository[]::new);
        return new ModuleCompiler(repos.length == 1 ? repos[0] : new LinkedRepository(repos));
    }

    /**
     * Compile a module that is in a String.
     *
     * @param source  the source code for an entire module to compile
     * @param input   (optional) the module repository to read any required modules from
     * @param errs    the ErrorListener to log any compiler messages to
     *
     * @return the resulting ModuleStructure, or null if a compiler error occurred
     */
    public ModuleStructure compile(String source, ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(errs, "errs");
        return compileModule(new Source(source), input, errs).module();
    }

    /**
     * Compile a module that is in a file.
     *
     * @param file    the module source file
     * @param input   (optional) the module repository to read any required modules from
     * @param output  (optional) the module repository to write any compiled modules to
     * @param errs    the ErrorListener to log any compiler messages to
     *
     * @return true if the compilation succeeded and its module was stored in the output, or there
     *         is no output
     */
    public boolean compile(File file, ModuleRepository input, ModuleRepository output,
                           @NotNull ErrorListener errs) {
        requireNonNull(errs, "errs");
        String source;
        try {
            source = new String(readFileChars(file));
        } catch (IOException e) {
            errs.error(ERR_INTERNAL, NOWHERE, e, "Unable to read module " + file);
            return false;
        }

        // the output can be the core repository itself or an input to the next compilation
        synchronized (compileLock) {
            return storeCompiled(compile(source, input, errs), output, errs);
        }
    }

    /**
     * Finish a file compilation by placing its module into the optional output repository.
     *
     * @param module  the compiled module, or null if the compilation failed or was abandoned
     * @param output  (optional) the module repository to write the compiled module to
     * @param errs    the ErrorListener that received the compilation's messages
     *
     * @return true iff there is a module and either (a) it was stored or (b) no output was provided
     */
    static boolean storeCompiled(ModuleStructure module, ModuleRepository output, ErrorListener errs) {
        if (module == null) {
            // note: while this was almost certainly caused by a serious error or cancellation,
            //       the cause of the missing module may be cleared by this point
            return false;
        }

        if (output != null) {
            try {
                output.storeModule(module);
            } catch (IOException e) {
                errs.error(ERR_INTERNAL, at(module), e, "Unable to store module " + module.getName());
                return false;
            }
        }
        return true;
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
        return compileModule(listener -> ParsedSources.parse(source, listener), input, errs);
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
        return compileModule(listener -> ParsedSources.parse(sources, listener), input, errs);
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
        return analyzeDeclarations(listener -> ParsedSources.parse(source, listener), input, errs);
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
        return analyzeDeclarations(listener -> ParsedSources.parse(sources, listener), input, errs);
    }

    private Optional<DeclarationAnalysis> analyzeDeclarations(Function<ErrorListener, ParsedSources> parse,
                                                            ModuleRepository input, ErrorListener errs) {
        var attempt = runCompiler(parse, input, errs, CursorBinding.Collector.NONE, CompilationGoal.DECLARATIONS);
        var compiler = attempt.compiler();
        return attempt.succeeded()
                ? Optional.of(new DeclarationAnalysis(compiler.file, compiler.ast, compiler.sourceTrees))
                : Optional.empty();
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
        return analyzeIncomplete(listener -> {
            var tree = Parser.forPartialAnalysis(source, listener).parseSource();
            return new ParsedSources(tree, List.of(tree));
        }, Parser.UNEXPECTED_EOF, input, errs);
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
     * @param input   compiled dependencies, or null to use only the core repository
     * @param errs    the host's diagnostic listener and abort policy
     *
     * @return retained source trees and available cursor/binding facts, without an
     *         executable module
     */
    public PartialAnalysis analyzeIncomplete(Source source, long cursor, ModuleRepository input,
                                             @NotNull ErrorListener errs) {
        requireNonNull(source, "source");
        requireNonNull(errs, "errs");
        return analyzeIncomplete(listener -> {
            var tree = Parser.forPartialAnalysis(source, cursor, listener).parseSource();
            return new ParsedSources(tree, List.of(tree));
        }, Parser.INCOMPLETE_EXPRESSION, input, errs);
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
        var name = resolveFile(requireNonNull(sourceFile, "sourceFile")).getPath();
        return analyzeIncomplete(listener -> {
            var assembly = ErrorListener.cancellable(ErrorListener.collecting(listener::log), listener::isAbortDesired);
            var root = sources.getSourceTree(assembly, (source, nodeErrors) -> {
                if (!name.equals(source.getFileName())) {
                    return new Parser(source, nodeErrors).parseSource();
                }
                ErrorListener partial = ErrorListener.cancellable(ErrorListener.collecting(error -> {
                    if (error.getCode().equals(Parser.INCOMPLETE_EXPRESSION)) {
                        listener.log(error);
                    } else {
                        nodeErrors.log(error);
                    }
                }), listener::isAbortDesired);
                return Parser.forPartialAnalysis(source, cursor, partial).parseSource();
            });
            return ParsedSources.of(sources, root);
        }, Parser.INCOMPLETE_EXPRESSION, input, errs);
    }

    private PartialAnalysis analyzeIncomplete(Function<ErrorListener, ParsedSources> parse, String boundaryCode,
                                             ModuleRepository input, ErrorListener errs) {
        var delivered = new HashSet<String>();
        var host = ErrorListener.cancellable(ErrorListener.collecting(error -> {
            if (delivered.add(error.genUID())) {
                errs.log(error);
            }
        }), errs::isAbortDesired);
        var syntaxErrors = new ErrorList(ErrorList.UNLIMITED);
        ParsedSources parsed;
        try {
            if (host.isAbortDesired()) {
                return PartialAnalysis.NONE;
            }
            parsed = parse.apply(ErrorListener.tee(syntaxErrors, host));
        } catch (CompilerException e) {
            return PartialAnalysis.NONE;
        } catch (RuntimeException | AssertionError e) {
            host.error(ERR_INTERNAL, NOWHERE, e, "Incomplete-source parsing failed");
            return PartialAnalysis.NONE;
        }

        if (parsed.root() == null) {
            return PartialAnalysis.syntaxOnly(parsed.sources());
        }
        var sites = incompleteSites(parsed.root()).distinct().toList();
        if (sites.size() != 1 || syntaxErrors.getErrors().stream().anyMatch(error ->
                error.getSeverity().isAtLeast(ERROR) && !error.getCode().equals(boundaryCode))) {
            return PartialAnalysis.syntaxOnly(parsed.sources());
        }

        var cursors = new CursorBinding.Collector();
        var attempt = runCompiler(listener -> parsed, input, host, cursors, CompilationGoal.PARTIAL)
                .result();
        // Anonymous construction can replace its deferred body with an owned class/validation
        // clone. Publish only surviving syntax, never the pre-validation cursor identity.
        // Primary-constructor defaults can expose the same surviving node through both the
        // written parameter and generated property getter. Publish each identity only once.
        var surviving = incompleteSites(parsed.root()).distinct().toList();
        return new PartialAnalysis(parsed.sources(), surviving, attempt.pool(),
                attempt.callBindings(), cursors.finish(parsed.sources()), attempt.functionBindings());
    }

    /**
     * Parsed children exist before parent links; expose the innermost unfinished operations.
     */
    private static Stream<IncompleteStatement> incompleteSites(AstNode node) {
        var nested = PartialSyntax.children(node).flatMap(ModuleCompiler::incompleteSites);
        if (node instanceof IncompleteStatement site) {
            var descendants = nested.toList();
            return descendants.isEmpty() ? Stream.of(site) : descendants.stream();
        }
        return nested;
    }

    /**
     * Available source trees, with an assembled root only when parsing and loading succeeded.
     */
    private record ParsedSources(StatementBlock root, List<StatementBlock> sources) {
        /**
         * Keep recovered syntax for diagnostics even when errors prevent compiling the root.
         */
        static ParsedSources parse(Source source, ErrorListener errs) {
            var tree = new Parser(source, errs).parseSource();
            return new ParsedSources(errs.hasSeriousErrors() ? null : tree, List.of(tree));
        }

        /**
         * Assemble the module before reading the per-source trees populated during parsing.
         */
        static ParsedSources parse(ModuleInfo sources, ErrorListener errs) {
            return of(sources, sources.getSourceTree(errs));
        }

        /**
         * The module's assembled root, if loading and parsing succeeded, and its per-source trees.
         */
        static ParsedSources of(ModuleInfo sources, Node root) {
            return new ParsedSources(root == null ? null : (StatementBlock) root.ast(), sources.getParsedSources());
        }
    }

    private Compilation compileModule(Function<ErrorListener, ParsedSources> parse,
                                      ModuleRepository input, ErrorListener errs) {
        return runCompiler(parse, input, errs, CursorBinding.Collector.NONE,
                CompilationGoal.MODULE).result();
    }

    /**
     * Selects declaration resolution alone, the full validation and emission pipeline, or that
     * pipeline up to its first error, as a partial analysis needs: the diagnostic of its incomplete
     * site is what stops the method that holds it from emitting.
     */
    private enum CompilationGoal { DECLARATIONS, MODULE, PARTIAL }

    /**
     * Keeps partial compiler state alongside whether the requested goal completed successfully.
     */
    private record CompilerAttempt(EmbeddingCompiler compiler, boolean succeeded) {
        /**
         * Keep the analysis even if the host canceled after emission. Only a successful
         * attempt publishes the module.
         *
         * @return the outcome, including any partial compiler state
         */
        Compilation result() {
            StatementBlock ast = compiler.ast;
            InvocationBinding.Facts facts = compiler.bindings.finishFacts(
                    ast == null ? List.of() : List.of(ast));
            return new Compilation(succeeded ? compiler.module : null, compiler.file, ast,
                    compiler.sourceTrees, facts.methods(), facts.functions(), facts.constructors(),
                    facts.initializers());
        }
    }

    private CompilerAttempt runCompiler(Function<ErrorListener, ParsedSources> parse,
                                       ModuleRepository input, ErrorListener errs,
                                       CursorBinding.Collector cursors, CompilationGoal goal) {
        synchronized (compileLock) {
            var compiler = new EmbeddingCompiler(parse, input, coreRepo, errs, cursors, goal);
            try {
                return new CompilerAttempt(compiler, !errs.isAbortDesired() && compiler.process() == 0
                        && !errs.hasSeriousErrors() && !errs.isAbortDesired());
            } catch (LauncherException e) {
                // Expected aborts already have diagnostics or a cancellation request.
                if (!errs.hasSeriousErrors() && !errs.isAbortDesired()) {
                    errs.error(ERR_INTERNAL, NOWHERE, e, "Compilation failed");
                }
            } catch (RuntimeException | AssertionError e) {
                // An earlier source error must not hide an unexpected compiler failure.
                errs.error(ERR_INTERNAL, NOWHERE, e, "Compilation failed");
            }
            return new CompilerAttempt(compiler, false);
        }
    }

    /**
     * Compile a set of source modules, as the command-line compiler compiles the modules it is
     * given, against the core repository, and compile every one of them.
     *
     * @param set  the modules, each with the listener for its diagnostics, and the options
     *
     * @return each module's outcome, with the file of each module that compiled or was reused
     *
     * @see #compileModuleSet(ModuleSet, ModuleSet.Planner)
     */
    public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set) {
        return compileModuleSet(set, ModuleSet.Planner.COMPILE_ALL);
    }

    /**
     * Compile a set of source modules, as the command-line compiler compiles the modules it is
     * given, against the core repository.
     *
     * <p>Every module's sources are loaded first, which names the modules each one imports, and
     * dropped again, as {@link ModuleSet.SourceModule} says. The modules then compile group by
     * group, each group from its sources loaded again as its turn comes: each group is the modules
     * that import each other, or a single module, and compiles after the groups it imports, in an
     * attempt of its own, against what they compiled to. A module of the set comes before a module
     * of the same name in the input or core repository. As on the command line, a group stops at
     * the end of the first compiler stage after which one of its modules has an error. Unlike the
     * command line, which writes nothing when any module fails, the other groups go on: those that
     * import a failed module are skipped, and the others compile. Each module that compiles is
     * stamped as the options say and read back from the bytes it compiled to, which is the module
     * that later groups link against, kept only while a later group needs it, directly or through
     * the modules it imports; the outcome holds the bytes, as its file.
     *
     * <p>A module's diagnostics go to its own listener; a module that does not compile has heard
     * why, including one that is skipped for a module it needs, except one that the host's plan
     * skips, of which the host knows why, and one that is cancelled. A host cancels the call
     * through {@link ModuleSet.Planner#cancelled()}: once it answers true, the group that compiles
     * stops at its next check, and the call plans no more groups; every module that has not
     * compiled, failed on its own or been skipped ends {@link ModuleSetBuild.Status#CANCELLED}
     * and hears nothing more. A listener's own {@link ErrorListener#isAbortDesired()}, such as an
     * {@link ErrorList}'s once it heard as many errors as it holds, stops its module's compile,
     * which then fails. The call runs as one of the compilations over the core repository
     * object, which run one at a time.
     *
     * <p>The planner hears as {@link ModuleSet.Planner} says: a module is planned only after the
     * planner has been told of every module of the set that it needs outside its own group of
     * modules that import each other, the planner's methods never run at the same time, and the
     * thread they run on is not specified; today it is the caller's.
     *
     * @param set      the modules, each with the listener for its diagnostics, and the options
     * @param planner  what the host decides of each module before it compiles, and hears of it
     *                 after
     *
     * @return each module's outcome, in build order, with the file of each module that compiled or
     *         was reused
     */
    public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set, @NotNull ModuleSet.Planner planner) {
        requireNonNull(set, "set");
        requireNonNull(planner, "planner");
        synchronized (compileLock) {
            return new ModuleSetCompiler(coreRepo, set, planner).compile();
        }
    }

    /**
     * Adapter that supplies the source and repositories to the standard compiler pipeline and
     * captures its single compiled module instead of writing it to disk.
     */
    private static class EmbeddingCompiler
            extends org.xvm.tool.Compiler {
        private final Function<ErrorListener, ParsedSources> parse;
        private final InvocationBinding.Collector bindings = new InvocationBinding.Collector();
        private final CursorBinding.Collector cursors;
        private final CompilationGoal goal;

        private final ModuleRepository     inRepo;
        private final ModuleRepository     coreRepo;
        private       ModuleStructure      module;
        private       FileStructure        file;
        private       StatementBlock       ast;
        private       List<StatementBlock> sourceTrees = List.of();

        @Override
        public boolean isAbortDesired() {
            // Cancellation must also stop between phases; stopping only an individual compiler
            // loop would let the following phase run against an unfinished predecessor.
            return super.isAbortDesired() || errs.isAbortDesired();
        }

        protected EmbeddingCompiler(Function<ErrorListener, ParsedSources> parse,
                                    ModuleRepository input, ModuleRepository core, ErrorListener errs,
                                    CursorBinding.Collector cursors, CompilationGoal goal) {
            super(CompilerOptions.builder().build(), SILENT_CONSOLE, errs);

            this.parse    = parse;
            this.cursors  = cursors;
            this.goal     = goal;
            this.inRepo   = input;
            this.coreRepo = core;
        }

        @Override
        protected int process() {
            var repoLib = ensureLibraryRepo();
            checkErrors("repository setup");

            prelinkSystemLibraries(repoLib);
            checkErrors("system library linking");

            // The launcher stops the next compilation stage on any error. Each stage still goes on
            // past its own errors, subject to the host's budget and cancellation, and so reports
            // all of them: a stage logging to the launcher directly would stop at its first error,
            // and a changed method would be an error in one of its callers instead of in each. A
            // partial analysis is the exception, which stops at its incomplete site's error.
            var errs = ErrorListener.cancellable(ErrorListener.collecting(this::log), this.errs::isAbortDesired);
            StatementBlock block;
            try {
                var parsed = parse.apply(errs);
                block = this.ast = parsed.root();
                this.sourceTrees = parsed.sources();
            } catch (CompilerException e) {
                return 1;
            }
            if (checkErrors("source parsing") != 0) {
                return 1;
            }

            if (block == null) {
                error(ERR_MODULE_SOURCE, NOWHERE);
                return 1;
            }

            if (block.getStatements().isEmpty()) {
                block.log(this, ERROR, ERR_MODULE_SOURCE);
                return checkErrors("source parsing");
            }
            var stmt = block.getStatements().getLast();
            if (!(stmt instanceof TypeCompositionStatement stmtModule)
                    || stmtModule.getCategory().getId() != Id.MODULE) {
                stmt.log(this, ERROR, ERR_MODULE_SOURCE);
                return checkErrors("source parsing");
            }

            var compiler = new Compiler(stmtModule, goal == CompilationGoal.PARTIAL ? this : errs,
                    new BindingCollectors(bindings, cursors));
            var struct = compiler.generateInitialFileStructure();
            this.file = struct;
            if (struct == null || checkErrors("module creation") != 0) {
                return 1;
            }

            try {
                repoLib.storeModule(struct.getModule());
            } catch (IOException e) {
                log(ERROR, e, "I/O exception storing module: {}", struct.getModule().getName());
                return 1;
            }

            if (goal == CompilationGoal.DECLARATIONS) {
                resolveDeclarations(List.of(compiler), repoLib);
                return hasSeriousErrors() || isAbortDesired() ? 1 : 0;
            }

            int result = super.compile(List.of(compiler), repoLib);
            if (result == 0 && !isAbortDesired()) {
                this.module = struct.getModule();
            }
            return result;
        }

        @Override
        protected int compile(List<Compiler> compilers, ModuleRepository repoLib) {
            throw new IllegalStateException("This method must not be called");
        }

        @Override
        protected ModuleRepository configureLibraryRepo(List<File> ignore) {
            var build = new BuildRepository();
            return inRepo == null || inRepo == coreRepo
                    ? new LinkedRepository(true, this, build, coreRepo)
                    : new LinkedRepository(true, this, build, inRepo, coreRepo);
        }

        @Override
        protected int emitModules(List<Node> allNodes, ModuleRepository ignore) {
            throw new IllegalStateException("This method must not be called");
        }
    }
}
