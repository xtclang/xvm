package org.xvm.api;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;

import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import java.text.Normalizer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import java.util.function.BooleanSupplier;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import org.xvm.asm.FileStructure;
import org.xvm.asm.ModuleStructure;

import org.xvm.util.Hash;

import static java.util.Objects.requireNonNull;

/**
 * What {@link ModuleCompiler#compileModuleSet} made of a {@link ModuleSet}: the outcome of each of
 * its modules, in build order, with the file of each module that compiled or was reused, which it
 * can write as the command line does.
 *
 * <p>An outcome holds its module's file, the bytes that the command line would write, and no
 * module: once the call has returned it holds no module of its own, and nothing that the host gets
 * of it is shared with a compile. A host that wants a module reads one of its own from the file,
 * with {@link ModuleFile#read()}, for each use; {@link #write} writes only the bytes.
 */
public final class ModuleSetBuild {
    private final List<Outcome> outcomes;

    /**
     * @param outcomes  each module's outcome, in build order
     */
    ModuleSetBuild(List<Outcome> outcomes) {
        this.outcomes = List.copyOf(outcomes);
    }

    /**
     * The file that a module compiled to, or that the host gave to reuse, as the bytes that the
     * command line would write: the module that the later groups of the call linked against,
     * stamped as the options say. It holds bytes and no module, so it shares nothing with a
     * compile, and each {@link #read()} reads a module of the caller's own.
     *
     * @param bytes  the bytes of the module's file, which the record copies
     */
    public record ModuleFile(byte[] bytes) {
        public ModuleFile {
            requireNonNull(bytes, "bytes");
            bytes = Arrays.copyOf(bytes, bytes.length);
        }

        /**
         * @return a copy of the bytes of the module's file
         */
        @Override
        public byte[] bytes() {
            return Arrays.copyOf(bytes, bytes.length);
        }

        /**
         * Write the bytes into a file, which is created or replaced.
         *
         * @param file  the file to write
         *
         * @throws IOException if the file cannot be written
         */
        public void writeTo(Path file) throws IOException {
            Files.write(file, bytes);
        }

        /**
         * Read a module from the bytes: a new one each time, which is the caller's own and shares
         * nothing with the call or with another read.
         *
         * @return the module
         *
         * @throws IOException if the bytes cannot be read as a module's file
         */
        public ModuleStructure read() throws IOException {
            return new FileStructure(new ByteArrayInputStream(bytes)).getModule();
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof ModuleFile that && Arrays.equals(bytes, that.bytes);
        }

        @Override
        public int hashCode() {
            return Hash.of(bytes);
        }

        @Override
        public String toString() {
            return "ModuleFile[" + bytes.length + " bytes]";
        }
    }

    /**
     * How {@link #write} names the modules' files, as the command line does.
     */
    public enum Naming {
        /**
         * After the module's source file, such as {@code runnerClient.xtc} for
         * {@code runner_client.xtclang.org}: the command line's default.
         */
        SOURCE_FILE,
        /**
         * After the module's qualified name, such as {@code runner_client.xtclang.org.xtc}, as
         * {@code --qualify} does.
         */
        QUALIFIED
    }

    /**
     * How a module of the set ended.
     */
    public enum Status {
        /**
         * It compiled, and its file is in its outcome.
         */
        COMPILED,
        /**
         * A module that the host compiled earlier took its place, read from the bytes of its file
         * that the host gave ({@link ModuleSet.Plan#reuse}).
         */
        REUSED,
        /**
         * Its sources did not load, another module of the set has its name, it imports a module
         * that it may not see, the bytes given to reuse did not read as it, its group did not
         * compile, or what it compiled to could not be read back; its listener heard why.
         */
        FAILED,
        /**
         * It was not compiled: the host said so ({@link ModuleSet.Plan#SKIP}), or a module of the set
         * that it imports or compiles with did not compile.
         */
        SKIPPED,
        /**
         * The host cancelled the call ({@link ModuleSet.Planner#cancelled()}) before its group
         * compiled or while it did, and it heard no error of its own; it heard nothing more of the
         * call.
         */
        CANCELLED;

        /**
         * @return true if a module came out of it, whose file its outcome holds
         */
        public boolean hasModule() {
            return this == COMPILED || this == REUSED;
        }
    }

