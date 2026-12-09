package org.xtclang.plugin.runtime.impl;

import static org.xvm.tool.LauncherOptions.CompilerOptions.TIMESTAMP_NOW;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.gradle.api.logging.LogLevel;
import org.gradle.api.logging.Logger;

import org.xvm.api.EmbeddingSupport;
import org.xvm.api.ModuleSet;
import org.xvm.api.ModuleSet.Done;
import org.xvm.api.ModuleSet.Options;
import org.xvm.api.ModuleSet.Plan;
import org.xvm.api.ModuleSet.Planner;
import org.xvm.api.ModuleSet.SourceModule;
import org.xvm.api.ModuleSet.Turn;
import org.xvm.api.ModuleSet.Warnings;
import org.xvm.api.ModuleSetBuild.Naming;
import org.xvm.api.ModuleSetBuild.Outcome;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.Version;
import org.xvm.util.Severity;

import org.xtclang.plugin.runtime.ContentStore;
import org.xtclang.plugin.runtime.DirectCompileRequest;
import org.xtclang.plugin.runtime.EmbeddedCompileOptions;

/**
 * The entry points of the compile-only runtime of EMBEDDED compiles, loaded inside a
 * {@link org.xtclang.plugin.runtime.PluginRuntimeClassLoader} of its own, which never runs a program: a compile goes
 * through {@link EmbeddingSupport#compileModuleSet}, which starts no interpreter, so the runtime's JVM-wide state is
 * never set in that loader. Runs and tests, which set it, go through the Runner in other loaders.
 */
public final class IsolatedEmbeddedCompiler {
    private static final int DEFAULT_ERROR_LIMIT = 100;

    /**
     * For tests: what a compile does first on its thread, given its cancellation, which is counted down when the task's
     * thread is interrupted; so a test can hold a compile until it is cancelled, by latches alone.
     */
    static volatile Consumer<CountDownLatch> beforeCompile;

    private static final long POOL_HEAP = 1L << 30;

    private IsolatedEmbeddedCompiler() {
    }

    /**
     * Returns the embedding instances that the compiles of this runtime share, for {@link #executeCompile}.
     *
     * @param maxHeap the daemon's configured maximum heap, in bytes, which sizes the pools ({@link #poolSize})
     * @return the instances, none made yet
     * @throws IllegalStateException if the javatools classes are not this loader's own
     */
    public static EmbeddedCompilers newCompilers(final long maxHeap) {
        // a parent that saw javatools would share its classes, and their JVM-wide state, with every other loader
        if (EmbeddingSupport.class.getClassLoader() != IsolatedEmbeddedCompiler.class.getClassLoader()) {
            throw new IllegalStateException("The compile-only runtime does not load javatools itself: " +
                EmbeddingSupport.class.getClassLoader());
        }
        return new EmbeddedCompilers(poolSize(maxHeap));
    }

    /**
     * The members of each core's pool ({@link EmbeddedCompilers}): two, which compile the XDK's libraries in about 15 s
     * instead of 19 s with one, at about 250 MB more peak heap; one in a daemon with less than 1 GiB of heap.
     *
     * @param maxHeap the daemon's maximum heap, in bytes
     * @return the pool size
     */
    static int poolSize(final long maxHeap) {
        return maxHeap < POOL_HEAP ? 1 : 2;
    }

    /**
     * Compiles a compile task's modules as one module set, and writes each module's file as its group finishes, named as
     * the command line names it in an output directory. The set compiles on a member of the pool for its core
     * ({@link ModulePathSplit}), over the core's private copy, which the compiles with that core share, and its other
     * module path entries are the set's input, whose modules the member keeps by content for its later compiles.
     *
     * <p>The compile runs on a thread of its own, with the stack that the task's {@code -Xss} gives, as a forked
     * compile's main thread would have it: a deep recursion in the compiler then fails or not as it would there, and a
     * larger stack cannot change what the compiler writes. Its diagnostics reach the task's logger when it is done.
     * If the task's thread is interrupted, as when the build is cancelled, the compile is cancelled, writes no more
     * files, and is waited for, so that it gives its lease back before the task fails; a thread interrupted already
     * fails at once, and starts no compile.
     *
     * @param request   the compile
     * @param logger    the logger of the task, which gets each module's diagnostics
     * @param compilers what {@link #newCompilers(long)} returned
     * @param options   what the compile takes from its task besides the request
     * @return for each module that did not compile, its name and why; empty if all compiled
     */
    public static List<String> executeCompile(final DirectCompileRequest request, final Logger logger,
            final EmbeddedCompilers compilers, final EmbeddedCompileOptions options) {
        final var log = new DeferredLog();
        final var failures = new AtomicReference<List<String>>();
        final var thrown = new AtomicReference<Throwable>();
        if (Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("Interrupted before compiling: no compile was started");
        }
        // counted down once, when the compile is cancelled
        final var cancelled = new CountDownLatch(1);
        final var thread = new Thread(null, () -> {
            try {
                failures.set(compile(request, log, compilers, options, cancelled));
            } catch (final Throwable e) {
                thrown.set(e);
            }
        }, "xtc-embedded-compile");
        thread.start();
        try {
            thread.join();
        } catch (final InterruptedException e) {
            cancelled.countDown();
            joinUninterruptibly(thread);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while compiling: the compile was cancelled", e);
        } finally {
            log.replay(logger);
        }
        switch (thrown.get()) {
            case null -> {
                return failures.get();
            }
            case RuntimeException e -> throw e;
            case Error e -> throw e;
            default -> throw new IllegalStateException(thrown.get());
        }
    }

