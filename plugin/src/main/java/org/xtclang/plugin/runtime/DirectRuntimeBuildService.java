package org.xtclang.plugin.runtime;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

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
 */
public abstract class DirectRuntimeBuildService
        implements BuildService<BuildServiceParameters.None>, AutoCloseable {

    private static final String EXECUTOR_CLASS = "org.xtclang.plugin.runtime.impl.IsolatedDirectExecutor";
    private static final Logger LOG = Logging.getLogger(DirectRuntimeBuildService.class);

    private final Map<DirectRuntimeFingerprint, RuntimeEntry> runtimes = new ConcurrentHashMap<>();

    /**
     * Compiles in the isolated runtime. The compiles of this build that use the same runtime share the library modules
     * that they load, and run one at a time.
     */
    public int executeCompile(final XtcLauncherRuntime runtime, final DirectCompileRequest request, final Logger logger) {
        final var entry = getOrCreateRuntime(runtime, logger);
        return invoke(entry.compileMethod(), request, logger, entry.libraryModules());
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
            return invoke(method, request, logger);
        } finally {
            programs.unlock();
        }
    }

    private static int invoke(final Method method, final Object... arguments) {
        try {
            return (Integer) method.invoke(null, arguments);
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
                executorType.getMethod("releaseLoader"),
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
        LOG.info("[plugin] [DIRECT] Closing build-scoped runtime service with {} cached runtime(s)", runtimes.size());
        if (LOG.isDebugEnabled()) {
            runtimes.keySet().forEach(fingerprint ->
                LOG.debug("[plugin] [DIRECT] Releasing runtime fingerprint: {}", fingerprint.describeForLogging()));
        }
        try {
            closeEntries(runtimes.values());
        } finally {
            runtimes.clear();
        }
    }

    static void closeEntries(final Collection<RuntimeEntry> entries) {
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
     * An isolated runtime: its classloader, its executor's entry points, the library modules that its compiles share,
     * of a type that only its classloader knows, and the lock that its runs and tests take turns with.
     */
    record RuntimeEntry(
            URLClassLoader classLoader,
            Method compileMethod,
            Method runMethod,
            Method testMethod,
            Method releaseMethod,
            Object libraryModules,
            ReentrantLock programs) implements Closeable {

        /**
         * Stops the threads that the runs in the classloader shared, then closes the classloader. A thread left
         * running would keep the classloader, and everything its runs loaded, for as long as the daemon lives.
         */
        @Override
        public void close() {
            GradleException failure = null;
            try {
                releaseMethod.invoke(null);
            } catch (final InvocationTargetException e) {
                failure = failure(e.getCause() == null ? e : e.getCause(),
                    "Failed to stop the threads of isolated direct runtime");
            } catch (final ReflectiveOperationException | RuntimeException e) {
                failure = failure(e, "Failed to stop the threads of isolated direct runtime");
            }
            try {
                classLoader.close();
            } catch (final IOException e) {
                final var closeFailure = failure(e, "Failed to close isolated direct runtime classloader");
                if (failure == null) {
                    failure = closeFailure;
                } else {
                    failure.addSuppressed(closeFailure);
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
    }
}
