package org.xvm.api;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import java.net.URISyntaxException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.time.Instant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.api.EmbeddingSupport.Compilation;
import org.xvm.api.SourceSet.Member;
import org.xvm.api.SourceSet.Plan;
import org.xvm.api.SourceSetBuild.Outcome;
import org.xvm.api.SourceSetBuild.Status;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.FileStructure;
import org.xvm.asm.Version;

import org.xvm.tool.ModuleInfo;

import org.xvm.util.Severity;

/**
 * {@link EmbeddingSupport#compileSourceSet} does what the command-line compiler does for the
 * modules it is given: it orders them by their imports, compiles modules that import each other
 * together, finds their resources, stamps the version and the time, names their files, makes
 * warnings errors or hides them, and gives each module its own errors. Unlike the command line, a
 * failed module does not keep the modules that do not need it from compiling.
 */
class SourceSetTest {
    private static final String LIBRARY = """
            module Library {
                String describe(Int n) = n > 0 ? "positive" : "other";
            }
            """;

    private static final String IMPORTER = """
            module Importer {
                package library import Library;

                String run() = library.describe(1);
            }
            """;

    @TempDir
    Path work;

    private EmbeddingSupport support;

    /**
     * The number of the next module's source directory.
     */
    private int sources;

    @BeforeEach
    void configure() throws URISyntaxException {
        var modules = SourceSetTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
        support = new EmbeddingSupport(new DirRepository(new File(modules.toURI()), true));
    }

    @Test
    void aModuleCompilesAfterTheModuleItImportsWhateverTheOrderGiven() throws IOException {
        var errs  = new HashMap<String, ErrorList>();
        var build = support.compileSourceSet(new SourceSet(List.of(
                member("Importer", IMPORTER, errs), member("Library", LIBRARY, errs))));

        assertTrue(build.succeeded(), errs::toString);
        assertEquals(List.of("Library", "Importer"), names(build));
        assertEquals(List.of("Importer"), build.outcome("Importer").orElseThrow().group());
        // the importer linked against the library the set compiled, which the core repository lacks
        var importer = build.outcome("Importer").orElseThrow().module();
        assertTrue(importer.getFileStructure().moduleIds().stream().anyMatch(id -> id.getName().equals("Library")));
    }

    @Test
    void modulesThatImportEachOtherCompileTogether() throws IOException {
        var errs  = new HashMap<String, ErrorList>();
        var build = support.compileSourceSet(new SourceSet(List.of(
                member("Ping", """
                        module Ping {
                            package pong import Pong;

                            Int ping(Int n) = n <= 0 ? 0 : pong.pong(n - 1);
                        }
                        """, errs),
                member("Pong", """
                        module Pong {
                            package ping import Ping;

                            Int pong(Int n) = n <= 0 ? 1 : ping.ping(n - 1);
                        }
                        """, errs),
                member("Library", LIBRARY, errs))));

        assertTrue(build.succeeded(), errs::toString);
        assertEquals(List.of("Ping", "Pong", "Library"), names(build));
        assertEquals(List.of("Ping", "Pong"), build.outcome("Ping").orElseThrow().group());
        assertEquals(List.of("Ping", "Pong"), build.outcome("Pong").orElseThrow().group());
        assertEquals(List.of("Library"), build.outcome("Library").orElseThrow().group());
    }

    @Test
    void eachModuleHearsItsOwnErrorsAndOnlyItsImportersAreSkipped() throws IOException {
        var errs  = new HashMap<String, ErrorList>();
        var build = support.compileSourceSet(new SourceSet(List.of(
                member("Library", LIBRARY.replace("\"positive\"", "missing()"), errs),
                member("Importer", IMPORTER, errs),
                member("Other", "module Other { Int run() = 4; }\n", errs))));

        assertFalse(build.succeeded());
        var library  = build.outcome("Library").orElseThrow();
        var importer = build.outcome("Importer").orElseThrow();
        var other    = build.outcome("Other").orElseThrow();
        assertAll(
                () -> assertEquals(Status.FAILED, library.status()),
                () -> assertTrue(errs.get("Library").hasSeriousErrors()),
                () -> assertEquals(Status.SKIPPED, importer.status()),
                () -> assertEquals(Set.of("Library"), importer.failedDependencies()),
                () -> assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Importer"))),
                () -> assertEquals(Status.COMPILED, other.status()),
                () -> assertEquals(List.of(), codes(errs.get("Other"))));
    }

