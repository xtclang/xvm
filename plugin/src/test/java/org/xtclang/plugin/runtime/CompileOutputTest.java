package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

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
