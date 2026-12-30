package org.xtclang.plugin.runtime;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.gradle.api.logging.Logger;

/**
 * Private copies by content, under a directory of the Gradle user home: the javatools jars that a compile-only runtime
 * loads, and the core modules that its module compilers read. A copy is made once for its content, in a temporary
 * directory that is checked, marked complete last, and then moved into place, and never written again, so nothing that
 * a build does to the files it was copied from, such as a project that extracts another XDK, or a clean, which on
 * Windows could not delete a jar that a loader holds open, reaches a runtime. A copy without its completeness marker is
 * made again.
 *
 * <p>How many copies stay: when a copy is made, its kind keeps its {@link Kind#mostRecent()} most recently used
 * copies, and none unused for {@link #UNUSED}; it removes the others, except those held, by moving each to a temporary
 * name first, so that no copy is ever seen half removed. A copy is held while a class loader or a module compiler
 * reads it ({@link Hold}): its holder, a process and this class's loader, keeps a shared file lock on a marker file
 * under {@code held/<kind>/<key>/}. The system releases the lock when the holder's process ends, however it ends, so
 * a marker that can be locked exclusively holds nothing, whatever the pids, clocks or pid namespaces of the processes
 * that share the Gradle user home. Only a marker of this process, named by its pid and its JVM's start time, is taken
 * as held without a lock, as one of its class loaders may hold it. Copies are made and removed under the store's lock.
 */
public final class ContentStore {

    /**
     * How long a copy stays without use, whatever its kind's bound.
     */
    static final Duration UNUSED = Duration.ofDays(7);

    /**
     * The javatools jars of compile-only runtimes, about 18 MB each, and new with every javatools build: 3 keep the
     * current one and the two before it.
     */
    public static final Kind JAVATOOLS = new Kind("javatools", 3);

    /**
     * The core modules of module compilers, 1 to 4 MB each: the XDK's own build has two cores, a project of an
     * extracted XDK one, so 6 keep a few of each.
     */
    public static final Kind CORES = new Kind("cores", 6);

    static final String COMPLETE = ".complete";
    private static final String HELD = "held";
    private static final String LOCK = ".lock";
    private static final String TEMPORARY = ".tmp-";
    // this process, by its pid and its JVM's start time: a later process with the same pid, as a container's daemon
    // often has, is another one, and the markers it left are not this process's
    static final String PROCESS = ProcessHandle.current().pid() + "-" +
        ManagementFactory.getRuntimeMXBean().getStartTime();
    // this process and this class's loader: two plugin class loaders of one daemon hold apart
    private static final String HOLDER = PROCESS + '-' + UUID.randomUUID();
    // the holds of this class's loader, by marker: one channel and lock per marker, as a JVM may lock a file once
    private static final Map<Path, Marker> HOLDS = new HashMap<>();

    private final Path root;
    private final Logger logger;

    /**
     * A kind of copy, a directory of its own under the root.
     *
     * @param name       the directory's name
     * @param mostRecent how many of the most recently used copies stay when a copy is made, besides those held
     */
    public record Kind(String name, int mostRecent) {
    }

    /**
     * Writes a copy's files into a directory.
     */
    @FunctionalInterface
    public interface Writer {
        void write(Path dir) throws IOException;
    }

    /**
     * Gives the content key of a directory's files, which must be the copy's key.
     */
    @FunctionalInterface
    public interface Checker {
        String key(Path dir) throws IOException;
    }

    @FunctionalInterface
    private interface Locked<T> {
        T run() throws IOException;
    }

    // a marker that this class's loader holds: how many holds, and the channel and lock that hold it
    private static final class Marker {
        private final FileChannel channel;
        private final FileLock lock;
        private int holds;

        private Marker(final FileChannel channel, final FileLock lock) {
            this.channel = channel;
            this.lock = lock;
        }

        private void close(final Logger logger) {
            try (channel) {
                if (lock != null) {
                    lock.release();
                }
            } catch (final IOException e) {
                // the channel is closed regardless, which releases the lock
                logger.debug("[plugin] [EMBEDDED] Cannot release the lock of a private copy by itself", e);
            }
        }
    }

    /**
     * A hold on a copy, which keeps it from being removed until it is closed.
     */
    public static final class Hold implements AutoCloseable {
        private static final Hold NONE = new Hold(null, null, null);

        private final Path dir;
        private final Path marker;
        private final Logger logger;
        private final AtomicBoolean closed = new AtomicBoolean();

        private Hold(final Path dir, final Path marker, final Logger logger) {
            this.dir = dir;
            this.marker = marker;
            this.logger = logger;
        }

        /**
         * @return a hold on nothing, for what has no copy
         */
        public static Hold none() {
            return NONE;
        }

