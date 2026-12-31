package org.xtclang.plugin.runtime;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.gradle.api.GradleException;
import org.gradle.api.logging.LogLevel;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

import org.jetbrains.annotations.Nullable;

import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.XtcPluginConstants;
import org.xtclang.plugin.internal.XtcLauncherDefaults;

import static org.xtclang.plugin.XtcPluginUtils.failure;

/**
 * Where EMBEDDED compiles run: in a compiler process that later builds use too ({@link KeptCompilers}), or, with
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
    private static final String COMPILER_PROCESS_CLASS = "org.xtclang.plugin.runtime.impl.CompilerProcessMain";
    // DirRepository of javatools reads it when its class is loaded
    private static final String CACHE_DIRECTORY = "XTC_CACHE_DIR";
    // of an OutOfMemoryError that a larger heap helps against, unlike one for metaspace or threads
    private static final List<String> HEAP_EXHAUSTED = List.of("Java heap space", "GC overhead limit exceeded");
    // the name of each javatools jar's private copy
    private static final String COPIED_JAR = "javatools.jar";

    // by content, so that projects that each extracted the same XDK share one
    private final Map<RuntimeKey, RuntimeEntry> runtimes = new ConcurrentHashMap<>();
    // what the runtimes read, deleted once they are closed
    private final PrivateCopies copies = new PrivateCopies();
    private final Set<String> notes = ConcurrentHashMap.newKeySet();
    // why each kind of compiler process that this build could not start did not, so that it tries once
    private final Map<ProcessKey, CompilerProcessStartException> notStarted = new ConcurrentHashMap<>();
    // null until a task that would compile in a compiler process sets it: a build without one leaves the pool alone
    private volatile @Nullable Integer retention;
    private volatile boolean compiledInProcess;

    /**
     * Apply the build-wide policy even when Gradle restores every output from cache. A task that compiles in the daemon
     * has none.
     */
    public synchronized void configureRetention(final EmbeddedCompilerSettings settings) {
        if (!settings.keepBetweenBuilds()) {
            return;
        }
        final int limit = settings.maxKeptProcesses();
        if (retention != null && limit != retention) {
            throw failure("Conflicting embeddedMaxKeptProcesses settings ({} and {}). " +
                "Set {} once for the build.", retention, limit, XtcPluginConstants.PROPERTY_EMBEDDED_MAX_KEPT_PROCESSES);
        }
        retention = limit;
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
        compiledInProcess = true;
        final ProcessKey key = processKey(runtime, enableAssertions, process);
        try (var lease = KeptCompilers.processes().lease(key, () -> {
            // one lease at a time gets here, so that tasks that waited for one that failed do not try again
            final CompilerProcessStartException before = notStarted.get(key);
            if (before != null) {
                throw before;
            }
            try {
                final var compiler = startProcess(runtime, key);
                compiler.awaitReady(CompilerProcess.STARTUP);
                return compiler;
            } catch (final CompilerProcessStartException e) {
                notStarted.put(key, e);
                throw e;
            }
        })) {
            final CompilerProcess compiler = lease.compiler();
            logger.info("[plugin] [EMBEDDED] Using compiler process {} after {} compile(s)", compiler.pid(),
                compiler.compiles());
            return compile(compiler, request, logger);
        } catch (final GradleException e) {
            if (HEAP_EXHAUSTED.stream().anyMatch(e.getMessage()::contains)) {
                final String hint = process.maxHeap() == null
                    ? "The task's jvmArgs size the heap of the compiler process"
                    : "The compiler process has a maximum heap of " + process.maxHeap() +
                        ": embeddedMaxHeap on xtcCompile, or the Gradle property " +
                        XtcPluginConstants.PROPERTY_EMBEDDED_MAX_HEAP + ", sets it";
                throw new GradleException(e.getMessage() + "\n" + hint, e);
            }
            throw e;
        }
    }

    private static List<String> compile(final EmbeddedCompiler compiler, final EmbeddedCompileRequest request,
            final Logger logger) {
        try {
            return compiler.compile(request, compileLog(logger));
        } catch (final CompilerProcessStartException e) {
            throw e;
        } catch (final RuntimeException | Error e) {
            // with the reason, which the build otherwise prints only with --stacktrace
            throw failure(e, "The EMBEDDED compile failed: {}", e);
        }
    }

    /**
     * What makes two compiler processes differ: what they load, how their JVM starts, and what javatools reads from the
     * environment once for its JVM.
     *
     * @param cacheDirectory the build's {@code XTC_CACHE_DIR}, which can make a compile warn; null if it has none
     */
    record ProcessKey(RuntimeKey runtime, CompilerProcessOptions process, @Nullable String cacheDirectory) {
    }

    static ProcessKey processKey(final XtcLauncherRuntime runtime, final boolean enableAssertions,
            final CompilerProcessOptions process) {
        return new ProcessKey(runtimeKey(runtime, enableAssertions), process, System.getenv(CACHE_DIRECTORY));
    }

    private static CompilerProcess startProcess(final XtcLauncherRuntime runtime, final ProcessKey key) {
        // not the task's logger: the process may outlive the build, and is logged about until it ends
        final CompileLog log = compileLog(Logging.getLogger(CompilerProcess.class));
        final var copies = new PrivateCopies();
        try {
            final var fingerprint = key.runtime().fingerprint();
            final Path plugin = copyPlugin(fingerprint, copies, log);
            final String classPath = Stream.concat(Stream.of(plugin), copyJavatools(runtime, fingerprint, copies, log))
                .map(Path::toString)
                .collect(Collectors.joining(File.pathSeparator));
            final Path directory = copies.root();
            final var command = processCommand(key.process(), key.runtime().assertions(), classPath, directory);
            return new CompilerProcess(command, directory, CompilerProcess.Limits.DEFAULT, () -> copies.close(log), log);
        } catch (final CompilerProcessStartException e) {
            copies.close(log);
            throw e;
        } catch (final URISyntaxException | RuntimeException | Error e) {
            copies.close(log);
            // such as a temporary directory that cannot be written
            throw new CompilerProcessStartException("Cannot prepare the compiler process: " + e, e);
        }
    }

    private static Path copyPlugin(final RuntimeFingerprint expected, final PrivateCopies copies,
            final CompileLog log) throws URISyntaxException {
        final var plugin = Path.of(codeSourceUrl().toURI());
        final String name = Files.isDirectory(plugin) ? "classes" : "plugin.jar";
        final Path copy = copies.copy("plugin:" + expected.plugin(), dir -> {
            final Path target = dir.resolve(name);
            try (var files = Files.walk(plugin)) {
                for (final Path file : files.toList()) {
                    final Path output = target.resolve(plugin.relativize(file));
                    if (Files.isDirectory(file)) {
                        Files.createDirectories(output);
                    } else {
                        Files.copy(file, output);
                    }
                }
            }
        }, dir -> "plugin:" + RuntimeFingerprint.codeSourceContent(dir.resolve(name).toUri().toURL()), log);
        return copy.resolve(name);
    }

    static List<String> processCommand(final CompilerProcessOptions process, final boolean enableAssertions,
            final String classPath, final Path directory) {
        final var command = new ArrayList<String>();
        command.add(process.javaExecutable());
        command.addAll(XtcLauncherDefaults.allJvmArgs(enableAssertions, List.of()));
        if (process.maxHeap() != null) {
            command.add("-Xmx" + process.maxHeap());
        }
        command.addAll(process.jvmArgs());
        // after running out of memory no compile in it can be trusted
        command.add("-XX:+ExitOnOutOfMemoryError");
        // not in its directory, which is deleted when it has ended
        command.add("-XX:ErrorFile=" + Path.of(System.getProperty("java.io.tmpdir"), "xtc-compiler-process-%p.log"));
        // its standard output is for its answers, whatever the environment has the JVM log, and its failure quotes the rest
        command.addAll(List.of("-XX:+DisplayVMOutputToStderr", "-Xlog:disable", "-Xlog:all=warning:stderr"));
        command.addAll(List.of("-cp", classPath, COMPILER_PROCESS_CLASS, directory.toString()));
        return command;
    }

    private static CompileLog compileLog(final Logger logger) {
        return (level, message, thrown) -> logger.log(LogLevel.valueOf(level.name()), message, thrown);
    }

    private RuntimeEntry getOrCreateRuntime(final XtcLauncherRuntime runtime,
            final boolean enableAssertions, final Logger logger) {
        final RuntimeKey key = runtimeKey(runtime, enableAssertions);
        final RuntimeEntry existing = runtimes.get(key);
        if (existing != null) {
            logger.info("[plugin] [EMBEDDED] Reusing runtime '{}' after {} compile(s)",
                runtime.source(), existing.compiles().get());
            return existing;
        }
        return runtimes.computeIfAbsent(key,
            ignored -> createRuntimeEntry(runtime, key, logger));
    }

    // by the content of the plugin and javatools, wherever they are, and by whether assertions are enabled, which a loader
    // settles before it loads its first class
    record RuntimeKey(RuntimeFingerprint fingerprint, boolean assertions) {
    }

    private static RuntimeKey runtimeKey(final XtcLauncherRuntime runtime, final boolean enableAssertions) {
        return new RuntimeKey(RuntimeFingerprint.of(runtime, codeSourceUrl()), enableAssertions);
    }

    /**
     * Logs why an EMBEDDED compile runs ATTACHED instead, once per build for each reason.
     */
    public void logFallback(final String reason, final Logger logger) {
        logOnce("EMBEDDED compiles run ATTACHED instead: " + reason, logger);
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
            final URL[] runtimeUrls = Stream.concat(Stream.of(codeSourceUrl()),
                    copyJavatools(runtime, key.fingerprint(), copies, compileLog(logger)).map(jar -> toUrl(jar.toFile())))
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
        return Optional.ofNullable(runtimes.get(runtimeKey(runtime, enableAssertions)));
    }

    /**
     * @return the directory of the runtimes' private copies; null if none was made
     */
    Path copiesRoot() {
        return copies.root();
    }

    /**
     * Returns the private copy of each javatools jar of the runtime's classpath ({@link PrivateCopies}), so that the
     * loader holds no project's file open, which on Windows a clean could then not delete, and reads nothing that a
     * later task, such as another XDK's extraction, writes.
     */
    static Stream<Path> copyJavatools(final XtcLauncherRuntime runtime, final RuntimeFingerprint expected,
            final PrivateCopies copies, final CompileLog log) {
        return IntStream.range(0, runtime.classpath().size()).mapToObj(index -> {
            final File jar = runtime.classpath().get(index);
            // named for the copy's place, not the jar's name: jars of one content under other names share it
            final Path copy = copies.copy(expected.jars().get(index),
                target -> Files.copy(jar.toPath(), target.resolve(COPIED_JAR)),
                target -> RuntimeFingerprint.sha256(target.resolve(COPIED_JAR).toFile()), log);
            return copy.resolve(COPIED_JAR);
        });
    }

    private static URL codeSourceUrl() {
        final var codeSource = EmbeddedRuntimeBuildService.class.getProtectionDomain().getCodeSource();
        if (codeSource == null) {
            throw failure("Plugin code source is not available for runtime loading");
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
        final Logger logger = Logging.getLogger(EmbeddedRuntimeBuildService.class);
        logger.info("[plugin] [EMBEDDED] Closing build-scoped runtime service with {} runtime(s)",
            runtimes.size());
        final Integer limit = retention;
        if (limit != null) {
            final int remaining = KeptCompilers.processes().endBuild(limit, compiledInProcess);
            logger.info("[plugin] [EMBEDDED] Retained {} compiler process(es), limit {}", remaining, limit);
        }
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
