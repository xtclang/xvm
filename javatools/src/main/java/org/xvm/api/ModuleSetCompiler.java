package org.xvm.api;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jetbrains.annotations.Nullable;

import org.xvm.api.EmbeddingSupport.Compilation;
import org.xvm.api.ModuleSet.Plan;
import org.xvm.api.ModuleSet.SourceModule;
import org.xvm.api.ModuleSetBuild.ModuleFile;
import org.xvm.api.ModuleSetBuild.Outcome;
import org.xvm.api.ModuleSetBuild.Status;

import org.xvm.asm.ErrorListener;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.FileStructure;
import org.xvm.asm.LinkedRepository;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.Version;

import org.xvm.asm.constants.ModuleConstant;

import org.xvm.compiler.BuildRepository;
import org.xvm.compiler.Compiler;
import org.xvm.compiler.CompilerException;

import org.xvm.compiler.Token.Id;
import org.xvm.compiler.ast.StatementBlock;
import org.xvm.compiler.ast.TypeCompositionStatement;
import org.xvm.compiler.ast.bindings.BindingCollectors;
import org.xvm.compiler.ast.bindings.CursorBinding;
import org.xvm.compiler.ast.bindings.InvocationBinding;

import org.xvm.tool.Console;
import org.xvm.tool.Launcher.LauncherException;
import org.xvm.tool.LauncherOptions.CompilerOptions;
import org.xvm.tool.ModuleInfo;

import org.xvm.util.Severity;

import static java.util.Objects.requireNonNull;

import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toCollection;
import static java.util.stream.Collectors.toSet;

import static org.xvm.api.EmbeddingSupport.ERR_DEPENDENCY_FAILED;
import static org.xvm.api.EmbeddingSupport.ERR_DUPLICATE_MODULE;
import static org.xvm.api.EmbeddingSupport.ERR_INTERNAL;
import static org.xvm.api.EmbeddingSupport.ERR_MODULE_SOURCE;
import static org.xvm.api.EmbeddingSupport.ERR_NOT_VISIBLE;
import static org.xvm.api.EmbeddingSupport.ERR_REUSED_NAME;
import static org.xvm.api.EmbeddingSupport.ERR_SOURCES_CHANGED;
import static org.xvm.api.EmbeddingSupport.ERR_SOURCE_MISSING;
import static org.xvm.api.EmbeddingSupport.ERR_WARNINGS_AS_ERRORS;
import static org.xvm.api.ModuleCompiler.SILENT_CONSOLE;

import static org.xvm.asm.Constants.ECSTASY_MODULE;
import static org.xvm.asm.Constants.TURTLE_MODULE;
import static org.xvm.asm.ErrorListener.NOWHERE;

/**
 * Compiles a {@link ModuleSet} against a core repository, as {@link ModuleCompiler#compileModuleSet}
 * describes: it loads every module's sources once, one after another, to learn its name and its
 * imports, and drops them; orders the modules by their imports into groups of modules that import
 * each other; and compiles the groups in order, each in an attempt of its own that the
 * command-line compiler's pipeline runs, against what the groups before it compiled to, from its
 * modules' sources loaded again as its turn comes.
 *
 * <p>What a group compiled to is written to bytes and read back, as a module the command line wrote
 * would be, so that the groups after it link against the same module that its file would hold.
 * Only the compiling group's sources are held at a time, and those of the modules that did not
 * load, for their outcomes' compilations. Once the host has heard a group's outcomes, the call
 * holds nothing of the group's modules: not the ModuleInfo that each source module's supplier
 * answered, nor its source trees, compilers or structures, which link to the group's copies of its
 * dependencies, ecstasy among them; only each module's file, in its outcome, and the module read
 * back, as long as a later group needs it, directly or through the modules it imports. One instance compiles one set once, on the calling
 * thread.
 */
final class ModuleSetCompiler {
    private final ModuleRepository  core;
    private final ModuleSet         set;
    private final ModuleSet.Planner planner;
    private final CompilerFactory   compilers;
    private final ModuleFiles       files;

    /**
     * The names of the modules of the input repository, and of the core repository, which every
     * module sees.
     */
    private final Set<String> inputNames;
    private final Set<String> coreNames;

    /**
     * The known names of the set's modules, once they are ordered, each with the names of the
     * modules that its file names: what it imports, and all that its group links for that.
     */
    private final Map<String, Set<String>> setImports = new HashMap<>();

    /**
     * What each module of the input repository, and of the core repository, that the set's modules
     * reach imports, by name, read once.
     */
    private final Map<String, List<String>> inputImports = new HashMap<>();
    private final Map<String, List<String>> coreImports  = new HashMap<>();

    /**
     * The names of the set's modules that each of them links, by name, once they are in groups.
     */
    private final Map<String, Set<String>> linkedBy = new HashMap<>();

    /**
     * The modules that compiled or were reused, read back, which the later groups link against, by
     * name: each only until the last group that needs it is done.
     */
    private final Map<String, ModuleStructure> outputs = new LinkedHashMap<>();

    /**
     * For each module, by known name, that did not compile, the modules where its failure began:
     * itself, if it failed, was cancelled or the host skipped it, or else those of the modules it
     * needs that did not compile.
     */
    private final Map<String, Set<String>> causes = new HashMap<>();

    /**
     * The outcome of each module, by known name, whose group is done; of two of one name, the one
     * with a module, if either has one.
     */
    private final Map<String, Outcome> outcomesByName = new HashMap<>();

    /**
     * True once the planner said that the host cancelled the call, which then stays cancelled.
     */
    private volatile boolean cancelled;

    /**
     * What the planner threw as the call asked whether the host cancelled it, which ends the call
     * once the step that asked is over, as the planner's other exceptions end it: the compiler
     * asks from within a compile, which would take it for the compile's own failure. The call is
     * cancelled from then on, so that the compile stops at its next check. Null while the planner
     * threw nothing.
     */
    private volatile @Nullable Throwable plannerFailure;

    /**
     * @param core     the core repository of the ModuleCompiler
     * @param set      the modules to compile
     * @param planner  what the host decides and hears as the compilation goes
     */
    ModuleSetCompiler(ModuleRepository core, ModuleSet set, ModuleSet.Planner planner) {
        this(core, set, planner, CompilerFactory.STANDARD, ModuleFiles.STANDARD);
    }

    /**
     * @param core       the core repository of the ModuleCompiler
     * @param set        the modules to compile
     * @param planner    what the host decides and hears as the compilation goes
     * @param compilers  makes each module's compiler; a test's can fail where it wants a failure
     * @param files      writes and reads the modules' files; a test's can fail too
     */
    ModuleSetCompiler(ModuleRepository core, ModuleSet set, ModuleSet.Planner planner, CompilerFactory compilers,
                      ModuleFiles files) {
        this.core       = core;
        this.set        = set;
        this.planner    = planner;
        this.compilers  = compilers;
        this.files      = files;
        this.inputNames = set.input() == null ? Set.of() : Set.copyOf(set.input().getModuleNames());
        this.coreNames  = Set.copyOf(core.getModuleNames());
    }

