package org.xtclang.plugin.runtime;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.gradle.api.GradleException;
import org.gradle.api.logging.LogLevel;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.XtcPluginConstants;

import static org.xtclang.plugin.XtcPluginUtils.failure;

/**
 * Where EMBEDDED compiles run: in a compiler process that later builds use too ({@link CompilerProcesses}), or, with
 * {@code embeddedKeepBetweenBuilds} off, in the daemon, in a runtime that this owns for the build.
 *
 * <p>A runtime is shared within one build, but must not leak into later builds through daemon-global static state.
 * Gradle's shared build services have exactly that lifecycle.
 *
 * <p>There is one runtime for each content of the plugin and javatools, and each {@code enableAssertions}, so that
 * projects that extracted the same XDK share one, in a loader that never runs a program.
 */
public abstract class EmbeddedRuntimeBuildService
        implements BuildService<BuildServiceParameters.None>, AutoCloseable {

    private static final String EMBEDDED_COMPILER_CLASS = "org.xtclang.plugin.runtime.impl.IsolatedEmbeddedCompiler";

    // by content, so that projects that each extracted the same XDK share one
    private final Map<RuntimeKey, RuntimeEntry> runtimes = new ConcurrentHashMap<>();
    // what the runtimes read, deleted once they are closed
    private final PrivateCopies copies = new PrivateCopies();
    private final CompilerProcesses processes = new CompilerProcesses();
    private final Set<String> notes = ConcurrentHashMap.newKeySet();

    /**
     * Applies the build-wide limit of kept processes, even when Gradle restores every output from cache. A task that
     * compiles in the daemon has none.
     */
    public void configureRetention(final EmbeddedCompilerSettings settings) {
        processes.configureRetention(settings);
    }

    /**
     * Compiles a compile task's modules as one module set in the task's runtime, on a module compiler for its core,
     * with its other module path entries as the set's input, and writes the modules' files when the call is done.
     *
     * @param enableAssertions whether the compiler runs with assertions enabled
     * @return for each module that did not compile, its name and why; empty if all compiled
     */
    public List<String> compile(final XtcLauncherRuntime runtime, final EmbeddedCompileRequest request,
            final boolean enableAssertions, final Logger logger) {
        final RuntimeEntry entry = getOrCreateRuntime(runtime, enableAssertions, logger);
        final List<String> failures = compile(entry.compiler(), request, logger);
        entry.compiles().incrementAndGet();
        return failures;
    }

    /**
     * As {@link #compile}, but in a compiler process that is kept for later builds.
     *
     * @param process the JVM of the process
     * @throws CompilerProcessStartException if there is no process to compile in; nothing was compiled
     */
    public List<String> compileKept(final XtcLauncherRuntime runtime, final EmbeddedCompileRequest request,
            final boolean enableAssertions, final CompilerProcessOptions process, final Logger logger) {
        try (var lease = processes.lease(runtime, enableAssertions, process)) {
            final CompilerProcess compiler = lease.compiler();
            logger.info("[plugin] [EMBEDDED] Using compiler process {} after {} compile(s)", compiler.pid(),
                compiler.compiles());
            return compile(compiler, request, logger);
        } catch (final GradleException e) {
            throw CompilerProcesses.withHeapHint(e, process);
        }
    }

    private static List<String> compile(final EmbeddedCompiler compiler, final EmbeddedCompileRequest request,
            final Logger logger) {
        try (var output = new CompileOutput(request.printing(), compileLog(logger))) {
            return compiler.compile(request, output);
        } catch (final CompilerProcessStartException e) {
            throw e;
        } catch (final RuntimeException | Error e) {
            // with the reason, which the build otherwise prints only with --stacktrace
            throw failure(e, "The EMBEDDED compile failed: {}", e);
        }
    }

    static CompileLog compileLog(final Logger logger) {
        return (level, message, thrown) -> logger.log(LogLevel.valueOf(level.name()), message, thrown);
    }

    private RuntimeEntry getOrCreateRuntime(final XtcLauncherRuntime runtime,
            final boolean enableAssertions, final Logger logger) {
        final RuntimeKey key = RuntimeKey.of(runtime, enableAssertions);
        final RuntimeEntry existing = runtimes.get(key);
        if (existing != null) {
            logger.info("[plugin] [EMBEDDED] Reusing runtime '{}' after {} compile(s)",
                runtime.source(), existing.compiles().get());
            return existing;
        }
        return runtimes.computeIfAbsent(key,
            ignored -> createRuntimeEntry(runtime, key, logger));
    }

    /**
     * Logs why an EMBEDDED compile runs ATTACHED instead, once per build for each reason.
     */
    public void logFallback(final String reason, final Logger logger) {
        logOnce("EMBEDDED compiles run ATTACHED instead: " + reason + ". The modules are the same; " +
            XtcPluginConstants.PROPERTY_DEFAULT_EXECUTION_MODE + "=attached or the task's executionMode silences this",
            logger);
    }

    /**
     * Warns that a compiler process did not start, once per build for each reason. Unlike the other reasons to compile
     * ATTACHED, nothing of the build's settings says that it would not.
     */
    public void logStartFailure(final CompilerProcessStartException e, final Logger logger) {
        logOnce(LogLevel.WARN, "EMBEDDED compiles run ATTACHED instead, where embeddedMaxHeap does not apply: " +
            e.getMessage(), logger);
    }

    /**
     * Logs once per build that EMBEDDED compiles do not take a setting, and how to compile so that it applies.
     */
    public void logIgnored(final String line, final LogLevel level, final Logger logger) {
        logOnce(level, line + ". Set " + XtcPluginConstants.PROPERTY_DEFAULT_EXECUTION_MODE +
            "=attached or the task's executionMode to use it", logger);
    }

    /**
     * Logs a line about EMBEDDED compiles once per build.
     *
     * @param line what to say
     */
    public void logOnce(final String line, final Logger logger) {
        logOnce(LogLevel.LIFECYCLE, line, logger);
    }

    private void logOnce(final LogLevel level, final String line, final Logger logger) {
        if (notes.add(line)) {
            logger.log(level, "[plugin] {}", line);
        }
    }

    private RuntimeEntry createRuntimeEntry(final XtcLauncherRuntime runtime, final RuntimeKey key,
            final Logger logger) {
        final boolean enableAssertions = key.assertions();
        try {
            final URL[] runtimeUrls = Stream.concat(Stream.of(RuntimeKey.pluginUrl()),
                    key.copyJavatools(runtime, copies, compileLog(logger)).map(jar -> toUrl(jar.toFile())))
                .toArray(URL[]::new);
            logger.info("[plugin] [EMBEDDED] Creating build-scoped runtime '{}' with {} entries," +
                " assertions {}", runtime.source(), runtimeUrls.length, enableAssertions ? "enabled" : "disabled");
            final var loader = new PluginRuntimeClassLoader(runtimeUrls, getClass().getClassLoader());
            // before any class of it loads: a forked compile runs with -ea as enableAssertions says, so that a compiler
            // assertion that fails a forked compile fails this one too; the daemon's own -ea: and -da: options for
            // packages and classes would otherwise take precedence in this loader, and a forked compile does not get
            // them
            loader.clearAssertionStatus();
            loader.setDefaultAssertionStatus(enableAssertions);
            return loadRuntimeEntry(loader, copies);
        } catch (final Exception | Error e) {
            throw failure(e, "Failed to create runtime for '{}'", runtime.source());
        }
    }

    static RuntimeEntry loadRuntimeEntry(final URLClassLoader loader, final PrivateCopies copies)
            throws ReflectiveOperationException {
        try {
            final EmbeddedCompiler compiler = loader.loadClass(EMBEDDED_COMPILER_CLASS)
                .asSubclass(EmbeddedCompiler.class)
                .getConstructor(long.class, PrivateCopies.class)
                .newInstance(DaemonHeap.maximum(), copies);
            return new RuntimeEntry(loader, compiler, new AtomicInteger());
        } catch (final ReflectiveOperationException | RuntimeException | Error e) {
            try {
                loader.close();
            } catch (final IOException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    /**
     * @return the runtime for a launcher runtime, if one was made
     */
    Optional<RuntimeEntry> findRuntime(final XtcLauncherRuntime runtime, final boolean enableAssertions) {
        return Optional.ofNullable(runtimes.get(RuntimeKey.of(runtime, enableAssertions)));
    }

    /**
     * @return the directory of the runtimes' private copies; null if none was made
     */
    Path copiesRoot() {
        return copies.root();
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
        // the build has ended, so no task gives this its logger
        final Logger logger = Logging.getLogger(EmbeddedRuntimeBuildService.class);
        logger.info("[plugin] [EMBEDDED] Closing build-scoped runtime service with {} runtime(s)",
            runtimes.size());
        processes.endBuild(logger);
        try {
            closeEntries(runtimes.values());
        } finally {
            runtimes.clear();
            // last: on Windows no jar that a loader holds open can be deleted
            copies.close(compileLog(logger));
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
     * A runtime: its classloader, which never runs a program, and its compiler. Closing it closes both.
     */
    record RuntimeEntry(
            URLClassLoader classLoader,
            EmbeddedCompiler compiler,
            AtomicInteger compiles) implements Closeable {

        @Override
        public void close() {
            try (classLoader) {
                compiler.close();
            } catch (final Exception e) {
                throw failure(e, "Failed to close runtime");
            }
        }
    }
}
