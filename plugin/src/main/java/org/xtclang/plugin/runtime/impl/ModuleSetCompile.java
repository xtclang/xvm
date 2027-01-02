package org.xtclang.plugin.runtime.impl;

import static org.xvm.tool.LauncherOptions.CompilerOptions.TIMESTAMP_NOW;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jetbrains.annotations.Nullable;

import org.xvm.api.EmbeddingSupport;
import org.xvm.api.ModuleSet;
import org.xvm.api.ModuleSet.Done;
import org.xvm.api.ModuleSet.Options;
import org.xvm.api.ModuleSet.Plan;
import org.xvm.api.ModuleSet.Planner;
import org.xvm.api.ModuleSet.SourceModule;
import org.xvm.api.ModuleSet.Turn;
import org.xvm.api.ModuleSet.Warnings;
import org.xvm.api.ModuleSetBuild;
import org.xvm.api.ModuleSetBuild.ModuleFile;
import org.xvm.api.ModuleSetBuild.Naming;
import org.xvm.api.ModuleSetBuild.Outcome;
import org.xvm.api.ModuleSetBuild.Status;
import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.Version;
import org.xvm.compiler.Compiler;
import org.xvm.util.Severity;

import org.xtclang.plugin.runtime.CompileLog;
import org.xtclang.plugin.runtime.CompileLog.Level;
import org.xtclang.plugin.runtime.EmbeddedCompileRequest;
import org.xtclang.plugin.runtime.impl.CompileRecord.Inputs;

/**
 * One EMBEDDED compile, on a module compiler that it has leased: the {@code compileModuleSet} call for the modules of its
 * task, what it logs, and the files it writes. It runs on a thread of its own, and what it logs is kept for the task's
 * logger, which the task's thread gives it to once the compile is done.
 */
final class ModuleSetCompile {
    // a module that is as its sources and libraries make it: its file, and what it imports of the modules of this compile
    private record Kept(byte[] bytes, Set<String> imports) {
    }

    private static final int DEFAULT_ERROR_LIMIT = 100;

    // what the compiler reports for an exception that it caught: the module-set call, and code generation; it reports the
    // second for a few errors of a source too, which then cost the next compile a warm compiler
    private static final Set<String> INTERNAL_ERRORS = Set.of(EmbeddingSupport.ERR_INTERNAL, Compiler.FATAL_ERROR);

    // before any source is read or looked at
    private final FileTime started = FileTime.from(Instant.now());
    private final EmbeddedCompileRequest request;
    private final ModulePathSplit split;
    private final EmbeddedCompilers.Lease lease;
    private final CountDownLatch cancelled;
    private final List<File> resources;
    private final List<SourceModule> modules;
    // the level of what the compile prints only if its task is verbose
    private final Level progress;
    private final Map<SourceModule, String> sources = new IdentityHashMap<>();
    private final Map<SourceModule, Kept> kept = new IdentityHashMap<>();
    // of each module that had its turn, those of this set
    private final Map<SourceModule, Set<String>> imports = new IdentityHashMap<>();
    private @Nullable Inputs inputs;
    private final DeferredLog log = new DeferredLog();
    // what the compile's input repositories report
    private final ErrorList errs = new ErrorList(ErrorList.UNLIMITED);

    /**
     * @param request   the compile
     * @param split     its module path
     * @param lease     the module compiler that it uses, which its caller gives back
     * @param cancelled counted down when the compile is cancelled
     */
    ModuleSetCompile(final EmbeddedCompileRequest request, final ModulePathSplit split, final EmbeddedCompilers.Lease lease,
            final CountDownLatch cancelled) {
        this.request = request;
        this.split = split;
        this.lease = lease;
        this.cancelled = cancelled;
        this.progress = request.printing().verbose() ? Level.LIFECYCLE : Level.INFO;
        final File resourceDir = request.resourceDir();
        this.resources = resourceDir != null && resourceDir.isDirectory() ? List.of(resourceDir) : List.of();
        this.modules = request.sourceFiles().stream()
            .map(source -> SourceModule.of(source, resources, new ErrorList(DEFAULT_ERROR_LIMIT)))
            .toList();
        for (int i = 0; i < modules.size(); i++) {
            sources.put(modules.get(i), request.sourceFiles().get(i).getPath());
        }
    }

