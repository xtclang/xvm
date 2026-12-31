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

import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The private copies of one build: made once for their content, checked, and deleted with the build.
 */
class PrivateCopiesTest {
    private static final Logger LOG = Logging.getLogger(PrivateCopiesTest.class);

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