    /**
     * Makes the compiler of a module of the set.
     */
    @FunctionalInterface
    interface CompilerFactory {
        /**
         * The compiler that the command line uses, collecting the call facts and no cursor facts.
         */
        CompilerFactory STANDARD = (module, errs, bindings) ->
                new Compiler(module, errs, new BindingCollectors(bindings, CursorBinding.Collector.NONE));

        /**
         * @param module    the module's declaration
         * @param errs      the listener of the module's diagnostics
         * @param bindings  the call facts of its compilation
         *
         * @return the module's compiler
         */
        Compiler create(TypeCompositionStatement module, ErrorListener errs, InvocationBinding.Collector bindings);
    }

    /**
     * Writes a compiled module's file to the bytes that the command line's file would hold, and
     * reads a module back from such bytes.
     */
    interface ModuleFiles {
        /**
         * Writing and reading as {@link FileStructure} does.
         */
        ModuleFiles STANDARD = new ModuleFiles() {
            @Override
            public byte[] write(FileStructure file) throws IOException {
                var out = new ByteArrayOutputStream();
                file.writeTo(out);
                return out.toByteArray();
            }

            @Override
            public ModuleStructure read(byte[] bytes) throws IOException {
                return new FileStructure(new ByteArrayInputStream(bytes)).getModule();
            }
        };

        /**
         * @param file  a module's file structure
         *
         * @return the bytes of its file
         *
         * @throws IOException if it cannot be written
         */
        byte[] write(FileStructure file) throws IOException;

        /**
         * @param bytes  the bytes of a module's file
         *
         * @return a module of its own read from them
         *
         * @throws IOException if they cannot be read
         */
        ModuleStructure read(byte[] bytes) throws IOException;
    }

    /**
     * Compile the set.
     *
     * @return each module's outcome
     */
    ModuleSetBuild compile() {
        // the groups to come, each taken off as its turn comes, so that nothing of the call holds
        // a group's modules, their sources, compilers and structures, after its outcomes are
        // heard, but the modules it compiled to, while a later group links against them
        List<List<Unit>> groups = orderedGroups();
        var pending = new ArrayDeque<>(groups);
        try {
            return compileGroups(pending, lastUses(groups));
        } catch (RuntimeException | Error e) {
            // ordering already ran every listener, including those of groups whose turn
            // the planner or another listener prevented
            pending.forEach(group -> suppressWhatListenersThrew(e, group));
            throw e;
        }
    }

    private ModuleSetBuild compileGroups(ArrayDeque<List<Unit>> pending, Map<String, Integer> lastUse) {
        var outcomes = new ArrayList<Outcome>();
        var statuses = new HashMap<String, Status>();
        throwWhatThePlannerThrew();
        for (int turn = 0; !pending.isEmpty(); ++turn) {
            List<Unit> group = pending.getFirst();
            List<Result> done = compileGroup(group, statuses);
            throwWhatThePlannerThrew();
            done.forEach(result -> {
                Outcome outcome = result.outcome();
                outcomes.add(outcome);
                // modules of one name fail or are cancelled, so none has a module to keep; what a
                // module of a name ended as never takes the place of a module that another did
                String known = result.unit().known();
                if (known != null) {
                    statuses.merge(known, outcome.status(), (was, now) -> was.hasModule() ? was : now);
                    outcomesByName.merge(known, outcome, (was, now) -> was.status().hasModule() ? was : now);
                    if (!outcome.status().hasModule()) {
                        causes.put(known, outcome.failedDependencies().isEmpty()
                                ? Set.of(known)
                                : causesOf(outcome.failedDependencies()));
                    }
                }
            });
            // a module read back is kept only for the groups to come that need it
            int at = turn;
            outputs.keySet().removeIf(name -> lastUse.getOrDefault(name, -1) <= at);
            // detach the group's listeners before the host can use them in finished()
            // what the host's own listener throws from now on propagates to the host
            group.forEach(unit -> unit.diagnostics().end());
            // the host hears each module only once the whole group is done
            done.forEach(result -> planner.finished(
                    new ModuleSet.Done(result.outcome(), result.compilation(), result.unit().errs())));
            throwWhatListenersThrew(group);
            pending.removeFirst();
        }
        return new ModuleSetBuild(outcomes);
    }

    /**
     * @return for each module of the set that a group links, by name, the position of the last
     *         group that links it
     */
    private Map<String, Integer> lastUses(List<List<Unit>> groups) {
        var lastUse = new HashMap<String, Integer>();
        for (int at = 0; at < groups.size(); ++at) {
            List<Unit> group = groups.get(at);
            int        turn  = at;
            group.forEach(unit -> reached(unit, group, _ -> true).forEach(name -> lastUse.put(name, turn)));
        }
        return lastUse;
    }

    /**
     * @return the names of the modules read back that the call holds now for the groups to come
     */
    Set<String> outputNames() {
        return Set.copyOf(outputs.keySet());
    }

    /**
     * End the call with what a host listener of the group's modules threw as it heard a
     * diagnostic, the first module's, with the others' suppressed, once the group is done.
     */
    private static void throwWhatListenersThrew(List<Unit> group) {
        List<Throwable> thrown = group.stream().map(unit -> unit.diagnostics().thrown())
                .filter(Objects::nonNull).toList();
        if (thrown.isEmpty()) {
            return;
        }
        Throwable first = thrown.getFirst();
        if (first instanceof RuntimeException e) {
            throw e;
        }
        throw (Error) first;
    }

    /**
     * Keep what the modules' listeners threw, so that it is not lost under what ends the call.
     */
    private static void suppressWhatListenersThrew(Throwable thrown, List<Unit> units) {
        units.stream()
                .map(unit -> unit.diagnostics().thrown())
                .filter(Objects::nonNull)
                .forEach(other -> suppress(thrown, other));
    }

    /**
     * Keep another throwable under the one that ends the call; a host that throws one object from
     * several of its methods has it already, and no throwable can be suppressed under itself.
     */
    private static void suppress(Throwable thrown, Throwable other) {
        if (other != thrown) {
            thrown.addSuppressed(other);
        }
    }

    /**
     * @return the set's modules, each loaded once to order them, in their groups, in build order
     */
    private List<List<Unit>> orderedGroups() {
        var ordered = new ArrayList<Unit>();
        try {
            for (SourceModule sourceModule : set.modules()) {
                ordered.add(order(sourceModule));
                // no later supplier is asked once the planner threw
                throwWhatThePlannerThrew();
            }
            return orderedGroups(ordered);
        } catch (RuntimeException | Error e) {
            suppressWhatListenersThrew(e, ordered);
            throw e;
        }
    }

    private List<List<Unit>> orderedGroups(List<Unit> ordered) {
        List<Unit> units = duplicatesFailed(ordered);
        List<List<Unit>> groups = groups(units);
        groups.forEach(group -> group.stream().filter(unit -> unit.known() != null)
                .forEach(unit -> linkedBy.put(unit.known(), reached(unit, group, _ -> true))));
        return groups;
    }

    // ----- loading -------------------------------------------------------------------------------