    /**
     * Logs what the compile logged so far.
     *
     * @param logger the task's logger
     */
    void replayLog(final CompileLog logger) {
        log.replay(logger);
    }

    private boolean isCancelled() {
        return cancelled.getCount() == 0;
    }

    /**
     * Compiles the modules, and writes their files, unless the compile is cancelled.
     *
     * @return for each module that did not compile, its name and why; empty if all compiled and were written
     */
    List<String> compile() {
        if (request.printing().showVersion()) {
            log.add(Level.LIFECYCLE, XdkVersion.describe(request.modulePath()));
        }
        // the task's cancel cancels the call: the group that compiles stops, and no other is planned
        final var planner = new Planner() {
            private final Map<SourceModule, Long> turns = new IdentityHashMap<>();

            @Override
            public Plan plan(final Turn turn) {
                turns.put(turn.sourceModule(), System.nanoTime());
                log.add(Level.DEBUG, "[plugin] [EMBEDDED] Turn of " + turn.name() + ", which needs of this set: " +
                    turn.imports().entrySet().stream()
                        .map(needed -> needed.getKey() + " (" + status(needed.getValue()) + ")")
                        .collect(Collectors.joining(", ", "[", "]")));
                imports.put(turn.sourceModule(), Set.copyOf(turn.imports().keySet()));
                return keepIfUpToDate(turn);
            }

            @Override
            public void finished(final Done done) {
                // no turn: one that did not load, or that needs a module that failed
                final Long turn = turns.remove(done.outcome().sourceModule());
                log.add(progress, "[plugin] [EMBEDDED] " + moduleName(done.outcome()) + ": " +
                    status(done.outcome()) +
                    (turn == null ? ", without a turn" : ", " + millisSince(turn) + " ms after its turn"));
            }

            @Override
            public boolean cancelled() {
                return isCancelled();
            }
        };
        final long start = System.nanoTime();
        final int reads = lease.inputs().fileReads();
        final int reuses = lease.inputs().reuses();
        final ModuleSetBuild build;
        try {
            // before anything is deleted, as they may be refused
            final Options options = options();
            inputs = inputs();
            if (!request.rebuild()) {
                findKept();
            }
            build = lease.compiler().compileModuleSet(
                new ModuleSet(modules, lease.inputRepository(split.input(), errs,
                    line -> log.add(Level.DEBUG, "[plugin] [EMBEDDED] " + line)), options),
                planner);
        } catch (final RuntimeException | Error e) {
            dropCompiler();
            // what the libraries and the modules reported before the call ended, which may say why it did
            logErrors(libraryErrors());
            logDiagnostics();
            throw e;
        }
        // a module's compile that failed with an internal error, an exception that the compiler caught
        if (build.outcomes().stream().flatMap(outcome -> errors(outcome).stream())
                .anyMatch(error -> INTERNAL_ERRORS.contains(error.getCode()))) {
            dropCompiler();
        }
        final long compiled = build.outcomes().stream().filter(outcome -> outcome.status() == Status.COMPILED).count();
        log.add(progress, "[plugin] [EMBEDDED] Compiled " + compiled + " of " + modules.size() + " module(s) in " +
            millisSince(start) + " ms, against " + split.core().size() + " core and " + split.input().size() +
            " input entries; input module files " + (lease.inputs().fileReads() - reads) + " read, " +
            (lease.inputs().reuses() - reuses) + " reused");
        final List<ErrorInfo> libraryErrors = libraryErrors();
        logErrors(libraryErrors);
        if (request.strict() && !libraryErrors.isEmpty() && !isCancelled()) {
            logDiagnostics();
            return Stream.concat(libraryErrors.stream().map(error -> "The module path: " + error.getMessage()),
                failures(build)).toList();
        }
        return written(build);
    }

