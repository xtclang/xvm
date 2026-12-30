package org.xvm.api;

import java.io.IOException;

import java.lang.management.ManagementFactory;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import java.util.stream.Stream;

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

import org.xvm.tool.ModuleInfo;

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
        public static void main(String[] args) throws IOException {
            var support = EmbeddingSupport.instance();
            var first   = new ErrorList();
            var second  = new ErrorList();
            // The missing test module configures the XDK without opening any of its files.
            assertNull(support.runTests(new BuildRepository(), "Missing", Map.of(), null, first));
            assertTrue(support.isConfigured());
            var core = support.getConfiguredRepository();
            support.compileModule(new Source("module Test {}"), null, second);
            assertSame(core, support.getConfiguredRepository());
            assertFalse(first.hasError(ModuleRepository.UNREADABLE_MODULE), first.getErrors()::toString);
            assertTrue(second.hasError(ModuleRepository.UNREADABLE_MODULE), second.getErrors()::toString);

            // Another instance discovers the file during a passive lookup after the call ends.
            var passive = new EmbeddingSupport();
            var listing = new ErrorList();
            assertEquals(0, passive.footprint(null, listing).modules());
            assertFalse(passive.isConfigured());
            assertNull(passive.runTests(new BuildRepository(), "Missing", Map.of(), null, first));
            assertEquals(0, passive.footprint(null, listing).modules());
            assertTrue(listing.hasError(ModuleRepository.UNREADABLE_MODULE), listing.getErrors()::toString);
            assertFalse(first.hasError(ModuleRepository.UNREADABLE_MODULE), first.getErrors()::toString);

            // A set's modules have their own listeners, and no one of them is the call's.
            Path sources = Files.createDirectory(Path.of(System.getenv("XDK_HOME"), "sources"));
            assertEquals(List.of(1L, 1L), warningsOfASet(sources, ModuleSet.Options.DEFAULT));
            assertEquals(List.of(0L, 0L), warningsOfASet(sources,
                    ModuleSet.Options.DEFAULT.withWarnings(ModuleSet.Warnings.SUPPRESS)));
        }

        /**
         * @return how often each of two listeners of three modules hears of the unreadable file
         */
        private static List<Long> warningsOfASet(Path sources, ModuleSet.Options options) throws IOException {
            var one     = new ErrorList();
            var two     = new ErrorList();
            var modules = List.of(module(sources, "A", one), module(sources, "B", two), module(sources, "C", two));
            new EmbeddingSupport().compileModuleSet(new ModuleSet(modules, null, options));
            return Stream.of(one, two)
                    .map(errs -> errs.getErrors().stream()
                            .filter(err -> err.getCode().equals(ModuleRepository.UNREADABLE_MODULE))
                            .count())
                    .toList();
        }

        private static ModuleSet.SourceModule module(Path sources, String name, ErrorList errs) throws IOException {
            Path source = Files.writeString(sources.resolve(name + ".x"), "module " + name + " {}");
            return new ModuleSet.SourceModule(() -> new ModuleInfo(source.toFile(), false), errs);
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