        /**
         * @return the copy's directory; null for {@link #none()}
         */
        public Path dir() {
            return dir;
        }

        /**
         * @return another hold on the same copy, for a holder that outlives this one
         * @throws IllegalStateException if this hold is closed
         */
        public Hold retain() {
            if (marker == null) {
                return NONE;
            }
            synchronized (HOLDS) {
                if (closed.get()) {
                    throw new IllegalStateException("The hold on " + dir + " is closed");
                }
                HOLDS.get(marker).holds++;
            }
            return new Hold(dir, marker, logger);
        }

        @Override
        public void close() {
            if (marker != null && closed.compareAndSet(false, true)) {
                release(marker, logger);
            }
        }
    }

    /**
     * @param root   the directory of the copies
     * @param logger the logger of the task that makes or holds copies; its holds log to it until they are closed
     */
    public ContentStore(final Path root, final Logger logger) {
        this.root = root;
        this.logger = logger;
    }

    /**
     * Holds the copy of the given content, making it if there is no complete one, and if it made one, removes the
     * copies of its kind that are neither among the most recently used nor held.
     *
     * @param kind    what is copied
     * @param key     the content's key
     * @param writer  writes the files of the copy
     * @param checker gives the key of a copy's files, which must equal the content's key
     * @return the hold, which the caller closes when nothing reads the copy any more
     * @throws UncheckedIOException if the copy cannot be made, or its files are not the content's
     */
    public Hold hold(final Kind kind, final String key, final Writer writer, final Checker checker) {
        final Path dir = root.resolve(kind.name()).resolve(key);
        try {
            return locked(() -> {
                final boolean make = !Files.isRegularFile(dir.resolve(COMPLETE));
                if (make) {
                    // nothing that is not complete is used: a copy whose removal or making did not finish
                    remove(dir);
                    make(dir, key, writer, checker);
                    logger.info("[plugin] [EMBEDDED] Made the private copy {}", dir);
                } else {
                    logger.debug("[plugin] [EMBEDDED] Reusing the private copy {}", dir);
                }
                Files.setLastModifiedTime(dir, FileTime.from(Instant.now()));
                final Hold hold = acquire(dir, held(kind, key).resolve(HOLDER));
                if (make) {
                    try {
                        prune(kind);
                    } catch (final RuntimeException e) {
                        // a hold that is not handed out would keep its copy held for as long as this process runs
                        hold.close();
                        throw e;
                    }
                }
                return hold;
            });
        } catch (final IOException e) {
            throw new UncheckedIOException("Cannot make or hold the private copy " + dir, e);
        }
    }

    // a file lock orders processes, but not the threads of one JVM, where locking the file again fails: the lock path's
    // interned string is one monitor for the whole JVM, whichever class loader loaded this class
    private <T> T locked(final Locked<T> action) throws IOException {
        Files.createDirectories(root);
        final Path lock = root.resolve(LOCK).toAbsolutePath().normalize();
        synchronized (lock.toString().intern()) {
            try (var channel = FileChannel.open(lock, CREATE, WRITE); FileLock _ = channel.lock()) {
                return action.run();
            }
        }
    }

    private Path held(final Kind kind, final String key) {
        return root.resolve(HELD).resolve(kind.name()).resolve(key);
    }

