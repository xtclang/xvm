package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The private copies: made once for their content, checked, marked complete, and removed when beyond their kind's
 * bound or unused, unless a live holder holds them. By counts and names, with the times that order copies set
 * explicitly, and a holder in another process that the test starts and ends.
 */
class ContentStoreTest {
    private static final Logger LOG = Logging.getLogger(ContentStoreTest.class);
    private static final ContentStore.Kind ONE = new ContentStore.Kind("test", 1);
    private static final ContentStore.Kind TWO = new ContentStore.Kind("test", 2);

    // holds a marker as another daemon would: a shared lock, until the process ends
    private static final String HOLDER = """
        import java.nio.channels.FileChannel;
        import java.nio.file.Files;
        import java.nio.file.Path;
        import java.nio.file.StandardOpenOption;

        public class MarkerHolder {
            public static void main(String[] args) throws Exception {
                Path marker = Path.of(args[0]);
                Files.createDirectories(marker.getParent());
                FileChannel channel = FileChannel.open(marker, StandardOpenOption.CREATE, StandardOpenOption.READ,
                    StandardOpenOption.WRITE);
                channel.lock(0, Long.MAX_VALUE, true);
                System.out.println("held");
                System.out.flush();
                System.in.read();
            }
        }
        """;

    @TempDir
    private Path dir;

    private int writes;

    @Test
    void aCopyIsMadeOnceForItsContent() throws IOException {
        final var store = new ContentStore(dir, LOG);
        try (ContentStore.Hold first = store.hold(TWO, "abc", this::write, copy -> "abc");
             ContentStore.Hold second = store.hold(TWO, "abc", this::write, copy -> "abc")) {
            assertEquals(first.dir(), second.dir());
            assertEquals(1, writes);
            assertEquals("abc", Files.readString(first.dir().resolve("module.xtc")));
            assertTrue(Files.isRegularFile(first.dir().resolve(ContentStore.COMPLETE)));
            assertEquals(List.of("abc"), names(dir.resolve("test")));
            // one marker for this class's loader, however many holds it has
            assertEquals(1, names(markers("abc")).size());
        }
        assertEquals(List.of(), names(markers("abc")));
    }

    @Test
    void aCopyWhoseFilesAreNotTheContentIsRefusedAndLeavesNothing() throws IOException {
        final var store = new ContentStore(dir, LOG);
        assertThrows(UncheckedIOException.class, () -> store.hold(TWO, "abc", this::write, copy -> "changed"));
        assertEquals(List.of(), names(dir.resolve("test")));
    }

    @Test
    void aCopyWithoutItsCompletenessMarkerIsMadeAgain() throws IOException {
        final var store = new ContentStore(dir, LOG);
        make(store, TWO, "a");
        Files.delete(dir.resolve("test/a").resolve(ContentStore.COMPLETE));
        Files.delete(dir.resolve("test/a/module.xtc"));
        try (ContentStore.Hold hold = store.hold(TWO, "a", this::write, copy -> "a")) {
            assertEquals(2, writes);
            assertEquals("a", Files.readString(hold.dir().resolve("module.xtc")));
        }
    }