    /**
     * A module of the set: what loading its sources said of it, which names it and its imports,
     * and, at its group's turn, those sources loaded again, which its group compiles. Between the
     * two it holds nothing of its sources, but for a module that did not load, which keeps its
     * failed attempt for its outcome's compilation.
     *
     * @param sourceModule  the module as the set holds it
     * @param diagnostics   where its diagnostics go
     * @param known         its name as it compiled or as its source declares it, even if it did
     *                      not load; null if neither says
     * @param source        the name of its source file, or of its file specification if it has none
     * @param sourceFile    the name of its source file; null if it has none
     * @param imports       the names of the modules it imports, in name order
     * @param loads         true if its sources loaded when the set was ordered
     * @param compiler      its compiler, once its sources loaded at its turn; else null
     * @param ast           its assembled source tree, or null if that failed or is not loaded
     * @param sourceTrees   the trees of its source files, also of those that did not parse
     * @param bindings      the call facts of its compilation
     */
    private record Unit(SourceModule sourceModule, Diagnostics diagnostics, @Nullable String known, String source,
                        @Nullable String sourceFile, List<String> imports, boolean loads,
                        @Nullable Compiler compiler, @Nullable StatementBlock ast,
                        List<StatementBlock> sourceTrees, InvocationBinding.Collector bindings) {
        boolean loaded() {
            return loads;
        }

        /**
         * @return what its sources said, without them, until its turn loads them again
         */
        Unit ordered() {
            return new Unit(sourceModule, diagnostics, known, source, sourceFile, imports, true, null, null, List.of(),
                    new InvocationBinding.Collector());
        }

        /**
         * @return the name it goes by in messages and groups: its known name, or else its source's
         */
        String name() {
            return known == null ? source : known;
        }

        @Nullable FileStructure file() {
            return compiler == null ? null : compiler.getFileStructure();
        }

        ErrorListener errs() {
            return diagnostics.listener();
        }

        /**
         * @return true if its own listener heard an error
         */
        boolean failedOnItsOwn() {
            return diagnostics.worst().isAtLeast(Severity.ERROR);
        }

        Unit failed() {
            return failedAs(known);
        }

        /**
         * @param name  the name it fails under
         *
         * @return this unit, failed, under that name
         */
        Unit failedAs(@Nullable String name) {
            return new Unit(sourceModule, diagnostics, name, source, sourceFile, imports, false, null, ast, sourceTrees,
                    bindings);
        }

        /**
         * @param module  the compiled module, or null if it did not compile
         *
         * @return everything this module's attempt produced
         */
        Compilation compilation(@Nullable ModuleStructure module) {
            InvocationBinding.Facts facts = bindings.finishFacts(ast == null ? List.of() : List.of(ast));
            return new Compilation(module, file(), ast, sourceTrees, facts.methods(), facts.functions(),
                    facts.constructors(), facts.initializers());
        }
    }

    /**
     * Load a module to learn its name and what it imports, which order the modules before any of
     * them compiles, and drop its sources again, which its group's turn loads anew. Hold back
     * diagnostics because the second load reports them again. If the first load fails, keep the
     * failed attempt and report the diagnostics now, stopping if the host cancels the call.
     */
    private Unit order(SourceModule sourceModule) {
        var diagnostics = new Diagnostics(sourceModule.errs(), set.options().warnings(), this::isCancelled);
        var held        = new ArrayList<ErrorInfo>();
        var errs        = ErrorListener.cancellable(ErrorListener.collecting(held::add),
                () -> sourceModule.errs().isAbortDesired() || isCancelled());
        Unit unit = load(sourceModule, diagnostics, sources(sourceModule), errs);
        if (!unit.loaded()) {
            // a diagnostic delivered after cancellation would turn a canceled module into a
            // failed one; the host can also cancel in response to the first diagnostic
            for (ErrorInfo err : held) {
                if (isCancelled()) {
                    break;
                }
                diagnostics.listener().log(err);
            }
            return unit;
        }
        return unit.ordered();
    }

    /**
     * Load a module of a group whose turn has come, which must give the name and the imports by
     * which the set was ordered; a module whose sources changed, so that it does not, fails, and
     * hears how they changed, as it would compile out of its order. A module that fails here fails
     * under the name by which the set was ordered, which is the name that its importers know it by,
     * so that they are skipped.
     */
    private Unit reload(Unit unit) {
        Unit loaded = load(unit.sourceModule(), unit.diagnostics(), sources(unit.sourceModule()), unit.errs());
        if (!loaded.loaded()) {
            return loaded.failedAs(unit.known());
        }
        if (Objects.equals(loaded.known(), unit.known()) && loaded.imports().equals(unit.imports())) {
            return loaded;
        }
        String change;
        if (Objects.equals(loaded.known(), unit.known())) {
            List<String> added   = loaded.imports().stream().filter(name -> !unit.imports().contains(name)).toList();
            List<String> removed = unit.imports().stream().filter(name -> !loaded.imports().contains(name)).toList();
            change = Stream.of(
                            added.isEmpty() ? null : "it imports " + String.join(", ", added) +
                                    " now, which it did not when the set was ordered",
                            removed.isEmpty() ? null : "it no longer imports " + String.join(", ", removed) +
                                    ", which it did when the set was ordered")
                    .filter(Objects::nonNull)
                    .collect(joining("; "));
        } else {
            change = "it is named " + loaded.known() + " now, and was named " + unit.known() + " when the set was ordered";
        }
        unit.errs().error(ERR_SOURCES_CHANGED, NOWHERE, unit.name(), change);
        return loaded.failedAs(unit.known());
    }

    /**
     * Load a module: assemble and parse its sources and register its structure, which needs no
     * repository, and so names the module and its imports.
     *
     * @param info  the sources, which the source module's supplier answered
     * @param errs  where its diagnostics go
     */
    private Unit load(SourceModule sourceModule, Diagnostics diagnostics, ModuleInfo info, ErrorListener errs) {
        var bindings = new InvocationBinding.Collector();

        if (info.getSourceFile() == null) {
            // a source file that cannot be read is reported as it is read; one that the module's
            // file specification does not name at all is not
            File spec = info.getFileSpec();
            errs.error(ERR_SOURCE_MISSING, NOWHERE, spec.getName(), spec);
            return new Unit(sourceModule, diagnostics, null, spec.getName(), null, List.of(), false, null, null, List.of(),
                    bindings);
        }
        String source   = info.getSourceFile().getName();
        String declared = declaredName(info, errs, source);
        String fallback = declared == null ? source : declared;

        ModuleInfo.Node node;
        try {
            node = info.getSourceTree(errs);
        } catch (CompilerException e) {
            unheard(errs, e, "Loading the sources of " + fallback + " failed");
            node = null;
        } catch (RuntimeException | AssertionError e) {
            errs.error(ERR_INTERNAL, NOWHERE, e, "Loading the sources of " + fallback + " failed");
            node = null;
        }
        List<StatementBlock> trees = info.getParsedSources();
        TypeCompositionStatement type = node == null ? null : node.type();
        if (type == null || type.getCategory().getId() != Id.MODULE) {
            if (!errs.hasSeriousErrors() && !errs.isAbortDesired()) {
                errs.error(ERR_MODULE_SOURCE, NOWHERE);
            }
            return new Unit(sourceModule, diagnostics, declared, source, source, List.of(), false, null, null, trees, bindings);
        }

        var ast = (StatementBlock) node.ast();
        Compiler compiler = compilers.create(type, errs, bindings);
        FileStructure file;
        try {
            file = compiler.generateInitialFileStructure();
        } catch (CompilerException e) {
            file = null;
            unheard(errs, e, "Creating the module " + fallback + " failed");
        } catch (RuntimeException | AssertionError e) {
            errs.error(ERR_INTERNAL, NOWHERE, e, "Creating the module " + fallback + " failed");
            file = null;
        }
        if (file == null) {
            unheard(errs, null, "Creating the module " + fallback + " failed");
        }
        if (file == null || errs.hasSeriousErrors() || errs.isAbortDesired()) {
            return new Unit(sourceModule, diagnostics, declared, source, source, List.of(), false, null, ast, trees, bindings);
        }

        String name = file.getModuleId().getName();
        // in name order: the order of a set's elements can change with each JVM, and the order
        // of the imports decides the order of the groups where the imports leave it free
        List<String> imports = file.moduleIds().stream()
                .map(ModuleConstant::getName)
                .filter(id -> !id.equals(name))
                .sorted()
                .distinct()
                .toList();
        return new Unit(sourceModule, diagnostics, name, source, source, imports, true, compiler, ast, trees, bindings);
    }

