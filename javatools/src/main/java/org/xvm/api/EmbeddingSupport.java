package org.xvm.api;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import static java.util.Objects.requireNonNull;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

import java.time.Instant;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import java.util.concurrent.atomic.AtomicReference;

import java.util.concurrent.locks.ReentrantLock;

import java.util.function.Function;

import java.util.stream.Stream;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.FileStructure;
import org.xvm.asm.LinkedRepository;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.Version;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.compiler.BuildRepository;
import org.xvm.compiler.Compiler;
import org.xvm.compiler.CompilerException;
import org.xvm.compiler.InstantRepository;
import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;

import org.xvm.compiler.Token.Id;
import org.xvm.compiler.ast.AstNode;
import org.xvm.compiler.ast.InvocationExpression;
import org.xvm.compiler.ast.NewExpression;
import org.xvm.compiler.ast.PropertyDeclarationStatement;
import org.xvm.compiler.ast.StatementBlock;
import org.xvm.compiler.ast.TypeCompositionStatement;
import org.xvm.compiler.ast.bindings.CursorBinding;
import org.xvm.compiler.ast.bindings.InitializerBinding;
import org.xvm.compiler.ast.bindings.InvocationBinding;
import org.xvm.compiler.ast.partial.IncompleteStatement;
import org.xvm.compiler.ast.partial.PartialSyntax;

import org.xvm.runtime.Debugger;
import org.xvm.runtime.SessionDebugger;

import org.xvm.runtime.template._native.io.xExternalConsole;

import org.xvm.tool.Console;
import org.xvm.tool.Launcher.LauncherException;
import org.xvm.tool.LauncherOptions.CompilerOptions;
import org.xvm.tool.ModuleInfo;
import org.xvm.tool.ModuleInfo.Node;

import static org.xvm.asm.ErrorListener.NOWHERE;
import static org.xvm.asm.ErrorListener.at;
import static org.xvm.util.Handy.quoted;
import static org.xvm.util.Handy.resolveFile;
import static org.xvm.util.Severity.ERROR;

/**
 * A class used to support embedding Ecstasy tools: compiling modules, and running them through the
 * Connector API, which runs a long-running Ecstasy application (in "Container Zero") that is
 * responsible for spinning up any number of child containers to "run()" modules.
 *
 * <p>An EmbeddingSupport belongs to one core repository, the Module Repository from which it loads
 * the core Ecstasy classes and the other libraries that the modules it compiles and runs import.
 * A host makes one with {@link #EmbeddingSupport(ModuleRepository)} or {@link #forModulePath} for
 * each core repository it serves, keeps it as long as it serves that repository, and closes it
 * with {@link #close()}. Two instances over different core repository objects compile
 * independently, also at the same time on different threads; instances over the same object
 * compile one at a time, as one instance would. {@link #instance()} is the process default, for a
 * host with a single core repository: it is configured once, by {@link #configure} or, without
 * that, from the "XDK_HOME" environment variable, and lasts as long as the JVM.
 *
 * <p>An instance runs one compilation at a time, and so do all the instances over one core
 * repository object: compilations read the source modules of the core repository, and a few
 * objects that those modules hand to every copy of them are not safe for concurrent use, so a
 * compilation on another thread waits for the one in progress, whichever of those instances runs
 * it. Two repository objects that are equal but distinct, such as two DirRepository objects over
 * one directory, count as two: each loads modules of its own. What a host reads of a
 * compilation's structures after the call has returned shares those objects too, so a host that
 * reads them while it compiles on another thread must serialize the two itself. Configuration
 * must complete before compilation or execution begins.
 *
 * <p>Running a module needs the interpreter, and the interpreter keeps JVM-wide state. When the
 * Connector creates its NativeContainer, the container constructs every native class template, and
 * the template constructors assign static fields such as {@code xObject.INSTANCE} and
 * {@code xObject.CLASS}; there are about 280 such assignments in the {@code org.xvm.runtime}
 * classes. A second interpreter in the same JVM would overwrite them underneath the first. So,
 * while any number of instances may compile, only one instance in a JVM may run modules: a run of
 * another one throws IllegalStateException, and closing the first is what lets another one start
 * its interpreter. The command-line runner's connectors are not counted. The restriction could be
 * removed by
 * making the static runtime state belong to the runtime that creates it: the templates and class
 * compositions that are now in static fields would be held by the NativeContainer, which already
 * maps types to their templates, and reached through the container that each template already
 * refers to.
 */
