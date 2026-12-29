package org.xtclang.plugin.runtime;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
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
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

import org.xtclang.plugin.XtcLauncherRuntime;

import static org.xtclang.plugin.XtcPluginUtils.failure;

/**
 * Build-scoped owner of the compile-only runtimes of EMBEDDED compiles.
 *
 * <p>A runtime is shared within one build, but must not leak into later builds through daemon-global static state.
 * Gradle's shared build services have exactly that lifecycle.
 *
 * <p>There is one runtime for each javatools content and {@code enableAssertions}, so that projects that extracted the
 * same XDK share one, in a loader that never runs a program.
 */
public abstract class DirectRuntimeBuildService
        implements BuildService<BuildServiceParameters.None>, AutoCloseable {

    private static final String EMBEDDED_COMPILER_CLASS = "org.xtclang.plugin.runtime.impl.IsolatedEmbeddedCompiler";
    // the name of each javatools jar's private copy
    private static final String COPIED_JAR = "javatools.jar";

    // by content, so that projects that each extracted the same XDK share one
    private final Map<String, CompileRuntimeEntry> compileRuntimes = new ConcurrentHashMap<>();
    // what the compile-only runtimes read, deleted once they are closed
    private final PrivateCopies copies = new PrivateCopies();
    private final Set<String> embeddedNotes = ConcurrentHashMap.newKeySet();

    /**
     * Compiles a compile task's modules as one module set in the compile-only runtime, on a module compiler for
     * its core, with its other module path entries as the set's input, and writes the modules' files when the call is
     * done.
     *
     * @param enableAssertions whether the compiler runs with assertions enabled
     * @return for each module that did not compile, its name and why; empty if all compiled
     */
    public List<String> executeEmbeddedCompile(final XtcLauncherRuntime runtime, final DirectCompileRequest request,
            final boolean enableAssertions, final Logger logger) {
        final CompileRuntimeEntry entry = getOrCreateCompileRuntime(runtime, enableAssertions, logger);
        final List<String> failures;
        try {
            failures = entry.compiler().compile(request, logger);
        } catch (final RuntimeException | Error e) {
            // with the reason, which the build otherwise prints only with --stacktrace
            throw failure(e, "The EMBEDDED compile failed: {}", e);
        }
        entry.compiles().incrementAndGet();
        return failures;
    }

    private CompileRuntimeEntry getOrCreateCompileRuntime(final XtcLauncherRuntime runtime,
            final boolean enableAssertions, final Logger logger) {
        final String key = compileRuntimeKey(runtime, enableAssertions);
        final CompileRuntimeEntry existing = compileRuntimes.get(key);
        if (existing != null) {
            logger.info("[plugin] [EMBEDDED] Reusing compile-only runtime '{}' after {} compile(s)",
                runtime.source(), existing.compiles().get());
            return existing;
        }
        return compileRuntimes.computeIfAbsent(key,
            ignored -> createCompileRuntimeEntry(runtime, enableAssertions, logger));
    }

    // by javatools' content, wherever it is, so that projects that each extracted the same XDK share one, and by whether
    // assertions are enabled, which a loader settles before it loads its first class
    private static String compileRuntimeKey(final XtcLauncherRuntime runtime, final boolean enableAssertions) {
        return DirectRuntimeFingerprint.from(runtime, codeSourceUrl()).content() + "|assertions=" + enableAssertions;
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

    private CompileRuntimeEntry createCompileRuntimeEntry(final XtcLauncherRuntime runtime,
            final boolean enableAssertions, final Logger logger) {
        try {
            final URL[] runtimeUrls = Stream.concat(Stream.of(codeSourceUrl()), copyJavatools(runtime, logger))
                .toArray(URL[]::new);
            logger.info("[plugin] [EMBEDDED] Creating build-scoped compile-only runtime '{}' with {} entries," +
                " assertions {}", runtime.source(), runtimeUrls.length, enableAssertions ? "enabled" : "disabled");
            final var loader = new PluginRuntimeClassLoader(runtimeUrls, getClass().getClassLoader());
            // before any class of it loads: a forked compile runs with -ea as enableAssertions says, so that a compiler
            // assertion that fails a forked compile fails this one too; the daemon's own -ea: and -da: options for
            // packages and classes would otherwise take precedence in this loader, and a forked compile does not get
            // them
            loader.clearAssertionStatus();
            loader.setDefaultAssertionStatus(enableAssertions);
            return loadCompileRuntimeEntry(loader, copies);
        } catch (final Exception | Error e) {
            throw failure(e, "Failed to create compile-only runtime for '{}'", runtime.source());
        }
    }

    static CompileRuntimeEntry loadCompileRuntimeEntry(final URLClassLoader loader, final PrivateCopies copies)
            throws ReflectiveOperationException {
        try {
            final EmbeddedCompiler compiler = loader.loadClass(EMBEDDED_COMPILER_CLASS)
                .asSubclass(EmbeddedCompiler.class)
                .getConstructor(long.class, PrivateCopies.class)
                .newInstance(DaemonHeap.maximum(), copies);
            return new CompileRuntimeEntry(loader, compiler, new AtomicInteger());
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
     * @return the compile-only runtime for a launcher runtime, if one was made
     */
    Optional<CompileRuntimeEntry> findCompileRuntime(final XtcLauncherRuntime runtime, final boolean enableAssertions) {
        return Optional.ofNullable(compileRuntimes.get(compileRuntimeKey(runtime, enableAssertions)));
    }

    /**
     * @return the directory of the compile-only runtimes' private copies; null if none was made
     */
    Path copiesRoot() {
        return copies.root();
    }

    /**
     * Returns the private copy of each javatools jar of the compile-only runtime's classpath ({@link PrivateCopies}),
     * so that the loader holds no project's file open, which on Windows a clean could then not delete, and reads
     * nothing that a later task, such as another XDK's extraction, writes.
     */
    private Stream<URL> copyJavatools(final XtcLauncherRuntime runtime, final Logger logger) {
        return runtime.classpath().stream().map(jar -> {
            // named for the copy's place, not the jar's name: jars of one content under other names share it
            final Path copy = copies.copy(DirectRuntimeFingerprint.sha256(jar),
                target -> Files.copy(jar.toPath(), target.resolve(COPIED_JAR)),
                target -> DirectRuntimeFingerprint.sha256(target.resolve(COPIED_JAR).toFile()), logger);
            return toUrl(copy.resolve(COPIED_JAR).toFile());
        });
    }

    private static URL codeSourceUrl() {
        final var codeSource = DirectRuntimeBuildService.class.getProtectionDomain().getCodeSource();
        if (codeSource == null) {
            throw failure("Plugin code source is not available for compile-only runtime loading");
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
        // the build has ended, so no task gives this its logger
        final Logger logger = Logging.getLogger(DirectRuntimeBuildService.class);
        logger.info("[plugin] [EMBEDDED] Closing build-scoped runtime service with {} compile-only runtime(s)",
            compileRuntimes.size());
        try {
            closeEntries(compileRuntimes.values());
        } finally {
            compileRuntimes.clear();
            // last: on Windows no jar that a loader holds open can be deleted
            copies.close(logger);
        }
    }

    static void closeEntries(final Collection<CompileRuntimeEntry> entries) {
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
     * A compile-only runtime: its classloader, which never runs a program, and its compiler. Closing it
     * closes both.
     */
    record CompileRuntimeEntry(
            URLClassLoader classLoader,
            EmbeddedCompiler compiler,
            AtomicInteger compiles) implements Closeable {

        @Override
        public void close() {
            try (classLoader) {
                compiler.close();
            } catch (final Exception e) {
                throw failure(e, "Failed to close compile-only runtime");
            }
        }
    }
}