    /**
     * The outcome of one module of the set.
     *
     * <p>A module that compiled or was reused has its file, the bytes that the command line would
     * write for it, and not a module: a module that the call read back is shared, by the copies
     * that a compile makes of a module it links against, with every compile that links against
     * it, through objects that are not safe for concurrent use, and a run writes the module it is
     * given, which renumbers its constants. So a host that compiles against the module, or runs
     * it, reads a module of its own with {@link ModuleFile#read()}, for each use.
     *
     * @param sourceModule        the module as the set holds it
     * @param name                the module's name, as it compiled or as its source declares it
     *                            when it did not load; null if its source declares none
     * @param source              the name of the module's source file, or of its file
     *                            specification when it has none
     * @param sourceFile          the name of the module's source file, after which
     *                            {@link #fileName} names its file; null when it has none
     * @param status              how it ended
     * @param file                the module's file: the bytes it compiled to, stamped as the options
     *                            say, or when reused, the bytes that the host gave, or with a
     *                            version in the options, those stamped with it; null when it has
     *                            none
     * @param group               the modules that compiled together with it, itself included, in
     *                            the set's order, each by its name, or by its source if it has none
     * @param failedDependencies  the modules of the set whose failure kept it from compiling, in name
     *                            order
     */
    public record Outcome(@NotNull ModuleSet.SourceModule sourceModule, @Nullable String name, @NotNull String source,
                          @Nullable String sourceFile, @NotNull Status status, @Nullable ModuleFile file,
                          @NotNull List<String> group, @NotNull Set<String> failedDependencies) {
        public Outcome {
            requireNonNull(sourceModule, "sourceModule");
            requireNonNull(source, "source");
            requireNonNull(status, "status");
            if (status.hasModule() != (file != null)) {
                throw new IllegalArgumentException("A " + status + " outcome " +
                        (file == null ? "needs" : "has no") + " file: " + source);
            }
            if (status.hasModule() && name == null) {
                throw new IllegalArgumentException("A " + status + " outcome needs a name: " + source);
            }
            group              = List.copyOf(group);
            failedDependencies = Collections.unmodifiableSortedSet(new TreeSet<>(failedDependencies));
        }

        /**
         * The name of the module's file, as the command line names it: after its source file,
         * such as {@code runnerClient.xtc} for {@code runner_client.xtclang.org}, or with
         * {@link Naming#QUALIFIED}, after the module's qualified name; a module whose sources are
         * not in a file takes the part of its name before the first dot, and one without a name
         * its source's.
         *
         * @param naming  how to name it
         *
         * @return the file name
         */
        public String fileName(Naming naming) {
            if (naming == Naming.QUALIFIED && name != null) {
                return name + ".xtc";
            }
            if (sourceFile != null && sourceFile.endsWith(".x")) {
                return sourceFile.substring(0, sourceFile.length() - 2) + ".xtc";
            }
            String base = name == null ? source : name;
            int dot = base.indexOf('.');
            return (dot < 0 ? base : base.substring(0, dot)) + ".xtc";
        }
    }

    /**
     * @return each module's outcome, in build order: each after the modules it imports
     */
    public List<Outcome> outcomes() {
        return outcomes;
    }

    /**
     * @param name  a module's name
     *
     * @return that module's outcome, if the set has a module of that name, as it compiled or as its
     *         source declares it
     */
    public Optional<Outcome> outcome(String name) {
        return outcomes.stream().filter(outcome -> name.equals(outcome.name())).findFirst();
    }

    /**
     * @return true if every module compiled or was reused
     */
    public boolean succeeded() {
        return outcomes.stream().allMatch(outcome -> outcome.status().hasModule());
    }