    /**
     * Ask a source module for its sources, which the call then owns. They must be a ModuleInfo
     * whose sources were not loaded before, by another source module of the set or by an earlier
     * call; the modules load one after the other, so a ModuleInfo that two source modules answer
     * is one of those.
     *
     * @throws IllegalArgumentException if the sources were loaded before
     */
    private static ModuleInfo sources(SourceModule sourceModule) {
        ModuleInfo info = requireNonNull(sourceModule.sources().get(),
                "A source module's supplier answered no sources");
        if (info.isSourceTreeLoaded()) {
            throw new IllegalArgumentException("The sources " + info.getFileSpec() + " were" +
                    " loaded before, by another source module or an earlier call: a source module's supplier must answer a fresh ModuleInfo");
        }
        return info;
    }

    /**
     * Report a failure that a module's listener has not heard of, such as a compiler's exception
     * that it threw without logging why, as an internal error with its cause; a failure that the
     * listener heard of, or a cancellation, needs no report.
     */
    private static void unheard(ErrorListener errs, @Nullable Throwable cause, String what) {
        if (!errs.hasSeriousErrors() && !errs.isAbortDesired()) {
            errs.error(ERR_INTERNAL, NOWHERE, cause, what);
        }
    }

    /**
     * @return the module name that a module's source declares, or null if it declares none or if
     *         that cannot be found, which its listener then hears of
     */
    private static @Nullable String declaredName(ModuleInfo info, ErrorListener errs, String source) {
        try {
            return info.getDeclaredModuleName();
        } catch (RuntimeException e) {
            errs.error(ERR_INTERNAL, NOWHERE, e, "Finding the module name that " + source + " declares failed");
            return null;
        }
    }

    /**
     * Fail each module that shares its name with another module in the set, as the command line
     * does, until the host cancels the call. Even a module that did not load can declare a name
     * in its source.
     */
    private List<Unit> duplicatesFailed(List<Unit> units) {
        Map<String, Long> counts = units.stream()
                .map(Unit::known)
                .filter(Objects::nonNull)
                .collect(groupingBy(Function.identity(), counting()));
        return units.stream().map(unit -> {
            if (unit.known() != null && counts.get(unit.known()) > 1 && !isCancelled()) {
                unit.errs().error(ERR_DUPLICATE_MODULE, NOWHERE, unit.known());
                return unit.failed();
            }
            return unit;
        }).toList();
    }

    // ----- ordering ------------------------------------------------------------------------------

    /**
     * Order the modules into groups that compile together: the strongly connected components of
     * the import graph, each after the groups it imports, and otherwise in the set's order, depth
     * first. Every module needs the system modules besides what it imports: the compiler links
     * both into every compile, so a system module of the set is imported by all the others, and
     * the two of them, which need each other, are one group. A module also compiles after what
     * it links through the modules it imports ({@link #reached}). That depends on what its group
     * may see, so modules that turn out to be one group are looked at again with what they see
     * together, until that leads to no other module.
     */
    private List<List<Unit>> groups(List<Unit> units) {
        // a module that did not load has a place too, by the name its source declares: a module
        // that imports it then compiles after it, and so does not compile against a module of
        // that name from the input or core repository
        var positions = new HashMap<String, Integer>();
        IntStream.range(0, units.size())
                .filter(at -> units.get(at).known() != null)
                .forEach(at -> positions.put(units.get(at).known(), at));
        List<Set<Integer>>  edges      = units.stream().<Set<Integer>>map(_ -> new LinkedHashSet<>()).toList();
        List<List<Integer>> components = IntStream.range(0, units.size()).mapToObj(List::of).toList();
        boolean             grown;
        do {
            grown = false;
            nameLinked(components.stream().map(component -> component.stream().map(units::get).toList()).toList());
            for (List<Integer> component : components) {
                List<Unit> group = component.stream().map(units::get).toList();
                for (int at : component) {
                    List<Integer> reached = reached(units.get(at), group, _ -> true).stream().map(positions::get).toList();
                    grown |= edges.get(at).addAll(reached);
                }
            }
            components = new Components(edges).ordered();
        } while (grown);
        return components.stream()
                .map(component -> component.stream().map(units::get).toList())
                .toList();
    }

    /**
     * Find what the file of each module of the set names, if the modules compile in these groups.
     * A module's group may link other modules than an importer's group would for the same imports,
     * so the importer follows what the file names, and that is repeated until no file names more.
     */
    private void nameLinked(List<List<Unit>> groups) {
        setImports.clear();
        groups.forEach(group -> group.stream().filter(unit -> unit.known() != null)
                .forEach(unit -> setImports.put(unit.known(), new LinkedHashSet<>(unit.imports()))));
        boolean grown;
        do {
            grown = false;
            for (List<Unit> group : groups) {
                for (Unit unit : group) {
                    if (unit.known() != null) {
                        grown |= setImports.get(unit.known()).addAll(followed(unit, group, _ -> true));
                    }
                }
            }
        } while (grown);
    }

    /**
     * @return the imports that the module may not see, in name order. A group links one module of
     *         each name: the set's or the input repository's if a module of the group may see it,
     *         so the core repository's serves a module that may not see it only if none may.
     */
    private List<String> unseen(Unit unit, List<Unit> group) {
        ModuleSet.Visibility visible = unit.sourceModule().visible();
        return unit.imports().stream()
                .filter(name -> !visible.sees(name) && (setImports.containsKey(name) || inputNames.contains(name)))
                .filter(name -> !name.equals(ECSTASY_MODULE) && !name.equals(TURTLE_MODULE))
                .filter(name -> !coreNames.contains(name)
                        || group.stream().anyMatch(peer -> peer.sourceModule().visible().sees(name)))
                .toList();
    }