    /**
     * Finds the modules that can be kept: those whose file, and all that the compile which wrote it made it from, are the
     * same as then ({@link CompileRecord}). Deletes the other modules in the output directory, before the compile looks for
     * imports there: no source may make them any more, or they may be damaged.
     */
    private void findKept() {
        final Path output = request.outputDir().toPath();
        final CompileRecord earlier = inputs == null
            ? null
            : CompileRecord.read(recordFile(), line -> log.add(Level.INFO, line));
        final var files = new HashSet<String>();
        if (earlier == null) {
            log.add(Level.INFO, "[plugin] [EMBEDDED] Every module compiles: no record of an earlier compile");
        } else if (!earlier.shared().equals(inputs.shared())) {
            log.add(Level.INFO, "[plugin] [EMBEDDED] Every module compiles: a library, a resource or a setting changed");
        } else {
            for (final SourceModule module : modules) {
                final CompileRecord.Module made = earlier.modules().get(source(module));
                final byte[] bytes = made != null && made.sources().equals(inputs.sources().get(source(module)))
                    ? read(output.resolve(made.file()), made.content())
                    : null;
                if (bytes != null) {
                    kept.put(module, new Kept(bytes, made.imports()));
                    files.add(made.file());
                }
            }
        }
        for (final File file : Objects.requireNonNullElse(request.outputDir().listFiles(DirRepository.ModulesOnly), new File[0])) {
            if (!files.contains(file.getName())) {
                delete(file.toPath());
            }
        }
    }

    // null for a file with other content, or that this compiler cannot read, as after a change of the file format
    private byte @Nullable [] read(final Path file, final String content) {
        try {
            final var module = new ModuleFile(Files.readAllBytes(file));
            if (content.equals(CompileRecord.digest(module.bytes()))) {
                module.read();
                return module.bytes();
            }
            log.add(Level.INFO, "[plugin] [EMBEDDED] " + file + " is not as it was written");
        } catch (final IOException | RuntimeException e) {
            log.add(Level.INFO, "[plugin] [EMBEDDED] Cannot keep " + file + ": " + e);
        }
        return null;
    }

    private void delete(final Path file) {
        try {
            Files.delete(file);
            log.add(Level.INFO, "[plugin] [EMBEDDED] Deleted " + file + ", which cannot be kept");
        } catch (final IOException e) {
            throw new UncheckedIOException("Cannot delete " + file, e);
        }
    }

    private Path recordFile() {
        return request.publicationMarker().toPath().resolveSibling(".xtc-compiled");
    }

    private String source(final SourceModule module) {
        return sources.get(module);
    }

    // null if they cannot all be read, when every module compiles, which reports what it cannot read itself
    private @Nullable Inputs inputs() {
        try {
            return Inputs.of(request, split);
        } catch (final IOException e) {
            log.add(Level.INFO, "[plugin] [EMBEDDED] Every module compiles, as an input cannot be read: " + e);
            return null;
        }
    }

    /**
     * Keeps a module that {@link #findKept} found, unless it imports another module of this set than before, such as one
     * whose source is new or gone, or one that compiles again.
     */
    private Plan keepIfUpToDate(final Turn turn) {
        final Kept earlier = kept.get(turn.sourceModule());
        return earlier != null && earlier.imports().equals(turn.imports().keySet())
                && turn.imports().values().stream().allMatch(imported -> imported.status() == Status.REUSED)
            ? Plan.reuse(earlier.bytes())
            : Plan.COMPILE;
    }

