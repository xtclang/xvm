package org.xtclang.plugin.runtime;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gradle.api.GradleException;
import org.gradle.api.invocation.Gradle;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.provider.Provider;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;
import org.gradle.tooling.events.FinishEvent;
import org.gradle.tooling.events.OperationCompletionListener;

import org.xtclang.plugin.XtcLauncherRuntime;

import static org.xtclang.plugin.XtcPluginUtils.failure;

/**
 * Build-scoped owner for isolated direct-mode runtimes.
 *
 * <p>The important constraint here is scope: direct execution may reuse an isolated
 * runtime within one build, but it must not leak that runtime into later builds via
 * daemon-global static state. Gradle shared services give us exactly that lifecycle.
 *
 * <p>Each cached entry is keyed by the resolved launcher runtime classpath plus the
 * plugin code source. That lets multiple direct tasks in the same build reuse the
 * same isolated classloader when they truly target the same runtime, while still
 * separating builds or runtime changes cleanly.
 *
 * <p>EMBEDDED compiles get a compile-only runtime of their own for each javatools content and
 * {@code enableAssertions}, so that projects that extracted the same XDK share one, in a
 * loader that never runs a program, apart from the DIRECT runtime, whose runs and tests set
 * the interpreter's JVM-wide state in their loader. A compile-only runtime is build-scoped
 * as well, unless {@code xtcEmbeddedKeepBetweenBuilds} keeps it for the daemon's later
 * builds ({@link KeptCompileRuntimes}). A loader that has run a program never outlives its
 * build.
 *
 * <p>The plugin registers the service ({@link #register}) and listens with it for task
 * completion events, which it ignores, so that every build that applies the plugin has one, and closes it at its end: a
 * build whose tasks are all up to date, from the cache or ATTACHED still ends what earlier
 * builds kept, as {@link KeptCompileRuntimes} says.
 */
