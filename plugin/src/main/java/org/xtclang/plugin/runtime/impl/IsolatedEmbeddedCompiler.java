package org.xtclang.plugin.runtime.impl;

import static org.xvm.tool.LauncherOptions.CompilerOptions.TIMESTAMP_NOW;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gradle.api.logging.LogLevel;
import org.gradle.api.logging.Logger;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import org.xvm.api.EmbeddingSupport;
import org.xvm.api.ModuleCompiler;
import org.xvm.api.ModuleSet;
import org.xvm.api.ModuleSet.Done;
import org.xvm.api.ModuleSet.Options;
import org.xvm.api.ModuleSet.Plan;
import org.xvm.api.ModuleSet.Planner;
import org.xvm.api.ModuleSet.SourceModule;
import org.xvm.api.ModuleSet.Turn;
import org.xvm.api.ModuleSet.Warnings;
import org.xvm.api.ModuleSetBuild;
import org.xvm.api.ModuleSetBuild.Naming;
import org.xvm.api.ModuleSetBuild.Outcome;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.Version;
import org.xvm.compiler.Compiler;
import org.xvm.util.Severity;

import org.xtclang.plugin.runtime.ContentStore;
import org.xtclang.plugin.runtime.DirectCompileRequest;
import org.xtclang.plugin.runtime.EmbeddedCompileOptions;
import org.xtclang.plugin.runtime.EmbeddedCompiler;

/**
 * The compiler of the compile-only runtime of EMBEDDED compiles, loaded inside a
 * {@link org.xtclang.plugin.runtime.PluginRuntimeClassLoader} of its own, which never runs a program: a compile goes
 * through {@link ModuleCompiler#compileModuleSet}, which starts no interpreter, so the runtime's JVM-wide state is
 * never set in that loader. Runs and tests, which set it, go through the Runner in other loaders.
 */
public final class IsolatedEmbeddedCompiler implements EmbeddedCompiler {
    private static final int DEFAULT_ERROR_LIMIT = 100;

    /**
     * For tests: what a compile does first on its thread, once it holds its lease, given its cancellation, which is
     * counted down when the task's thread is interrupted; so a test can hold a compile, and its member of the pool,
     * until it is cancelled or released, by latches alone.
     */
    static volatile Consumer<CountDownLatch> beforeCompile;

    private static final long POOL_HEAP = 1L << 30;

    // what the compiler reports for an exception that it caught: the module-set call, and code generation; it reports the
    // second for a few errors of a source too, which then cost the next compile a warm compiler
    private static final Set<String> INTERNAL_ERRORS = Set.of(EmbeddingSupport.ERR_INTERNAL, Compiler.FATAL_ERROR);

    // the module compilers that the compiles of this runtime share
    private final EmbeddedCompilers compilers;