public final class EmbeddingSupport
        implements AutoCloseable {
    // ----- internal (construction etc.) ----------------------------------------------------------

    /**
     * Internal constructor, for the default instance, which is configured later.
     */
    EmbeddingSupport() {}

    /**
     * Construct an EmbeddingSupport for a core repository. It is configured with that repository
     * and the built-in default injector: {@link #configure} accepts only the same configuration
     * again.
     *
     * @param coreRepo  the ModuleRepository to load the core libraries from
     */
    public EmbeddingSupport(@NotNull ModuleRepository coreRepo) {
        configure(requireNonNull(coreRepo, "coreRepo"), null);
    }

    /**
     * Construct an EmbeddingSupport for a module path, as the command line's {@code -L} gives one:
     * the core libraries come from the path's directories and {@code .xtc} files, searched in order.
     *
     * @param path  the module path; each entry must exist
     *
     * @return a new instance for that module path
     *
     * @throws IllegalArgumentException if the path is empty or an entry does not exist
     */
    public static EmbeddingSupport forModulePath(@NotNull List<File> path) {
        if (path.isEmpty()) {
            throw new IllegalArgumentException("The module path is empty");
        }
        path.stream().filter(file -> !file.exists()).findFirst().ifPresent(file -> {
            throw new IllegalArgumentException("The module path entry " + file + " does not exist");
        });
        var repos = path.stream()
                .map(file -> ModuleRepository.of(file, true))
                .toArray(ModuleRepository[]::new);
        return new EmbeddingSupport(repos.length == 1 ? repos[0] : new LinkedRepository(repos));
    }

    /**
     * Internal singleton implementation.
     */
    private static class Singleton {
        static final EmbeddingSupport instance = new EmbeddingSupport();
    }

    /**
     * Guards this instance's configuration and its connector.
     */
    private final Object lock = new Object();

    /**
     * The compile lock of this instance's core repository, which every instance over that
     * repository object shares: held by the compilation in progress, and by {@link #close()},
     * which waits for it; taken before {@link #lock} where both are. Null until this instance is
     * configured; set under {@link #lock} before {@link #configured}, which publishes it.
     */
    private ReentrantLock compileLock;

    /**
     * The compile locks of the core repositories, one for each repository object, by identity:
     * the compilations of the instances over one repository share the objects that its source
     * modules hand to every copy of them, so they take turns, as one instance's do. Each
     * repository is held weakly, so its entry lasts as long as the repository, which every
     * instance over it holds. A WeakHashMap would compare by equals, which DirRepository,
     * FileRepository and ModuleInfoRepository override: its entry for one of two equal
     * repositories would go when that one is collected, while the instances over the other still
     * hold that lock, and a new instance over the other would get another lock. Two equal
     * repositories that are distinct objects load modules of their own, so they need no common
     * lock.
     */
    private static final class CompileLocks {
        private static final Map<Key, ReentrantLock>          LOCKS   = new HashMap<>();
        private static final ReferenceQueue<ModuleRepository> CLEARED = new ReferenceQueue<>();

        private CompileLocks() {}

        /**
         * @param repo  a core repository
         *
         * @return the compile lock of that repository object
         */
        static synchronized ReentrantLock of(ModuleRepository repo) {
            Reference<? extends ModuleRepository> cleared;
            while ((cleared = CLEARED.poll()) != null) {
                LOCKS.remove(cleared);
            }
            return LOCKS.computeIfAbsent(new Key(repo, CLEARED), _ -> new ReentrantLock());
        }

        /**
         * A repository, held weakly and compared by identity. Once cleared, a key is equal only to
         * itself, so the key that the queue gives back removes its own entry and no other.
         */
        private static final class Key
                extends WeakReference<ModuleRepository> {
            private final int hash;

            Key(ModuleRepository repo, ReferenceQueue<ModuleRepository> queue) {
                super(repo, queue);
                hash = System.identityHashCode(repo);
            }

            @Override
            public int hashCode() {
                return hash;
            }

            @Override
            public boolean equals(Object obj) {
                var repo = get();
                return obj == this || repo != null && obj instanceof Key that && repo == that.get();
            }
        }
    }

    /**
     * The instance whose interpreter runs in this JVM, if one does. Starting an interpreter
     * constructs its native container, which assigns the templates' static fields, such as
     * {@code xBoolean.TRUE}, so a second one would overwrite them under the first.
     */
    private static final AtomicReference<EmbeddingSupport> RUNTIME_OWNER = new AtomicReference<>();

    /**
     * Serializes the start of an interpreter across instances: the owner's claim and the
     * construction of its native container, which writes those statics, happen as one.
     */
    private static final Object RUNTIME_LOCK = new Object();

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

    private volatile boolean configured;
    private volatile boolean closed;
    private ModuleRepository cfgRepo;
    private String           cfgInjector;
    private Connector        connector;

    /**
     * Under the lock: the runs that this instance started and that their hosts have not closed,
     * which closing the instance closes before it shuts its interpreter down.
     */
    private final Set<InterpreterControl> runs = new HashSet<>();

    /**
     * Build a read-only repository over whichever of the given directories exist.
     *
     * @param dirs  the directories, in search order
     *
     * @return the repository, or null if none of the directories exist
     */
    private static ModuleRepository repoOver(File... dirs) {
        var list = Arrays.stream(dirs)
                .filter(File::isDirectory)
                .<ModuleRepository>map(dir -> new DirRepository(dir, true))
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
        @Override
        public String toString() {
            return "modules=" + modules + ", constants=" + constants
                    + ", invalidations=" + invalidations
                    + ", heap=" + (heapBytes / (1024 * 1024)) + "MB";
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
        var pool = compilation == null ? null : compilation.pool();
        var runtime = Runtime.getRuntime();
        return new Footprint(cfgRepo == null ? 0 : cfgRepo.getModuleNames().size(), pool == null ? 0 : pool.size(),
                pool == null ? 0 : pool.getInvalidationCount(), runtime.totalMemory() - runtime.freeMemory());
    }

    /**
     * @return true if configured
     * @throws IllegalStateException if not configured
     */
    private boolean verifyConfigured() {
        verifyOpen();
        if (!configured) {
            // attempt to auto-configure
            String home = System.getenv("XDK_HOME");
            if (home != null) {
                // an XDK keeps its libraries in lib/ and the two modules the compiler bootstraps
                // against - the turtle, mack.xtclang.org, and the native bridge - in javatools/.
                // Configuring only lib/ produced a repository that could never compile anything:
                // every compile failed in prelinkSystemLibraries with "Unable to load module:
                // mack.xtclang.org", reported as an internal error with no location
                var dirHome = new File(home);
                var repo = repoOver(new File(dirHome, "lib"), new File(dirHome, "javatools"));
                if (repo != null) {
                    configure(repo, null);
                }
            }

            if (!configured) {
                throw new IllegalStateException("EmbeddingSupport has not been configured, and the"
                        + " \"XDK_HOME\" environment variable is missing or invalid");
            }
        }
        return true;
    }

    /**
     * @return true when the JIT implementation is complete and can be used by EmbeddingSupport
     */
    private boolean useJit() {
        return false;
    }

    /**
     * @throws IllegalStateException if this instance is closed
     */
    private void verifyOpen() {
        if (closed) {
            throw new IllegalStateException("EmbeddingSupport has been closed");
        }
    }

    /**
     * Start this instance's interpreter, if it has none yet. Only one instance in a JVM may have
     * one: the interpreter keeps JVM-wide state.
     *
     * @return the Connector instance
     *
     * @throws IllegalStateException if this instance is closed, or if another instance's
     *                               interpreter runs in this JVM
     */
    Connector ensureConnector() {
        synchronized (lock) {
            verifyOpen();
            if (connector == null) {
                synchronized (RUNTIME_LOCK) {
                    var owner = RUNTIME_OWNER.get();
                    if (owner != null && owner != this) {
                        throw new IllegalStateException("Another EmbeddingSupport, over "
                                + owner.getConfiguredRepository() + ", runs modules in this JVM: an"
                                + " interpreter's runtime state is JVM-wide, so only one instance may"
                                + " run modules until that one is closed");
                    }
                    RUNTIME_OWNER.set(this);
                    try {
                        this.connector = useJit()
                                ? JitControl.createConnector(cfgRepo)
                                : InterpreterControl.createConnector(cfgRepo);
                    } finally {
                        if (connector == null) {
                            RUNTIME_OWNER.compareAndSet(this, null);
                        }
                    }
                }
            }
            return connector;
        }
    }

    /**
     * Shut down this instance's interpreter, if it has one, so that its runtime can be collected
     * and another instance can start one; a later run of this instance starts another. The
     * singleton's interpreter lasts as long as the JVM; this is for the tests, which make
     * instances of their own.
     */
    void shutdownInterpreter() {
        synchronized (lock) {
            if (connector != null) {
                try {
                    connector.shutdown();
                } finally {
                    connector = null;
                    RUNTIME_OWNER.compareAndSet(this, null);
                }
            }
        }
    }

    /**
     * Close this instance: wait for a compilation in progress on another thread over its core
     * repository to finish, whether this instance or another one over that repository object runs
     * it, close the Controls of its runs that their hosts have not closed, which stops a run still
     * going and waits for it to end, as {@link Control#close()} does, and then shut down its
     * interpreter, if it started one, so that its runtime can be collected and another instance
     * can run modules. Once it returns, nothing of this instance reads its core repository any
     * more, except what a host still does with a compilation it got; the other instances over
     * that repository go on compiling one at a time. Closing again does nothing. Once closed,
     * compiling and running throw IllegalStateException.
     *
     * @throws UnsupportedOperationException for the default instance, which lasts as long as the JVM
     */
    @Override
    public void close() {
        if (this == Singleton.instance) {
            throw new UnsupportedOperationException("The default EmbeddingSupport lasts as long as the JVM");
        }
        ReentrantLock compiling;
        synchronized (lock) {
            compiling = compileLock;
            if (compiling == null) {
                // never configured, so nothing compiled or ran here, and a later configure is refused
                closed = true;
                return;
            }
        }
        compiling.lock();
        try {
            closeRunsAndRuntime();
        } finally {
            compiling.unlock();
        }
    }

    /**
     * Close this instance's runs and its interpreter, as {@link #close()} says.
     */
    private void closeRunsAndRuntime() {
        List<InterpreterControl> open;
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            open = List.copyOf(runs);
        }
        // a run's close waits for the run to end, without this instance's lock, which no new run
        // can take now: every run ends before its runtime shuts down, so none is left waiting
        RuntimeException failure = null;
        for (var run : open) {
            try {
                run.close();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        shutdownInterpreter();
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * @return true once {@link #close()} has been called
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Diagnostics for a host that keeps the runtime across runs: the external consoles that runs
     * registered and that are still registered. A run releases its console when it ends, so this is
     * zero between runs; JIT runs register none.
     *
     * @return the number of registered external consoles; zero if this instance has not started
     *         its interpreter, which this does not start
     */
    public int registeredConsoles() {
        synchronized (lock) {
            return connector instanceof InterpreterConnector interpreter
                    ? xExternalConsole.registeredCount(interpreter.getNativeContainer())
                    : 0;
        }
    }

    /**
     * Diagnostics for a host that keeps the runtime across runs: the threads of the runtime's own
     * pool, which runs share. The pool is fixed in size, so this is at most one thread per core.
     * A thread that a pool thread starts, such as the JDK's for a CompletableFuture's timeout,
     * joins the pool's thread group but is not one of these; JIT runs have no pool.
     *
     * @return the number of threads in the runtime's pool; zero if this instance has not started
     *         its interpreter, which this does not start
     */
    public int poolThreads() {
        synchronized (lock) {
            return connector instanceof InterpreterConnector interpreter
                    ? interpreter.getNativeContainer().f_runtime.f_executorXVM.getPoolSize()
                    : 0;
        }
    }

    // ----- API -----------------------------------------------------------------------------------

    /**
     * The process default, for a host with a single core repository. It is configured once, by
     * {@link #configure}, or else from the "XDK_HOME" environment variable on first use, and it
     * cannot be closed. A host that serves more than one core repository, or that wants to release
     * one, makes an instance of its own for each with {@link #EmbeddingSupport(ModuleRepository)}.
     *
     * @return the default EmbeddingSupport instance
     */
    public static EmbeddingSupport instance() {
        return Singleton.instance;
    }

    /**
     * Provide configuration for the underlying Ecstasy tools and libraries before compiling or
     * running a module. Repeating the same configuration is allowed; a conflicting configuration
     * is rejected. Passive configuration and footprint queries do not require initialization. An
     * instance constructed for a core repository is configured already, with that repository.
     * The first configuration gives this instance the compile lock of the repository object,
     * which the other instances over that object share.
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
        synchronized (lock) {
            verifyOpen();
            if (configured) {
                if (!(Objects.equals(coreRepo, cfgRepo) && Objects.equals(customInjector, cfgInjector))) {
                    throw new IllegalStateException("configuration has been performed, and cannot be modified");
                }
            } else {
                cfgRepo     = coreRepo;
                cfgInjector = customInjector;
                compileLock = CompileLocks.of(coreRepo);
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

    /**
     * Obtain the constant pool of the runtime, starting one if it is not running yet.
     *
     * <p>This is not the pool a compilation used - that belongs to the {@link Compilation} it
     * produced. Asking for this one boots an interpreter: a connector builds a NativeContainer,
     * which loads a native template for every core module, so it needs the whole library and not
     * just the part the compiler bootstraps against. The old name said "get" and read like an
     * accessor.
     *
     * @return the runtime's constant pool
     */
    public ConstantPool ensureRuntimePool() {
        verifyConfigured();
        return ensureConnector().getConstantPool();
    }

    /**
     * Obtain the runtime's constant pool, starting the runtime if necessary.
     *
     * @return the runtime's constant pool
     * @deprecated use {@link #ensureRuntimePool()} to make runtime initialization explicit;
     *             use {@link Compilation#pool()} for a compilation's pool
     */
    @Deprecated
    public ConstantPool getConstantPool() {
        return ensureRuntimePool();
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
     */
    public ModuleStructure compile(String source, ModuleRepository input, @NotNull ErrorListener errs) {
        return compile(new Source(source), input, errs);
    }

    /**
     * Compile a module held in memory, as a named document.
     *
     * <p>A diagnostic's identity includes the name of the source it came from, so a host holding
     * several documents that are not on disk - an editor's unsaved buffers - has to be able to
     * tell them apart. Without a name, two documents with a problem at the same offset produce
     * the same identity and a listener that deduplicates discards the second. The name belongs to
     * the document rather than to the act of compiling it, which is why this takes a
     * {@link Source}: {@code new Source(text, uri)} says it once, where a second String parameter
     * would sit next to the first and be silently swappable with it.
     *
     * @param source  the source to compile, carrying whatever name it was created with
     * @param input   (optional) the module repository to read any required modules from
     * @param errs    the ErrorListener to log any compiler messages to
     *
     * @return the resulting ModuleStructure, or null if a compiler error occurred
     */
    public ModuleStructure compile(Source source, ModuleRepository input, @NotNull ErrorListener errs) {
        return compileModule(source, input, errs).module();
    }

    /**
     * The outcome of compiling a source or module source tree.
     *
     * <p>A failed compilation used to answer with nothing but null, which threw away everything the
     * attempt had built. That is most of what a host wants when it fails: the structures a
     * verification error was raised against still exist, and the pool they were interned in is
     * the only way to reach them - to ask a type what building its TypeInfo had to say, for
     * instance.
     *
     * <p>Recovered source trees have not entered compiler passes. Traverse their children using
     * each root's Source; child parent pointers may not yet be installed. Binding maps are
     * immutable identity snapshots: keys and values compare by reference, not structural equality.
     *
     * @param module       the compiled module, or null if the compilation did not get that far
     * @param file         the file structure that was built, or null if it did not get that far
     * @param ast          the assembled source tree, or null if loading/parsing failed; linked
     *                     member trees retain their original Sources and positions
     * @param sourceTrees  available per-source syntax, including recovered trees on parse failure;
     *                     these are structural facts, not a promise of semantic validity
     * @param callBindings  immutable call facts keyed by surviving invocation identity; compiler
     *                     objects remain worker-owned and must be copied before concurrent use
     * @param functionBindings  validated function signatures with no selected runtime method;
     *                          ownership is the same as for callBindings
     * @param constructorBindings validated constructor and argument provenance; the same ownership
     *                            rules apply, with no additional state on the construction AST
     * @param initializerBindings successful constant-initializer facts anchored to surviving source
     *                            properties; no speculative clone nodes or contexts are retained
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
         * Retain hosts that supply constructor bindings without folded initializer facts.
         *
         * @param module               the compiled module, or null when compilation did not succeed
         * @param file                 the file structure produced by the attempt, or null if none was built
         * @param ast                  the assembled source root, or null if loading or parsing failed
         * @param sourceTrees          the available per-source syntax trees, including recovered trees
         * @param callBindings         validated method-call facts keyed by invocation identity
         * @param functionBindings     validated function-call facts keyed by invocation identity
         * @param constructorBindings  validated constructor-call facts keyed by construction identity
         */
        public Compilation(ModuleStructure module, FileStructure file, StatementBlock ast,
                           List<StatementBlock> sourceTrees, Map<InvocationExpression, InvocationBinding> callBindings,
                           Map<InvocationExpression, InvocationBinding.FunctionCall> functionBindings,
                           Map<NewExpression, InvocationBinding> constructorBindings) {
            this(module, file, ast, sourceTrees, callBindings, functionBindings, constructorBindings, Map.of());
        }

        /**
         * Retain hosts that supply method and function bindings.
         *
         * @param module            the compiled module, or null when compilation did not succeed
         * @param file              the file structure produced by the attempt, or null if none was built
         * @param ast               the assembled source root, or null if loading or parsing failed
         * @param sourceTrees       the available per-source syntax trees, including recovered trees
         * @param callBindings      validated method-call facts keyed by invocation identity
         * @param functionBindings  validated function-call facts keyed by invocation identity
         */
        public Compilation(ModuleStructure module, FileStructure file, StatementBlock ast,
                           List<StatementBlock> sourceTrees, Map<InvocationExpression, InvocationBinding> callBindings,
                           Map<InvocationExpression, InvocationBinding.FunctionCall> functionBindings) {
            this(module, file, ast, sourceTrees, callBindings, functionBindings, Map.of());
        }

        /**
         * Retain hosts that supply only statically selected method calls.
         *
         * @param module        the compiled module, or null when compilation did not succeed
         * @param file          the file structure produced by the attempt, or null if none was built
         * @param ast           the assembled source root, or null if loading or parsing failed
         * @param sourceTrees   the available per-source syntax trees, including recovered trees
         * @param callBindings  validated method-call facts keyed by invocation identity
         */
        public Compilation(ModuleStructure module, FileStructure file, StatementBlock ast,
                           List<StatementBlock> sourceTrees, Map<InvocationExpression, InvocationBinding> callBindings) {
            this(module, file, ast, sourceTrees, callBindings, Map.of());
        }

        /**
         * Retain the construction API for hosts supplying structural source trees.
         *
         * @param module       the compiled module, or null when compilation did not succeed
         * @param file         the file structure produced by the attempt, or null if none was built
         * @param ast          the assembled source root, or null if loading or parsing failed
         * @param sourceTrees  the available per-source syntax trees, including recovered trees
         */
        public Compilation(ModuleStructure module, FileStructure file, StatementBlock ast, List<StatementBlock> sourceTrees) {
            this(module, file, ast, sourceTrees, Map.of());
        }

        /**
         * Retain the original construction API for hosts supplying one assembled tree.
         *
         * @param module  the compiled module, or null when compilation did not succeed
         * @param file    the file structure produced by the attempt, or null if none was built
         * @param ast     the assembled source root, or null if loading or parsing failed
         */
        public Compilation(ModuleStructure module, FileStructure file, StatementBlock ast) {
            this(module, file, ast, ast == null ? List.of() : List.of(ast));
        }

        /**
         * Represent file structures without a successful module or retained source tree.
         *
         * @param file  the file structure produced so far
         *
         * @return a partial compilation
         */
        public static Compilation forFile(FileStructure file) {
            return new Compilation(null, requireNonNull(file, "file"), null);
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
     * @param source  the source to compile, carrying whatever name it was created with
     * @param input   (optional) the module repository to read any required modules from
     * @param errs    the ErrorListener to log any compiler messages to
     *
     * @return the outcome; never null, though its parts may be
     */
    public Compilation compileModule(Source source, ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(source, "source");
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
        return compileModule(listener -> ParsedSources.parse(sources, listener), input, errs);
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
     * Resolve one source's declarations in a fresh attempt. Body errors are outside this operation's
     * scope; syntax, linkage, declaration errors and cancellation prevent a result.
     *
     * @param source  the source to parse
     * @param input   optional compiled dependencies
     * @param errs    the host listener
     * @return resolved declarations, never a compiled module
     */
    public Optional<DeclarationAnalysis> analyzeDeclarations(Source source, ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(source, "source");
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
    public Optional<DeclarationAnalysis> analyzeDeclarations(ModuleInfo sources, ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(sources, "sources");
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
     * @param pool              the attempt's constant pool, or null if semantic analysis did not start
     * @param callBindings      validated method calls keyed by source invocation identity
     * @param cursorBindings    visible scope and candidate facts keyed by incomplete site identity
     * @param functionBindings  validated function signatures keyed by source invocation identity
     */
    public record PartialAnalysis(List<StatementBlock> sourceTrees, List<IncompleteStatement> sites,
                                  @Nullable ConstantPool pool,
                                  Map<InvocationExpression, InvocationBinding> callBindings,
                                  Map<IncompleteStatement, CursorBinding> cursorBindings,
                                  Map<InvocationExpression, InvocationBinding.FunctionCall> functionBindings) {
        public PartialAnalysis {
            sourceTrees      = List.copyOf(sourceTrees);
            sites            = List.copyOf(sites);
            cursorBindings   = identitySnapshot(cursorBindings);
            callBindings     = identitySnapshot(callBindings);
            functionBindings = identitySnapshot(functionBindings);
        }

        /**
         * Create partial facts with cursor and selected-method bindings.
         *
         * @param sourceTrees     the available per-source syntax trees, including recovered trees
         * @param sites           the retained incomplete source sites
         * @param pool            the attempt's pool, or null if semantic analysis did not start
         * @param callBindings    validated method-call facts keyed by invocation identity
         * @param cursorBindings  visible scope and candidate facts keyed by incomplete-site identity
         */
        public PartialAnalysis(List<StatementBlock> sourceTrees, List<IncompleteStatement> sites,
                               @Nullable ConstantPool pool,
                               Map<InvocationExpression, InvocationBinding> callBindings,
                               Map<IncompleteStatement, CursorBinding> cursorBindings) {
            this(sourceTrees, sites, pool, callBindings, cursorBindings, Map.of());
        }

        /**
         * Create partial facts with call and receiver information only.
         *
         * @param sourceTrees   the available per-source syntax trees, including recovered trees
         * @param sites         the retained incomplete source sites
         * @param pool          the attempt's pool, or null if semantic analysis did not start
         * @param callBindings  validated method-call facts keyed by invocation identity
         */
        public PartialAnalysis(List<StatementBlock> sourceTrees, List<IncompleteStatement> sites,
                               @Nullable ConstantPool pool, Map<InvocationExpression, InvocationBinding> callBindings) {
            this(sourceTrees, sites, pool, callBindings, Map.of());
        }

        /**
         * Create partial facts with syntax and receiver information only.
         *
         * @param sourceTrees  the available per-source syntax trees, including recovered trees
         * @param sites        the retained incomplete source sites
         * @param pool         the attempt's pool, or null if semantic analysis did not start
         */
        public PartialAnalysis(List<StatementBlock> sourceTrees, List<IncompleteStatement> sites, @Nullable ConstantPool pool) {
            this(sourceTrees, sites, pool, Map.of());
        }
    }

    /**
     * Analyze the intact prefix of one trailing incomplete expression statement in a single
     * source module. Supports a member-access dot or unfinished call at EOF, with complete
     * preceding declarations/statements and arguments. Other syntax errors prevent semantic
     * analysis; returns, assignments, incomplete nested arguments and module member files are
     * outside this bounded contract. Complete input has no incomplete site and is not compiled.
     *
     * <p>Parsing reports immediately to the host and respects its budget/cancellation. Only the
     * recognized EOF boundary may enter compiler passes. The incomplete statement validates its
     * intact children in the real method context, then fails validation before method emission.
     * Its repeated EOF diagnostic stops the compiler internally without being delivered twice
     * to the host. Other diagnostics and unexpected failures remain visible.
     *
     * @param source  a fresh named source for this attempt
     * @param input   the optional repository of compiled dependencies
     * @param errs    the host's diagnostic listener
     *
     * @return partial facts with no success/module artifact contract
     */
    public PartialAnalysis analyzeIncomplete(Source source, ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(source, "source");
        return analyzeIncomplete(listener -> {
            var tree = Parser.forPartialAnalysis(source, listener).parseSource();
            return new ParsedSources(tree, List.of(tree));
        }, Parser.UNEXPECTED_EOF, input, errs);
    }

    /**
     * Analyze an incomplete member access or call at an explicit source position, including before
     * existing closing braces or a semicolon. Source text is unchanged and later declarations retain
     * their positions. The cursor must come from {@link Source#getPosition()} for this exact text.
     *
     * <p>Expression queries support standalone statements, assignment and initializer values, single
     * return values, and nested call arguments, including named arguments and existing closing
     * parentheses. Member tokens retain their completion prefix. A cursor before a call's closing
     * parenthesis inspects its receiver and written arguments even when the selected syntax is
     * complete. The selected member or call itself is not validated. Bare-name prefixes and empty
     * statement boundaries expose visible scope; a named argument awaiting its value retains its
     * label. Candidate signatures infer types from written arguments. Compound and conditional
     * values, and arguments following the cursor, retain their real contexts.
     *
     * <p>Recovery retains missing call/group/tuple parentheses and index/list/map brackets at
     * statement or outer-delimiter boundaries. Declaration values can retain missing terminators,
     * parameter defaults can retain a missing closing parenthesis before a body, and a cursor at
     * EOF can retain missing block braces. Recovery does not invent operands, declaration names or
     * types, or literal contents, and does not repair unrelated errors.
     *
     * <p>Construction queries reuse normal receiver/type preparation, including virtual, inner and
     * annotated types, required-type and argument-derived class inference, and parenthesized array
     * initializers. Anonymous construction prepares the retained declaration and fits its own or
     * superclass constructors without emitting forwarding constructors or running capture analysis.
     * Single-dimensional array brackets fit the fixed-size constructor's size parameter, including
     * an empty/final-name slot and a missing closing bracket. A following supplier is parsed for
     * recovery but is outside this prefix proof. Multidimensional construction remains unsupported.
     *
     * <p>Declaration queries resolve member, return and method-parameter type prefixes through the
     * enclosing compiler scope. Flat qualified names resolve their qualifier and visible nested
     * types, replacing only the final written identifier. Unqualified empty parameter slots are
     * supported. An unfinished header retains its written name and range but registers no method,
     * property component or parameters. Written leaf names inside parameterized and compound types
     * participate, including bounded missing angle/group closers; these are visible-type suggestions,
     * not proof of generic constraints. Empty type/qualified slots, selected qualifier tokens,
     * parameterized qualifiers, generic base names and function/sequence types are supported.
     *
     * <p>Generic-method, multiple-return and type-composition headers query their enclosing scope.
     * Unregistered formals hide outer names without acquiring invented identities. A root module
     * header registers only its written namespace/core import; its incomplete body and compositions
     * cannot emit or contribute facts. Other syntax errors prevent semantic analysis, and cursors
     * outside supported boundaries yield no site. Partial facts never promise executable output.
     *
     * @param source  a fresh named source whose text remains unchanged during this attempt
     * @param cursor  the encoded source position at which to inspect incomplete syntax
     * @param input   compiled dependencies, or null to use only the configured core repository
     * @param errs    the host's diagnostic listener and abort policy
     *
     * @return retained source trees and available cursor/binding facts, without an executable module
     */
    public PartialAnalysis analyzeIncomplete(Source source, long cursor, ModuleRepository input, @NotNull ErrorListener errs) {
        requireNonNull(source, "source");
        return analyzeIncomplete(listener -> {
            var tree = Parser.forPartialAnalysis(source, cursor, listener).parseSource();
            return new ParsedSources(tree, List.of(tree));
        }, Parser.INCOMPLETE_EXPRESSION, input, errs);
    }

    /**
     * Analyze an explicit cursor in one file of a module snapshot. Uses the same source loading,
     * overlay and resource contract as {@link #compileModule(ModuleInfo, ModuleRepository, ErrorListener)}.
     * The cursor refers to the selected file's snapshot, which may contain unsaved text. Neither
     * this ModuleInfo nor its parsed trees may be reused for another attempt or normal compilation.
     * Only the recognized cursor diagnostic is deferred during assembly; other source errors abort it.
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
            return new ParsedSources(root == null ? null : (StatementBlock) root.ast(), sources.getParsedSources());
        }, Parser.INCOMPLETE_EXPRESSION, input, errs);
    }

    private PartialAnalysis analyzeIncomplete(Function<ErrorListener, ParsedSources> parse, String boundaryCode,
                                             ModuleRepository input, ErrorListener errs) {
        verifyConfigured();
        requireNonNull(errs, "errs");
        Set<String> delivered = new HashSet<>();
        var host = ErrorListener.cancellable(ErrorListener.collecting(error -> {
            if (delivered.add(error.genUID())) {
                errs.log(error);
            }
        }), errs::isAbortDesired);
        var syntaxErrors = new ErrorList(ErrorList.UNLIMITED);
        ParsedSources parsed;
        try {
            if (host.isAbortDesired()) {
                return new PartialAnalysis(List.of(), List.of(), null);
            }
            parsed = parse.apply(ErrorListener.tee(syntaxErrors, host));
        } catch (CompilerException e) {
            return new PartialAnalysis(List.of(), List.of(), null);
        } catch (RuntimeException | AssertionError e) {
            host.error(ERR_INTERNAL, NOWHERE, e, "Incomplete-source parsing failed");
            return new PartialAnalysis(List.of(), List.of(), null);
        }

        if (parsed.root() == null) {
            return new PartialAnalysis(parsed.sources(), List.of(), null);
        }
        var sites = incompleteSites(parsed.root()).distinct().toList();
        if (sites.size() != 1 || syntaxErrors.getErrors().stream().anyMatch(error ->
                error.getSeverity().isAtLeast(ERROR) && !error.getCode().equals(boundaryCode))) {
            return new PartialAnalysis(parsed.sources(), List.of(), null);
        }

        var cursors = new CursorBinding.Collector();
        var attempt = runCompiler(listener -> parsed, input, host, cursors, CompilationGoal.PARTIAL).compiler().result();
        // Anonymous construction can replace its deferred body with an owned class/validation
        // clone. Publish only surviving syntax, never the pre-validation cursor identity.
        // Primary-constructor defaults can expose the same surviving node through both the
        // written parameter and generated property getter. Publish each identity only once.
        var surviving = incompleteSites(parsed.root()).distinct().toList();
        return new PartialAnalysis(parsed.sources(), surviving, attempt.pool(),
                attempt.callBindings(), cursors.finish(parsed.sources()), attempt.functionBindings());
    }

    /** Parsed children exist before parent links; expose the innermost unfinished operations. */
    private static Stream<IncompleteStatement> incompleteSites(AstNode node) {
        var nested = PartialSyntax.children(node).flatMap(EmbeddingSupport::incompleteSites);
        if (node instanceof IncompleteStatement site) {
            var descendants = nested.toList();
            return descendants.isEmpty() ? Stream.of(site) : descendants.stream();
        }
        return nested;
    }

    /** Preserve node identity, reject null entries and detach from the collector. */
    private static <K, V> Map<K, V> identitySnapshot(Map<K, V> source) {
        var copy = new IdentityHashMap<K, V>();
        source.forEach((key, value) -> copy.put(requireNonNull(key), requireNonNull(value)));
        return Collections.unmodifiableMap(copy);
    }

    /** Available source trees, with an assembled root only when parsing and loading succeeded. */
    private record ParsedSources(StatementBlock root, List<StatementBlock> sources) {
        /** Keep recovered syntax for diagnostics even when errors prevent compiling the root. */
        static ParsedSources parse(Source source, ErrorListener errs) {
            var tree = new Parser(source, errs).parseSource();
            return new ParsedSources(errs.hasSeriousErrors() ? null : tree, List.of(tree));
        }

        /** Assemble the module before reading the per-source trees populated during parsing. */
        static ParsedSources parse(ModuleInfo sources, ErrorListener errs) {
            var root = sources.getSourceTree(errs);
            return new ParsedSources(root == null ? null : (StatementBlock) root.ast(), sources.getParsedSources());
        }
    }

    private Compilation compileModule(Function<ErrorListener, ParsedSources> parse, ModuleRepository input, ErrorListener errs) {
        return runCompiler(parse, input, errs, CursorBinding.Collector.NONE, CompilationGoal.MODULE).compiler().result();
    }

    /**
     * Selects declaration resolution alone, the full validation and emission pipeline, or that
     * pipeline up to its first error, as a partial analysis needs: the diagnostic of its incomplete
     * site is what stops the method that holds it from emitting.
     */
    private enum CompilationGoal { DECLARATIONS, MODULE, PARTIAL }

    /** Keeps partial compiler state alongside whether the requested goal completed successfully. */
    private record CompilerAttempt(EmbeddingCompiler compiler, boolean succeeded) {}

    private CompilerAttempt runCompiler(Function<ErrorListener, ParsedSources> parse,
                                       ModuleRepository input, ErrorListener errs,
                                       CursorBinding.Collector cursors, CompilationGoal goal) {
        requireNonNull(errs, "errs");
        var compiling = lockCompiles();
        try {
            var compiler = new EmbeddingCompiler(parse, input, cfgRepo, errs, cursors, goal);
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
        } finally {
            compiling.unlock();
        }
    }

    /**
     * Take the compile lock of this instance's core repository, which every instance over that
     * repository object shares, and so wait for the compilation in progress, if there is one. The
     * default instance is configured first, if it is not yet.
     *
     * @return the lock, held, for the caller to unlock
     *
     * @throws IllegalStateException if this instance is not configured, or is closed, also by a
     *                               close that came while this waited
     */
    private ReentrantLock lockCompiles() {
        verifyConfigured();
        var compiling = compileLock;
        compiling.lock();
        try {
            verifyOpen();
        } catch (IllegalStateException e) {
            compiling.unlock();
            throw e;
        }
        return compiling;
    }

    /**
     * Compile a module that is in a file or directory, against the configured core repository.
     *
     * @param file    the location of the module source code on disk, either the module source file
     *                or the directory containing a single .x file and nested contents thereof
     * @param input   (optional) the module repository to read any required modules from
     * @param output  (optional) the module repository to write any compiled modules to
     * @param errs    the ErrorListener to log any compiler messages to
     *
     * @return true if the compilation succeeded and the result was placed into the output
     */
    public boolean compile(File file, ModuleRepository input, ModuleRepository output, @NotNull ErrorListener errs) {
        verifyConfigured();
        requireNonNull(errs, "errs");
        ModuleStructure module;
        try {
            module = compileModule(new ModuleInfo(file, false), input, errs).module();
        } catch (IllegalArgumentException e) {
            errs.error(ERR_INTERNAL, NOWHERE, e, "Unable to locate module " + file);
            return false;
        }
        return storeCompiled(module, output, errs);
    }

    /**
     * Finish a file compilation by placing its module into the optional output repository.
     *
     * @param module  the compiled module, or null if the compilation failed or was abandoned
     * @param output  (optional) the module repository to write the compiled module to
     * @param errs    the ErrorListener that received the compilation's messages
     *
     * @return true if there is a module and it was stored, or no output was requested
     */
    private static boolean storeCompiled(ModuleStructure module, ModuleRepository output, ErrorListener errs) {
        if (module == null) {
            assert errs.hasSeriousErrors() || errs.isAbortDesired();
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
     * Compile a set of source modules, as the command-line compiler compiles the modules it is
     * given, against the configured core repository, and compile every one of them.
     *
     * @param set  the modules, each with the listener for its diagnostics, and the options
     *
     * @return each module's outcome, and the modules that compiled
     *
     * @see #compileModuleSet(ModuleSet, ModuleSet.Planner)
     */
    public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set) {
        return compileModuleSet(set, ModuleSet.Planner.COMPILE_ALL);
    }

    /**
     * Compile a set of source modules, as the command-line compiler compiles the modules it is
     * given, against the configured core repository.
     *
     * <p>Every module's sources are loaded first, which names the modules each one imports, and
     * dropped again, as {@link ModuleSet.SourceModule} says. The modules then compile group by group,
     * each group from its sources loaded again as its turn comes: each group is the modules that import each other, or a
     * single module, and compiles after the groups it imports, in an attempt of its own, against
     * what they compiled to. A module of the set comes before a module of the same name in the
     * input or core repository. As on the command line, a group stops at the end of the first
     * compiler stage after which one of its modules has an error. Unlike the command line, which
     * writes nothing when any module fails, the other groups go on: those that import a failed
     * module are skipped, and the others compile. Each module that compiles is stamped as the
     * options say and read back from the bytes it compiled to, which is the module that later
     * groups link against, kept only while a later group imports it; the outcome holds the bytes,
     * as its file.
     *
     * <p>A module's diagnostics go to its own listener; a module that does not compile has heard
     * why, including one that is skipped for a module it needs, except one that the host's plan
     * skips, of which the host knows why, and one that is cancelled. The listener's
     * {@link ErrorListener#isAbortDesired()} cancels its module, and its group with it, before or
     * while the group compiles: the module ends {@link ModuleSetBuild.Status#CANCELLED} and hears
     * nothing more, and the modules that need it hear that it was cancelled. So a host cancels the
     * call by making every module's listener ask to stop; it is not asked to plan a group whose
     * listeners all do. The call runs as one of the compilations that the instances over the core
     * repository object run one at a time.
     *
     * <p>The planner hears as {@link ModuleSet.Planner} says: a module is planned only after the
     * planner has been told of every module of the set that it needs, the planner's methods never
     * run at the same time, and the thread they run on is not specified; today it is the caller's.
     *
     * @param set      the modules, each with the listener for its diagnostics, and the options
     * @param planner  what the host decides of each module before it compiles, and hears of it
     *                 after
     *
     * @return each module's outcome, in build order, and the modules that compiled
     *
     * @throws IllegalStateException if this instance is closed or not configured
     */
    public ModuleSetBuild compileModuleSet(@NotNull ModuleSet set, @NotNull ModuleSet.Planner planner) {
        requireNonNull(set, "set");
        requireNonNull(planner, "planner");
        var compiling = lockCompiles();
        try {
            return new ModuleSetCompiler(cfgRepo, set, planner).compile();
        } finally {
            compiling.unlock();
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

        /**
         * Everything this attempt produced.
         *
         * <p>Each part is present when the attempt got that far and null when it did not, which the
         * fields already say: the module is only ever assigned on success, and the file structure
         * and the AST only once they exist. So there is nothing for the caller to decide, and no
         * success flag to pass in and get wrong.
         *
         * @return the outcome; never null, though its parts may be
         */
        Compilation result() {
            var facts = bindings.finishFacts(ast == null ? List.of() : List.of(ast));
            return new Compilation(module, file, ast, sourceTrees, facts.methods(), facts.functions(),
                    facts.constructors(), facts.initializers());
        }

        /**
         * @return the file structure this compilation built, which exists whether or not the
         *         compilation went on to succeed
         */
        FileStructure getFileStructure() {
            return file;
        }

        @Override
        public boolean isAbortDesired() {
            // Cancellation must also stop between phases; stopping only an individual compiler
            // loop would let the following phase run against an unfinished predecessor.
            return super.isAbortDesired() || m_errors.isAbortDesired();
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
            var errs = ErrorListener.cancellable(ErrorListener.collecting(this::log), m_errors::isAbortDesired);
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
            if (!(stmt instanceof TypeCompositionStatement stmtModule) || stmtModule.getCategory().getId() != Id.MODULE) {
                stmt.log(this, ERROR, ERR_MODULE_SOURCE);
                return checkErrors("source parsing");
            }

            var compiler = new Compiler(stmtModule, goal == CompilationGoal.PARTIAL ? this : errs, bindings, cursors);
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
                    ? new LinkedRepository(true, build, coreRepo)
                    : new LinkedRepository(true, build, inRepo, coreRepo);
        }

        @Override
        protected int emitModules(List<Node> allNodes, ModuleRepository ignore) {
            throw new IllegalStateException("This method must not be called");
        }

        /**
         * @return the result of the compilation
         */
        protected ModuleStructure getModule() {
            return module;
        }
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
     * The method to invoke as a module's entry point, and the arguments to pass it.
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
         * @return true if the module is still running: until its entry method has returned and,
         *         as on the command line, its services have nothing left to do, none of them at
         *         work or waiting and nothing pending that keeps it alive, such as a "keepAlive"
         *         alarm or an HTTP server
         */
        boolean running();

        /**
         * Wait for the module to finish running, as {@link #running()} defines it.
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
         */
        @Override
        void close();
    }

    // ----- run support ---------------------------------------------------------------------------

    /**
     * Create a runtime container and execute the provided module.
     *
     * <p>A limited set of injections are made available to the module, including the console, clock,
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
     * @param errs        a means for the container to report uncaught exceptions and
     *                    other errors
     *
     * @return a Control object for the running module
     */
    public Control run(
            ModuleStructure           module,
            PrintWriter               console,
            File                      rootDir,
            Map<String, List<String>> injections,
            ErrorListener             errs) {
        return run(new InstantRepository(module), module.getName(), module.getVersion(),
                console, rootDir, injections, null, errs);
    }

    /**
     * Create a runtime container and execute the specified module.
     *
     * <p>The "customerInjector" option allows the caller to indicate an Ecstasy Injector class that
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
     * @param errs            a means for the container to report uncaught exceptions and
     *                        other errors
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
        if (debugger != null && useJit()) {
            throw new UnsupportedOperationException("Debugging requires the interpreter");
        }
        requireNonNull(entry, "entry");
        requireNonNull(consoleIn, "consoleIn");
        verifyConfigured();
        requireNonNull(errs, "errs");

        var repository = new LinkedRepository(input, cfgRepo);
        var module = version == null
                ? repository.loadModule(moduleName)
                : repository.loadModule(moduleName, version, true);
        if (module == null) {
            errs.error(version == null ? ERR_NO_APP_MODULE : ERR_NO_APP_MODULE_VER, NOWHERE, moduleName, version);
            return null;
        }

        if (cfgInjector != null) {
            throw new UnsupportedOperationException("Custom injectors are not implemented yet");
        }

        // the lock is held from the connector to the run, so that a close on another thread comes
        // before the run, which then is refused, or after it, which it then closes
        synchronized (lock) {
            verifyOpen();
            Control control;
            try {
                var connector = ensureConnector();
                control = useJit()
                        ? JitControl.create(connector, module, repository, console, rootDir, errs)
                        : InterpreterControl.create(connector, module, repository, entry, console,
                                consoleIn, rootDir, debugger, errs);
            } catch (RuntimeException | AssertionError e) {
                // an AssertionError is an Error, so the RuntimeException guard alone let a tripped
                // assertion in the structure code past this report and out to the host. Errors are
                // not caught wholesale: a VirtualMachineError says the JVM is in trouble, not that
                // this module failed to start, and handling one is not something to rely on
                errs.error(ERR_CREATE_APP_CONTAINER, at(module), e, "Unable to start " + moduleName);
                return null;
            }
            if (control instanceof InterpreterControl run) {
                runs.add(run);
                run.released().thenRun(() -> {
                    synchronized (lock) {
                        runs.remove(run);
                    }
                });
            }
            return control;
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
     * "%1" - name of the module of a module set that was not compiled
     * "%2" - the modules of the set that it needs and whose compilation was cancelled
     */
    public static final String ERR_DEPENDENCY_CANCELLED = "EMB-13";
    /**
     * "%1" - name of the module of a module set that the host's plan reuses
     * "%2" - the name of the module that the plan gave to reuse
     */
    public static final String ERR_REUSED_NAME          = "EMB-14";
    /**
     * "%1" - name of the module of a module set whose sources changed during the call
     * "%2" - how they changed: what the module imports, or its name, now and when the set was ordered
     */
    public static final String ERR_SOURCES_CHANGED      = "EMB-15";
    /**
     * "%1" - name of the module of a module set that imports a module it may not see
     * "%2" - the module it imports, which the set or the input repository holds
     */
    public static final String ERR_NOT_VISIBLE          = "EMB-16";
}