    @Test
    void aCopyIsMovedAwayWholeBeforeItIsDeleted() throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        final var store = new ContentStore(dir, LOG);
        make(store, ONE, "a");
        // a file that cannot be deleted, after the module file in the order of deletion: a deletion that fails halfway
        final Path stuck = Files.createDirectories(dir.resolve("test/a/a-stuck"));
        Files.writeString(stuck.resolve("file"), "x");
        Files.setPosixFilePermissions(stuck, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assumeTrue(!Files.isWritable(stuck));
            age("a", Duration.ofHours(1));
            make(store, ONE, "b");
            // whatever the deletion left is not under the copy's name, so it is never taken for a copy
            assertFalse(Files.exists(dir.resolve("test/a")));
            try (ContentStore.Hold hold = store.hold(ONE, "a", this::write, copy -> "a")) {
                assertEquals("a", Files.readString(hold.dir().resolve("module.xtc")));
            }
        } finally {
            try (Stream<Path> left = Files.walk(dir)) {
                for (final Path path : left.filter(path -> path.getFileName().toString().equals("a-stuck")).toList()) {
                    Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
                }
            }
        }
    }

    @Test
    void makingACopyBeyondTheBoundRemovesTheLeastRecentlyUsed() throws IOException {
        final var store = new ContentStore(dir, LOG);
        make(store, TWO, "a");
        make(store, TWO, "b");
        age("a", Duration.ofHours(3));
        age("b", Duration.ofHours(2));
        // a, used again, is now the most recently used
        make(store, TWO, "a");
        make(store, TWO, "c");
        assertEquals(List.of("a", "c"), names(dir.resolve("test")));
        assertEquals(3, writes);
    }

    @Test
    void aHeldCopyIsNeverRemovedEvenBeyondTheBound() throws IOException {
        final var store = new ContentStore(dir, LOG);
        try (ContentStore.Hold a = store.hold(ONE, "a", this::write, copy -> "a")) {
            age("a", Duration.ofHours(2));
            make(store, ONE, "b");
            assertEquals(List.of("a", "b"), names(dir.resolve("test")));
            age("b", Duration.ofHours(1));
            make(store, ONE, "c");
            assertEquals(List.of("a", "c"), names(dir.resolve("test")));
            assertTrue(Files.isRegularFile(a.dir().resolve("module.xtc")));
        }
        // released: the next copy made removes it, and its markers
        age("c", Duration.ofMinutes(1));
        make(store, ONE, "d");
        assertEquals(List.of("d"), names(dir.resolve("test")));
        assertFalse(Files.exists(markers("a")));
    }

    // a bound only against a hang: a holder that neither locks nor ends would keep the read waiting
    @Test
    @Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aMarkerLockedByAnotherProcessHoldsItsCopyUntilThatProcessEnds() throws Exception {
        final var store = new ContentStore(dir, LOG);
        make(store, ONE, "a");
        age("a", Duration.ofHours(2));
        final Path source = Files.writeString(dir.resolve("MarkerHolder.java"), HOLDER);
        final Process holder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            source.toString(), markers("a").resolve("other-daemon").toString())
            .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            final var out = new BufferedReader(new InputStreamReader(holder.getInputStream(), StandardCharsets.UTF_8));
            assertEquals("held", out.readLine());
            make(store, ONE, "b");
            assertEquals(List.of("a", "b"), names(dir.resolve("test")));
        } finally {
            // as a daemon that crashed: the system releases its lock, whatever its pid and clock
            holder.destroyForcibly();
            holder.waitFor();
        }
        age("b", Duration.ofHours(1));
        make(store, ONE, "c");
        assertEquals(List.of("c"), names(dir.resolve("test")));
        assertFalse(Files.exists(markers("a")));
    }

    @Test
    void anUnlockedMarkerOfAnotherProcessHoldsNothing() throws IOException {
        final var store = new ContentStore(dir, LOG);
        make(store, ONE, "a");
        final Path marker = Files.write(Files.createDirectories(markers("a")).resolve("other-daemon"), new byte[0]);
        assertFalse(ContentStore.isLocked(marker));
        age("a", Duration.ofHours(1));
        make(store, ONE, "b");
        assertEquals(List.of("b"), names(dir.resolve("test")));
        assertFalse(Files.exists(marker));
    }

    @Test
    void aMarkerOfThisProcessIsHeldWithoutBeingOpened() throws IOException {
        final var store = new ContentStore(dir, LOG);
        make(store, ONE, "a");
        // as another class loader of this daemon holds one: opening it would release that loader's lock
        final Path marker = Files.write(Files.createDirectories(markers("a"))
            .resolve(ContentStore.PROCESS + "-other-loader"), new byte[0]);
        assertTrue(ContentStore.isLocked(marker));
        age("a", Duration.ofHours(1));
        make(store, ONE, "b");
        assertEquals(List.of("a", "b"), names(dir.resolve("test")));
    }

    @Test
    void anUnlockedMarkerOfAnEarlierProcessWithThisPidHoldsNothing() throws IOException {
        final var store = new ContentStore(dir, LOG);
        make(store, ONE, "a");
        // as a container's daemon that crashed left it, and the next daemon has its pid
        final Path marker = Files.write(Files.createDirectories(markers("a"))
            .resolve(ProcessHandle.current().pid() + "-0-other-loader"), new byte[0]);
        assertFalse(ContentStore.isLocked(marker));
        age("a", Duration.ofHours(1));
        make(store, ONE, "b");
        assertEquals(List.of("b"), names(dir.resolve("test")));
        assertFalse(Files.exists(marker));
    }

    @Test
    void aDeletedMarkerIsMadeAgainByTheNextHold() throws IOException {
        final var store = new ContentStore(dir, LOG);
        try (ContentStore.Hold _ = store.hold(TWO, "a", this::write, copy -> "a")) {
            assertEquals(1, names(markers("a")).size());
            // the whole store deleted while the copy is held, as by hand
            try (Stream<Path> paths = Files.walk(dir)) {
                for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
            try (ContentStore.Hold second = store.hold(TWO, "a", this::write, copy -> "a")) {
                assertEquals(1, names(markers("a")).size());
                assertEquals("a", Files.readString(second.dir().resolve("module.xtc")));
            }
            assertEquals(1, names(markers("a")).size());
        }
        assertEquals(List.of(), names(markers("a")));
    }

    @Test
    void aRetainedHoldOutlivesTheHoldItCameFrom() throws IOException {
        final var store = new ContentStore(dir, LOG);
        final ContentStore.Hold first = store.hold(TWO, "a", this::write, copy -> "a");
        final ContentStore.Hold second = first.retain();
        first.close();
        assertEquals(1, names(markers("a")).size());
        assertThrows(IllegalStateException.class, first::retain);
        second.close();
        assertEquals(List.of(), names(markers("a")));
    }

    @Test
    void makingACopyRemovesTheCopiesOfItsKindUnusedForAWeek() throws IOException {
        final var store = new ContentStore(dir, LOG);
        final var many = new ContentStore.Kind("test", 10);
        final var other = new ContentStore.Kind("other", 10);
        make(store, many, "old");
        make(store, many, "recent");
        make(store, other, "jar");
        age("old", ContentStore.UNUSED.plusDays(1));
        age("recent", ContentStore.UNUSED.minusDays(1));
        setUsed(dir.resolve("other/jar"), ContentStore.UNUSED.plusDays(1));

        make(store, many, "new");
        assertEquals(List.of("new", "recent"), names(dir.resolve("test")));
        // another kind's copies are removed when one of their own kind is made
        assertEquals(List.of("jar"), names(dir.resolve("other")));
    }

    private void make(final ContentStore store, final ContentStore.Kind kind, final String key) {
        store.hold(kind, key, this::write, copy -> key).close();
    }

    private void write(final Path copy) throws IOException {
        writes++;
        Files.writeString(copy.resolve("module.xtc"), copy.getFileName().toString().replaceAll("\\.tmp-.*", ""));
    }

    private void age(final String key, final Duration unused) throws IOException {
        setUsed(dir.resolve("test").resolve(key), unused);
    }

    private static void setUsed(final Path copy, final Duration unused) throws IOException {
        Files.setLastModifiedTime(copy, FileTime.from(Instant.now().minus(unused)));
    }

    private Path markers(final String key) {
        return dir.resolve("held/test").resolve(key);
    }

    private static List<String> names(final Path kind) throws IOException {
        if (!Files.isDirectory(kind)) {
            return List.of();
        }
        try (Stream<Path> copies = Files.list(kind)) {
            return copies.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }
}