    /**
     * Makes a compiler with no module compiler yet.
     *
     * @param maxHeap the daemon's configured maximum heap, in bytes, which sizes the pools ({@link #poolSize})
     * @throws IllegalStateException if the javatools classes are not this loader's own
     */
    public IsolatedEmbeddedCompiler(final long maxHeap) {
        // a parent that saw javatools would share its classes, and their JVM-wide state, with every other loader
        if (ModuleCompiler.class.getClassLoader() != IsolatedEmbeddedCompiler.class.getClassLoader()) {
            throw new IllegalStateException("The compile-only runtime does not load javatools itself: " +
                ModuleCompiler.class.getClassLoader());
        }
        this.compilers = new EmbeddedCompilers(poolSize(maxHeap));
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
     * {@inheritDoc}
     *
     * <p>The files are named as the command line names them in an output directory ({@link ModuleSetBuild#write}). The
     * set compiles on a member of the pool for its core ({@link ModulePathSplit}), over the core's private copy, which
     * the compiles with that core share, and its other module path entries are the set's input, whose modules the member
     * keeps by content for its later compiles.
     *
     * <p>The compile runs on a thread of its own, so that an interrupt of the task's thread never reaches the compiler:
     * the task's thread turns it into a cancel, which the compiler sees through the call's planner. The compile's
     * diagnostics reach the task's logger when it is done. The task's thread makes the copy and leases the member, so
     * that a task whose thread is interrupted, as when the build is cancelled, while it waits for a member fails at
     * once and starts no compile. If it is interrupted while the compile runs, the compile is cancelled, writes no
     * files, and is waited for, so that its lease is given back before the task fails; a thread interrupted already
     * fails at once, and starts no compile.
     */
    @Override
    public List<String> compile(final DirectCompileRequest request, final EmbeddedCompileOptions options,
            final Logger logger) {
        if (Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("Interrupted before compiling: no compile was started");
        }
        final var log = new DeferredLog();
        final long start = System.nanoTime();
        try (ModulePathSplit.Copied copied = ModulePathSplit.of(request.modulePath(), request.outputDir(), logger)
                .copiedTo(new ContentStore(options.copies().toPath(), logger), logger);
             EmbeddedCompilers.Lease lease = compilers.lease(copied.split(), copied.hold())) {
            final long waited = System.nanoTime() - start;
            // before the compile starts, so that one that never ends has said what it compiles, and with what
            logStart(request, copied.split(), lease, logger);
            // a lease that need not wait does not look at an interrupt
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            // counted down once, when the compile is cancelled
            final var cancelled = new CountDownLatch(1);
            final var compile = new FutureTask<List<String>>(
                () -> compile(request, log, lease, copied.split(), waited, cancelled));
            final var thread = new Thread(compile, "xtc-embedded-compile");
            thread.start();
            try {
                return compile.get();
            } catch (final InterruptedException e) {
                logger.info("[plugin] [EMBEDDED] Interrupted: cancelling the compile, and waiting for it to end");
                cancelled.countDown();
                joinUninterruptibly(thread);
                Thread.currentThread().interrupt();
                if (compile.state() == Future.State.FAILED) {
                    e.addSuppressed(compile.exceptionNow());
                }
                throw new IllegalStateException("Interrupted while compiling: the compile was cancelled", e);
            } catch (final ExecutionException e) {
                switch (e.getCause()) {
                    case RuntimeException cause -> throw cause;
                    case Error cause -> throw cause;
                    default -> throw new IllegalStateException(e.getCause());
                }
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a module compiler: no compile was started", e);
        } finally {
            log.replay(logger);
        }
    }

    @Override
    public void close() {
        compilers.close();
    }

    private static void logStart(final DirectCompileRequest request, final ModulePathSplit split,
            final EmbeddedCompilers.Lease lease, final Logger logger) {
        logger.info("[plugin] [EMBEDDED] Compiling {} module(s) to {}", request.sourceFiles().size(),
            request.outputDir());
        logger.debug("[plugin] [EMBEDDED] Sources: {}; resources: {}", request.sourceFiles(), request.resourceDir());
        logger.debug("[plugin] [EMBEDDED] Version: {}; timestamp: {}; strict: {}; warnings disabled: {}; qualified names: {}",
            request.xtcVersion(), request.timestamp(), request.strict(), request.disableWarnings(),
            request.qualifiedOutputName());
        logger.debug("[plugin] [EMBEDDED] Core entries: {}, as {}", split.core(), split.key());
        logger.debug("[plugin] [EMBEDDED] Input entries: {}", split.input());
        // the same one in two compiles is one that the second reuses, with what it has loaded
        logger.debug("[plugin] [EMBEDDED] Module compiler: {}", Objects.toIdentityString(lease.compiler()));
    }

    private static boolean isCancelled(final CountDownLatch cancelled) {
        return cancelled.getCount() == 0;
    }

    // waits for the compile, whose cancellation makes every module stop, so that its lease is given back after it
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

    private List<String> compile(final DirectCompileRequest request, final DeferredLog log,
            final EmbeddedCompilers.Lease lease, final ModulePathSplit split, final long waited,
            final CountDownLatch cancelled) {
        final Consumer<CountDownLatch> hook = beforeCompile;
        if (hook != null) {
            hook.accept(cancelled);
        }
        final File resourceDir = request.resourceDir();
        final List<File> resources = resourceDir != null && resourceDir.isDirectory() ? List.of(resourceDir) : List.of();
        final List<SourceModule> modules = request.sourceFiles().stream()
            .map(source -> SourceModule.of(source, resources, new ErrorList(DEFAULT_ERROR_LIMIT)))
            .toList();
        // as the command line names a module's file in an output directory: after its qualified name under --qualify,
        // which qualifiedOutputName gives a forked compile, and after its source file otherwise
        final Naming naming = request.qualifiedOutputName() ? Naming.QUALIFIED : Naming.SOURCE_FILE;
        // every module compiles, and the task's cancel cancels the call: the group that compiles stops, and no other is
        // planned
        final Planner planner = new Planner() {
            private final Map<SourceModule, Long> turns = new IdentityHashMap<>();

            @Override
            public Plan plan(final Turn turn) {
                turns.put(turn.sourceModule(), System.nanoTime());
                log.add(LogLevel.DEBUG, "[plugin] [EMBEDDED] Turn of " + turn.name() + ", which needs of this set: " +
                    turn.imports().entrySet().stream()
                        .map(needed -> needed.getKey() + " (" + status(needed.getValue()) + ")")
                        .collect(Collectors.joining(", ", "[", "]")));
                return Plan.COMPILE;
            }

            @Override
            public void finished(final Done done) {
                // no turn: one that did not load, or that needs a module that failed
                final Long turn = turns.remove(done.outcome().sourceModule());
                log.add(LogLevel.INFO, "[plugin] [EMBEDDED] " + moduleName(done.outcome()) + ": " +
                    status(done.outcome()) +
                    (turn == null ? ", without a turn" : ", " + millisSince(turn) + " ms after its turn"));
            }

            @Override
            public boolean cancelled() {
                return isCancelled(cancelled);
            }
        };
        final long start = System.nanoTime();
        final int reads = lease.inputs().fileReads();
        final int reuses = lease.inputs().reuses();
        final var errs = new ErrorList(ErrorList.UNLIMITED);
        final ModuleSetBuild build;
        try {
            build = lease.compiler().compileModuleSet(
                new ModuleSet(modules, lease.inputRepository(split.input(), errs,
                    line -> log.add(LogLevel.DEBUG, "[plugin] [EMBEDDED] " + line)), options(request)),
                planner);
        } catch (final RuntimeException | Error e) {
            drop(lease, log);
            // what the libraries and the modules reported before the call ended, which may say why it did
            logErrors(libraryErrors(request, lease, errs), log);
            logDiagnostics(modules, log);
            throw e;
        }
        // a module's compile that failed with an internal error, an exception that the compiler caught
        if (build.outcomes().stream().flatMap(outcome -> errors(outcome).stream())
                .anyMatch(error -> INTERNAL_ERRORS.contains(error.getCode()))) {
            drop(lease, log);
        }
        log.add(LogLevel.INFO, "[plugin] [EMBEDDED] Compiled " + modules.size() + " module(s) in " +
            millisSince(start) + " ms, after " + waited / 1_000_000 +
            " ms reading the module path and waiting for a compiler, against " + split.core().size() + " core and " + split.input().size() +
            " input entries; input module files " + (lease.inputs().fileReads() - reads) + " read, " +
            (lease.inputs().reuses() - reuses) + " reused; " + compilers.moduleCompilers().size() +
            " module compiler(s)");
        final List<ErrorInfo> libraryErrors = libraryErrors(request, lease, errs);
        logErrors(libraryErrors, log);
        if (request.strict() && !libraryErrors.isEmpty() && !isCancelled(cancelled)) {
            logDiagnostics(modules, log);
            return Stream.concat(libraryErrors.stream().map(error -> "The module path: " + error.getMessage()),
                failures(build)).toList();
        }
        return written(build, request.outputDir(), naming, log, cancelled);
    }

    private static void drop(final EmbeddedCompilers.Lease lease, final DeferredLog log) {
        lease.failed();
        log.add(LogLevel.INFO, "[plugin] [EMBEDDED] The compile threw or hit an internal error, so its module compiler is" +
            " dropped, and a later compile makes a new one");
    }

    private static long millisSince(final long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static String status(final Outcome outcome) {
        return outcome.status().name().toLowerCase(Locale.ROOT);
    }

    /**
     * What the repositories of the compile's module path reported, such as a module file that cannot be read. It belongs
     * to none of the modules, so it is logged once for the compile. As on the command line, a warning is dropped under
     * --nowarn, and fails the compile under --strict.
     */
    private static List<ErrorInfo> libraryErrors(final DirectCompileRequest request, final EmbeddedCompilers.Lease lease,
            final @NotNull ErrorList errs) {
        final boolean suppress = options(request).warnings() == Warnings.SUPPRESS;
        return Stream.concat(lease.coreErrors().stream(), errs.getErrors().stream())
            .filter(error -> !suppress || error.getSeverity() != Severity.WARNING)
            .toList();
    }

    /**
     * Writes the call's module files, and deletes the earlier file of a module that did not compile, so that no earlier
     * module is taken for it, as {@link ModuleSetBuild#write} does: it refuses two modules that the naming gives one
     * file, names that differ only in case included, before it writes anything. A cancelled call writes and deletes
     * nothing.
     *
     * @return for each module that did not compile, its name and why, and why the files could not be written, if they
     *         could not; empty if all compiled and were written
     */
    private static List<String> written(final ModuleSetBuild build, final File outputDir, final Naming naming,
            final DeferredLog log, final CountDownLatch cancelled) {
        if (isCancelled(cancelled)) {
            // the task has failed; how far each module came when the cancel reached the compiler
            build.outcomes().forEach(outcome -> log.add(LogLevel.INFO, "[plugin] [EMBEDDED] After the cancel: " +
                moduleName(outcome) + " " + status(outcome)));
            return build.outcomes().stream().map(outcome -> moduleName(outcome) + ": cancelled").toList();
        }
        logDiagnostics(build.outcomes().stream().map(Outcome::sourceModule).toList(), log);
        final List<String> failures = new ArrayList<>(failures(build).toList());
        try {
            build.write(outputDir, naming).forEach(file -> log.add(LogLevel.INFO, "[plugin] [EMBEDDED] Wrote " + file));
        } catch (final IOException e) {
            // the exception itself: the message of many an IOException is the file's name alone
            failures.add("The module files cannot be written to " + outputDir + ": " + e);
            log.add(LogLevel.INFO, "[plugin] [EMBEDDED] Writing the module files failed", e);
        }
        return List.copyOf(failures);
    }

    // each module that did not compile, and why
    private static Stream<String> failures(final ModuleSetBuild build) {
        return build.outcomes().stream()
            .filter(outcome -> outcome.file() == null)
            .map(outcome -> describe(outcome, errors(outcome)));
    }

    // as the direct mode's console logs the command line's diagnostics; an internal error's exception, which the
    // diagnostic holds, with its stack trace, as nothing else of the compile tells where the compiler failed
    private static void logDiagnostics(final List<SourceModule> modules, final DeferredLog log) {
        modules.forEach(module -> logErrors(errors(module), log));
    }

    private static void logErrors(final List<ErrorInfo> errors, final DeferredLog log) {
        errors.forEach(error -> log.add(switch (error.getSeverity()) {
            case ERROR, FATAL -> LogLevel.ERROR;
            case WARNING -> LogLevel.WARN;
            case INFO -> LogLevel.LIFECYCLE;
            default -> LogLevel.INFO;
        }, error.toString(), thrown(error)));
    }

    private static @Nullable Throwable thrown(final ErrorInfo error) {
        return EmbeddingSupport.ERR_INTERNAL.equals(error.getCode())
            ? Stream.of(error.getParams()).filter(Throwable.class::isInstance).map(Throwable.class::cast).findFirst().orElse(null)
            : null;
    }

    private static List<ErrorInfo> errors(final Outcome outcome) {
        return errors(outcome.sourceModule());
    }

    // the source module's own listener, which got what the warnings option let through
    private static List<ErrorInfo> errors(final SourceModule module) {
        return module.errs() instanceof ErrorList list ? list.getErrors() : List.of();
    }

    private static String describe(final Outcome outcome, final List<ErrorInfo> errors) {
        final List<String> serious = errors.stream()
            .filter(error -> error.getSeverity().compareTo(Severity.ERROR) >= 0)
            .map(ErrorInfo::getMessage)
            .toList();
        final var why = new StringBuilder(status(outcome));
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

    static Options options(final DirectCompileRequest request) {
        // the command line takes --strict and --nowarn only apart
        Options options = Options.DEFAULT.withWarnings(request.strict()
            ? Warnings.AS_ERRORS
            : request.disableWarnings() ? Warnings.SUPPRESS : Warnings.REPORT);
        final String version = request.xtcVersion();
        if (version != null && !version.isBlank()) {
            options = options.withVersion(new Version(version));
        }
        final String timestamp = request.timestamp();
        if (timestamp != null && !timestamp.isBlank()) {
            try {
                options = options.withTimestamp(TIMESTAMP_NOW.equalsIgnoreCase(timestamp) ? Instant.now() : Instant.parse(timestamp));
            } catch (final DateTimeParseException e) {
                throw new IllegalArgumentException("The timestamp \"" + timestamp + "\" is neither \"" + TIMESTAMP_NOW +
                    "\" nor an instant such as 2026-01-31T12:00:00Z", e);
            }
        }
        return options;
    }

    /**
     * What a compile logs on its own thread, for the task's logger on the task's thread.
     */
    private static final class DeferredLog {
        private record Line(LogLevel level, String message, @Nullable Throwable thrown) {
        }

        private final List<Line> lines = new ArrayList<>();

        void add(final LogLevel level, final String message) {
            add(level, message, null);
        }

        synchronized void add(final LogLevel level, final String message, final @Nullable Throwable thrown) {
            lines.add(new Line(level, message, thrown));
        }

        synchronized void replay(final Logger logger) {
            lines.forEach(line -> logger.log(line.level(), line.message(), line.thrown()));
            lines.clear();
        }
    }
}