    /**
     * @return true if a group links the set's module of the name, or else the input repository's,
     *         before the core repository's: if a module of the group may see it, or is it
     */
    private static boolean sees(List<Unit> group, String name) {
        return name.equals(ECSTASY_MODULE) || name.equals(TURTLE_MODULE)
                || group.stream().anyMatch(peer -> name.equals(peer.known()) || peer.sourceModule().visible().sees(name));
    }

    /**
     * Follow a module's imports, and the system modules, which every compilation needs, as its
     * group links them. A group links one module of each name, for its own modules and for those
     * that they import alike, so each name that a module of the set, the input or the core names in
     * turn is looked up by what this group may see, whatever that module itself linked for it.
     *
     * @param through  the names of the set's modules to follow further; those of the input and core
     *                 repositories always are
     *
     * @return the names that it leads to, the nearest first
     */
    private Set<String> followed(Unit unit, List<Unit> group, Predicate<String> through) {
        var followed = new LinkedHashSet<String>();
        var pending  = new ArrayDeque<>(unit.imports());
        pending.addAll(List.of(ECSTASY_MODULE, TURTLE_MODULE));
        while (!pending.isEmpty()) {
            String name = pending.removeFirst();
            if (!followed.add(name)) {
                continue;
            }
            boolean seen = sees(group, name);
            if (!seen || !setImports.containsKey(name)) {
                pending.addAll(libraryImports(name, seen));
            } else if (through.test(name)) {
                pending.addAll(setImports.get(name));
            }
        }
        return followed;
    }

    /**
     * @return the names of the set's other modules that following a module's imports leads to, the
     *         nearest first
     */
    private Set<String> reached(Unit unit, List<Unit> group, Predicate<String> through) {
        return followed(unit, group, through).stream()
                .filter(name -> setImports.containsKey(name) && sees(group, name) && !name.equals(unit.known()))
                .collect(toCollection(LinkedHashSet::new));
    }

    /**
     * @return the names of the set's modules that a module needs: its group's, those of other
     *         groups that it leads to without passing through a third, and those that it links
     *         through a module of another group that does not link them itself, as one that may not
     *         see them
     */
    private Stream<String> linked(Unit unit, List<Unit> group) {
        Set<String> own     = group.stream().map(Unit::known).filter(Objects::nonNull).collect(toSet());
        Set<String> nearest = reached(unit, group, own::contains);
        Set<String> others  = reached(unit, group, _ -> true);
        // the modules of a group need the same others, so none of them accounts for another's
        nearest.stream().filter(name -> !own.contains(name)).forEach(name -> others.removeAll(linkedBy.get(name)));
        nearest.addAll(others);
        return nearest.stream();
    }

    /**
     * @param seen  true if the input repository's module of the name comes before the core's
     *
     * @return the names of the modules that the repository's module of the name imports; none if
     *         there is no such module
     */
    private List<String> libraryImports(String name, boolean seen) {
        boolean input = seen && inputNames.contains(name);
        if (!input && !coreNames.contains(name)) {
            return List.of();
        }
        return (input ? inputImports : coreImports).computeIfAbsent(name, _ -> {
            ModuleStructure module = (input ? set.input() : core).loadModule(name);
            if (module == null) {
                return List.of();
            }
            FileStructure  file  = module.getFileStructure();
            Stream<String> names = file.children().stream()
                    .filter(ModuleStructure::isFingerprint)
                    .map(ModuleStructure::getName);
            // a file of several modules may hold a module that this one imports itself, not as a fingerprint
            Stream<String> held = file.isBundle()
                    ? module.collectDependencies().keySet().stream().map(ModuleConstant::getName)
                    : Stream.empty();
            return Stream.concat(names, held)
                    .filter(imported -> !imported.equals(name))
                    .distinct()
                    .sorted()
                    .toList();
        });
    }

    /**
     * Tarjan's algorithm for the strongly connected components of a graph of positions, which
     * finishes a component only once every component it reaches has finished: for an import graph,
     * dependencies first.
     */
    private static final class Components {
        private final List<Set<Integer>>  edges;
        private final int[]               index;
        private final int[]               lowLink;
        private final boolean[]           onStack;
        private final List<Integer>       stack    = new ArrayList<>();
        private final List<List<Integer>> finished = new ArrayList<>();
        private int                       visited;

        /**
         * @param edges  for each position, the positions it leads to
         */
        Components(List<Set<Integer>> edges) {
            this.edges   = edges;
            this.index   = new int[edges.size()];
            this.lowLink = new int[edges.size()];
            this.onStack = new boolean[edges.size()];
            Arrays.fill(index, -1);
            for (int at = 0; at < edges.size(); ++at) {
                if (index[at] < 0) {
                    visit(at);
                }
            }
        }

        /**
         * @return the components, each sorted by position, dependencies first
         */
        List<List<Integer>> ordered() {
            return List.copyOf(finished);
        }

        private void visit(int at) {
            index[at] = lowLink[at] = visited++;
            stack.add(at);
            onStack[at] = true;
            for (int next : edges.get(at)) {
                if (index[next] < 0) {
                    visit(next);
                    lowLink[at] = Math.min(lowLink[at], lowLink[next]);
                } else if (onStack[next]) {
                    lowLink[at] = Math.min(lowLink[at], index[next]);
                }
            }
            if (lowLink[at] == index[at]) {
                var component = new TreeSet<Integer>();
                int member;
                do {
                    member = stack.removeLast();
                    onStack[member] = false;
                    component.add(member);
                } while (member != at);
                finished.add(List.copyOf(component));
            }
        }
    }

    // ----- compiling -----------------------------------------------------------------------------

    /**
     * A module's outcome, and what its attempt produced for the host.
     */
    private record Result(Unit unit, Outcome outcome, @Nullable Compilation compilation) {}