    /**
     * Write the file of each module that compiled or was reused into a directory, named as
     * {@link Outcome#fileName} says: exactly the bytes of its outcome's {@link ModuleFile}, so no
     * module is written again. A module that has no file writes nothing, and the file of its name
     * that the directory holds from before, if any, is deleted, so that no earlier module is taken
     * for it. Two modules that the naming gives one name, as two source files of one name in two
     * directories have with {@link Naming#SOURCE_FILE}, write nothing at all if either has a file,
     * as one would replace or delete the other's.
     *
     * <p>After checking the names, remove stale outputs first. Stage all successful files in
     * the output directory before replacing any of them. A staging failure leaves earlier
     * successful outputs intact. Replacement is atomic per file where supported. If a move
     * fails, files already moved stay in place.
     *
     * @param dir     the directory, which is created if it does not exist
     * @param naming  how to name the files
     *
     * @return the files written, in build order
     *
     * @throws IOException if a file cannot be written or deleted, or two modules that the naming
     *                     gives one name would both write or delete it
     */
    public List<File> write(File dir, Naming naming) throws IOException {
        return write(dir, naming, null);
    }

    /**
     * As {@link #write(File, Naming)}, with a cancellation check after staging and before changing
     * any output. When cancelled, discard the staged files and return an empty list. Once publication
     * starts it runs to completion, with atomic replacement per file where supported.
     *
     * @param cancelled  the cancellation check, or null to remove stale files before staging
     */
    public List<File> write(File dir, Naming naming, @Nullable BooleanSupplier cancelled)
            throws IOException {
        var named = new HashMap<String, Outcome>();
        for (Outcome outcome : outcomes) {
            String name = outcome.fileName(naming);
            // two names that differ only in case, or in how Unicode composes a letter, are one
            // file where the file system ignores that, as macOS's and Windows' ignore case by
            // default and macOS's composition too, so they are refused on every file system
            Outcome other = named.putIfAbsent(folded(name), outcome);
            if (other != null && (other.file() != null || outcome.file() != null)) {
                String otherName = other.fileName(naming);
                throw new FileSystemException(new File(dir, name).getPath(),
                        otherName.equals(name) ? null : new File(dir, otherName).getPath(),
                        "the modules " + known(other) + " and " + known(outcome) + " are both named so");
            }
        }
        Path directory = Files.createDirectories(dir.toPath());
        var written = new ArrayList<File>();
        if (cancelled == null) {
            deleteStale(directory, naming);
        }
        try (var staging = new Staging(directory)) {
            for (Outcome outcome : outcomes) {
                if (outcome.file() != null) {
                    File file = new File(dir, outcome.fileName(naming));
                    staging.write(file.toPath(), outcome.file());
                    written.add(file);
                }
            }
            if (cancelled != null) {
                if (cancelled.getAsBoolean()) {
                    return List.of();
                }
                deleteStale(directory, naming);
            }
            staging.publish();
        }
        return List.copyOf(written);
    }

    private void deleteStale(Path directory, Naming naming) throws IOException {
        for (Outcome outcome : outcomes) {
            if (outcome.file() == null) {
                Files.deleteIfExists(directory.resolve(outcome.fileName(naming)));
            }
        }
    }

    /**
     * The files of one write, staged on the target file system and removed on failure.
     */
    private static final class Staging implements AutoCloseable {
        private final Path directory;
        private final List<Path> targets = new ArrayList<>();

        Staging(Path dir) throws IOException {
            directory = Files.createTempDirectory(dir, ".xtc-");
        }

        void write(Path target, ModuleFile file) throws IOException {
            if (Files.isDirectory(target)) {
                throw new FileSystemException(target.toString(), null, "Output is a directory");
            }
            Path staged = Files.createFile(directory.resolve(target.getFileName()));
            targets.add(target);
            file.writeTo(staged);
        }

        void publish() throws IOException {
            for (Path target : targets) {
                Path staged = directory.resolve(target.getFileName());
                try {
                    Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException _) {
                    Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }

        @Override
        public void close() throws IOException {
            for (Path target : targets) {
                Files.deleteIfExists(directory.resolve(target.getFileName()));
            }
            Files.delete(directory);
        }
    }

    /**
     * @return the name without what a file system may ignore: its case, through upper case, as
     *         "\u00DF" is "SS" there, and from lower case, as "\u1E9E" is "\u00DF" only there; and
     *         how its letters are composed
     */
    private static String folded(String name) {
        String composed = Normalizer.normalize(name, Normalizer.Form.NFC);
        return Normalizer.normalize(
                composed.toLowerCase(Locale.ROOT).toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
    }

    /**
     * @return the module's name, or its source's if it has none
     */
    private static String known(Outcome outcome) {
        return outcome.name() == null ? outcome.source() : outcome.name();
    }
}
