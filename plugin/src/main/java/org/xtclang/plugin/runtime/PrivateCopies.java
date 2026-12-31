package org.xtclang.plugin.runtime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import org.gradle.api.logging.Logger;

/**
 * One build's private copies of the files that its EMBEDDED compiles keep open or read again: the javatools jars that a
 * compile-only runtime loads, and the core modules that its module compilers read. So nothing that the build does to
 * the files they were copied from, such as extracting another XDK, or a clean, which on Windows could not delete a jar
 * that a loader holds open, reaches a runtime. A copy is made once for its content, in a temporary directory that is
 * deleted when the build is done; one of a daemon that crashed stays in the system's temporary directory.
 */
public final class PrivateCopies {
    private static final String DIRECTORY_PREFIX = "xtc-embedded-";

    private final Map<String, Path> copies = new HashMap<>();
    private Path root;
    private boolean closed;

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
     * Returns the copy of the given content, making it if this build has none.
     *
     * @param key     the content's key
     * @param writer  writes the files of the copy
     * @param checker gives the key of the copy's files, which must equal the content's: a file that changes while it is
     *                copied would otherwise be taken for the content
     * @param logger  the logger of the task that needs the copy
     * @return the copy's directory, which stays until {@link #close}
     * @throws UncheckedIOException if the copy cannot be made, or its files are not the content's
     */
    public synchronized Path copy(final String key, final Writer writer, final Checker checker, final Logger logger) {
        if (closed) {
            throw new IllegalStateException("The build's private copies are deleted");
        }
        final Path existing = copies.get(key);
        if (existing != null) {
            logger.debug("[plugin] [EMBEDDED] Reusing the private copy {}", existing);
            return existing;
        }
        try {
            if (root == null) {
                root = Files.createTempDirectory(DIRECTORY_PREFIX);
            }
            // of its own for each attempt, so that nothing that a failed one left is taken for a copy
            final Path dir = Files.createTempDirectory(root, "");
            writer.write(dir);
            final String copied = checker.key(dir);
            if (!copied.equals(key)) {
                throw new IOException("Its files changed while they were copied: " + copied + " is not " + key);
            }
            copies.put(key, dir);
            logger.info("[plugin] [EMBEDDED] Made the private copy {}", dir);
            return dir;
        } catch (final IOException e) {
            throw new UncheckedIOException("Cannot make a private copy of the content " + key, e);
        }
    }

    /**
     * Deletes the copies, once nothing reads them any more. A file that cannot be deleted does not fail the build.
     *
     * @param logger the logger that hears of the deletion
     */
    synchronized void close(final Logger logger) {
        closed = true;
        copies.clear();
        if (root == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
            logger.info("[plugin] [EMBEDDED] Deleted the build's private copies in {}", root);
        } catch (final IOException | UncheckedIOException e) {
            logger.info("[plugin] [EMBEDDED] Cannot delete the build's private copies in {}", root, e);
        }
    }

    /**
     * @return the directory of the copies; null if none was made
     */
    synchronized Path root() {
        return root;
    }
}
