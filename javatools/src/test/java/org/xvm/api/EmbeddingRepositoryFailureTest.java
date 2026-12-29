package org.xvm.api;

import java.io.IOException;

import java.lang.management.ManagementFactory;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.FileRepository;
import org.xvm.asm.ModuleRepository;

import org.xvm.compiler.BuildRepository;
import org.xvm.compiler.Parser;
import org.xvm.compiler.Source;

import org.xvm.testing.Await;

import org.xvm.util.Severity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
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
    void theXdkReportsToTheCallThatReadsIt() throws IOException, InterruptedException {
        // Set XDK_HOME in a child JVM so that the test shares no singleton with any other test.
        Files.move(broken, Files.createDirectory(directory.resolve("lib")).resolve("broken.xtc"));
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (ManagementFactory.getRuntimeMXBean().getInputArguments().contains("--enable-preview")) {
            command.add("--enable-preview");
        }
        command.addAll(List.of("-Dxtc.cache.directory=off", "-cp", System.getProperty("java.class.path"),
                Probe.class.getName()));
        Path output = directory.resolve("probe.out");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("XDK_HOME", directory.toString());
        Process process = builder.start();
        try {
            Await.waitFor(process, "the XDK listener probe");
            assertEquals(0, process.exitValue(), Files.readString(output));
        } finally {
            process.destroyForcibly();
        }
    }

    public static final class Probe {
        public static void main(String[] args) {
            var support = EmbeddingSupport.instance();
            var first   = new ErrorList();
            var second  = new ErrorList();
            var host    = new ErrorList();
            var prior   = support.setRepositoryListener(host);
            // The missing test module configures the XDK without opening any of its files.
            assertNull(support.runTests(new BuildRepository(), "Missing", Map.of(), null, first));
            assertTrue(support.isConfigured());
            var core = support.getConfiguredRepository();
            support.compileModule(new Source("module Test {}"), null, second);
            assertSame(core, support.getConfiguredRepository());
            assertFalse(first.hasError(ModuleRepository.UNREADABLE_MODULE), first.getErrors()::toString);
            assertTrue(second.hasError(ModuleRepository.UNREADABLE_MODULE), second.getErrors()::toString);
            assertFalse(host.hasErrors());
            assertSame(host, support.setRepositoryListener(prior));

            // Another instance discovers the file during a passive lookup after the call ends.
            var passive = new EmbeddingSupport();
            passive.setRepositoryListener(host);
            assertNull(passive.runTests(new BuildRepository(), "Missing", Map.of(), null, first));
            passive.footprint();
            assertTrue(host.hasError(ModuleRepository.UNREADABLE_MODULE), host.getErrors()::toString);
            assertFalse(first.hasError(ModuleRepository.UNREADABLE_MODULE), first.getErrors()::toString);
        }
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
