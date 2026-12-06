package org.xvm.api;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.FileRepository;
import org.xvm.asm.ModuleRepository;

import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that repository console reports remain separate from source diagnostics while embedding
 * hosts compile complete or incomplete source. Isolation prevents temporary console capture from
 * affecting other tests; the original stream is restored after each test.
 */
@Isolated
class EmbeddingRepositoryFailureTest {
    @TempDir
    Path directory;

    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private PrintStream original;
    private PrintStream captured;

    /**
     * A file of the repository that is not a compiled module.
     */
    private Path broken;

    @BeforeEach
    void writeBrokenModule() throws IOException {
        broken = Files.writeString(directory.resolve("broken.xtc"), "not a compiled module");
    }

    @BeforeEach
    void captureRepositoryOutput() {
        original = System.err;
        captured = new PrintStream(output, true, StandardCharsets.UTF_8);
        System.setErr(captured);
    }

    @AfterEach
    void restoreOutput() {
        System.setErr(original);
        captured.close();
    }

    @Test
    void incompleteSourcePreservesSeparateRepositoryReadReports() {
        var support = new EmbeddingSupport().configure(new FileRepository(broken.toFile(), true), null);
        var errors = new ErrorList();

        var result = support.analyzeIncomplete(new Source("module Test { void run() { console."), null, errors);

        assertNull(result.pool());
        assertTrue(errors.hasError(Parser.UNEXPECTED_EOF));
        assertReportedOnTheConsoleOnly(errors);
    }

    @Test
    void embeddingsStringCompileDoesNotAttributeAnUnreadableFileToAMissingModule() {
        var support = new EmbeddingSupport().configure(new FileRepository(broken.toFile(), true), null);
        var errors = new ErrorList();

        assertNull(support.compile("module Test {}", null, errors));
        assertTrue(errors.hasSeriousErrors());
        assertReportedOnTheConsoleOnly(errors);
    }

    /**
     * The repositories that read the broken file: one of the file itself, and one of the directory
     * that holds it.
     */
    enum Reader {
        FILE, DIRECTORY
    }

    @ParameterizedTest
    @EnumSource(Reader.class)
    void embeddingDoesNotAttributeAnUnreadableFileToAMissingModule(Reader reader) {
        ModuleRepository repository = switch (reader) {
            case FILE      -> new FileRepository(broken.toFile(), true);
            case DIRECTORY -> new DirRepository(directory.toFile(), true);
        };
        var support = new EmbeddingSupport().configure(repository, null);
        var errors = new ErrorList();

        var result = support.compileModule(new Source("module Test {}"), null, errors);

        assertFalse(result.succeeded());
        assertTrue(errors.hasSeriousErrors());
        assertReportedOnTheConsoleOnly(errors);
    }

    /**
     * Assert that the repository reported the broken file on the console, and that no diagnostic of the source
     * names it.
     */
    private void assertReportedOnTheConsoleOnly(ErrorList errors) {
        String console = output.toString(StandardCharsets.UTF_8);
        assertTrue(console.contains(broken.toString()), () -> "the console does not name " + broken + ": " + console);
        assertEquals(List.of(), errors.getErrors().stream()
                .filter(error -> error.getMessage().contains("broken.xtc")).toList());
    }
}
