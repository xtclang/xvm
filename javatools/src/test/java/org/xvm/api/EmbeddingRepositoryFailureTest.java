package org.xvm.api;

import java.io.IOException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.FileRepository;
import org.xvm.asm.ModuleRepository;

import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;

import org.xvm.util.Severity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that a repository reports a module file it cannot read to its own ErrorListener, apart
 * from the diagnostics of the source that an embedding host compiles, complete or incomplete.
 */
class EmbeddingRepositoryFailureTest {
    @TempDir
    Path directory;

    /**
     * The repository's ErrorListener.
     */
    private final ErrorList repositoryErrors = new ErrorList();

    /**
     * A file of the repository that is not a compiled module.
     */
    private Path broken;

    @BeforeEach
    void writeBrokenModule() throws IOException {
        broken = Files.writeString(directory.resolve("broken.xtc"), "not a compiled module");
    }

    @Test
    void incompleteSourcePreservesSeparateRepositoryReadReports() {
        var support = new EmbeddingSupport().configure(new FileRepository(broken.toFile(), true, repositoryErrors), null);
        var errors = new ErrorList();

        var result = support.analyzeIncomplete(new Source("module Test { void run() { console."), null, errors);

        assertNull(result.pool());
        assertTrue(errors.hasError(Parser.UNEXPECTED_EOF));
        assertReportedByTheRepositoryOnly(errors);
    }

    @Test
    void moduleCompilerDoesNotAttributeAnUnreadableFileToAMissingModule() {
        var compiler = new ModuleCompiler(new FileRepository(broken.toFile(), true, repositoryErrors));
        var errors = new ErrorList();

        assertNull(compiler.compile("module Test {}", null, errors));
        assertTrue(errors.hasSeriousErrors());
        assertReportedByTheRepositoryOnly(errors);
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
            case FILE      -> new FileRepository(broken.toFile(), true, repositoryErrors);
            case DIRECTORY -> new DirRepository(directory.toFile(), true, repositoryErrors);
        };
        var support = new EmbeddingSupport().configure(repository, null);
        var errors = new ErrorList();

        var result = support.compileModule(new Source("module Test {}"), null, errors);

        assertFalse(result.succeeded());
        assertTrue(errors.hasSeriousErrors());
        assertReportedByTheRepositoryOnly(errors);
    }

    /**
     * Assert that the repository reported the broken file to its own ErrorListener, as a warning, and
     * that no diagnostic of the source names it.
     */
    private void assertReportedByTheRepositoryOnly(ErrorList errors) {
        var reports = repositoryErrors.getErrors();
        assertFalse(reports.isEmpty(), "the repository reports the file it cannot read");
        reports.forEach(report -> {
            assertEquals(ModuleRepository.UNREADABLE_MODULE, report.getCode(), report::toString);
            assertEquals(Severity.WARNING, report.getSeverity(), report::toString);
            assertTrue(report.getMessage().contains(broken.toString()), report::toString);
        });
        assertEquals(List.of(), errors.getErrors().stream()
                .filter(error -> error.getMessage().contains("broken.xtc")).toList());
    }
}
