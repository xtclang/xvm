package org.xtclang.plugin.runtime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import org.jetbrains.annotations.Nullable;

/**
 * The private copies of the files that the EMBEDDED compiles of one build, or of one compiler process, keep open or read
 * again: the javatools jars that a runtime loads, the core modules that its module compilers read, and, for a
 * compiler process, the plugin itself. So nothing that a
 * build does to the files they were copied from, such as extracting another XDK, or a clean, which on Windows could not
 * delete a jar that a loader holds open, reaches a runtime.
 *
 * <p>A copy is made once for its content, in a temporary directory that is deleted when the build is done, or the process
 * has ended. If the daemon crashes, the copies of its own compiles stay in the system's temporary directory; a compiler
 * process deletes its own, except on Windows, which cannot delete the jars that it has open.
 */
public final class PrivateCopies {
    private static final String DIRECTORY_PREFIX = "xtc-embedded-";

    private final Map<String, Path> copies = new HashMap<>();
    private final @Nullable Path parent;
    private Path root;
    private boolean closed;

    /**
     * Makes copies in the system's temporary directory.
     */
    public PrivateCopies() {
        this(null);
    }

    /**
     * @param parent the directory to make the copies in; null for the system's temporary directory
     */
    public PrivateCopies(final @Nullable Path parent) {
        this.parent = parent;
    }

    /**
     * Writes a copy's files into a directory.
     */
    @FunctionalInterface
    public interface Writer {
        void write(Path dir) throws IOException;
    }

    /**
     * Gives the content key of a directory's files.
     */
    @FunctionalInterface
    public interface Checker {
        String key(Path dir) throws IOException;
    }

    /**
     * Returns the copy of the given content, making it if there is none yet, or if its files are not the content any more.
     *
     * @param key     the content's key
     * @param writer  writes the files of the copy
     * @param checker gives the key of the copy's files, which must equal the content's: a file that changes while it is
     *                copied would otherwise be taken for the content
     * @param logger  the log of the task that needs the copy
     * @return the copy's directory, which stays until {@link #close}
     * @throws UncheckedIOException if the copy cannot be made, or its files are not the content's
     */
    public Path copy(final String key, final Writer writer, final Checker checker, final CompileLog logger) {
        return copy(key, writer, checker, logger, () -> {});
    }

    /**
     * As {@link #copy(String, Writer, Checker, CompileLog)}, invalidating readers before repairing a damaged copy.
     */
    public synchronized Path copy(final String key, final Writer writer, final Checker checker, final CompileLog logger,
            final Runnable invalidate) {
        if (closed) {
            throw new IllegalStateException("The private copies are deleted");
        }
        final Path existing = copies.get(key);
        try {
            if (existing != null) {
                if (holds(existing, key, checker, logger)) {
                    logger.debug("[plugin] [EMBEDDED] Reusing the private copy {}", existing);
                } else {
                    // such as by a cleaner of the temporary directory; in the same place, where compilers read it
                    logger.info("[plugin] [EMBEDDED] The private copy {} was deleted or changed: making it again", existing);
                    invalidate.run();
                    deleteTree(existing, logger);
                    write(Files.createDirectories(existing), key, writer, checker, logger);
                }
                return existing;
            }
            if (root != null) {
                // which a cleaner of the temporary directory may have deleted
                Files.createDirectories(root);
            } else {
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                root = parent == null
                    ? Files.createTempDirectory(DIRECTORY_PREFIX)
                    : Files.createTempDirectory(parent, DIRECTORY_PREFIX);
            }
            // of its own for each attempt, so that nothing that a failed one left is taken for a copy
            final var dir = Files.createTempDirectory(root, "");
            write(dir, key, writer, checker, logger);
            copies.put(key, dir);
            logger.info("[plugin] [EMBEDDED] Made the private copy {}", dir);
            return dir;
        } catch (final IOException e) {
            throw new UncheckedIOException("Cannot make a private copy of the content " + key + ": " + why(e), e);
        }
    }

    // without the file, whose directory has another name each time, so that a build can say the same reason once
    private static String why(final IOException e) {
        if (e instanceof FileSystemException failure) {
            return e.getClass().getSimpleName() + (failure.getReason() == null ? "" : ": " + failure.getReason());
        }
        return e.toString();
    }

    private static void write(final Path dir, final String key, final Writer writer, final Checker checker,
            final CompileLog logger) throws IOException {
        try {
            writer.write(dir);
            final String copied = checker.key(dir);
            if (!key.equals(copied)) {
                throw new IOException("Its files changed while they were copied: " + copied + " is not " + key);
            }
        } catch (final IOException | RuntimeException | Error failure) {
            deleteTree(dir, logger);
            throw failure;
        }
    }

    private static boolean holds(final Path dir, final String key, final Checker checker, final CompileLog logger) {
        try {
            return checker.key(dir).equals(key);
        } catch (final IOException | RuntimeException e) {
            logger.info("[plugin] [EMBEDDED] Cannot read the private copy {}", dir, e);
            return false;
        }
    }

    /**
     * Deletes the copies, once nothing reads them any more. A file that cannot be deleted does not fail the build.
     *
     * @param logger the log that hears of the deletion
     */
    synchronized void close(final CompileLog logger) {
        closed = true;
        copies.clear();
        if (root != null) {
            delete(root, logger);
        }
    }

    /**
     * Deletes the copy of the given content, if there is one. Nothing may read it any more.
     *
     * @param key    the content's key
     * @param logger the log that hears of the deletion
     */
    public synchronized void remove(final String key, final CompileLog logger) {
        final Path copy = copies.remove(key);
        if (copy != null) {
            deleteTree(copy, logger);
        }
    }

    /**
     * Deletes a directory of private copies, if it is there. A file that cannot be deleted stays.
     *
     * @param root   the directory
     * @param logger the log that hears of the deletion
     * @throws IllegalArgumentException if its name is not one that this class gives
     */
    public static void delete(final Path root, final CompileLog logger) {
        if (!root.getFileName().toString().startsWith(DIRECTORY_PREFIX)) {
            throw new IllegalArgumentException("Not a directory of private copies: " + root);
        }
        deleteTree(root, logger);
    }

    private static void deleteTree(final Path root, final CompileLog logger) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
            logger.info("[plugin] [EMBEDDED] Deleted the private copies in {}", root);
        } catch (final IOException | UncheckedIOException e) {
            logger.info("[plugin] [EMBEDDED] Cannot delete the private copies in {}", root, e);
        }
    }

    /**
     * @return the directory of the copies; null if none was made
     */
    synchronized Path root() {
        return root;
    }
}
