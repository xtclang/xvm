package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The private copies of one build: made once for their content, checked, and deleted with the build.
 */
class PrivateCopiesTest {
    private static final CompileLog LOG = (_, _, _) -> {};

    private final PrivateCopies copies = new PrivateCopies();
    private int writes;

    @AfterEach
    void close() {
        copies.close(LOG);
    }

    @Test
    void aCopyIsMadeOnceForItsContent() throws IOException {
        final Path a = copy("a");
        assertEquals(a, copy("a"));
        assertEquals(1, writes);
        assertNotEquals(a, copy("b"));
        assertEquals("a", Files.readString(a.resolve("file")));
    }

    @Test
    void aCopyWhoseFilesAreNotTheContentIsRefusedAndMadeAnew() throws IOException {
        assertThrows(UncheckedIOException.class, () -> copies.copy("a", dir -> write(dir, "changed"),
            PrivateCopiesTest::read, LOG));
        assertEquals("a", Files.readString(copy("a").resolve("file")));
        assertEquals(2, writes);
    }

    @Test
    void aCopyThatWasDeletedOrChangedIsMadeAgainInItsPlace() throws IOException {
        final Path a = copy("a");
        Files.delete(a.resolve("file"));
        assertEquals(a, copy("a"));
        Files.writeString(a.resolve("file"), "changed");
        assertEquals(a, copy("a"));
        assertEquals("a", Files.readString(a.resolve("file")));
        PrivateCopies.delete(copies.root(), LOG);
        assertEquals(a, copy("a"));
        assertEquals(4, writes);
    }

    @Test
    void otherContentIsCopiedAfterTheDirectoryWasDeleted(@TempDir final Path dir) throws IOException {
        copy("a");
        PrivateCopies.delete(copies.root(), LOG);
        assertEquals("b", Files.readString(copy("b").resolve("file")));

        final Path parent = dir.resolve("deleted");
        final var inParent = new PrivateCopies(parent);
        final Path c = inParent.copy("c", target -> write(target, "c"), PrivateCopiesTest::read, LOG);
        assertTrue(c.startsWith(parent));
        inParent.close(LOG);
    }

    @Test
    void aCopyThatCannotBeMadeSaysWhy() {
        final var thrown = assertThrows(UncheckedIOException.class, () -> copies.copy("a", _ -> {
            throw new IOException("No space left on device");
        }, PrivateCopiesTest::read, LOG));
        assertTrue(thrown.getMessage().contains("No space left on device"), thrown.getMessage());
    }

    @Test
    void theReasonThatACopyCannotBeMadeIsTheSameEachTime(@TempDir final Path dir) throws IOException {
        // a file where the directory should be
        final Path file = Files.writeString(dir.resolve("file"), "");
        final var reasons = Stream.of("first", "second").map(name -> assertThrows(UncheckedIOException.class,
            () -> new PrivateCopies(file.resolve(name)).copy("a", target -> write(target, "a"), PrivateCopiesTest::read,
                LOG)).getMessage()).distinct().toList();
        assertEquals(1, reasons.size(), reasons::toString);
        assertFalse(reasons.getFirst().contains(dir.toString()), reasons::toString);
    }

    @Test
    void closingDeletesEveryCopyAndMakesNoMore() {
        copy("a");
        copy("b");
        final Path root = copies.root();
        assertTrue(Files.isDirectory(root));
        copies.close(LOG);
        assertFalse(Files.exists(root));
        assertThrows(IllegalStateException.class, () -> copy("a"));
    }

    @Test
    void aRemovedCopyIsDeletedAndMadeAnew() {
        final Path a = copy("a");
        final Path b = copy("b");
        copies.remove("a", LOG);
        assertFalse(Files.exists(a));
        assertTrue(Files.exists(b));
        assertNotEquals(a, copy("a"));
    }

    @Test
    void noOtherDirectoryIsDeleted(@TempDir final Path dir) throws IOException {
        final Path file = Files.writeString(dir.resolve("file"), "");
        assertThrows(IllegalArgumentException.class, () -> PrivateCopies.delete(dir, LOG));
        assertTrue(Files.exists(file));
    }

    @Test
    void aBuildThatCopiesNothingMakesNoDirectory() {
        assertNull(copies.root());
    }

    private Path copy(final String key) {
        return copies.copy(key, dir -> write(dir, key), PrivateCopiesTest::read, LOG);
    }

    private void write(final Path dir, final String content) throws IOException {
        writes++;
        Files.writeString(dir.resolve("file"), content);
    }

    private static String read(final Path dir) throws IOException {
        return Files.readString(dir.resolve("file"));
    }
}