    private static void make(final Path dir, final String key, final Writer writer, final Checker checker)
            throws IOException {
        Files.createDirectories(dir.getParent());
        final Path temporary = temporary(dir);
        Files.createDirectory(temporary);
        try {
            writer.write(temporary);
            final String copied = checker.key(temporary);
            if (!copied.equals(key)) {
                throw new IOException("Its files changed while they were copied: " + copied + " is not " + key);
            }
            // last: a copy that has it is complete
            Files.write(temporary.resolve(COMPLETE), new byte[0]);
            move(temporary, dir);
        } catch (final Throwable e) {
            // the copy's own failure is the one to report, not one of removing what it left
            try {
                deleteTree(temporary);
            } catch (final IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    // a hold's marker, made and locked if this loader holds it no more, or if it was deleted, as with the whole store
    private Hold acquire(final Path dir, final Path marker) throws IOException {
        synchronized (HOLDS) {
            Marker held = HOLDS.get(marker);
            if (held == null || !Files.exists(marker)) {
                Files.createDirectories(marker.getParent());
                final var channel = FileChannel.open(marker, CREATE, READ, WRITE);
                FileLock lock;
                try {
                    lock = channel.tryLock(0, Long.MAX_VALUE, true);
                } catch (final IOException | UnsupportedOperationException e) {
                    // a file system without locks: the marker holds anyway, as one that cannot be locked
                    logger.info("[plugin] [EMBEDDED] Cannot lock {}, so its copy is never removed", marker, e);
                    lock = null;
                }
                final var made = new Marker(channel, lock);
                if (held != null) {
                    made.holds = held.holds;
                    held.close(logger);
                }
                held = made;
                HOLDS.put(marker, held);
            }
            held.holds++;
        }
        return new Hold(dir, marker, logger);
    }

    private static void release(final Path marker, final Logger logger) {
        synchronized (HOLDS) {
            final Marker held = HOLDS.get(marker);
            if (held == null || --held.holds > 0) {
                return;
            }
            HOLDS.remove(marker);
            held.close(logger);
            try {
                Files.deleteIfExists(marker);
            } catch (final IOException e) {
                // a marker left behind, unlocked, holds nothing
                logger.debug("[plugin] [EMBEDDED] Cannot delete the marker {}", marker, e);
            }
        }
    }

    private record Copy(Path dir, Instant used) {
    }

    // under the lock, so no copy is being made: the kind's copies beyond its most recent, or unused for too long, that
    // nothing holds, and the leftovers of copies that a process that ended did not finish making or removing
    // best effort, each on its own: what cannot be removed now, such as a copy that another process on Windows has
    // open, is removed when the next copy is made
    private void prune(final Kind kind) {
        final Instant expired = Instant.now().minus(UNUSED);
        final List<Copy> copies = new ArrayList<>();
        try (Stream<Path> paths = Files.list(root.resolve(kind.name()))) {
            for (final Path path : paths.toList()) {
                if (path.getFileName().toString().contains(TEMPORARY)) {
                    tryTo(() -> deleteTree(path));
                } else {
                    copies.add(new Copy(path, Files.getLastModifiedTime(path).toInstant()));
                }
            }
        } catch (final IOException | UncheckedIOException e) {
            logger.info("[plugin] [EMBEDDED] Cannot list the copies in {}, so no old one is removed", root, e);
            return;
        }
        copies.sort(Comparator.comparing(Copy::used).reversed());
        IntStream.range(0, copies.size())
            .filter(i -> i >= kind.mostRecent() || copies.get(i).used().isBefore(expired))
            .mapToObj(i -> copies.get(i).dir())
            .forEach(dir -> tryTo(() -> {
                final Path markers = held(kind, dir.getFileName().toString());
                if (!isHeld(markers)) {
                    remove(dir);
                    deleteTree(markers);
                    logger.info("[plugin] [EMBEDDED] Removed the old private copy {}", dir);
                } else {
                    logger.debug("[plugin] [EMBEDDED] Kept the old private copy {}, which is in use", dir);
                }
            }));
    }

    @FunctionalInterface
    private interface Removal {
        void run() throws IOException;
    }

    private void tryTo(final Removal removal) {
        try {
            removal.run();
        } catch (final IOException | UncheckedIOException e) {
            // left for the next copy made
            logger.info("[plugin] [EMBEDDED] An old copy cannot be removed now", e);
        }
    }

    // moved away whole first, so that its name never shows it half deleted, then deleted
    private static void remove(final Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        final Path away = temporary(dir);
        move(dir, away);
        deleteTree(away);
    }

    private static Path temporary(final Path dir) {
        return dir.resolveSibling(dir.getFileName() + TEMPORARY + UUID.randomUUID());
    }

    private static void move(final Path from, final Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (final AtomicMoveNotSupportedException _) {
            Files.move(from, to);
        }
    }

    // whether a live holder holds the copy; the markers of holders that ended are removed
    private static boolean isHeld(final Path markers) throws IOException {
        if (!Files.isDirectory(markers)) {
            return false;
        }
        boolean held = false;
        try (Stream<Path> files = Files.list(markers)) {
            for (final Path marker : files.toList()) {
                if (isLocked(marker)) {
                    held = true;
                } else {
                    Files.deleteIfExists(marker);
                }
            }
        }
        return held;
    }

    /**
     * Tells whether a holder holds a marker: whether another process has it locked. A marker of this process, by its
     * pid and start time, which one of its class loaders may hold, is held, and never opened here: closing a channel to
     * a file releases every lock that the process has on it. One of an earlier process with the same pid is locked as
     * any other's is. A marker that cannot be locked, as on a file system without locks, is held.
     *
     * @param marker the marker
     * @return true if it holds its copy
     */
    static boolean isLocked(final Path marker) {
        if (marker.getFileName().toString().startsWith(PROCESS + '-')) {
            return true;
        }
        try (var channel = FileChannel.open(marker, WRITE)) {
            final FileLock lock = channel.tryLock(0, Long.MAX_VALUE, false);
            if (lock == null) {
                return true;
            }
            lock.release();
            return false;
        } catch (final NoSuchFileException _) {
            return false;
        } catch (final IOException | OverlappingFileLockException | UnsupportedOperationException _) {
            return true;
        }
    }

    private static void deleteTree(final Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