    @Test
    void theVersionAndTheTimeAreStampedOnEachModuleAndItsFile() throws IOException {
        var version = new Version("1.2.3");
        var time    = Instant.parse("2026-01-02T03:04:05Z");
        var errs    = new HashMap<String, ErrorList>();
        var options = SourceSet.Options.DEFAULT.withVersion(version).withTimestamp(time);
        var build   = support.compileSourceSet(new SourceSet(List.of(
                member("Importer", IMPORTER, errs), member("Library", LIBRARY, errs)), null, options));
        assertTrue(build.succeeded(), errs::toString);

        var written = build.write(work.resolve("out").toFile());
        assertEquals(List.of("Library.xtc", "Importer.xtc"), written.stream().map(File::getName).toList());
        for (var file : written) {
            var module = new FileStructure(file).getModule();
            assertEquals(version, module.getVersion(), file::getName);
            assertNotNull(module.getTimestamp(), file::getName);
        }
    }

    @Test
    void writtenFilesTakeTheSourceFilesOrTheQualifiedName() throws IOException {
        // as runnerClient.x holds runner_client.xtclang.org, whose file is runnerClient.xtc
        var source = "module lib.example.org { Int run() = 1; }\n";
        var simple = support.compileSourceSet(new SourceSet(List.of(member("Library", source, new HashMap<>()))));
        var qualified = support.compileSourceSet(new SourceSet(List.of(member("Library", source, new HashMap<>())),
                null, SourceSet.Options.DEFAULT.withQualifiedNames(true)));

        assertEquals("Library.xtc", simple.write(work.resolve("simple").toFile()).getFirst().getName());
        assertEquals("lib.example.org.xtc", qualified.write(work.resolve("qualified").toFile()).getFirst().getName());
    }

    @Test
    void warningsAreReportedSuppressedOrErrorsAsTheOptionsSay() throws IOException {
        var source = "module Warned { Boolean run(Int n) = n.is(Int); }\n";

        var reported = compileWith(SourceSet.Warnings.REPORT, source);
        assertEquals(Status.COMPILED, reported.outcome().status());
        assertTrue(reported.errs().getErrors().stream().anyMatch(err -> err.getSeverity() == Severity.WARNING),
                reported.errs()::toString);

        var suppressed = compileWith(SourceSet.Warnings.SUPPRESS, source);
        assertEquals(Status.COMPILED, suppressed.outcome().status());
        assertEquals(List.of(), codes(suppressed.errs()));

        var strict = compileWith(SourceSet.Warnings.ERRORS, source);
        assertEquals(Status.FAILED, strict.outcome().status());
        assertTrue(strict.errs().hasError(EmbeddingSupport.ERR_STRICT_WARNINGS), strict.errs()::toString);
    }

    @Test
    void aResourceComesFromTheModulesResourceDirectories() throws IOException {
        var resources = Files.createDirectories(work.resolve("resources"));
        Files.writeString(resources.resolve("greeting.txt"), "hello");
        var source = write("Greeter", "module Greeter { String run() = $./greeting.txt; }\n");

        var found = new ErrorList(25);
        var build = support.compileSourceSet(new SourceSet(List.of(Member.of(source, List.of(resources.toFile()), found))));
        assertTrue(build.succeeded(), found::toString);

        var missing = new ErrorList(25);
        var without = support.compileSourceSet(new SourceSet(List.of(Member.of(source, List.of(), missing))));
        assertFalse(without.succeeded());
        assertTrue(missing.hasSeriousErrors());
    }

    @Test
    void theHostsPlanReusesOrSkipsAModuleBeforeItsGroupCompiles() throws IOException {
        var first = support.compileSourceSet(new SourceSet(List.of(member("Library", LIBRARY, new HashMap<>()))));
        var earlier = first.outcome("Library").orElseThrow().module();

        var heard  = new ArrayList<String>();
        var errs   = new HashMap<String, ErrorList>();
        var reused = support.compileSourceSet(new SourceSet(List.of(
                member("Importer", IMPORTER, errs), member("Library", LIBRARY, errs))),
                listener(Map.of("Library", Plan.reuse(earlier)), heard));
        assertTrue(reused.succeeded(), errs::toString);
        assertEquals(Status.REUSED, reused.outcome("Library").orElseThrow().status());
        assertEquals(earlier, reused.outcome("Library").orElseThrow().module());
        assertEquals(Status.COMPILED, reused.outcome("Importer").orElseThrow().status());
        // the plan of each module before its group, and its outcome after, with no compilation for one reused
        assertEquals(List.of("plan Library", "finished Library REUSED without", "plan Importer",
                "finished Importer COMPILED with"), heard);

        heard.clear();
        var skipped = support.compileSourceSet(new SourceSet(List.of(
                member("Importer", IMPORTER, errs), member("Library", LIBRARY, errs))),
                listener(Map.of("Library", Plan.SKIP), heard));
        assertEquals(Status.SKIPPED, skipped.outcome("Library").orElseThrow().status());
        assertEquals(Set.of("Library"), skipped.outcome("Importer").orElseThrow().failedDependencies());
        // the importer is not planned: a module it imports is not there
        assertEquals(List.of("plan Library", "finished Library SKIPPED without", "finished Importer SKIPPED without"), heard);
    }