    private static boolean isCancelled(final CountDownLatch cancelled) {
        return cancelled.getCount() == 0;
    }

    // waits for the compile, whose cancellation makes every module stop, and which then gives its lease back
    private static void joinUninterruptibly(final Thread thread) {
        boolean interrupted = false;
        while (thread.isAlive()) {
            try {
                thread.join();
            } catch (final InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<String> compile(final DirectCompileRequest request, final DeferredLog log,
            final EmbeddedCompilers compilers, final EmbeddedCompileOptions options, final CountDownLatch cancelled) {
        final var hook = beforeCompile;
        if (hook != null) {
            hook.accept(cancelled);
        }
        final var resourceDir = request.resourceDir();
        final List<File> resources = resourceDir != null && resourceDir.isDirectory() ? List.of(resourceDir) : List.of();
        // each module's listener asks to stop once the compile is cancelled, which cancels the call
        final List<SourceModule> modules = request.sourceFiles().stream()
            .map(source -> SourceModule.of(source, resources, new ErrorList(DEFAULT_ERROR_LIMIT) {
                @Override
                public boolean isAbortDesired() {
                    return isCancelled(cancelled) || super.isAbortDesired();
                }
            }))
            .toList();
        // as the command line names a module's file in an output directory: after its qualified name under --qualify,
        // which qualifiedOutputName gives a forked compile, and after its source file otherwise
        final var naming = request.qualifiedOutputName() ? Naming.QUALIFIED : Naming.SOURCE_FILE;
        final var writer = new OutputWriter(request.outputDir().toPath(), naming, log, cancelled);
        final long start = System.nanoTime();
        try (var copied = ModulePathSplit.of(request.modulePath(), request.outputDir())
                .copiedTo(new ContentStore(options.copies().toPath()));
             var lease = compilers.lease(copied.split(), copied.hold())) {
            final var split = copied.split();
            final long leased = System.nanoTime();
            final int reads = lease.inputs().fileReads();
            final int reuses = lease.inputs().reuses();
            try {
                lease.support().compileModuleSet(
                    new ModuleSet(modules, lease.inputRepository(split.input()), options(request)), writer);
            } catch (final RuntimeException | Error e) {
                lease.failed();
                throw e;
            }
            if (writer.internalError()) {
                lease.failed();
            }
            log.add(LogLevel.INFO, "[plugin] [EMBEDDED] Compiled " + modules.size() + " module(s) in " +
                (System.nanoTime() - leased) / 1_000_000 + " ms, after " + (leased - start) / 1_000_000 +
                " ms waiting for an instance, against " + split.core().size() + " core and " + split.input().size() +
                " input entries; input module files " + (lease.inputs().fileReads() - reads) + " read, " +
                (lease.inputs().reuses() - reuses) + " reused; " + compilers.instances().size() +
                " embedding instance(s)");
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for an embedding instance", e);
        }
        return writer.failures();
    }

    /**
     * Ends a build for a runtime kept for later builds ({@link EmbeddedCompilers#trim}).
     *
     * @param compilers what {@link #newCompilers(long)} returned
     * @param maxCores  the most cores to keep
     * @return how many instances were closed
     */
    public static int endBuild(final EmbeddedCompilers compilers, final int maxCores) {
        return compilers.trim(maxCores);
    }

    /**
     * @param compilers what {@link #newCompilers(long)} returned
     * @return the number of cores with a pool, and the number of instances, for tests
     */
    public static List<Integer> counts(final EmbeddedCompilers compilers) {
        return List.of(compilers.cores(), compilers.instances().size());
    }

    /**
     * Tells whether anything of this runtime started an interpreter: whether the embedding's one-runtime claim is
     * owned, or any of the instances has a connector. Neither has a public accessor, so this reads them reflectively.
     *
     * @param compilers what {@link #newCompilers(long)} returned
     * @return true if an interpreter was started in this runtime; null if this javatools has not the fields to tell
     */
    public static Boolean startedInterpreter(final EmbeddedCompilers compilers) {
        return startedInterpreter(compilers, "RUNTIME_OWNER", "connector");
    }

    /**
     * As {@link #startedInterpreter(EmbeddedCompilers)}, with the fields named, for tests.
     */
    static Boolean startedInterpreter(final EmbeddedCompilers compilers, final String ownerField,
            final String connectorField) {
        try {
            final Field owner = EmbeddingSupport.class.getDeclaredField(ownerField);
            owner.setAccessible(true);
            if (((AtomicReference<?>) owner.get(null)).get() != null) {
                return true;
            }
            final Field connector = EmbeddingSupport.class.getDeclaredField(connectorField);
            connector.setAccessible(true);
            for (final var instance : compilers.instances()) {
                if (connector.get(instance) != null) {
                    return true;
                }
            }
            return false;
        } catch (final NoSuchFieldException | ClassCastException e) {
            // a javatools whose fields are named or typed otherwise: the caller skips the check, and says so
            return null;
        } catch (final IllegalAccessException e) {
            throw new IllegalStateException("Cannot read EmbeddingSupport's fields: " + e.getMessage(), e);
        }
    }

    static Options options(final DirectCompileRequest request) {
        // the command line takes --strict and --nowarn only apart
        var options = Options.DEFAULT.withWarnings(request.strict()
            ? Warnings.AS_ERRORS
            : request.disableWarnings() ? Warnings.SUPPRESS : Warnings.REPORT);
        final var version = request.xtcVersion();
        if (version != null && !version.isBlank()) {
            options = options.withVersion(new Version(version));
        }
        final var timestamp = request.timestamp();
        if (timestamp != null && !timestamp.isBlank()) {
            options = options.withTimestamp(TIMESTAMP_NOW.equalsIgnoreCase(timestamp) ? Instant.now() : Instant.parse(timestamp));
        }
        return options;
    }

    /**
     * What a compile logs on its own thread, for the task's logger on the task's thread.
     */
    private static final class DeferredLog {
        private final List<Map.Entry<LogLevel, String>> lines = new ArrayList<>();

        synchronized void add(final LogLevel level, final String message) {
            lines.add(Map.entry(level, message));
        }

        synchronized void replay(final Logger logger) {
            lines.forEach(line -> logger.log(line.getKey(), line.getValue()));
            lines.clear();
        }
    }

    /**
     * Plans every module to compile, and writes each module's file as its group finishes, or deletes the earlier file
     * of a module that did not compile, so that no earlier module is taken for it. The planner's calls never overlap.
     */
    private static final class OutputWriter implements Planner {
        private final Path outputDir;
        private final Naming naming;
        private final DeferredLog log;
        private final CountDownLatch cancelled;
        private final List<String> failures = new ArrayList<>();
        private boolean internalError;

        private OutputWriter(final Path outputDir, final Naming naming, final DeferredLog log,
                final CountDownLatch cancelled) {
            this.outputDir = outputDir;
            this.naming = naming;
            this.log = log;
            this.cancelled = cancelled;
        }

        @Override
        public Plan plan(final Turn turn) {
            return Plan.COMPILE;
        }

        @Override
        public void finished(final Done done) {
            final var outcome = done.outcome();
            if (isCancelled(cancelled)) {
                // the task has failed: a cancelled compile writes and deletes nothing
                failures.add(moduleName(outcome) + ": cancelled");
                return;
            }
            // the source module's own listener, which got what the warnings option let through
            final var errors = errors(outcome.sourceModule().errs());
            errors.forEach(this::report);
            final var file = outputDir.resolve(outcome.fileName(naming));
            try {
                if (outcome.file() == null) {
                    Files.deleteIfExists(file);
                    failures.add(describe(outcome, errors));
                } else {
                    Files.createDirectories(outputDir);
                    outcome.file().writeTo(file);
                    log.add(LogLevel.INFO, "[plugin] [EMBEDDED] Wrote " + file + " (" + outcome.status() + ")");
                }
            } catch (final IOException e) {
                failures.add(moduleName(outcome) + ": cannot write or delete " + file + ": " + e.getMessage());
            }
        }

        List<String> failures() {
            return List.copyOf(failures);
        }

        /**
         * @return true if a module's compile failed with an internal error, an exception that the call caught
         */
        boolean internalError() {
            return internalError;
        }

        // as the direct mode's console logs the command line's diagnostics
        private void report(final ErrorInfo error) {
            internalError |= EmbeddingSupport.ERR_INTERNAL.equals(error.getCode());
            log.add(switch (error.getSeverity()) {
                case ERROR, FATAL -> LogLevel.ERROR;
                case WARNING -> LogLevel.WARN;
                case INFO -> LogLevel.LIFECYCLE;
                default -> LogLevel.INFO;
            }, error.toString());
        }

        private static List<ErrorInfo> errors(final ErrorListener errs) {
            return errs instanceof ErrorList list ? list.getErrors() : List.of();
        }

        private static String describe(final Outcome outcome, final List<ErrorInfo> errors) {
            final var serious = errors.stream()
                .filter(error -> error.getSeverity().compareTo(Severity.ERROR) >= 0)
                .map(ErrorInfo::getMessage)
                .toList();
            final var why = new StringBuilder(outcome.status().name().toLowerCase(Locale.ROOT));
            if (!outcome.failedDependencies().isEmpty()) {
                why.append(", needs ").append(String.join(", ", outcome.failedDependencies()));
            }
            if (!serious.isEmpty()) {
                why.append(": ").append(serious.getFirst());
                if (serious.size() > 1) {
                    why.append(" (and ").append(serious.size() - 1).append(" more)");
                }
            }
            return moduleName(outcome) + ": " + why;
        }

        private static String moduleName(final Outcome outcome) {
            return outcome.name() == null ? outcome.source() : outcome.name();
        }
    }
}