    /**
     * Decide and do what a group needs, in the order of the cases: once the call is cancelled, the
     * group is; a module that did not load fails; a group with a failed dependency is skipped; the
     * host's plans then skip, reuse or compile it.
     */
    private List<Result> compileGroup(List<Unit> group, Map<String, Status> done) {
        List<String> names = group.stream().map(Unit::name).toList();
        if (isCancelled()) {
            // the host is not asked what to do with the group, and a module that failed on its own
            // as the set was ordered still failed
            return group.stream().map(unit -> isCancelled(unit)
                    ? cancelled(unit, names, null)
                    : new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null)))
                    .toList();
        }
        if (group.stream().anyMatch(unit -> !unit.loaded())) {
            return group.stream().map(unit -> unit.loaded()
                    ? skipped(unit, names, notLoaded(group))
                    : new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null)))
                    .toList();
        }

        // a module that imports a module that it may not see fails, and hears that a dependency on
        // it is missing; it is not skipped for it, also when that module failed
        Map<String, List<String>> hidden = new TreeMap<>();
        for (Unit unit : group) {
            List<String> unseen = unseen(unit, group);
            if (!unseen.isEmpty()) {
                hidden.put(unit.name(), unseen);
            }
        }
        if (!hidden.isEmpty()) {
            return group.stream().map(unit -> {
                List<String> unseen = hidden.get(unit.name());
                if (unseen == null) {
                    return skipped(unit, names, hidden.keySet());
                }
                unseen.forEach(name -> unit.errs().error(ERR_NOT_VISIBLE, NOWHERE, unit.name(), name));
                return new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null));
            }).toList();
        }

        TreeSet<String> failed = group.stream()
                .flatMap(unit -> linked(unit, group))
                .filter(name -> !names.contains(name) && done.containsKey(name) && !done.get(name).hasModule())
                .collect(toCollection(TreeSet::new));
        if (!failed.isEmpty()) {
            return group.stream().map(unit -> skipped(unit, names, failed)).toList();
        }

        List<Plan> plans = group.stream()
                .map(unit -> requireNonNull(planner.plan(new ModuleSet.Turn(unit.sourceModule(), unit.name(), needed(unit, group, names))),
                        () -> "The host's plan for " + unit.name() + " is null"))
                .toList();
        if (plans.stream().anyMatch(plan -> plan instanceof Plan.Skip)) {
            TreeSet<String> skippedByHost = IntStream.range(0, group.size())
                    .filter(at -> plans.get(at) instanceof Plan.Skip)
                    .mapToObj(at -> group.get(at).name())
                    .collect(toCollection(TreeSet::new));
            return group.stream().map(unit -> skippedByHost.contains(unit.name())
                    ? new Result(unit, outcome(unit, Status.SKIPPED, null, names, Set.of()), null)
                    : skipped(unit, names, skippedByHost)).toList();
        }
        if (plans.stream().allMatch(plan -> plan instanceof Plan.Reuse)) {
            return reused(group, names, plans.stream().map(Plan.Reuse.class::cast).toList());
        }

        // the group's sources load now, and are dropped once its outcomes are heard
        // after cancellation the original units suffice for the remaining outcomes
        List<Unit> loaded = group.stream().map(unit -> isCancelled() ? unit : reload(unit)).toList();
        if (cancelled || loaded.stream().anyMatch(unit -> !unit.loaded())) {
            TreeSet<String> unloaded = loaded.stream().filter(unit -> !unit.loaded())
                    .map(Unit::name).collect(toCollection(TreeSet::new));
            return loaded.stream().map(unit -> isCancelled(unit)
                    ? cancelled(unit, names, unit.loaded() ? null : unit.compilation(null))
                    : unit.loaded()
                            ? skipped(unit, names, unloaded)
                            : new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null)))
                    .toList();
        }
        return compiled(loaded, names);
    }

    /**
     * @return the modules of the set that a module needs ({@link #linked}) and whose groups came
     *         before its own, with their outcomes
     */
    private Map<String, Outcome> needed(Unit unit, List<Unit> group, List<String> names) {
        var needed = new HashMap<String, Outcome>();
        linked(unit, group)
                .filter(name -> !names.contains(name) && outcomesByName.containsKey(name))
                .forEach(name -> needed.put(name, outcomesByName.get(name)));
        return needed;
    }

    /**
     * A module that the host gave to reuse, as the later groups link against it, and the bytes of
     * its file.
     *
     * @param module  the module read from the bytes
     * @param bytes   its file's bytes
     */
    private record Taken(ModuleStructure module, byte[] bytes) {}

    /**
     * Take the earlier modules that the host's plans give for a group, all or none: each is read
     * from the bytes that the host gave and must have its module's name. With a version in the
     * options, it is stamped with it, as the command line stamps a module that is up to date, and
     * then written and read back, as a compiled module is, so that its file holds the module that
     * the later groups link against. Otherwise the module whose earlier module cannot be taken
     * fails, and the rest of the group is skipped for it.
     */
    private List<Result> reused(List<Unit> group, List<String> names, List<Plan.Reuse> plans) {
        Optional<Version> version = set.options().version();
        var taken = new ArrayList<Taken>();
        for (int at = 0; at < group.size(); ++at) {
            Unit unit = group.get(at);
            byte[] bytes = plans.get(at).bytes();
            String step = "Reading the module that the host gave to reuse for " + unit.name();
            ModuleStructure module;
            try {
                module = files.read(bytes);
                if (version.isPresent()) {
                    step = "Stamping the module that the host gave to reuse for " + unit.name();
                    module.setVersion(version.get());
                    bytes  = files.write(module.getFileStructure());
                    module = files.read(bytes);
                }
            } catch (IOException | RuntimeException | AssertionError e) {
                unit.errs().error(ERR_INTERNAL, NOWHERE, e, step + " failed");
                return failedWith(group, names, unit);
            }
            if (!module.getName().equals(unit.name())) {
                unit.errs().error(ERR_REUSED_NAME, NOWHERE, unit.name(), module.getName());
                return failedWith(group, names, unit);
            }
            taken.add(new Taken(module, bytes));
        }
        taken.forEach(module -> store(module.module()));
        return IntStream.range(0, group.size())
                .mapToObj(at -> new Result(group.get(at), outcome(group.get(at), Status.REUSED,
                        new ModuleFile(taken.get(at).bytes()), names, Set.of()), null))
                .toList();
    }

    /**
     * The outcomes of a group in which one module failed after it compiled or was given: it fails,
     * and the rest of the group is skipped for it.
     */
    private List<Result> failedWith(List<Unit> group, List<String> names, Unit failed) {
        var name = new TreeSet<>(Set.of(failed.name()));
        return group.stream().map(unit -> unit == failed
                ? new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null))
                : skipped(unit, names, name)).toList();
    }

    /**
     * Compile a group, and stamp, write and read back each of its modules if it compiled.
     */
    private List<Result> compiled(List<Unit> group, List<String> names) {
        Attempt attempt = new GroupCompiler(group).attempt();
        if (!attempt.compiled()) {
            return notCompiled(group, names, attempt.failure());
        }
        return writtenBack(group, names);
    }

    /**
     * A module of a compiled group, stamped, written and read back.
     *
     * @param unit    the module
     * @param module  the module that it compiled to
     * @param read    the module read back from its bytes
     * @param bytes   its file's bytes
     */
    private record Written(Unit unit, ModuleStructure module, ModuleStructure read, byte[] bytes) {}

    /**
     * Stamp, write and read back each module of a group that compiled, all or none: the later
     * groups link against the group's modules only if every one of them was written and read
     * back. Otherwise the module that could not be failed, and the rest of the group is skipped
     * for it.
     */
    private List<Result> writtenBack(List<Unit> group, List<String> names) {
        ModuleSet.Options options = set.options();
        var written = new ArrayList<Written>();
        for (Unit unit : group) {
            ModuleStructure module = unit.file().getModule();
            String step = "Writing the module " + unit.name();
            try {
                options.version().ifPresent(module::setVersion);
                options.timestamp().ifPresent(time ->
                        module.setTimestamp(module.getConstantPool().ensureTimeConstant(time)));
                byte[] bytes = files.write(unit.file());
                step = "Reading the module " + unit.name() + " back from the bytes it was written to";
                written.add(new Written(unit, module, files.read(bytes), bytes));
            } catch (IOException | RuntimeException | AssertionError e) {
                unit.errs().error(ERR_INTERNAL, NOWHERE, e, step + " failed");
                return failedWith(group, names, unit);
            }
        }
        written.forEach(module -> store(module.read()));
        return written.stream()
                .map(module -> new Result(module.unit(), outcome(module.unit(), Status.COMPILED, new ModuleFile(module.bytes()),
                        names, Set.of()), module.unit().compilation(module.module())))
                .toList();
    }

    /**
     * The outcomes of a group that did not compile, each decided by what its own module's listener
     * heard, so that no module ends without hearing why: one that heard an error failed; once the
     * call is cancelled, the others are; one whose warning stopped the group in strict mode hears
     * so; one that heard nothing of the kind is skipped for the modules of the group that failed,
     * and, if there are none, hears the failure of the compile itself.
     *
     * @param failure  what ended the group's compile, if anything did
     */
    private List<Result> notCompiled(List<Unit> group, List<String> names, @Nullable Throwable failure) {
        // decided before anything below is logged, which raises what a module heard
        boolean strict = set.options().warnings() == ModuleSet.Warnings.AS_ERRORS;
        List<Unit> stopped = group.stream().filter(this::isCancelled).toList();
        List<Unit> warned = group.stream()
                .filter(unit -> strict && !stopped.contains(unit) && !unit.failedOnItsOwn()
                        && unit.diagnostics().worst() == Severity.WARNING)
                .toList();
        TreeSet<String> failed = group.stream()
                .filter(unit -> !stopped.contains(unit) && (unit.failedOnItsOwn() || warned.contains(unit)))
                .map(Unit::name)
                .collect(toCollection(TreeSet::new));
        return group.stream().map(unit -> {
            if (stopped.contains(unit)) {
                return cancelled(unit, names, unit.compilation(null));
            }
            if (warned.contains(unit)) {
                unit.errs().error(ERR_WARNINGS_AS_ERRORS, NOWHERE, unit.name());
            } else if (!unit.failedOnItsOwn()) {
                if (!failed.isEmpty()) {
                    return skipped(unit, names, failed);
                }
                unit.errs().error(ERR_INTERNAL, NOWHERE, failure, "Compilation failed");
            }
            return new Result(unit, outcome(unit, Status.FAILED, null, names, Set.of()), unit.compilation(null));
        }).toList();
    }

    /**
     * @return true once the planner says that the host cancelled the call, or once it threw as it
     *         was asked; it is asked until it does either, and not again
     */
    private boolean isCancelled() {
        if (!cancelled && plannerFailure == null) {
            try {
                cancelled = planner.cancelled();
            } catch (RuntimeException | Error e) {
                plannerFailure = e;
            }
        }
        return cancelled || plannerFailure != null;
    }

    /**
     * End the call with what the planner threw as it was asked whether the host cancelled it, if
     * it threw, with what a listener of the group threw in the turn suppressed.
     */
    private void throwWhatThePlannerThrew() {
        Throwable failure = plannerFailure;
        if (failure == null) {
            return;
        }
        if (failure instanceof RuntimeException e) {
            throw e;
        }
        throw (Error) failure;
    }

    /**
     * @return true if the call is cancelled and the module heard no error of its own, which fails
     *         it instead
     */
    private boolean isCancelled(Unit unit) {
        return isCancelled() && !unit.failedOnItsOwn();
    }

    /**
     * A module of a cancelled call that did not fail on its own; it hears nothing more.
     *
     * @param compilation  what its attempt produced, if its group got as far as compiling
     */
    private static Result cancelled(Unit unit, List<String> names, @Nullable Compilation compilation) {
        return new Result(unit, outcome(unit, Status.CANCELLED, null, names, Set.of()), compilation);
    }

    /**
     * The modules of a group that did not load, which keep the rest of it from compiling.
     */
    private static Set<String> notLoaded(List<Unit> group) {
        return group.stream().filter(unit -> !unit.loaded()).map(Unit::name).collect(toCollection(TreeSet::new));
    }

    /**
     * A module that is not compiled because modules it needs did not compile; its listener hears so,
     * and, if their failure began elsewhere, where it began.
     *
     * @param failed  the modules it needs that did not compile
     */
    private Result skipped(Unit unit, List<String> names, Set<String> failed) {
        Set<String> began = causesOf(failed);
        unit.errs().error(ERR_DEPENDENCY_FAILED, NOWHERE, unit.name(), String.join(", ", failed),
                began.equals(failed) ? "" : " because " + String.join(", ", began) + " did not");
        return new Result(unit, outcome(unit, Status.SKIPPED, null, names, failed), null);
    }

    /**
     * @return the modules where the failure of the given modules began, in name order
     */
    private Set<String> causesOf(Set<String> failed) {
        return failed.stream()
                .flatMap(name -> causes.getOrDefault(name, Set.of(name)).stream())
                .collect(toCollection(TreeSet::new));
    }

    private static Outcome outcome(Unit unit, Status status, @Nullable ModuleFile file,
                                   List<String> names, Set<String> failed) {
        return new Outcome(unit.sourceModule(), unit.known(), unit.source(), unit.sourceFile(), status, file, names, failed);
    }

    private void store(ModuleStructure module) {
        outputs.put(module.getName(), module);
    }

    // ----- diagnostics ---------------------------------------------------------------------------

    /**
     * A module's diagnostics on their way to its host listener. What the warnings option drops is
     * not delivered, and the worst severity delivered decides, with the host's abort policy, what
     * the module's group does. A host listener that throws as it hears a diagnostic hears nothing
     * more: the module fails, its group stops, and the call throws what it threw once the group
     * is done, so that each module of the group, however its listener behaves, hears its own.
     */
    private static final class Diagnostics {
        private final ErrorListener      host;
        private final ModuleSet.Warnings warnings;
        private final ErrorListener      listener;
        private volatile Severity        worst = Severity.NONE;

        /**
         * What the host listener threw, after which it hears nothing more; null while it has thrown
         * nothing.
         */
        private volatile @Nullable Throwable thrown;

        /**
         * The call's cancellation check, cleared when the module's turn ends so a listener
         * retained by the host can neither poll the planner nor keep the compiler alive.
         */
        private volatile @Nullable BooleanSupplier cancellationCheck;

        /**
         * @param host      the module's own listener, which hears what the module's compile logs
         * @param warnings  how to handle warnings
         * @param check     whether the host has canceled the call
         */
        Diagnostics(ErrorListener host, ModuleSet.Warnings warnings, BooleanSupplier check) {
            this.host              = host;
            this.warnings          = warnings;
            this.cancellationCheck = check;
            this.listener          = ErrorListener.cancellable(ErrorListener.collecting(this::deliver),
                    this::isAbortDesired);
        }

        /**
         * @return what the host listener threw first, or null if it threw nothing
         */
        @Nullable Throwable thrown() {
            return thrown;
        }

        /**
         * @return the listener that the module's compiler logs to
         */
        ErrorListener listener() {
            return listener;
        }

        /**
         * @return the worst severity delivered so far
         */
        Severity worst() {
            return worst;
        }

        /**
         * End the module's turn.
         */
        void end() {
            cancellationCheck = null;
        }

        private boolean isAbortDesired() {
            BooleanSupplier check = cancellationCheck;
            return host.isAbortDesired() || (check != null && check.getAsBoolean());
        }

        private void deliver(ErrorInfo err) {
            if (err.getSeverity() == Severity.WARNING && warnings == ModuleSet.Warnings.SUPPRESS || thrown != null) {
                return;
            }
            worst = Severity.worstOf(worst, err.getSeverity());
            if (cancellationCheck == null) {
                host.log(err);
                return;
            }
            try {
                host.log(err);
            } catch (RuntimeException | AssertionError e) {
                thrown = e;
                worst  = Severity.FATAL;
            }
        }
    }

    /**
     * What compiling a group came to.
     *
     * @param compiled  true if the group compiled
     * @param failure   what ended the compile, if anything did
     */
    private record Attempt(boolean compiled, @Nullable Throwable failure) {}

    /**
     * The command-line compiler's pipeline, over one group of loaded modules: each module's
     * compiler logs to its own listener, and the group stops, as the command line does, at the
     * end of the first stage after which a module of the group has an error, or a warning when
     * warnings are errors, or its listener asks to stop. What the tool itself reports as an error,
     * or logs, such as a failure to generate a module's code, each module of the group hears.
     */
    private final class GroupCompiler
            extends org.xvm.tool.Compiler {
        private final List<Unit> group;

        GroupCompiler(List<Unit> group) {
            super(CompilerOptions.builder().build(), SILENT_CONSOLE, fanOut(group));
            this.group = group;
            strictLevel = switch (set.options().warnings()) {
                case SUPPRESS  -> Strictness.Suppressed;
                case REPORT    -> Strictness.Normal;
                case AS_ERRORS -> Strictness.Stickler;
            };
        }

        /**
         * Compile the group.
         *
         * @return whether it compiled, and what ended it if it did not
         */
        Attempt attempt() {
            try {
                return new Attempt(process() == 0 && !isAbortDesired() && !hasSeriousErrors(), null);
            } catch (LauncherException e) {
                // a stage that ended in errors already reported them to the modules that had them
                return new Attempt(false, e);
            } catch (RuntimeException | AssertionError e) {
                // as for a single module: an earlier error must not hide a compiler failure
                group.forEach(unit -> unit.errs().error(ERR_INTERNAL, NOWHERE, e, "Compilation failed"));
                return new Attempt(false, e);
            }
        }

        @Override
        protected int process() {
            ModuleRepository repoLib = ensureLibraryRepo();
            checkErrors("repository setup");

            // a group that compiles the turtle from source links the system modules as it compiles
            // them, as the command line does when it is among its targets; any other links the
            // library's first, and an ecstasy that it compiles then replaces the library's
            if (group.stream().map(Unit::name).noneMatch(TURTLE_MODULE::equals)) {
                prelinkSystemLibraries(repoLib);
            }
            checkErrors("system library linking");

            for (Unit unit : group) {
                try {
                    repoLib.storeModule(unit.file().getModule());
                } catch (IOException e) {
                    unit.errs().error(ERR_INTERNAL, NOWHERE, e, "Storing the module " + unit.name() + " failed");
                }
            }
            checkErrors("module storage");

            return compile(group.stream().map(Unit::compiler).toList(), repoLib);
        }

        /**
         * The build repository first, then what the groups before this one compiled to, then the
         * set's input and the core repository. A visible module of the set takes precedence.
         */
        @Override
        protected ModuleRepository configureLibraryRepo(List<File> ignore) {
            var linked = new BuildRepository();
            outputs.values().forEach(linked::storeModule);
            // the group links only the modules that its modules may see
            List<ModuleSet.Visibility> visible = group.stream().map(unit -> unit.sourceModule().visible()).toList();
            if (visible.stream().anyMatch(ModuleSet.Visibility.All.class::isInstance)) {
                return new LinkedRepository(true, this, new BuildRepository(), linked, set.input(), core);
            }
            HashSet<String> names = visible.stream()
                    .flatMap(only -> only instanceof ModuleSet.Visibility.Only(Set<String> seen)
                            ? seen.stream() : Stream.empty())
                    .collect(toCollection(HashSet::new));
            names.addAll(List.of(ECSTASY_MODULE, TURTLE_MODULE));
            return new LinkedRepository(true, this, new BuildRepository(), new Seen(linked, names),
                    set.input() == null ? null : new Seen(set.input(), names), core);
        }

        /**
         * The tool's own messages, which the command line prints: an error or worse reaches each
         * module of the group, with the exception that the tool gives as its cause or among the
         * parameters, so that a group never fails unheard.
         */
        @Override
        protected void log(Severity sev, Throwable cause, String template, Object... params) {
            if (sev.isAtLeast(Severity.ERROR) && !errorsSuspended()) {
                Throwable reason = cause != null ? cause : Arrays.stream(params)
                        .filter(Throwable.class::isInstance)
                        .map(Throwable.class::cast)
                        .findFirst()
                        .orElse(null);
                String message = Console.formatTemplate(template, params);
                group.forEach(unit -> unit.errs().error(ERR_INTERNAL, NOWHERE, reason, message));
            }
            super.log(sev, cause, template, params);
        }

        /**
         * A diagnostic logged to the tool reaches the group's modules through the listener it is
         * logged to, and is not then logged again as a message of the tool's own.
         */
        @Override
        public void log(ErrorInfo err) {
            m_sevWorst = Severity.worstOf(m_sevWorst, err.getSeverity());
            errs.log(err);
            if (err.getSeverity() == Severity.FATAL) {
                throw new LauncherException(true, err.toString(), null);
            }
        }

        @Override
        public boolean isAbortDesired() {
            return isBadEnoughToAbort(worstOfGroup())
                    || group.stream().anyMatch(unit -> unit.errs().isAbortDesired());
        }

        @Override
        public boolean hasSeriousErrors() {
            return worstOfGroup().isAtLeast(Severity.ERROR);
        }

        /**
         * @return the worst severity of the tool's own messages and the group's diagnostics
         */
        private Severity worstOfGroup() {
            return group.stream()
                    .map(unit -> unit.diagnostics().worst())
                    .reduce(m_sevWorst, Severity::worstOf);
        }
    }

    /**
     * A repository that offers only the modules of the given names, read only.
     *
     * @param repository  the repository
     * @param names       the names of the modules it offers
     */
    private record Seen(ModuleRepository repository, Set<String> names)
            implements ModuleRepository {
        @Override
        public Set<String> getModuleNames() {
            return repository.getModuleNames().stream().filter(names::contains).collect(toCollection(HashSet::new));
        }

        @Override
        public @Nullable ModuleStructure loadModule(String name) {
            return names.contains(name) ? repository.loadModule(name) : null;
        }

        @Override
        public @Nullable ModuleStructure loadModule(String name, Version version, boolean exact) {
            return names.contains(name) ? repository.loadModule(name, version, exact) : null;
        }

        @Override
        public void storeModule(ModuleStructure module) throws IOException {
            throw new IOException("The repository of the modules a group sees is read only");
        }
    }

    /**
     * @return a listener for the tool's own diagnostics, which concern every module of the group
     */
    private static ErrorListener fanOut(Collection<Unit> group) {
        return group.stream()
                .map(Unit::errs)
                .reduce(ErrorListener::tee)
                .orElseThrow();
    }
}