    @Test
    void aListenerThatAsksToStopEndsItsModuleWithoutAnError() throws IOException {
        var stop  = ErrorListener.cancellable(new ErrorList(25), () -> true);
        var build = support.compileSourceSet(new SourceSet(List.of(
                new Member(new ModuleInfo(write("Library", LIBRARY), false), stop))));
        assertEquals(Status.FAILED, build.outcomes().getFirst().status());
        assertFalse(stop.hasSeriousErrors());
    }

    @Test
    void aFailedModuleStillGivesTheHostWhatItsAttemptProduced() throws IOException {
        var compilations = new HashMap<String, Compilation>();
        var errs = new HashMap<String, ErrorList>();
        support.compileSourceSet(new SourceSet(List.of(member("Library", LIBRARY.replace("\"positive\"", "missing()"), errs))),
                new SourceSet.Listener() {
                    @Override
                    public Plan plan(Member member) {
                        return Plan.COMPILE;
                    }

                    @Override
                    public void finished(Outcome outcome, Compilation compilation) {
                        compilations.put(outcome.name(), compilation);
                    }
                });
        var compilation = compilations.get("Library");
        assertNotNull(compilation);
        assertNull(compilation.module());
        assertNotNull(compilation.file());
        assertNotNull(compilation.parsed());
    }

    @Test
    void theSameSetCompilesToTheSameBytesTwice() throws IOException {
        var once   = support.compileSourceSet(new SourceSet(List.of(member("Importer", IMPORTER, new HashMap<>()),
                member("Library", LIBRARY, new HashMap<>()))));
        var again  = support.compileSourceSet(new SourceSet(List.of(member("Importer", IMPORTER, new HashMap<>()),
                member("Library", LIBRARY, new HashMap<>()))));
        var first  = once.write(work.resolve("once").toFile());
        var second = again.write(work.resolve("again").toFile());
        for (int i = 0; i < first.size(); ++i) {
            assertArrayEquals(Files.readAllBytes(first.get(i).toPath()), Files.readAllBytes(second.get(i).toPath()),
                    first.get(i)::getName);
        }
    }

    // ----- helpers -------------------------------------------------------------------------------

    private record Compiled(Outcome outcome, ErrorList errs) {}

    private Compiled compileWith(SourceSet.Warnings warnings, String source) throws IOException {
        var errs  = new ErrorList(25);
        var build = support.compileSourceSet(new SourceSet(
                List.of(new Member(new ModuleInfo(write("Warned", source), false), errs)),
                null, SourceSet.Options.DEFAULT.withWarnings(warnings)));
        return new Compiled(build.outcomes().getFirst(), errs);
    }

    /**
     * A module in a directory of its own, whose listener goes into {@code errs} under its name.
     */
    private Member member(String name, String source, Map<String, ErrorList> errs) throws IOException {
        var list = errs.computeIfAbsent(name, _ -> new ErrorList(25));
        return new Member(new ModuleInfo(write(name, source), false), list);
    }

    private File write(String name, String source) throws IOException {
        var dir = Files.createDirectories(work.resolve("src").resolve(name + "-" + sources++));
        return Files.writeString(dir.resolve(name + ".x"), source).toFile();
    }

    private static List<String> names(SourceSetBuild build) {
        return build.outcomes().stream().map(Outcome::name).toList();
    }

    private static List<String> codes(ErrorList errs) {
        return errs.getErrors().stream().map(ErrorListener.ErrorInfo::getCode).toList();
    }

    private static SourceSet.Listener listener(Map<String, Plan> plans, List<String> heard) {
        return new SourceSet.Listener() {
            @Override
            public Plan plan(Member member) {
                var name = member.sources().getQualifiedModuleName();
                heard.add("plan " + name);
                return plans.getOrDefault(name, Plan.COMPILE);
            }

            @Override
            public void finished(Outcome outcome, Compilation compilation) {
                heard.add("finished " + outcome.name() + " " + outcome.status() + (compilation == null ? " without" : " with"));
            }
        };
    }
}