public abstract class DirectRuntimeBuildService
        implements BuildService<BuildServiceParameters.None>, AutoCloseable, OperationCompletionListener {

    private static final String NAME = "xtcDirectRuntime";

    private static final String EXECUTOR_CLASS = "org.xtclang.plugin.runtime.impl.IsolatedDirectExecutor";
    private static final String EMBEDDED_COMPILER_CLASS = "org.xtclang.plugin.runtime.impl.IsolatedEmbeddedCompiler";
    // the name of each javatools jar's private copy
    private static final String COPIED_JAR = "javatools.jar";
    static final String INTERPRETER_CLASS = "org.xvm.runtime.NativeContainer";
    private static final Logger LOG = Logging.getLogger(DirectRuntimeBuildService.class);

    // when, in the sequence of the kept compile-only runtimes of this loader, the service was made, and the build it
    // is of, as its compiles know it: the time Gradle started it
    private final long made = KeptCompileRuntimes.nextSequence();
    private final AtomicLong build = new AtomicLong(KeptCompileRuntimes.UNKNOWN);
    private final Map<DirectRuntimeFingerprint, RuntimeEntry> runtimes = new ConcurrentHashMap<>();
    // by content, so that projects that each extracted the same XDK share one
    private final Map<String, CompileRuntimeEntry> compileRuntimes = new ConcurrentHashMap<>();
    // compile-only runtimes no longer handed out, as one in which an interpreter started, closed with the build
    private final List<CompileRuntimeEntry> evicted = new CopyOnWriteArrayList<>();
    private final AtomicBoolean interpreterCheckSkipped = new AtomicBoolean();

    // the kept compile-only runtimes that this build used, which its end trims, and whether any compile asked to keep
    private final Set<CompileRuntimeEntry> keptRuntimes = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean keepAsked = new AtomicBoolean();
    private final AtomicBoolean keepRefusalLogged = new AtomicBoolean();
    private final Set<String> embeddedNotes = ConcurrentHashMap.newKeySet();

    /**
     * The smallest configured maximum heap with which compile-only runtimes are kept between builds: below it, nothing
     * is kept. In a 1 GiB daemon the XDK's libraries compiled with their runtime kept through three builds.
     */
    static final long KEEP_MIN_HEAP = 1L << 30;

    /**
     * Registers the build's service, once for the build.
     *
     * @param gradle the build
     * @return the service
     */
    public static Provider<DirectRuntimeBuildService> register(final Gradle gradle) {
        return gradle.getSharedServices().registerIfAbsent(NAME, DirectRuntimeBuildService.class, spec -> {
        });
    }

    /**
     * Ignores a task's completion: the service listens only so that it exists for every build, and is closed at its end.
     */
    @Override
    public void onFinish(final FinishEvent event) {
    }

    /**
     * Compiles in the isolated runtime. The compiles of this build that use the same runtime share the library modules
     * that they load, and run one at a time.
     */
    public int executeCompile(final XtcLauncherRuntime runtime, final DirectCompileRequest request, final Logger logger) {
        final var entry = getOrCreateRuntime(runtime, logger);
        return (Integer) invoke(entry.compileMethod(), request, logger, entry.libraryModules());
    }

    public int executeRun(final XtcLauncherRuntime runtime, final DirectRunRequest request, final Logger logger) {
        final var entry = getOrCreateRuntime(runtime, logger);
        return runProgram(entry, entry.runMethod(), request, logger);
    }

    public int executeTest(final XtcLauncherRuntime runtime, final DirectTestRequest request, final Logger logger) {
        final var entry = getOrCreateRuntime(runtime, logger);
        return runProgram(entry, entry.testMethod(), request, logger);
    }

    /**
     * Runs or tests a module in the isolated runtime, after any other run or test in it has ended.
     *
     * <p>The interpreter keeps much of its state in static fields, such as each native template's {@code INSTANCE} and
     * {@code xNullable.NULL}, so that state belongs to the class loader. A run boots its own runtime, which sets those
     * fields to its own objects; a run already going in the same loader would go on with the newer run's objects mixed
     * into its own, and fail. So the runs and tests of one runtime take turns. Compiles don't wait for them: the
     * compiler's packages have no static fields that a run assigns, and a run reads its own copies of the modules, not
     * the library modules that the compiles share.
     *
     * <p>If the waiting thread is interrupted, the wait ends with a failure, and the module doesn't run.
     */
    static int runProgram(final RuntimeEntry entry, final Method method, final Object request, final Logger logger) {
        final var programs = entry.programs();
        try {
            // a zero timeout, unlike tryLock(), keeps the lock's first-come order
            if (!programs.tryLock(0, TimeUnit.SECONDS)) {
                logger.info("[plugin] [DIRECT] Waiting for another run or test in this runtime to end");
                programs.lockInterruptibly();
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(e, "Interrupted while waiting for another run or test in this runtime to end");
        }
        try {
            return (Integer) invoke(method, request, logger);
        } finally {
            programs.unlock();
        }
    }

    /**
     * Compiles a compile task's modules as one module set in the compile-only runtime, on an embedding instance for
     * its core, with its other module path entries as the set's input, writing each module's file as its group
     * finishes.
     *
     * @param options what the compile takes from its task besides the request
     * @return for each module that did not compile, its name and why; empty if all compiled
     */
    public List<String> executeEmbeddedCompile(final XtcLauncherRuntime runtime, final DirectCompileRequest request,
            final EmbeddedCompileOptions options, final Logger logger) {
        return executeEmbeddedCompile(runtime, request, options, DaemonHeap.maximum(), logger);
    }

    /**
     * As {@link #executeEmbeddedCompile(XtcLauncherRuntime, DirectCompileRequest, EmbeddedCompileOptions, Logger)},
     * with the daemon's maximum heap given.
     */
    @SuppressWarnings("unchecked")
    List<String> executeEmbeddedCompile(final XtcLauncherRuntime runtime, final DirectCompileRequest request,
            final EmbeddedCompileOptions options, final long maxHeap, final Logger logger) {
        build.set(options.build());
        if (options.keepBetweenBuilds()) {
            keepAsked.set(true);
        }
        final var entry = options.keepBetweenBuilds() && heapAllowsKeeping(maxHeap, logger)
            ? getOrCreateKeptRuntime(runtime, options, logger)
            : getOrCreateCompileRuntime(runtime, options, logger);
        final var failures = (List<String>) invoke(entry.compileMethod(), request, logger, entry.compilers(), options);
        entry.compiles().incrementAndGet();
        checkNoInterpreter(entry, runtime, logger);
        logger.info("[plugin] [EMBEDDED] Compile-only runtime: no interpreter started; {} loaded: {}",
            INTERPRETER_CLASS, entry.classLoader().hasLoaded(INTERPRETER_CLASS));
        return failures;
    }

    // compiles never start an interpreter; one that did would leave its JVM-wide state in a loader that later compiles,
    // and later builds, use: it is handed out no more, and closed with the build
    private void checkNoInterpreter(final CompileRuntimeEntry entry, final XtcLauncherRuntime runtime,
            final Logger logger) {
        final var started = (Boolean) invoke(entry.startedInterpreterMethod(), entry.compilers());
        if (started == null) {
            if (interpreterCheckSkipped.compareAndSet(false, true)) {
                logger.warn("[plugin] [EMBEDDED] Cannot check that EMBEDDED compiles start no interpreter: this" +
                    " javatools has not the fields that the check reads; the check is skipped");
            }
            return;
        }
        if (started) {
            evict(entry);
            throw failure("An EMBEDDED compile started an interpreter in the compile-only runtime '{}', which is no" +
                " longer used", runtime.source());
        }
    }

    /**
     * Hands a compile-only runtime out no more, whether build-scoped or kept; it is closed with the build, when no
     * compile uses it.
     *
     * @param entry the runtime
     */
    void evict(final CompileRuntimeEntry entry) {
        final boolean buildScoped = compileRuntimes.values().remove(entry);
        final boolean kept = KeptCompileRuntimes.instance().evict(entry);
        keptRuntimes.remove(entry);
        if (buildScoped || kept) {
            evicted.add(entry);
        }
    }

    private static Object invoke(final Method method, final Object... arguments) {
        try {
            return method.invoke(null, arguments);
        } catch (final InvocationTargetException e) {
            final var cause = e.getCause();
            throw failure(cause == null ? e : cause, "Direct runtime invocation failed in {}()", method.getName());
        } catch (final Exception e) {
            throw failure(e, "Failed to invoke isolated direct runtime method {}()", method.getName());
        }
    }

    private RuntimeEntry getOrCreateRuntime(final XtcLauncherRuntime runtime, final Logger logger) {
        final var fingerprint = DirectRuntimeFingerprint.from(runtime, codeSourceUrl());
        final var existing = runtimes.get(fingerprint);
        if (existing != null) {
            logger.info("[plugin] [DIRECT] Reusing isolated runtime '{}' with {} entries (cache hit, cached={})",
                runtime.source(), runtime.classpath().size(), runtimes.size());
            logger.debug("[plugin] [DIRECT] Reused runtime fingerprint: {}", fingerprint.describeForLogging());
            return existing;
        }

        logger.info("[plugin] [DIRECT] Cache miss for isolated runtime '{}' (cached={})",
            runtime.source(), runtimes.size());
        logger.debug("[plugin] [DIRECT] Requested runtime fingerprint: {}", fingerprint.describeForLogging());
        return runtimes.computeIfAbsent(fingerprint, ignored -> createRuntimeEntry(runtime, logger));
    }

    private CompileRuntimeEntry getOrCreateCompileRuntime(final XtcLauncherRuntime runtime,
            final EmbeddedCompileOptions options, final Logger logger) {
        final var key = compileRuntimeKey(runtime, options.enableAssertions());
        final var existing = compileRuntimes.get(key);
        if (existing != null) {
            logger.info("[plugin] [EMBEDDED] Reusing compile-only runtime '{}' after {} compile(s)",
                runtime.source(), existing.compiles().get());
            return existing;
        }
        return compileRuntimes.computeIfAbsent(key, ignored -> createCompileRuntimeEntry(runtime, options, logger));
    }

    // by javatools' content, wherever it is, so that projects that each extracted the same XDK share one, and by whether
    // assertions are enabled, which the compiler's output still depends on
    private static String compileRuntimeKey(final XtcLauncherRuntime runtime, final boolean enableAssertions) {
        return DirectRuntimeFingerprint.from(runtime, codeSourceUrl()).content() + "|assertions=" + enableAssertions;
    }

    private CompileRuntimeEntry getOrCreateKeptRuntime(final XtcLauncherRuntime runtime,
            final EmbeddedCompileOptions options, final Logger logger) {
        final var kept = KeptCompileRuntimes.instance().getOrCreate(ManagementFactory.getPlatformMBeanServer(),
            options.build(),
            DirectRuntimeFingerprint.from(runtime, codeSourceUrl()), options.enableAssertions(),
            () -> createCompileRuntimeEntry(runtime, options, "kept", logger));
        if (kept.isEmpty()) {
            // another plugin class loader keeps in this build
            return getOrCreateCompileRuntime(runtime, options, logger);
        }
        final var entry = (CompileRuntimeEntry) kept.get();
        if (keptRuntimes.add(entry) && entry.compiles().get() > 0) {
            logger.info("[plugin] [EMBEDDED] Reusing the compile-only runtime '{}' kept from an earlier build, after" +
                " {} compile(s)", runtime.source(), entry.compiles().get());
        }
        return entry;
    }

    /**
     * Logs a line about EMBEDDED compiles, such as why they run ATTACHED instead, once per build.
     *
     * @param line what to say
     */
    public void logEmbeddedOnce(final String line, final Logger logger) {
        if (embeddedNotes.add(line)) {
            logger.lifecycle("[plugin] {}", line);
        }
    }

    /**
     * Tells whether the daemon's heap allows keeping compile-only runtimes between builds, and if not, says why, once
     * per build.
     *
     * @param maxHeap the daemon's configured maximum heap, in bytes
     * @return true if it allows keeping them
     */
    boolean heapAllowsKeeping(final long maxHeap, final Logger logger) {
        if (maxHeap >= KEEP_MIN_HEAP) {
            return true;
        }
        if (keepRefusalLogged.compareAndSet(false, true)) {
            logger.lifecycle("[plugin] EMBEDDED compiles keep nothing between builds: the daemon's maximum heap is" +
                " {} MiB, below the {} MiB that xtcEmbeddedKeepBetweenBuilds needs", maxHeap >> 20,
                KEEP_MIN_HEAP >> 20);
        }
        return false;
    }

    private CompileRuntimeEntry createCompileRuntimeEntry(final XtcLauncherRuntime runtime,
            final EmbeddedCompileOptions options, final Logger logger) {
        return createCompileRuntimeEntry(runtime, options, "build-scoped", logger);
    }

    private CompileRuntimeEntry createCompileRuntimeEntry(final XtcLauncherRuntime runtime,
            final EmbeddedCompileOptions options, final String scope, final Logger logger) {
        final var copies = copyJavatools(runtime, new ContentStore(options.copies().toPath()));
        try {
            final URL[] runtimeUrls = Stream.concat(Stream.of(codeSourceUrl()),
                copies.stream().map(copy -> toUrl(copy.dir().resolve(COPIED_JAR).toFile()))).toArray(URL[]::new);
            logger.info("[plugin] [EMBEDDED] Creating {} compile-only runtime '{}' with {} entries, assertions {}",
                scope, runtime.source(), runtimeUrls.length, options.enableAssertions() ? "enabled" : "disabled");
            final var loader = new PluginRuntimeClassLoader(runtimeUrls, getClass().getClassLoader());
            // before any class of it loads: a forked compile runs with -ea as enableAssertions says, and the compiler's
            // output still depends on it (#825); the daemon's own -ea: and -da: options for packages and classes would
            // otherwise take precedence in this loader, and a forked compile does not get them
            loader.clearAssertionStatus();
            loader.setDefaultAssertionStatus(options.enableAssertions());
            return loadCompileRuntimeEntry(loader, copies);
        } catch (final Exception | LinkageError e) {
            copies.forEach(ContentStore.Hold::close);
            throw failure(e, "Failed to create compile-only runtime for '{}'", runtime.source());
        }
    }

    static CompileRuntimeEntry loadCompileRuntimeEntry(final PluginRuntimeClassLoader loader,
            final List<ContentStore.Hold> copies) throws ReflectiveOperationException {
        try {
            final var compilerType = loader.loadClass(EMBEDDED_COMPILER_CLASS);
            final var compilers = compilerType.getMethod("newCompilers", long.class).invoke(null, DaemonHeap.maximum());
            return new CompileRuntimeEntry(
                loader,
                compilerType.getMethod("executeCompile", DirectCompileRequest.class, Logger.class, compilers.getClass(),
                    EmbeddedCompileOptions.class),
                compilerType.getMethod("startedInterpreter", compilers.getClass()),
                compilerType.getMethod("endBuild", compilers.getClass(), int.class),
                (AutoCloseable) compilers,
                copies,
                new AtomicInteger()
            );
        } catch (final ReflectiveOperationException | RuntimeException | LinkageError e) {
            try {
                loader.close();
            } catch (final IOException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    /**
     * @return the compile-only runtime for a launcher runtime, if one was made
     */
    Optional<CompileRuntimeEntry> findCompileRuntime(final XtcLauncherRuntime runtime, final boolean enableAssertions) {
        return Optional.ofNullable(compileRuntimes.get(compileRuntimeKey(runtime, enableAssertions)));
    }

    /**
     * @return the fingerprint by which a launcher runtime's compile-only runtime is kept, for tests
     */
    static DirectRuntimeFingerprint fingerprint(final XtcLauncherRuntime runtime) {
        return DirectRuntimeFingerprint.from(runtime, codeSourceUrl());
    }

    /**
     * @return the DIRECT runtime for a launcher runtime, if one was made
     */
    Optional<RuntimeEntry> findDirectRuntime(final XtcLauncherRuntime runtime) {
        return Optional.ofNullable(runtimes.get(DirectRuntimeFingerprint.from(runtime, codeSourceUrl())));
    }

    private RuntimeEntry createRuntimeEntry(final XtcLauncherRuntime runtime, final Logger logger) {
        final URL[] runtimeUrls = createRuntimeUrls(runtime);
        logger.info("[plugin] [DIRECT] Creating build-scoped isolated runtime '{}' with {} entries",
            runtime.source(), runtimeUrls.length);
        logger.debug("[plugin] [DIRECT] Runtime classpath:\n{}",
            runtime.classpath().stream()
                .map(file -> "[plugin] [DIRECT]   " + file.getAbsolutePath())
                .collect(Collectors.joining("\n")));

        try {
            final var loader = new PluginRuntimeClassLoader(runtimeUrls, getClass().getClassLoader());
            final var entry = loadRuntimeEntry(loader);
            logger.debug("[plugin] [DIRECT] Cached isolated runtimes after creation: {}", runtimes.size() + 1);
            return entry;
        } catch (final Exception | LinkageError e) {
            throw failure(e, "Failed to create isolated direct runtime for '{}'", runtime.source());
        }
    }

    static RuntimeEntry loadRuntimeEntry(final URLClassLoader loader) throws ReflectiveOperationException {
        try {
            final var executorType = loader.loadClass(EXECUTOR_CLASS);
            // the library modules' class is the isolated loader's, so executeCompile is looked up by the instance's
            final var libraryModules = executorType.getMethod("newLibraryModules").invoke(null);
            return new RuntimeEntry(
                loader,
                executorType.getMethod("executeCompile", DirectCompileRequest.class, Logger.class,
                    libraryModules.getClass()),
                executorType.getMethod("executeRun", DirectRunRequest.class, Logger.class),
                executorType.getMethod("executeTest", DirectTestRequest.class, Logger.class),
                libraryModules,
                new ReentrantLock(true)
            );
        } catch (final ReflectiveOperationException | RuntimeException | LinkageError e) {
            // Ownership transfers to the entry only after every executor method is available.
            try {
                loader.close();
            } catch (final IOException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    private static URL[] createRuntimeUrls(final XtcLauncherRuntime runtime) {
        // The plugin code source comes first so the isolated loader can see the plugin-side
        // runtime bridge classes. The resolved XDK runtime entries follow after that.
        final URL[] urls = new URL[runtime.classpath().size() + 1];
        urls[0] = codeSourceUrl();
        for (int i = 0; i < runtime.classpath().size(); i++) {
            urls[i + 1] = toUrl(runtime.classpath().get(i));
        }
        return urls;
    }

    /**
     * Holds a private copy of each javatools jar of the compile-only runtime's classpath ({@link ContentStore}), so that
     * the loader holds no project's file open, which on Windows a clean could then not delete, and reads nothing that a
     * later task, such as another XDK's extraction, writes. The runtime releases the holds when it is closed.
     */
    private static List<ContentStore.Hold> copyJavatools(final XtcLauncherRuntime runtime, final ContentStore store) {
        final List<ContentStore.Hold> copies = new ArrayList<>();
        try {
            for (final var jar : runtime.classpath()) {
                // named for the copy's place, not the jar's name: jars of one content under other names share it
                copies.add(store.hold(ContentStore.JAVATOOLS, DirectRuntimeFingerprint.sha256(jar),
                    target -> Files.copy(jar.toPath(), target.resolve(COPIED_JAR)),
                    target -> DirectRuntimeFingerprint.sha256(target.resolve(COPIED_JAR).toFile())));
            }
            return copies;
        } catch (final RuntimeException e) {
            copies.forEach(ContentStore.Hold::close);
            throw e;
        }
    }

    private static URL codeSourceUrl() {
        final var codeSource = DirectRuntimeBuildService.class.getProtectionDomain().getCodeSource();
        if (codeSource == null) {
            throw failure("Plugin code source is not available for isolated direct runtime loading");
        }
        return codeSource.getLocation();
    }

    private static URL toUrl(final File file) {
        try {
            return file.toURI().toURL();
        } catch (final MalformedURLException e) {
            throw failure(e, "Invalid runtime classpath entry: {}", file.getAbsolutePath());
        }
    }

    @Override
    public void close() {
        LOG.info("[plugin] [DIRECT] Closing build-scoped runtime service with {} cached runtime(s) and {}" +
            " compile-only runtime(s), {} evicted; {} kept compile-only runtime(s) used; build {}", runtimes.size(),
            compileRuntimes.size(), evicted.size(), keptRuntimes.size(), build.get() == KeptCompileRuntimes.UNKNOWN
                ? "unknown" : build.get());
        if (LOG.isDebugEnabled()) {
            runtimes.keySet().forEach(fingerprint ->
                LOG.debug("[plugin] [DIRECT] Releasing runtime fingerprint: {}", fingerprint.describeForLogging()));
        }
        final var server = ManagementFactory.getPlatformMBeanServer();
        try {
            if (keepAsked.get()) {
                LOG.info("[plugin] [EMBEDDED] Ended the build for the kept compile-only runtimes: {} closed",
                    KeptCompileRuntimes.instance().endBuild(List.copyOf(keptRuntimes)));
            } else {
                // no compile of this loader asked to keep: what it kept closes, and what another loader kept, unless
                // that one kept in this build
                final int closed = KeptCompileRuntimes.instance().endBuildWithoutKeeping(server, build.get(), made);
                if (closed > 0) {
                    LOG.info("[plugin] [EMBEDDED] Closed {} kept compile-only runtime(s): no compile of this build" +
                        " asked to keep them", closed);
                }
            }
        } finally {
            try {
                closeEntries(Stream.of(compileRuntimes.values(), evicted, runtimes.values()).flatMap(Collection::stream)
                    .toList());
            } finally {
                keptRuntimes.clear();
                keepAsked.set(false);
                compileRuntimes.clear();
                evicted.clear();
                runtimes.clear();
            }
        }
    }

    static void closeEntries(final Collection<? extends IsolatedRuntime> entries) {
        GradleException firstFailure = null;
        for (final var entry : entries) {
            try {
                entry.close();
            } catch (final GradleException e) {
                if (firstFailure == null) {
                    firstFailure = e;
                } else {
                    firstFailure.addSuppressed(e);
                }
            }
        }
        if (firstFailure != null) {
            throw firstFailure;
        }
    }

    /**
     * An isolated runtime, which closes without checked exceptions.
     */
    interface IsolatedRuntime extends Closeable {
        @Override
        void close();
    }

    /**
     * An isolated runtime: its classloader, its executor's entry points, the library modules that its compiles share,
     * of a type that only its classloader knows, and the lock that its runs and tests take turns with.
     */
    record RuntimeEntry(
            URLClassLoader classLoader,
            Method compileMethod,
            Method runMethod,
            Method testMethod,
            Object libraryModules,
            ReentrantLock programs) implements IsolatedRuntime {

        @Override
        public void close() {
            try {
                classLoader.close();
            } catch (final IOException e) {
                throw failure(e, "Failed to close isolated direct runtime classloader");
            }
        }
    }

    /**
     * A compile-only runtime: its classloader, which never runs a program, its compiler's entry points, the
     * embedding instances that its compiles share, of a type that only its classloader knows, and the holds on the
     * javatools copies that its classloader reads. Closing it closes the instances, then the loader, and then releases
     * the copies.
     */
    record CompileRuntimeEntry(
            PluginRuntimeClassLoader classLoader,
            Method compileMethod,
            Method startedInterpreterMethod,
            Method endBuildMethod,
            AutoCloseable compilers,
            List<ContentStore.Hold> copies,
            AtomicInteger compiles) implements KeptCompileRuntimes.KeptRuntime {

        @Override
        public int endBuild(final int maxCores) {
            return (Integer) invoke(endBuildMethod, compilers, maxCores);
        }

        @Override
        public void close() {
            try (classLoader) {
                compilers.close();
            } catch (final Exception e) {
                throw failure(e, "Failed to close compile-only runtime");
            } finally {
                copies.forEach(ContentStore.Hold::close);
            }
        }
    }
}
