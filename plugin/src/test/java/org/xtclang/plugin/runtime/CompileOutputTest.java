package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.gradle.api.GradleException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xtclang.plugin.runtime.CompileLog.Level;
import org.xtclang.plugin.runtime.EmbeddedCompileRequest.Printing;

/**
 * A compile's errors are not lost with the file that they should go to.
 */
class CompileOutputTest {
    @TempDir
    Path directory;

    @Test
    void aFileThatCannotBeWrittenFailsBeforeTheCompile() {
        // a directory has its name
        final var printing = new Printing(false, false, directory.toFile(), null);
        assertThrows(GradleException.class, () -> new CompileOutput(printing, (_, _, _) -> {}));
    }

    @Test
    void whatTheCompilerPrintsToStandardErrorGoesToItsFileOrTheLog() throws IOException {
        final Path out = directory.resolve("out.log");
        final Path err = directory.resolve("err.log");
        final var logged = new ArrayList<String>();
        for (final Path file : Arrays.asList(err, null)) {
            try (var output = new CompileOutput(new Printing(false, false, out.toFile(), file == null ? null : file.toFile()),
                    (level, message, _) -> logged.add(level + " " + message))) {
                output.log(Level.STDERR, "raw", null);
                output.log(Level.ERROR, "wrong", null);
            }
            assertEquals(List.of("Error: wrong"), Files.readAllLines(out));
        }
        assertEquals(List.of("raw"), Files.readAllLines(err));
        assertEquals(List.of("STDERR raw"), logged);
    }

    @Test
    void whatCannotBeWrittenAfterTheCompileIsLogged() throws IOException {
        final Path file = directory.resolve("out.log");
        final var logged = new ArrayList<String>();
        try (var output = new CompileOutput(new Printing(false, false, file.toFile(), null),
                (level, message, _) -> logged.add(level + " " + message))) {
            output.log(Level.ERROR, "wrong", null);
            Files.delete(file);
            Files.createDirectory(file);
        }
        assertEquals("ERROR wrong", logged.getFirst());
        assertTrue(logged.getLast().startsWith("WARN ") && logged.getLast().contains(file.toString()), logged::toString);
    }
}
