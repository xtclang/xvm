package org.xtclang.plugin.runtime;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;

import org.jetbrains.annotations.Nullable;

import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.XtcPluginConstants;
import org.xtclang.plugin.internal.XtcLauncherDefaults;

import static org.xtclang.plugin.XtcPluginUtils.failure;

/**
 * The compiler processes of one build: it leases them from those that stay between builds ({@link KeptCompilers}), starts
 * the ones that are missing, remembers which it could not start, and says at its end how many stay.
 */
final class CompilerProcesses {
    private static final String COMPILER_PROCESS_CLASS = "org.xtclang.plugin.runtime.impl.CompilerProcessMain";
    // DirRepository of javatools reads it when its class is loaded
    private static final String CACHE_DIRECTORY = "XTC_CACHE_DIR";
    // of an OutOfMemoryError that a larger heap helps against, unlike one for metaspace or threads
    private static final List<String> HEAP_EXHAUSTED = List.of("Java heap space", "GC overhead limit exceeded");

    // why each kind of compiler process that this build could not start did not, so that it tries once
    private final Map<ProcessKey, CompilerProcessStartException> notStarted = new ConcurrentHashMap<>();
    // null until a task that would compile in a compiler process sets it: a build without one leaves the pool alone
    private volatile @Nullable Integer retention;
    private volatile boolean used;

    /**
     * Applies the build-wide limit; a task that compiles in the daemon has none.
     */
    synchronized void configureRetention(final EmbeddedCompilerSettings settings) {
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
     * Leases the process for a compile, and starts it if none runs.
     *
     * @param process the JVM of the process
     * @throws CompilerProcessStartException if there is no process to compile in
     */
    KeptCompilers<CompilerProcess>.Lease lease(final XtcLauncherRuntime runtime, final boolean enableAssertions,
            final CompilerProcessOptions process, final Logger logger) {
        used = true;
        final ProcessKey key = processKey(runtime, enableAssertions, process);
        final var lease = KeptCompilers.processes().lease(key, () -> {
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
        });
        logger.info("[plugin] [EMBEDDED] Using compiler process {} after {} compile(s)", lease.compiler().pid(),
            lease.compiler().compiles());
        return lease;
    }

    /**
     * @return the failure of a compile in a process, with the setting that helps if its heap was exhausted
     */
    static GradleException withHeapHint(final GradleException e, final CompilerProcessOptions process) {
        if (HEAP_EXHAUSTED.stream().noneMatch(e.getMessage()::contains)) {
            return e;
        }
        final String hint = process.maxHeap() == null
            ? "The task's jvmArgs size the heap of the compiler process"
            : "The compiler process has a maximum heap of " + process.maxHeap() +
                ": embeddedMaxHeap on xtcCompile, or the Gradle property " +
                XtcPluginConstants.PROPERTY_EMBEDDED_MAX_HEAP + ", sets it";
        return new GradleException(e.getMessage() + "\n" + hint, e);
    }

    /**
     * Ends the build: the processes used last stay, up to the limit, if a task of the build set one.
     */
    void endBuild(final Logger logger) {
        final Integer limit = retention;
        if (limit != null) {
            final int remaining = KeptCompilers.processes().endBuild(limit, used);
            logger.info("[plugin] [EMBEDDED] Retained {} compiler process(es), limit {}", remaining, limit);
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
        return new ProcessKey(RuntimeKey.of(runtime, enableAssertions), process, System.getenv(CACHE_DIRECTORY));
    }

    private static CompilerProcess startProcess(final XtcLauncherRuntime runtime, final ProcessKey key) {
        // not the task's logger: the process may outlive the build, and is logged about until it ends
        final CompileLog log = EmbeddedRuntimeBuildService.compileLog(Logging.getLogger(CompilerProcess.class));
        final var copies = new PrivateCopies();
        try {
            final Path plugin = key.runtime().copyPlugin(copies, log);
            final String classPath = Stream.concat(Stream.of(plugin), key.runtime().copyJavatools(runtime, copies, log))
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
}
