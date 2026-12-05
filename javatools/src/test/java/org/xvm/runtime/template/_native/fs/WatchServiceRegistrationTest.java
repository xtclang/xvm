package org.xvm.runtime.template._native.fs;

import java.io.IOException;

import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystems;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.runtime.template._native.fs.xOSStorage.WatchServiceDaemon;
import org.xvm.runtime.template._native.fs.xOSStorage.WatchServiceDaemon.Registration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import static org.xvm.runtime.template._native.fs.xOSStorage.WatchServiceDaemon.MAX_REGISTER_ATTEMPTS;

/**
 * Tests for {@link WatchServiceDaemon#registerDirectory}, which registers a directory again when
 * the registration failed only because one of the directory's entries vanished.
 * <p>
 * On macOS the JDK's polling watch service reads every entry of a directory when it registers
 * it, and throws a {@link NoSuchFileException} naming any entry deleted in between. Before the
 * retry, the TestFiles module in manualTests watched a file in the temporary directory and died
 * with {@code IOException: /var/folders/.../T/junit-15907942425508050752} when a JUnit test in
 * the same build deleted its temporary directory. That race cannot be staged deterministically
 * against the JDK, so these tests script what each registration attempt throws instead.
 */
class WatchServiceRegistrationTest {

    @TempDir
    Path dir;

    private WatchService service;

    @BeforeEach
    void openService() throws IOException {
        service = FileSystems.getDefault().newWatchService();
    }

    @AfterEach
    void closeService() throws IOException {
        service.close();
    }

    @Test
    void registersAgainWhileEntriesVanish() throws IOException {
        var registration = new ScriptedRegistration(vanishedEntries(MAX_REGISTER_ATTEMPTS - 1));

        WatchKey key = WatchServiceDaemon.registerDirectory(dir, registration);

        assertEquals(dir, key.watchable());
        assertEquals(MAX_REGISTER_ATTEMPTS, registration.attempts());
    }

    @Test
    void failsWhenAnEntryVanishesOnEveryAttempt() {
        List<IOException> failures = vanishedEntries(MAX_REGISTER_ATTEMPTS);
        var registration = new ScriptedRegistration(failures);

        var thrown = assertThrows(NoSuchFileException.class,
                () -> WatchServiceDaemon.registerDirectory(dir, registration));

        assertSame(failures.getLast(), thrown);
        assertEquals(MAX_REGISTER_ATTEMPTS, registration.attempts());
    }

    @Test
    void failsAtOnceWhenTheDirectoryIsMissing() {
        assertFailsAtOnce(new NoSuchFileException(dir.toString()));
    }

    @Test
    void failsAtOnceWhenAFileBelowAnEntryIsMissing() {
        assertFailsAtOnce(new NoSuchFileException(dir.resolve("sub").resolve("file").toString()));
    }

    @Test
    void failsAtOnceWhenTheMissingFileIsNotNamed() {
        assertFailsAtOnce(new NoSuchFileException(null));
    }

    @Test
    void failsAtOnceOnAnyOtherException() {
        assertFailsAtOnce(new AccessDeniedException(dir.resolve("junit-0").toString()));
    }

    private void assertFailsAtOnce(IOException failure) {
        var registration = new ScriptedRegistration(List.of(failure));

        var thrown = assertThrows(IOException.class,
                () -> WatchServiceDaemon.registerDirectory(dir, registration));

        assertSame(failure, thrown);
        assertEquals(1, registration.attempts());
    }

    private List<IOException> vanishedEntries(int count) {
        return IntStream.range(0, count)
                .<IOException>mapToObj(i -> new NoSuchFileException(dir.resolve("junit-" + i).toString()))
                .toList();
    }

    /**
     * Throws the given failures on the first attempts, one per attempt, and registers the
     * directory for real on the attempt after them.
     */
    private final class ScriptedRegistration implements Registration {
        ScriptedRegistration(List<IOException> failures) {
            this.failures = List.copyOf(failures);
        }

        @Override
        public WatchKey register() throws IOException {
            int attempt = attempts++;
            if (attempt < failures.size()) {
                throw failures.get(attempt);
            }
            return dir.register(service, StandardWatchEventKinds.ENTRY_CREATE);
        }

        int attempts() {
            return attempts;
        }

        private final List<IOException> failures;
        private int attempts;
    }
}