    private void dropCompiler() {
        lease.failed();
        log.add(Level.INFO, "[plugin] [EMBEDDED] The compile threw or hit an internal error, so its module compiler is" +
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
    private List<ErrorInfo> libraryErrors() {
        final boolean suppress = request.disableWarnings() && !request.strict();
        return Stream.concat(lease.coreErrors().stream(), errs.getErrors().stream())
            .filter(error -> !suppress || error.getSeverity() != Severity.WARNING)
            .toList();
    }

    /**
     * Writes the call's module files, and deletes the earlier file of a module that did not compile, so that no earlier
     * module is taken for it, as {@link ModuleSetBuild#write} does: it refuses two modules that the naming gives one
     * file, names that differ only in case included, before it writes anything. A call cancelled before this
     * writes and deletes nothing.
     *
     * @return for each module that did not compile, its name and why, and why the files could not be written, if they
     *         could not; empty if all compiled and were written
     */
    private List<String> written(final ModuleSetBuild build) {
        if (isCancelled()) {
            // the task has failed; how far each module came when the cancel reached the compiler
            build.outcomes().forEach(outcome -> log.add(Level.INFO, "[plugin] [EMBEDDED] After the cancel: " +
                moduleName(outcome) + " " + status(outcome)));
            return build.outcomes().stream().map(outcome -> moduleName(outcome) + ": cancelled").toList();
        }
        logDiagnostics();
        // as the command line names a module's file in an output directory: after its qualified name under --qualify,
        // which qualifiedOutputName gives a forked compile, and after its source file otherwise
        final Naming naming = request.qualifiedOutputName() ? Naming.QUALIFIED : Naming.SOURCE_FILE;
        final File outputDir = request.outputDir();
        final var failures = failures(build).collect(Collectors.toCollection(ArrayList::new));
        try {
            if (isCancelled()) {
                return List.of("cancelled");
            }
            Files.deleteIfExists(recordFile());
            // Only the Gradle task knows when all output renames have completed. A crash before it
            // removes this marker makes the next compile discard the incomplete set.
            Files.createFile(request.publicationMarker().toPath());
            build.write(outputDir, naming).forEach(file -> log.add(progress, "[plugin] [EMBEDDED] Wrote " + file));
            for (final Outcome outcome : build.outcomes()) {
                if (outcome.file() != null) {
                    final Path file = outputDir.toPath().resolve(outcome.fileName(naming));
                    if (outcome.status() == Status.REUSED) {
                        // as it was: the call gives it its version again, which can write it in another order
                        Files.write(file, bytes(outcome));
                    }
                    // a source that was edited since must be newer than its module for a later forked compile
                    Files.setLastModifiedTime(file, started);
                }
            }
            if (inputs != null) {
                record(build, naming).write(recordFile());
            }
        } catch (final IOException e) {
            // the exception itself: the message of many an IOException is the file's name alone
            failures.add("The module files cannot be written to " + outputDir + ": " + e);
            log.add(Level.INFO, "[plugin] [EMBEDDED] Writing the module files failed", e);
        }
        return List.copyOf(failures);
    }

    // of the module's file
    private byte[] bytes(final Outcome outcome) {
        return outcome.status() == Status.REUSED ? kept.get(outcome.sourceModule()).bytes() : outcome.file().bytes();
    }

    private CompileRecord record(final ModuleSetBuild build, final Naming naming) {
        return new CompileRecord(inputs.shared(), build.outcomes().stream()
            .filter(outcome -> outcome.file() != null)
            .collect(Collectors.toMap(outcome -> source(outcome.sourceModule()), outcome -> new CompileRecord.Module(
                outcome.fileName(naming), CompileRecord.digest(bytes(outcome)),
                inputs.sources().get(source(outcome.sourceModule())), imports.get(outcome.sourceModule())))));
    }

    // each module that did not compile, and why
    private static Stream<String> failures(final ModuleSetBuild build) {
        return build.outcomes().stream()
            .filter(outcome -> outcome.file() == null)
            .map(outcome -> describe(outcome, errors(outcome)));
    }

    // logs each diagnostic at the level of its severity, an internal error's with the stack trace of the exception that
    // it holds, as nothing else of the compile tells where the compiler failed
    private void logDiagnostics() {
        modules.forEach(module -> logErrors(errors(module)));
    }

    private void logErrors(final List<ErrorInfo> errors) {
        errors.forEach(error -> log.add(switch (error.getSeverity()) {
            case ERROR, FATAL -> Level.ERROR;
            case WARNING -> Level.WARN;
            case INFO -> Level.LIFECYCLE;
            default -> progress;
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
        final var serious = errors.stream()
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

    private Options options() {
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
        private record Line(Level level, String message, @Nullable Throwable thrown) {
        }

        private static final int MAX_DETAIL_CHARS = 1 << 20;
        private final List<Line> lines = new ArrayList<>();
        private long detailChars;
        private int omitted;

        void add(final Level level, final String message) {
            add(level, message, null);
        }

        synchronized void add(final Level level, final String message, final @Nullable Throwable thrown) {
            if (level == Level.DEBUG || level == Level.INFO) {
                detailChars += message.length() + 1;
                if (detailChars > MAX_DETAIL_CHARS) {
                    omitted++;
                    return;
                }
            }
            lines.add(new Line(level, message, thrown));
        }

        synchronized void replay(final CompileLog logger) {
            lines.forEach(line -> logger.log(line.level(), line.message(), line.thrown()));
            lines.clear();
            if (omitted != 0) {
                logger.info("[plugin] [EMBEDDED] Omitted {} additional debug and info lines", omitted);
            }
        }
    }
}
