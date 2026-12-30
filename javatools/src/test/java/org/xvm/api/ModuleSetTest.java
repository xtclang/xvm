package org.xvm.api;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import java.net.URISyntaxException;
import java.net.URL;

import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;

import java.time.Instant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import java.util.function.BooleanSupplier;

import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.api.EmbeddingSupport.Compilation;
import org.xvm.api.ModuleSet.Plan;
import org.xvm.api.ModuleSet.SourceModule;
import org.xvm.api.ModuleSetBuild.Naming;
import org.xvm.api.ModuleSetBuild.Outcome;
import org.xvm.api.ModuleSetBuild.Status;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.FileRepository;
import org.xvm.asm.FileStructure;
import org.xvm.asm.LinkedRepository;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.Version;

import org.xvm.compiler.Compiler;
import org.xvm.compiler.CompilerException;

import org.xvm.compiler.ast.bindings.BindingCollectors;
import org.xvm.compiler.ast.bindings.CursorBinding;

import org.xvm.tool.ModuleInfo;

import org.xvm.util.Severity;

/**
 * {@link ModuleCompiler#compileModuleSet} does what the command-line compiler does for the
 * modules it is given: it orders them by their imports, compiles modules that import each other
 * together, finds their resources, stamps the version and the time, names their files, makes
 * warnings errors or hides them, and gives each module its own errors. Unlike the command line, a
 * failed module does not keep the modules that do not need it from compiling.
 */
class ModuleSetTest {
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

    private static final String USES_JSON = """
            module UsesJson {
                package json import json.xtclang.org;

                String run() = json.Printer.DEFAULT.render("text");
            }
            """;

    /**
     * Library, with a syntax error after its declaration's name.
     */
    private static final String UNPARSED = """
            module Library {
                String describe(Int n) = ;
            }
            """;

    private static final String PING = """
            module Ping {
                package pong import Pong;

                Int ping(Int n) = n <= 0 ? 0 : pong.pong(n - 1);
            }
            """;

    private static final String PONG = """
            module Pong {
                package ping import Ping;

                Int pong(Int n) = n <= 0 ? 1 : ping.ping(n - 1);
            }
            """;

    /**
     * A method that compiles with a warning, which a module's last brace takes.
     */
    private static final String WARNED = "Boolean warned(Int n) = n.is(Int);\n}";

    /**
     * The library with one more method, which an earlier one does not have.
     */
    private static final String FRESH_LIBRARY = withLast(LIBRARY, "String fresh() = \"fresh\";\n}");

    /**
     * A method that does not compile, which a module's last brace takes.
     */
    private static final String BROKEN = "Int broken() = missing();\n}";

    @TempDir
    Path work;

    /**
     * The compiled XDK modules, which every test's sets compile over, as a host's many calls do: a
     * call leaves its core repository as it was.
     */
    private static ModuleRepository core;

    private static ModuleCompiler compiler;

    /**
     * The number of the next module's source directory.
     */
    private int sources;

    @BeforeAll
    static void configure() throws URISyntaxException {
        URL modules = ModuleSetTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
        core     = new DirRepository(new File(modules.toURI()), true, XdkModules.FAIL_ON_UNREADABLE);
        compiler = new ModuleCompiler(core);
    }

    @Test
    void aModuleCompilesAfterTheModuleItImportsWhateverTheOrderGiven() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs))));

        assertTrue(build.succeeded(), errs::toString);
        assertEquals(List.of("Library", "Importer"), names(build));
        assertEquals(List.of("Importer"), build.outcome("Importer").orElseThrow().group());
        // the importer linked against the library the set compiled, which the core repository lacks
        ModuleStructure importer = build.outcome("Importer").orElseThrow().file().read();
        assertTrue(importer.getFileStructure().moduleIds().stream().anyMatch(id -> id.getName().equals("Library")));
    }

    @Test
    void modulesThatImportEachOtherCompileTogether() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Ping", PING, errs), sourceModule("Pong", PONG, errs), sourceModule("Library", LIBRARY, errs))));

        assertTrue(build.succeeded(), errs::toString);
        assertEquals(List.of("Ping", "Pong", "Library"), names(build));
        assertEquals(List.of("Ping", "Pong"), build.outcome("Ping").orElseThrow().group());
        assertEquals(List.of("Ping", "Pong"), build.outcome("Pong").orElseThrow().group());
        assertEquals(List.of("Library"), build.outcome("Library").orElseThrow().group());
    }

    @Test
    void eachModuleHearsItsOwnErrorsAndOnlyItsImportersAreSkipped() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", LIBRARY.replace("\"positive\"", "missing()"), errs),
                sourceModule("Importer", IMPORTER, errs),
                sourceModule("Other", "module Other { Int run() = 4; }\n", errs))));

        assertFalse(build.succeeded());
        Outcome library  = build.outcome("Library").orElseThrow();
        Outcome importer = build.outcome("Importer").orElseThrow();
        Outcome other    = build.outcome("Other").orElseThrow();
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
    void aModuleThatFailsKeepsTheModulesItCompilesWithFromCompilingAndEachHearsWhy() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Ping", withLast(PING, BROKEN), errs), sourceModule("Pong", PONG, errs))));

        Outcome ping = build.outcome("Ping").orElseThrow();
        Outcome pong = build.outcome("Pong").orElseThrow();
        assertAll(
                () -> assertEquals(Status.FAILED, ping.status()),
                () -> assertTrue(errs.get("Ping").hasSeriousErrors(), errs::toString),
                () -> assertFalse(errs.get("Ping").hasError(EmbeddingSupport.ERR_INTERNAL), errs::toString),
                () -> assertEquals(Status.SKIPPED, pong.status()),
                () -> assertEquals(Set.of("Ping"), pong.failedDependencies()),
                () -> assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Pong"))));
    }

    @Test
    void aFailureToGenerateCodeReachesEveryModuleOfTheGroupWithItsCause() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        var set  = new ModuleSet(List.of(sourceModule("Ping", PING, errs), sourceModule("Pong", PONG, errs)));
        ModuleSetBuild build = new ModuleSetCompiler(core, set, ModuleSet.Planner.COMPILE_ALL,
                (module, listener, bindings) -> new Compiler(module, listener, new BindingCollectors(bindings, CursorBinding.Collector.NONE)) {
                    @Override
                    public boolean generateCode(boolean lastAttempt) {
                        throw new IllegalStateException("injected into " + module.getName());
                    }
                }, ModuleSetCompiler.ModuleFiles.STANDARD).compile();

        for (String name : List.of("Ping", "Pong")) {
            assertEquals(Status.FAILED, build.outcome(name).orElseThrow().status(), name);
            List<ErrorListener.ErrorInfo> internal = errs.get(name).getErrors().stream()
                    .filter(err -> err.getCode().equals(Compiler.FATAL_ERROR))
                    .toList();
            assertFalse(internal.isEmpty(), () -> name + ": " + errs.get(name));
            assertTrue(internal.stream().allMatch(err -> err.getMessage().contains("injected into")),
                    () -> name + ": " + internal);
        }
    }

    @Test
    void withWarningsAsErrorsTheModuleWithTheWarningHearsSoAndTheModulesItCompilesWithHearWhichFailed() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(
                List.of(sourceModule("Ping", PING, errs), sourceModule("Pong", withLast(PONG, WARNED), errs)),
                null, ModuleSet.Options.DEFAULT.withWarnings(ModuleSet.Warnings.AS_ERRORS)));

        assertAll(
                () -> assertEquals(Status.FAILED, build.outcome("Pong").orElseThrow().status()),
                () -> assertTrue(errs.get("Pong").hasError(EmbeddingSupport.ERR_WARNINGS_AS_ERRORS), errs::toString),
                () -> assertEquals(Status.SKIPPED, build.outcome("Ping").orElseThrow().status()),
                () -> assertEquals(Set.of("Pong"), build.outcome("Ping").orElseThrow().failedDependencies()),
                () -> assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Ping"))),
                () -> assertFalse(errs.values().stream().anyMatch(list -> list.hasError(EmbeddingSupport.ERR_INTERNAL)),
                        errs::toString));
    }

    @Test
    void aModuleThatDoesNotParseStillComesBeforeItsImportersWhichAreSkippedNotCompiledAgainstAnother() throws IOException {
        // the input holds an earlier Library, which the importer must not compile against
        List<File> stale = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))))
                .write(work.resolve("stale").toFile(), Naming.SOURCE_FILE);
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(
                List.of(sourceModule("Importer", IMPORTER, errs), sourceModule("Library", UNPARSED, errs)),
                new DirRepository(stale.getFirst().getParentFile(), true, XdkModules.FAIL_ON_UNREADABLE), ModuleSet.Options.DEFAULT));

        Outcome importer = build.outcome("Importer").orElseThrow();
        assertAll(
                () -> assertEquals(List.of("Library", "Importer"), names(build)),
                () -> assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status()),
                () -> assertTrue(errs.get("Library").hasSeriousErrors(), errs::toString),
                () -> assertEquals(Status.SKIPPED, importer.status()),
                () -> assertEquals(Set.of("Library"), importer.failedDependencies()),
                () -> assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Importer"))));
    }

    @Test
    void twoModulesOfOneNameBothFailAlsoWhenOneDoesNotParse() throws IOException {
        var parsed   = new ErrorList(25);
        var unparsed = new ErrorList(25);
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", LIBRARY, parsed), sourceModule("Library", UNPARSED, unparsed))));

        assertTrue(build.outcomes().stream().allMatch(outcome -> outcome.status() == Status.FAILED), build.outcomes()::toString);
        assertTrue(parsed.hasError(EmbeddingSupport.ERR_DUPLICATE_MODULE), parsed::toString);
        assertTrue(unparsed.hasError(EmbeddingSupport.ERR_DUPLICATE_MODULE), unparsed::toString);
    }

    @Test
    void aModuleThatTheCompilerCannotCreateWithoutSayingWhyHearsAnInternalError() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        var set  = new ModuleSet(List.of(sourceModule("Library", LIBRARY, errs)));
        ModuleSetBuild build = new ModuleSetCompiler(core, set, ModuleSet.Planner.COMPILE_ALL,
                (module, listener, bindings) -> new Compiler(module, listener, new BindingCollectors(bindings, CursorBinding.Collector.NONE)) {
                    @Override
                    public FileStructure generateInitialFileStructure() {
                        throw new CompilerException("failed to create module");
                    }
                }, ModuleSetCompiler.ModuleFiles.STANDARD).compile();

        assertEquals(Status.FAILED, build.outcomes().getFirst().status());
        assertEquals(List.of(EmbeddingSupport.ERR_INTERNAL), codes(errs.get("Library")));
    }

    @Test
    void aModuleWithoutASourceFileHearsSoAndNotThatItsSourceDeclaresNoModule() throws IOException {
        var errs = new ErrorList(25);
        File empty = Files.createDirectories(work.resolve("empty")).toFile();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(new SourceModule(() -> new ModuleInfo(empty, false), errs))));

        assertEquals(Status.FAILED, build.outcomes().getFirst().status());
        assertEquals(List.of(EmbeddingSupport.ERR_SOURCE_MISSING), codes(errs));
    }

    @Test
    void aGroupWhoseModuleCannotBeWrittenIsWrittenBackNotAtAll() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        var set  = new ModuleSet(List.of(sourceModule("Ping", PING, errs), sourceModule("Pong", PONG, errs),
                sourceModule("UsesPing", "module UsesPing { package ping import Ping; Int run() = ping.ping(2); }\n", errs)));
        ModuleSetBuild build = new ModuleSetCompiler(core, set, ModuleSet.Planner.COMPILE_ALL,
                ModuleSetCompiler.CompilerFactory.STANDARD, new ModuleSetCompiler.ModuleFiles() {
                    @Override
                    public byte[] write(FileStructure file) throws IOException {
                        if (file.getModuleId().getName().equals("Pong")) {
                            throw new IOException("injected");
                        }
                        return ModuleSetCompiler.ModuleFiles.STANDARD.write(file);
                    }

                    @Override
                    public ModuleStructure read(byte[] bytes) throws IOException {
                        return ModuleSetCompiler.ModuleFiles.STANDARD.read(bytes);
                    }
                }).compile();

        assertAll(
                () -> assertEquals(Status.FAILED, build.outcome("Pong").orElseThrow().status()),
                () -> assertEquals(List.of(EmbeddingSupport.ERR_INTERNAL), codes(errs.get("Pong"))),
                () -> assertEquals(Status.SKIPPED, build.outcome("Ping").orElseThrow().status()),
                () -> assertEquals(Set.of("Pong"), build.outcome("Ping").orElseThrow().failedDependencies()),
                // the group's modules were not kept for later groups to link against
                () -> assertEquals(Status.SKIPPED, build.outcome("UsesPing").orElseThrow().status()),
                () -> assertEquals(Set.of("Ping"), build.outcome("UsesPing").orElseThrow().failedDependencies()));
    }

    @Test
    void aModuleThatCannotBeReadBackHearsThatAndNotThatItCannotBeWritten() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        var set  = new ModuleSet(List.of(sourceModule("Library", LIBRARY, errs)));
        ModuleSetBuild build = new ModuleSetCompiler(core, set, ModuleSet.Planner.COMPILE_ALL,
                ModuleSetCompiler.CompilerFactory.STANDARD, new ModuleSetCompiler.ModuleFiles() {
                    @Override
                    public byte[] write(FileStructure file) throws IOException {
                        return ModuleSetCompiler.ModuleFiles.STANDARD.write(file);
                    }

                    @Override
                    public ModuleStructure read(byte[] bytes) {
                        throw new AssertionError("injected");
                    }
                }).compile();

        assertEquals(Status.FAILED, build.outcomes().getFirst().status());
        List<ErrorListener.ErrorInfo> internal = errs.get("Library").getErrors();
        assertEquals(List.of(EmbeddingSupport.ERR_INTERNAL), codes(errs.get("Library")));
        assertTrue(internal.getFirst().getMessage().contains("back from the bytes"), internal::toString);
    }

    @Test
    void aModuleWhoseSourceDeclaresNoNameIsNotFoundByTheNameOfItsFile() throws IOException {
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", "class NotAModule {}\n", new HashMap<>()), sourceModule("Library", LIBRARY, new HashMap<>()))));

        Outcome unnamed = build.outcomes().getFirst();
        assertNull(unnamed.name());
        assertEquals("Library.x", unnamed.source());
        assertEquals(Status.FAILED, unnamed.status());
        assertEquals(Status.COMPILED, build.outcome("Library").orElseThrow().status());
    }

    @Test
    void aModuleSkippedForAModuleThatWasSkippedHearsWhereTheFailureBegan() throws IOException {
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", withLast(LIBRARY, BROKEN), errs), sourceModule("Importer", IMPORTER, errs),
                sourceModule("Top", "module Top { package importer import Importer; String run() = importer.run(); }\n", errs))));

        assertEquals(Set.of("Importer"), build.outcome("Top").orElseThrow().failedDependencies());
        List<ErrorListener.ErrorInfo> heard = errs.get("Top").getErrors();
        assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Top")));
        assertTrue(heard.getFirst().getMessage().contains("it needs Importer, which did not compile because Library did not"),
                heard::toString);
        // the module that needs the failed one hears no more than that
        assertTrue(errs.get("Importer").getErrors().getFirst().getMessage().endsWith("it needs Library, which did not compile."),
                errs.get("Importer")::toString);
    }

    @Test
    void aVisibilityIsAllNoneOrSomeNamedModules() {
        assertTrue(ModuleSet.Visibility.ALL.sees("Library"));
        assertFalse(ModuleSet.Visibility.NONE.sees("Library"));
        assertSame(ModuleSet.Visibility.NONE, ModuleSet.Visibility.only(Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new ModuleSet.Visibility.Only(Set.of()));
        var only = ModuleSet.Visibility.only(Set.of("Library"));
        assertTrue(only.sees("Library"));
        assertFalse(only.sees("Other"));
        assertSame(ModuleSet.Visibility.ALL, new SourceModule(() -> null, new ErrorList(25)).visible());
    }

    @Test
    void aModuleThatImportsASetModuleItMayNotSeeHearsThatADependencyOnItIsMissing() throws IOException {
        var blind  = new ErrorList(25);
        var seeing = new ErrorList(25);
        var json   = new ErrorList(25);
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", LIBRARY, new HashMap<>()),
                seeing("Importer", IMPORTER, blind, ModuleSet.Visibility.NONE),
                seeing("Seeing", IMPORTER.replace("module Importer", "module Seeing"), seeing, ModuleSet.Visibility.only(Set.of("Library"))),
                // the core repository's modules every module sees
                seeing("UsesJson", USES_JSON, json, ModuleSet.Visibility.NONE))));

        assertEquals(Status.COMPILED, build.outcome("Library").orElseThrow().status());
        assertEquals(Status.FAILED, build.outcome("Importer").orElseThrow().status());
        assertNotVisible(blind, "Importer", "Library");
        assertEquals(Status.COMPILED, build.outcome("Seeing").orElseThrow().status(), seeing::toString);
        assertEquals(Status.COMPILED, build.outcome("UsesJson").orElseThrow().status(), json::toString);
    }

    @Test
    void skippingALocalModuleOnlyBlocksClientsThatCanSeeIt() throws IOException {
        String       json   = "json.xtclang.org";
        ErrorList    errs   = new ErrorList(25);
        SourceModule local  = sourceModule("json", "module json.xtclang.org {}", new ErrorList(25));
        SourceModule client = seeing("UsesJson", USES_JSON, errs, ModuleSet.Visibility.NONE);
        SourceModule other  = seeing("UsesLocal", USES_JSON.replace("UsesJson", "UsesLocal"),
                new ErrorList(25), ModuleSet.Visibility.only(Set.of(json)));

        ModuleSetBuild build = compiler.compileModuleSet(
                new ModuleSet(List.of(local, client, other)),
                planner(Map.of(json, Plan.SKIP), new ArrayList<>()));

        assertEquals(Status.SKIPPED, build.outcome(json).orElseThrow().status());
        assertEquals(Status.SKIPPED, build.outcome("UsesLocal").orElseThrow().status());
        assertEquals(Status.COMPILED, build.outcome("UsesJson").orElseThrow().status(),
                errs::toString);
        assertTrue(errs.getErrors().isEmpty(), errs::toString);
    }

    @Test
    void importingCoreJsonDoesNotCreateACycleWithLocalJson() throws IOException {
        SourceModule local  = sourceModule("json", """
                module json.xtclang.org {
                    package client import UsesJson;
                }
                """, new ErrorList(25));
        ErrorList    errs   = new ErrorList(25);
        SourceModule client = seeing("UsesJson", USES_JSON, errs, ModuleSet.Visibility.NONE);

        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(local, client)));

        assertTrue(build.succeeded(), errs::toString);
        assertEquals(List.of("UsesJson", "json.xtclang.org"), names(build));
        assertEquals(List.of("UsesJson"), build.outcome("UsesJson").orElseThrow().group());
    }

    @Test
    void aCycleWithAPeerThatMaySeeEveryModuleLinksLocalJsonWhichTheClientMayNotSee() throws IOException {
        Map<String, ErrorList> errs = new HashMap<>();
        ErrorList    heard  = new ErrorList(25);
        SourceModule local  = sourceModule("json", "module json.xtclang.org {}", errs);
        SourceModule client = usesCoreJsonWithPeer(heard);
        SourceModule peer   = sourceModule("Peer",
                "module Peer { package client import UsesJson; }", errs);

        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(local, client, peer)));

        assertEquals(List.of("UsesJson", "Peer"), build.outcome("UsesJson").orElseThrow().group());
        assertEquals(Status.FAILED, build.outcome("UsesJson").orElseThrow().status());
        assertNotVisible(heard, "UsesJson", "json.xtclang.org");
        assertEquals(Status.SKIPPED, build.outcome("Peer").orElseThrow().status());
    }

    @Test
    void aCycleCannotLinkCoreJsonForOneModuleWhileAnotherSeesLocalJsonThroughAModuleItImports()
            throws IOException {
        // A reaches the local JSON module only through Y, and imports B, which uses the core one
        String       json  = "json.xtclang.org";
        ErrorList    heard = new ErrorList(25);
        SourceModule local = sourceModule("json",
                "module json.xtclang.org { class Local { String name = \"local\"; } }", new ErrorList(25));
        SourceModule user  = seeing("Y", """
                module Y {
                    package json import json.xtclang.org;
                    json.Local make() = new json.Local();
                }
                """, new ErrorList(25), ModuleSet.Visibility.only(Set.of(json)));
        SourceModule a     = seeing("A", """
                module A {
                    package y import Y;
                    package b import B;
                    String run() = y.make().name;
                }
                """, new ErrorList(25), ModuleSet.Visibility.only(Set.of("Y", json, "B")));
        SourceModule b     = seeing("B", """
                module B {
                    package a import A;
                    package json import json.xtclang.org;
                    String run() = json.Printer.DEFAULT.render("text");
                }
                """, heard, ModuleSet.Visibility.only(Set.of("A")));

        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(local, user, a, b)));

        assertEquals(Status.COMPILED, build.outcome("Y").orElseThrow().status());
        assertEquals(List.of("A", "B"), build.outcome("A").orElseThrow().group());
        assertEquals(Status.FAILED, build.outcome("B").orElseThrow().status());
        assertNotVisible(heard, "B", json);
        assertEquals(Status.SKIPPED, build.outcome("A").orElseThrow().status());
    }

    @Test
    void aCycleCannotLinkBothLocalAndCoreJson() throws IOException {
        ErrorList    errs   = new ErrorList(25);
        SourceModule local  = sourceModule("json", "module json.xtclang.org {}", new ErrorList(25));
        SourceModule client = usesCoreJsonWithPeer(errs);
        SourceModule peer   = sourceModule("Peer", """
                module Peer {
                    package client import UsesJson;
                    package json import json.xtclang.org;
                }
                """, new ErrorList(25));

        ModuleSetBuild build = compiler.compileModuleSet(
                new ModuleSet(List.of(local, client, peer)));

        assertEquals(Status.FAILED, build.outcome("UsesJson").orElseThrow().status());
        assertNotVisible(errs, "UsesJson", "json.xtclang.org");
        assertEquals(Status.SKIPPED, build.outcome("Peer").orElseThrow().status());
    }

    private SourceModule usesCoreJsonWithPeer(ErrorList errs) throws IOException {
        return seeing("UsesJson", """
                module UsesJson {
                    package peer import Peer;
                    package json import json.xtclang.org;
                    String run() = json.Printer.DEFAULT.render("text");
                }
                """, errs, ModuleSet.Visibility.only(Set.of("Peer")));
    }

    @Test
    void aModuleThatImportsAFailedModuleItMayNotSeeHearsThatAndIsNotSkippedForIt() throws IOException {
        var blind = new ErrorList(25);
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", withLast(LIBRARY, BROKEN), new HashMap<>()),
                seeing("Importer", IMPORTER, blind, ModuleSet.Visibility.NONE))));

        assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status());
        assertEquals(Status.FAILED, build.outcome("Importer").orElseThrow().status());
        assertNotVisible(blind, "Importer", "Library");
    }

    @Test
    void aModuleOfTheInputItMayNotSeeIsMissingAsADependencyAndOneThatIsNowhereCannotBeFound() throws IOException {
        List<File> input = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))))
                .write(work.resolve("input").toFile(), Naming.SOURCE_FILE);
        var blind   = new ErrorList(25);
        var nowhere = new ErrorList(25);
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                seeing("Importer", IMPORTER, blind, ModuleSet.Visibility.NONE),
                seeing("Lost", "module Lost { package missing import Nowhere; Int run() = 1; }\n", nowhere, ModuleSet.Visibility.NONE)),
                new DirRepository(input.getFirst().getParentFile(), true, XdkModules.FAIL_ON_UNREADABLE), ModuleSet.Options.DEFAULT));

        assertEquals(Status.FAILED, build.outcome("Importer").orElseThrow().status());
        assertNotVisible(blind, "Importer", "Library");
        assertEquals(Status.FAILED, build.outcome("Lost").orElseThrow().status());
        assertTrue(codes(nowhere).contains(Compiler.MODULE_MISSING), nowhere::toString);
        assertFalse(codes(nowhere).contains(EmbeddingSupport.ERR_NOT_VISIBLE), nowhere::toString);
    }

    @Test
    void aModuleOfTheSetThatAModuleOfTheInputImportsCompilesFirstAndIsLinkedFromTheSet() throws IOException {
        // the input's Middle was compiled against an earlier Library, which the input holds too
        var middle = "module Middle {\n    package library import Library;\n\n    String say() = library.describe(1);\n}\n";
        List<File> input = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", LIBRARY, new HashMap<>()), sourceModule("Middle", middle, new HashMap<>()))))
                .write(work.resolve("input").toFile(), Naming.SOURCE_FILE);
        // User reaches Library only through the input's Middle, and uses what the set's Library adds
        var user = "module User {\n    package middle import Middle;\n\n    String run() = middle.library.fresh();\n}\n";
        String library = withLast(LIBRARY, "String fresh() = \"fresh\";\n}");

        // before Library in the set's order, and after it, where no module of the set imports it
        for (Boolean userFirst : List.of(true, false)) {
            var errs = new HashMap<String, ErrorList>();
            SourceModule users = sourceModule("User", user, errs);
            SourceModule lib   = sourceModule("Library", library, errs);
            ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(userFirst ? List.of(users, lib) : List.of(lib, users),
                    new DirRepository(input.getFirst().getParentFile(), true, XdkModules.FAIL_ON_UNREADABLE), ModuleSet.Options.DEFAULT));

            assertTrue(build.succeeded(), () -> (userFirst ? "User first: " : "Library first: ") + errs);
            assertEquals(List.of("Library", "User"), build.outcomes().stream().map(Outcome::name).toList());
        }
    }

    @Test
    void aModuleOfTheSetThatABundlesMainModuleImportsCompilesFirstAndIsLinkedFromTheSet() throws IOException {
        File   bundle  = bundleOfMiddleAndLibrary();
        String user    = "module User {\n    package middle import Middle;\n\n    String run() = middle.library.fresh();\n}\n";
        String library = withLast(LIBRARY, "String fresh() = \"fresh\";\n}");
        for (Boolean userFirst : List.of(true, false)) {
            var errs = new HashMap<String, ErrorList>();
            SourceModule users = sourceModule("User", user, errs);
            SourceModule lib   = sourceModule("Library", library, errs);
            ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(userFirst ? List.of(users, lib) : List.of(lib, users),
                    new FileRepository(bundle, true, XdkModules.FAIL_ON_UNREADABLE), ModuleSet.Options.DEFAULT));

            assertTrue(build.succeeded(), () -> (userFirst ? "User first: " : "Library first: ") + errs);
            assertEquals(List.of("Library", "User"), build.outcomes().stream().map(Outcome::name).toList());
        }
    }

    @Test
    void aModuleThatReachesAFailedModuleThroughABundlesMainModuleIsSkipped() throws IOException {
        var user = "module User {\n    package middle import Middle;\n\n    String run() = middle.say();\n}\n";
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", withLast(LIBRARY, BROKEN), new HashMap<>()), sourceModule("User", user, new HashMap<>())),
                new FileRepository(bundleOfMiddleAndLibrary(), true, XdkModules.FAIL_ON_UNREADABLE), ModuleSet.Options.DEFAULT));

        assertEquals(Status.SKIPPED, build.outcome("User").orElseThrow().status());
    }

    /**
     * @return a file that holds two modules: Middle, its main module, and Library, which Middle imports
     */
    private File bundleOfMiddleAndLibrary() throws IOException {
        var middle = "module Middle {\n    package library import Library;\n\n    String say() = library.describe(1);\n}\n";
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", LIBRARY, new HashMap<>()), sourceModule("Middle", middle, new HashMap<>()))));
        var bundle = new FileStructure(build.outcome("Middle").orElseThrow().file().read(), false);
        bundle.merge(build.outcome("Library").orElseThrow().file().read(), false, false);
        bundle.getChild("Library").markEmbedded();
        File file = work.resolve("bundle.xtc").toFile();
        bundle.writeTo(file);
        return file;
    }

    @Test
    void aModuleOfTheSetThatAModuleOfTheCoreImportsCompilesFirstAndIsLinkedFromTheSet() throws IOException {
        var middle = "module Middle {\n    package library import Library;\n\n    String say() = library.describe(1);\n}\n";
        File extra = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", LIBRARY, new HashMap<>()), sourceModule("Middle", middle, new HashMap<>()))))
                .write(work.resolve("core").toFile(), Naming.SOURCE_FILE).getFirst().getParentFile();
        var user  = "module User {\n    package middle import Middle;\n\n    String run() = middle.library.fresh();\n}\n";
        var errs  = new HashMap<String, ErrorList>();
        ModuleSetBuild build = new ModuleCompiler(new LinkedRepository(core, new DirRepository(extra, true, XdkModules.FAIL_ON_UNREADABLE)))
                .compileModuleSet(new ModuleSet(List.of(sourceModule("User", user, errs),
                        sourceModule("Library", withLast(LIBRARY, "String fresh() = \"fresh\";\n}"), errs))));

        assertTrue(build.succeeded(), errs::toString);
        assertEquals(List.of("Library", "User"), names(build));
    }

    @Test
    void aModuleThatReachesAFailedModuleOfTheSetThroughTheInputIsSkippedIfItMaySeeIt() throws IOException {
        var middle = "module Middle {\n    package library import Library;\n\n    String say() = library.describe(1);\n}\n";
        List<File> input = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", LIBRARY, new HashMap<>()), sourceModule("Middle", middle, new HashMap<>()))))
                .write(work.resolve("input").toFile(), Naming.SOURCE_FILE);
        var user    = "module User {\n    package middle import Middle;\n\n    String run() = middle.say();\n}\n";
        var modules = new DirRepository(input.getFirst().getParentFile(), true, XdkModules.FAIL_ON_UNREADABLE);

        // the input's earlier Library never takes the place of the set's, which failed
        ModuleSetBuild failed = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("User", user, new HashMap<>()),
                sourceModule("Library", withLast(LIBRARY, BROKEN), new HashMap<>())), modules, ModuleSet.Options.DEFAULT));
        Outcome skipped = failed.outcome("User").orElseThrow();
        assertEquals(Status.SKIPPED, skipped.status());
        assertEquals(Set.of("Library"), skipped.failedDependencies());

        // a User that may not see the set's Library has nothing of it to wait for
        ModuleSetBuild blind = compiler.compileModuleSet(new ModuleSet(List.of(
                seeing("User", user, new ErrorList(25), ModuleSet.Visibility.only(Set.of("Middle"))),
                sourceModule("Library", withLast(LIBRARY, BROKEN), new HashMap<>())), modules, ModuleSet.Options.DEFAULT));
        assertNotEquals(Status.SKIPPED, blind.outcome("User").orElseThrow().status());

        // and a host hears of the Library that User reaches, before it plans to reuse User
        var imports = new HashMap<String, Set<String>>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("User", user, new HashMap<>()), sourceModule("Library", LIBRARY, new HashMap<>())),
                modules, ModuleSet.Options.DEFAULT), new ModuleSet.Planner() {
                    @Override
                    public Plan plan(ModuleSet.Turn turn) {
                        imports.put(turn.name(), turn.imports().keySet());
                        return Plan.COMPILE;
                    }

                    @Override
                    public void finished(ModuleSet.Done done) {}
                });
        assertTrue(build.succeeded());
        assertEquals(Map.of("Library", Set.of(), "User", Set.of("Library")), imports);
    }

    @Test
    void aModuleOfTheSetIsLinkedThroughTheCoreByAModuleThatSeesOnlySomeModules() throws IOException {
        // the core's Middle, which every module sees, was compiled against an earlier Library
        ModuleCompiler layered = overCoreWithMiddle();
        var user = "module User {\n    package middle import Middle;\n\n    String run() = middle.library.fresh();\n}\n";
        for (boolean userFirst : List.of(true, false)) {
            var errs = new HashMap<String, ErrorList>();
            SourceModule users = seeing("User", user, errs.computeIfAbsent("User", _ -> new ErrorList(25)),
                    ModuleSet.Visibility.only(Set.of("Library")));
            SourceModule lib   = sourceModule("Library", FRESH_LIBRARY, errs);
            ModuleSetBuild build = layered.compileModuleSet(new ModuleSet(userFirst ? List.of(users, lib) : List.of(lib, users)));

            assertTrue(build.succeeded(), () -> (userFirst ? "User first: " : "Library first: ") + errs);
            assertEquals(List.of("Library", "User"), names(build));
        }

        // the core's earlier Library never takes the place of the set's, which failed
        ModuleSetBuild failed = layered.compileModuleSet(new ModuleSet(List.of(
                seeing("User", "module User {\n    package middle import Middle;\n\n    String run() = middle.say();\n}\n",
                        new ErrorList(25), ModuleSet.Visibility.only(Set.of("Library"))),
                sourceModule("Library", withLast(LIBRARY, BROKEN), new ErrorList(25)))));
        assertEquals(Status.SKIPPED, failed.outcome("User").orElseThrow().status());
        assertEquals(Set.of("Library"), failed.outcome("User").orElseThrow().failedDependencies());
    }

    @Test
    void stagingFailurePreservesEarlierSuccessesAndRemovesFailedOutputs() throws IOException {
        Path out     = Files.createDirectories(work.resolve("out"));
        Path earlier = Files.writeString(out.resolve("First.xtc"), "old");
        Path blocked = Files.createDirectory(out.resolve("Second.xtc"));
        Path stale   = Files.writeString(out.resolve("Third.xtc"), "stale");
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("First", "module First {}", errs),
                sourceModule("Second", "module Second {}", errs),
                sourceModule("Third", "module Third { Int bad() = missing(); }", errs))));

        assertEquals(List.of(Status.COMPILED, Status.COMPILED, Status.FAILED),
                build.outcomes().stream().map(Outcome::status).toList());
        assertThrows(IOException.class, () -> build.write(out.toFile(), Naming.SOURCE_FILE));
        assertEquals("old", Files.readString(earlier));
        assertTrue(Files.isDirectory(blocked));
        assertFalse(Files.exists(stale));
        assertEquals(Set.of("First.xtc", "Second.xtc"), Set.of(out.toFile().list()));
    }

    @Test
    void aModuleLinksTheSetsModuleThroughOneThatMayNotSeeIt() throws IOException {
        // Mod compiles against the core's Library, and User, which sees every module, links the
        // set's for itself and for Mod
        ModuleCompiler layered = overCoreWithMiddle();
        var mod     = "module Mod {\n    package library import Library;\n\n    String say() = library.describe(1);\n}\n";
        var user    = "module User {\n    package mod import Mod;\n\n    String run() = mod.library.fresh();\n}\n";
        var top     = "module Top {\n    package user import User;\n\n    String run() = user.run();\n}\n";
        var errs    = new HashMap<String, ErrorList>();
        var imports = new HashMap<String, Set<String>>();
        ModuleSetBuild build = layered.compileModuleSet(new ModuleSet(List.of(
                seeing("Mod", mod, new ErrorList(25), ModuleSet.Visibility.NONE), sourceModule("Top", top, errs),
                sourceModule("User", user, errs), sourceModule("Library", FRESH_LIBRARY, errs))), recording(imports));

        assertTrue(build.succeeded(), errs::toString);
        assertEquals(List.of("Mod", "Library", "User", "Top"), names(build));
        // Top needs User alone, which has linked the other two itself
        assertEquals(Map.of("Mod", Set.of(), "Library", Set.of(), "User", Set.of("Mod", "Library"), "Top", Set.of("User")),
                imports);

        ModuleSetBuild failed = layered.compileModuleSet(new ModuleSet(List.of(
                seeing("Mod", mod, new ErrorList(25), ModuleSet.Visibility.NONE),
                sourceModule("User", "module User {\n    package mod import Mod;\n\n    String run() = mod.say();\n}\n", new ErrorList(25)),
                sourceModule("Library", withLast(LIBRARY, BROKEN), new ErrorList(25)))));
        assertEquals(Status.COMPILED, failed.outcome("Mod").orElseThrow().status());
        assertEquals(Set.of("Library"), failed.outcome("User").orElseThrow().failedDependencies());
    }

    @Test
    void aModuleIsNoCycleWithAnImporterThatItReachesOnlyThroughAModuleItMayNotSee() throws IOException {
        // User links the core's Library through the core's Middle, not the set's, which imports User
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = overCoreWithMiddle().compileModuleSet(new ModuleSet(List.of(
                seeing("User", "module User {\n    package middle import Middle;\n\n    String run() = middle.say();\n}\n",
                        new ErrorList(25), ModuleSet.Visibility.only(Set.of("Middle"))),
                sourceModule("Library", "module Library {\n    package user import User;\n\n    String run() = missing();\n}\n", errs))));

        assertEquals(List.of("User"), build.outcome("User").orElseThrow().group());
        assertEquals(Status.COMPILED, build.outcome("User").orElseThrow().status());
        assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status());
    }

    @Test
    void everyModuleOfACycleNeedsWhatOneOfThemLinksThroughAModuleThatMayNotSeeIt() throws IOException {
        // Ping links Mod, which compiles against the core's Library, and the set's Library through it
        var mod     = "module Mod {\n    package library import Library;\n\n    String say() = library.describe(1);\n}\n";
        var ping    = withLast(PING, "package mod import Mod;\n}");
        var imports = new HashMap<String, Set<String>>();
        var errs    = new HashMap<String, ErrorList>();
        ModuleCompiler layered = overCoreWithMiddle();
        ModuleSetBuild build   = layered.compileModuleSet(new ModuleSet(List.of(
                seeing("Mod", mod, new ErrorList(25), ModuleSet.Visibility.NONE), sourceModule("Ping", ping, errs),
                sourceModule("Pong", PONG, errs), sourceModule("Library", FRESH_LIBRARY, errs))), recording(imports));
        assertTrue(build.succeeded(), errs::toString);
        assertEquals(Set.of("Mod", "Library"), imports.get("Ping"));
        assertEquals(Set.of("Mod", "Library"), imports.get("Pong"));

        ModuleSetBuild failed = layered.compileModuleSet(new ModuleSet(List.of(
                seeing("Mod", mod, new ErrorList(25), ModuleSet.Visibility.NONE), sourceModule("Ping", ping, errs),
                sourceModule("Pong", PONG, errs), sourceModule("Library", withLast(LIBRARY, BROKEN), errs))));
        for (String name : List.of("Ping", "Pong")) {
            assertEquals(Status.SKIPPED, failed.outcome(name).orElseThrow().status());
            assertEquals(Set.of("Library"), failed.outcome(name).orElseThrow().failedDependencies());
        }
    }

    @Test
    void aModuleLinksWhatAnImportedModulesFileNamesBesidesItsImports() throws IOException {
        // Mod may not see the set's Middle, so it links the core's, and Library through that, which
        // its file then names; User sees the set's Middle, which does not import Library
        var middle = "module Middle {\n    Int nothing() = 1;\n}\n";
        var mod    = "module Mod {\n    package middle import Middle;\n\n    String say() = middle.say();\n}\n";
        var user   = "module User {\n    package mod import Mod;\n\n    String run() = mod.say();\n}\n";
        ModuleCompiler   layered = overCoreWithMiddle();
        ModuleRepository input   = compiledTo("input", Map.of("Middle", middle));
        for (ModuleSet.Visibility visible : List.of(ModuleSet.Visibility.only(Set.of("Library")), ModuleSet.Visibility.NONE)) {
            for (boolean inSet : List.of(true, false)) {
                var modules = new ArrayList<>(List.of(sourceModule("User", user, new ErrorList(25)),
                        seeing("Mod", mod, new ErrorList(25), visible),
                        sourceModule("Library", FRESH_LIBRARY, new ErrorList(25))));
                if (inSet) {
                    modules.add(sourceModule("Middle", middle, new ErrorList(25)));
                }
                var imports = new HashMap<String, Set<String>>();
                ModuleSetBuild build = layered.compileModuleSet(
                        new ModuleSet(modules, inSet ? null : input, ModuleSet.Options.DEFAULT), recording(imports));
                assertTrue(build.succeeded(), () -> visible + ", Middle in the set: " + inSet + ": " + build.outcomes());
                assertTrue(names(build).indexOf("Library") < names(build).indexOf("User"), () -> names(build).toString());
                // a module that sees Library has linked it itself, and User then needs only that module
                assertEquals(visible.sees("Library"), !imports.get("User").contains("Library"), imports::toString);
            }
        }
    }

    @Test
    void theSetsModuleIsHeldUntilTheLastGroupThatLinksItThroughAFile() throws IOException {
        var lib  = withLast(LIBRARY, "class Thing { String fresh() = \"fresh\"; }\n}");
        var old  = withLast(LIBRARY, "class Thing {}\n}");
        var layered = over(compiledTo("things", Map.of("Library", old,
                "Middle", "module Middle {\n    package library import Library;\n\n    library.Thing get() = new library.Thing();\n}\n")));
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = layered.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", lib, errs),
                seeing("Mod", "module Mod {\n    package middle import Middle;\n\n    middle.library.Thing get() = middle.get();\n}\n",
                        errs.computeIfAbsent("Mod", _ -> new ErrorList(25)), ModuleSet.Visibility.only(Set.of("Library"))),
                sourceModule("User", "module User {\n    package mod import Mod;\n\n    String run() = mod.get().fresh();\n}\n", errs),
                sourceModule("Middle", "module Middle {\n    Int nothing() = 1;\n}\n", errs))));
        assertTrue(build.succeeded(), errs::toString);
    }

    @Test
    void modulesOfACycleAreOrderedByWhatTheySeeTogether() throws IOException {
        // Ua sees Qq and Vb sees Pp: only the two together link the set's Pp, and Qq through it
        ModuleCompiler layered = over(compiledTo("core", Map.of("Qq", "module Qq {}\n", "Pp", "module Pp {}\n",
                "Wrap", "module Wrap {\n    package pp import Pp;\n}\n")));
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = layered.compileModuleSet(new ModuleSet(List.of(
                seeing("Ua", "module Ua {\n    package vb import Vb;\n    package wrap import Wrap;\n}\n",
                        errs.computeIfAbsent("Ua", _ -> new ErrorList(25)), ModuleSet.Visibility.only(Set.of("Vb", "Qq"))),
                seeing("Vb", "module Vb {\n    package ua import Ua;\n\n    Int run() = ua.wrap.pp.qq.fresh();\n}\n",
                        errs.computeIfAbsent("Vb", _ -> new ErrorList(25)), ModuleSet.Visibility.only(Set.of("Ua", "Pp"))),
                seeing("Pp", "module Pp {\n    package qq import Qq;\n}\n",
                        errs.computeIfAbsent("Pp", _ -> new ErrorList(25)), ModuleSet.Visibility.NONE),
                sourceModule("Qq", "module Qq {\n    Int fresh() = 2;\n}\n", errs))));
        assertTrue(build.succeeded(), errs::toString);
    }

    @Test
    void aModuleNeverTakesTheCoresModuleOfItsOwnNameForItself() throws IOException {
        // the core's Via was compiled against a Unit that did not import Extra yet, as its later one does
        ModuleRepository via   = compiledTo("via", Map.of("Unit", "module Unit {}\n",
                "Via", "module Via {\n    package unit import Unit;\n}\n"));
        ModuleRepository later = compiledTo("later", Map.of("Extra", "module Extra {}\n",
                "Unit", "module Unit {\n    package extra import Extra;\n}\n"));
        ModuleSetBuild build = over(later, via).compileModuleSet(new ModuleSet(List.of(
                sourceModule("Extra", "module Extra {\n" + BROKEN + "\n", new ErrorList(25)),
                seeing("Unit", "module Unit {\n    package via import Via;\n}\n", new ErrorList(25),
                        ModuleSet.Visibility.only(Set.of("Extra"))))));
        assertEquals(Status.FAILED, build.outcome("Extra").orElseThrow().status());
        assertEquals(Status.COMPILED, build.outcome("Unit").orElseThrow().status());
    }

    /**
     * @return a compiler whose core also has an earlier Library, and Middle, which imports it
     */
    private ModuleCompiler overCoreWithMiddle() throws IOException {
        return over(compiledTo("core", Map.of("Library", LIBRARY,
                "Middle", "module Middle {\n    package library import Library;\n\n    String say() = library.describe(1);\n}\n")));
    }

    /**
     * @return a compiler whose core also has the repositories' modules, the first one's first
     */
    private ModuleCompiler over(ModuleRepository... repositories) {
        return new ModuleCompiler(new LinkedRepository(
                Stream.concat(Stream.of(core), Stream.of(repositories)).toArray(ModuleRepository[]::new)));
    }

    /**
     * @return a repository of the modules, given by name with their sources, compiled into the directory
     */
    private ModuleRepository compiledTo(String dir, Map<String, String> sources) throws IOException {
        var modules = new ArrayList<SourceModule>();
        for (Map.Entry<String, String> source : sources.entrySet()) {
            modules.add(sourceModule(source.getKey(), source.getValue(), new HashMap<>()));
        }
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(modules));
        assertTrue(build.succeeded());
        return new DirRepository(build.write(work.resolve(dir).toFile(), Naming.SOURCE_FILE).getFirst().getParentFile(), true, XdkModules.FAIL_ON_UNREADABLE);
    }

    /**
     * @return a planner that compiles every module, and records the names of what each needs
     */
    private static ModuleSet.Planner recording(Map<String, Set<String>> imports) {
        return new ModuleSet.Planner() {
            @Override
            public Plan plan(ModuleSet.Turn turn) {
                imports.put(turn.name(), turn.imports().keySet());
                return Plan.COMPILE;
            }

            @Override
            public void finished(ModuleSet.Done done) {}
        };
    }

    @Test
    void aPlannerFailureKeepsWhatALaterGroupsListenerThrewDuringOrdering() throws IOException {
        for (boolean inPlan : List.of(true, false)) {
            var listener = new IllegalStateException("listener");
            var failure  = new IllegalStateException("planner");
            var set = new ModuleSet(List.of(
                    sourceModule("First", "module First {}", new ErrorList(25)),
                    sourceModule("Later", "module Later {", ErrorListener.collecting(err -> {
                        throw listener;
                    }))));
            var planner = new ModuleSet.Planner() {
                @Override
                public Plan plan(ModuleSet.Turn turn) {
                    if (inPlan) {
                        throw failure;
                    }
                    return Plan.COMPILE;
                }

                @Override
                public void finished(ModuleSet.Done done) {
                    throw failure;
                }
            };
            assertSame(failure, assertThrows(RuntimeException.class, () -> compiler.compileModuleSet(set, planner)));
            assertEquals(List.of(listener), List.of(failure.getSuppressed()));
        }
    }

    @Test
    void whatAListenerThrewIsKeptWhenALaterSupplierThrows() throws IOException {
        var listener = new IllegalStateException("the listener's");
        var supplier = new IllegalStateException("the supplier's");
        var set      = new ModuleSet(List.of(
                sourceModule("Library", "module Library {", ErrorListener.collecting(err -> {
                    throw listener;
                })),
                new SourceModule(() -> {
                    throw supplier;
                }, new ErrorList(25))));
        assertSame(supplier, assertThrows(RuntimeException.class, () -> compiler.compileModuleSet(set)));
        assertEquals(List.of(listener), List.of(supplier.getSuppressed()));
    }

    /**
     * The importer heard EMB-15 alone, naming both modules.
     */
    private static void assertNotVisible(ErrorList heard, String importer, String imported) {
        assertEquals(List.of(EmbeddingSupport.ERR_NOT_VISIBLE), codes(heard));
        String message = heard.getErrors().getFirst().getMessage();
        assertTrue(message.contains('"' + importer + '"') && message.contains('"' + imported + '"'), message);
        assertTrue(message.contains("a dependency of"), message);
    }

    @Test
    void theVersionAndTheTimeAreStampedOnEachModuleAndItsFile() throws IOException {
        var version = new Version("1.2.3");
        var time    = Instant.parse("2026-01-02T03:04:05Z");
        var errs    = new HashMap<String, ErrorList>();
        ModuleSet.Options options = ModuleSet.Options.DEFAULT.withVersion(version).withTimestamp(time);
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs)), null, options));
        assertTrue(build.succeeded(), errs::toString);

        List<File> written = build.write(work.resolve("out").toFile(), Naming.SOURCE_FILE);
        assertEquals(List.of("Library.xtc", "Importer.xtc"), written.stream().map(File::getName).toList());
        for (File file : written) {
            ModuleStructure module = new FileStructure(file).getModule();
            assertEquals(version, module.getVersion(), file::getName);
            assertNotNull(module.getTimestamp(), file::getName);
        }
    }

    @Test
    void writingDeletesTheEarlierFileOfAModuleThatDidNotCompile() throws IOException {
        Path out   = Files.createDirectories(work.resolve("out"));
        Path stale = Files.writeString(out.resolve("Library.xtc"), "an earlier Library");
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", withLast(LIBRARY, BROKEN), new HashMap<>()), sourceModule("Other", "module Other {}\n", new HashMap<>()))));

        assertEquals(List.of("Other.xtc"), build.write(out.toFile(), Naming.SOURCE_FILE).stream().map(File::getName).toList());
        assertFalse(Files.exists(stale));
    }

    @Test
    void writingRefusesTwoModulesThatTheNamingGivesOneFile() throws IOException {
        // two source files of one name in two directories, as a/Main.x and b/Main.x
        Path out     = Files.createDirectories(work.resolve("out"));
        Path earlier = Files.writeString(out.resolve("Main.xtc"), "an earlier Main");
        ModuleSetBuild both      = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Main", "module First {}\n", new ErrorList(25)),
                sourceModule("Main", "module Second {}\n", new ErrorList(25)))));
        ModuleSetBuild oneFailed = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Main", "module First {}\n", new ErrorList(25)),
                sourceModule("Main", withLast("module Second {}\n", BROKEN), new ErrorList(25)))));
        assertTrue(both.succeeded());
        assertFalse(oneFailed.succeeded());

        // one module's file would replace the other's, or the failed one would delete it
        for (ModuleSetBuild build : List.of(both, oneFailed)) {
            FileSystemException refused = assertThrows(FileSystemException.class, () -> build.write(out.toFile(), Naming.SOURCE_FILE));
            assertTrue(refused.getMessage().contains("First") && refused.getMessage().contains("Second"), refused::getMessage);
            assertArrayEquals(new String[] {"Main.xtc"}, out.toFile().list());
            assertEquals("an earlier Main", Files.readString(earlier));
        }
        assertEquals(List.of("First.xtc", "Second.xtc"),
                both.write(work.resolve("qualified").toFile(), Naming.QUALIFIED).stream().map(File::getName).toList());

        // two names that differ only in case, in either naming, are one file where case is ignored
        ModuleSetBuild cased = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Thing", "module Thing.east.org {}\n", new ErrorList(25)),
                sourceModule("thing", "module thing.east.org {}\n", new ErrorList(25)))));
        assertTrue(cased.succeeded());
        for (Naming naming : Naming.values()) {
            File dir = work.resolve("cased-" + naming).toFile();
            FileSystemException refused = assertThrows(FileSystemException.class, () -> cased.write(dir, naming));
            assertTrue(refused.getMessage().contains("Thing") && refused.getMessage().contains("thing"), refused::getMessage);
            assertFalse(dir.exists());
        }

        // and so are names that differ otherwise only in how a letter is composed, or in a letter
        // that is two in upper case
        for (List<String> names : List.of(List.of("Caf\u00E9", "Cafe\u0301"), List.of("Stra\u00DFe", "STRASSE"),
                List.of("Stra\u00DFe", "STRA\u1E9EE"), List.of("STRASSE", "Stra\u1E9Ee"))) {
            ModuleSetBuild folded = compiler.compileModuleSet(new ModuleSet(List.of(
                    sourceModule(names.getFirst(), "module First {}\n", new ErrorList(25)),
                    sourceModule(names.getLast(), "module Second {}\n", new ErrorList(25)))));
            assertTrue(folded.succeeded());
            File dir = work.resolve("folded-" + names.getFirst() + "-" + names.getLast()).toFile();
            assertThrows(FileSystemException.class, () -> folded.write(dir, Naming.SOURCE_FILE), names::toString);
            assertFalse(dir.exists());
        }
    }

    @Test
    void writtenFilesHoldTheOutcomesBytesNamedAfterTheSourceFilesOrTheQualifiedName() throws IOException {
        // as runnerClient.x holds runner_client.xtclang.org, whose file is runnerClient.xtc
        var source = "module lib.example.org { Int run() = 1; }\n";
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", source, new HashMap<>()))));
        byte[] bytes = build.outcomes().getFirst().file().bytes();

        File simple    = build.write(work.resolve("simple").toFile(), Naming.SOURCE_FILE).getFirst();
        File qualified = build.write(work.resolve("qualified").toFile(), Naming.QUALIFIED).getFirst();
        assertEquals("Library.xtc", simple.getName());
        assertEquals("lib.example.org.xtc", qualified.getName());
        assertArrayEquals(bytes, Files.readAllBytes(simple.toPath()));
        assertArrayEquals(bytes, Files.readAllBytes(qualified.toPath()));
    }

    @Test
    void anOutcomesFileReadsANewModuleOfTheCallersOwnEachTime() throws IOException {
        ModuleSetBuild.ModuleFile file = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))))
                .outcomes().getFirst().file();
        ModuleStructure first  = file.read();
        ModuleStructure second = file.read();

        assertNotSame(first, second);
        assertNotSame(first.getConstantPool(), second.getConstantPool());
        assertEquals("Library", second.getName());
        // a change to one is the reader's alone
        first.setVersion(new Version("9.8.7"));
        assertNull(second.getVersion());
        assertNull(file.read().getVersion());
    }

    @Test
    void warningsAreReportedSuppressedOrErrorsAsTheOptionsSay() throws IOException {
        var source = "module Warned { Boolean run(Int n) = n.is(Int); }\n";

        Compiled reported = compileWith(ModuleSet.Warnings.REPORT, source);
        assertEquals(Status.COMPILED, reported.outcome().status());
        assertTrue(reported.errs().getErrors().stream().anyMatch(err -> err.getSeverity() == Severity.WARNING),
                reported.errs()::toString);

        Compiled suppressed = compileWith(ModuleSet.Warnings.SUPPRESS, source);
        assertEquals(Status.COMPILED, suppressed.outcome().status());
        assertEquals(List.of(), codes(suppressed.errs()));

        Compiled strict = compileWith(ModuleSet.Warnings.AS_ERRORS, source);
        assertEquals(Status.FAILED, strict.outcome().status());
        assertTrue(strict.errs().hasError(EmbeddingSupport.ERR_WARNINGS_AS_ERRORS), strict.errs()::toString);
    }

    @Test
    void aResourceComesFromTheModulesResourceDirectories() throws IOException {
        Path resources = Files.createDirectories(work.resolve("resources"));
        Files.writeString(resources.resolve("greeting.txt"), "hello");
        File source = write("Greeter", "module Greeter { String run() = $./greeting.txt; }\n");

        var found = new ErrorList(25);
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(SourceModule.of(source, List.of(resources.toFile()), found))));
        assertTrue(build.succeeded(), found::toString);

        var missing = new ErrorList(25);
        ModuleSetBuild without = compiler.compileModuleSet(new ModuleSet(List.of(SourceModule.of(source, List.of(), missing))));
        assertFalse(without.succeeded());
        assertTrue(missing.hasSeriousErrors());
    }

    @Test
    void theHostsPlanReusesOrSkipsAModuleBeforeItsGroupCompiles() throws IOException {
        byte[] earlier = compiledBytes("Library", LIBRARY);

        var heard = new ArrayList<String>();
        var errs  = new HashMap<String, ErrorList>();
        ModuleSetBuild reused = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs))),
                planner(Map.of("Library", Plan.reuse(earlier)), heard));
        assertTrue(reused.succeeded(), errs::toString);
        assertEquals(Status.REUSED, reused.outcome("Library").orElseThrow().status());
        // without a version, its file holds the bytes the host gave
        assertArrayEquals(earlier, reused.outcome("Library").orElseThrow().file().bytes());
        assertEquals(Status.COMPILED, reused.outcome("Importer").orElseThrow().status());
        // the plan of each module before its group, and its outcome after, with no compilation for one reused
        assertEquals(List.of("plan Library", "finished Library REUSED without", "plan Importer",
                "finished Importer COMPILED with"), heard);

        heard.clear();
        ModuleSetBuild skipped = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs))),
                planner(Map.of("Library", Plan.SKIP), heard));
        assertEquals(Status.SKIPPED, skipped.outcome("Library").orElseThrow().status());
        assertEquals(Set.of("Library"), skipped.outcome("Importer").orElseThrow().failedDependencies());
        // the importer is not planned: a module it imports is not there
        assertEquals(List.of("plan Library", "finished Library SKIPPED without", "finished Importer SKIPPED without"), heard);
    }

    @Test
    void aReusedModuleOfAnotherNameFailsItsModule() throws IOException {
        byte[] other = compiledBytes("Other", "module Other {}\n");
        var errs = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Importer", IMPORTER, errs), sourceModule("Library", LIBRARY, errs))),
                planner(Map.of("Library", Plan.reuse(other)), new ArrayList<>()));

        assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status());
        assertEquals(List.of(EmbeddingSupport.ERR_REUSED_NAME), codes(errs.get("Library")));
        assertEquals(Status.SKIPPED, build.outcome("Importer").orElseThrow().status());
    }

    @Test
    void aModulesTurnNamesItAndTheOutcomesOfTheModulesItNeedsFromTheGroupsBeforeIt() throws IOException {
        var turns = new ArrayList<ModuleSet.Turn>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Importer", IMPORTER, new HashMap<>()), sourceModule("Library", LIBRARY, new HashMap<>()))),
                new ModuleSet.Planner() {
                    @Override
                    public Plan plan(ModuleSet.Turn turn) {
                        turns.add(turn);
                        return Plan.COMPILE;
                    }

                    @Override
                    public void finished(ModuleSet.Done done) {}
                });

        assertTrue(build.succeeded());
        assertEquals(List.of("Library", "Importer"), turns.stream().map(ModuleSet.Turn::name).toList());
        assertEquals(Map.of(), turns.getFirst().imports());
        Map<String, Outcome> importer = turns.getLast().imports();
        assertEquals(Set.of("Library"), importer.keySet());
        assertSame(build.outcome("Library").orElseThrow(), importer.get("Library"));
    }

    @Test
    void theListenerThatAModulesCompileUsedIsTheOneTheHostHearsItsLaterPhaseThrough() throws IOException {
        var heard = new ErrorList(25);
        var dones = new ArrayList<ModuleSet.Done>();
        var source = "module Library { Boolean warned(Int n) = n.is(Int); Int broken() = missing(); }\n";
        compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", source, heard)),
                null, ModuleSet.Options.DEFAULT.withWarnings(ModuleSet.Warnings.SUPPRESS)), new ModuleSet.Planner() {
                    @Override
                    public Plan plan(ModuleSet.Turn turn) {
                        return Plan.COMPILE;
                    }

                    @Override
                    public void finished(ModuleSet.Done done) {
                        dones.add(done);
                    }
                });

        ErrorListener errs = dones.getFirst().errs();
        // it answers for what the compile delivered, and drops warnings as the options say
        assertTrue(errs.hasSeriousErrors());
        int before = heard.getErrors().size();
        errs.warn(EmbeddingSupport.ERR_INTERNAL, ErrorListener.NOWHERE, null, "a later phase's warning");
        assertEquals(before, heard.getErrors().size());
        errs.error(EmbeddingSupport.ERR_INTERNAL, ErrorListener.NOWHERE, null, "a later phase's error");
        assertEquals(before + 1, heard.getErrors().size());
    }

    @Test
    void aFinishedListenerStopsPollingThePlannerButStillHonorsItsErrorBudget() throws IOException {
        ErrorList host = new ErrorList(1);
        ModuleSet set  = new ModuleSet(List.of(sourceModule("Library", LIBRARY, host)));

        class CountingPlanner implements ModuleSet.Planner {
            int           polls;
            ErrorListener retained;

            @Override
            public Plan plan(ModuleSet.Turn turn) {
                return Plan.COMPILE;
            }

            @Override
            public boolean cancelled() {
                ++polls;
                return false;
            }

            @Override
            public void finished(ModuleSet.Done done) {
                retained = done.errs();
                checkListener();
            }

            void checkListener() {
                int before = polls;
                assertFalse(retained.isAbortDesired());
                assertEquals(before, polls);
            }
        }

        CountingPlanner planner = new CountingPlanner();
        assertTrue(compiler.compileModuleSet(set, planner).succeeded());
        planner.checkListener();

        // the host's own error budget still applies to its later analysis
        planner.retained.error("HOST-01", ErrorListener.NOWHERE);
        assertTrue(host.hasError("HOST-01"));
        assertTrue(planner.retained.isAbortDesired());
    }

    @Test
    void aFinishedListenerIsUnaffectedWhenTheHostCancelsTheNextModule() throws IOException {
        List<ModuleSet.Done> finished = new ArrayList<>();
        ModuleSet set = new ModuleSet(List.of(
                sourceModule("Library", LIBRARY, new ErrorList(25)),
                sourceModule("Importer", IMPORTER, new ErrorList(25))));

        compiler.compileModuleSet(set, new ModuleSet.Planner() {
            @Override
            public Plan plan(ModuleSet.Turn turn) {
                return Plan.COMPILE;
            }

            @Override
            public void finished(ModuleSet.Done done) {
                finished.add(done);
            }

            @Override
            public boolean cancelled() {
                return !finished.isEmpty();
            }
        });

        assertEquals(Status.COMPILED, finished.getFirst().outcome().status());
        assertEquals(Status.CANCELLED, finished.getLast().outcome().status());
        assertFalse(finished.getFirst().errs().isAbortDesired());
    }

    @Test
    void whatThePlannerThrowsAsItIsAskedWhetherTheCallIsCancelledEndsTheCall() throws IOException {
        class Throwing implements ModuleSet.Planner {
            final int                   at;
            final IllegalStateException thrown   = new IllegalStateException("the planner's own failure");
            final List<ModuleSet.Done>  finished = new ArrayList<>();
            boolean                     planned;
            int                         asked;

            Throwing(int at) {
                this.at = at;
            }

            @Override
            public Plan plan(ModuleSet.Turn turn) {
                planned = true;
                return Plan.COMPILE;
            }

            @Override
            public void finished(ModuleSet.Done done) {
                finished.add(done);
            }

            @Override
            public boolean cancelled() {
                if (planned && ++asked == at) {
                    throw thrown;
                }
                return false;
            }
        }

        // how often the call asks once the module is planned, as it loads and compiles it
        var counted = new Throwing(0);
        assertTrue(compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new ErrorList(25)))),
                counted).succeeded());
        int asked = counted.asked;
        assertTrue(asked > 4, () -> "asked " + asked);

        // as the module loads, as it compiles, and as the call asks once its group is done
        for (int at : List.of(1, 2, asked / 4, asked / 2, asked)) {
            var heard   = new ErrorList(25);
            var planner = new Throwing(at);
            var set     = new ModuleSet(List.of(sourceModule("Library", LIBRARY, heard)));

            IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> compiler.compileModuleSet(set, planner));
            assertSame(planner.thrown, thrown, () -> "at " + at);
            assertEquals(List.of(), planner.finished, () -> "at " + at);
            assertEquals(List.of(), codes(heard), () -> "at " + at);
        }
    }

    @Test
    void whatThePlannerThrowsAsTheSetIsOrderedEndsTheCallBeforeTheNextSupplierIsAsked() throws IOException {
        var thrown  = new IllegalStateException("the planner's own failure");
        var asked   = new AtomicInteger();
        var set     = new ModuleSet(List.of(sourceModule("Library", LIBRARY, new ErrorList(25)), new SourceModule(() -> {
            asked.incrementAndGet();
            throw new IllegalStateException("no sources");
        }, new ErrorList(25))));
        assertSame(thrown, assertThrows(IllegalStateException.class, () -> compiler.compileModuleSet(set,
                planner(Map.of(), new ArrayList<>(), () -> {
                    throw thrown;
                }))));
        assertEquals(0, asked.get());
    }

    @Test
    void aNullPlanIsRefused() throws IOException {
        var set = new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>())));
        assertThrows(NullPointerException.class, () -> compiler.compileModuleSet(set, new ModuleSet.Planner() {
            @Override
            public Plan plan(ModuleSet.Turn turn) {
                return null;
            }

            @Override
            public void finished(ModuleSet.Done done) {}
        }));
    }

    @Test
    void reusePlansCompareByModuleBytes() {
        byte[]     bytes = {1, 2, 3};
        Plan.Reuse plan  = new Plan.Reuse(bytes);
        Plan.Reuse copy  = new Plan.Reuse(plan.bytes());

        // neither the original array nor a returned copy can change the plan
        bytes[0] = 4;
        plan.bytes()[1] = 5;

        assertEquals(plan, copy);
        assertEquals(plan.hashCode(), copy.hashCode());
        assertNotEquals(plan, Plan.reuse(bytes));
    }

    @Test
    void aModuleReusedFromTheBytesOfItsFileServesCallAfterCall() throws IOException {
        byte[] bytes = compiledBytes("Library", LIBRARY);
        var plans = Map.of("Library", Plan.reuse(bytes));
        Outcome once  = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))),
                planner(plans, new ArrayList<>())).outcome("Library").orElseThrow();
        Outcome again = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()))),
                planner(plans, new ArrayList<>())).outcome("Library").orElseThrow();

        assertEquals(Status.REUSED, once.status());
        assertEquals(Status.REUSED, again.status());
        assertArrayEquals(bytes, once.file().bytes());
        assertArrayEquals(bytes, again.file().bytes());
    }

    @Test
    void aReusedModuleIsStampedWithTheVersionAsACopy() throws IOException {
        byte[] earlier = compiledBytes("Library", LIBRARY);
        byte[] given   = Arrays.copyOf(earlier, earlier.length);
        var version = new Version("4.5.6");
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>())), null,
                ModuleSet.Options.DEFAULT.withVersion(version)), planner(Map.of("Library", Plan.reuse(earlier)), new ArrayList<>()));

        Outcome reused = build.outcome("Library").orElseThrow();
        assertEquals(Status.REUSED, reused.status());
        assertArrayEquals(given, earlier);
        // its file holds the stamped module that the later groups link against, not the host's bytes
        assertEquals(version, reused.file().read().getVersion());
        assertFalse(Arrays.equals(earlier, reused.file().bytes()));
        File written = build.write(work.resolve("stamped").toFile(), Naming.SOURCE_FILE).getFirst();
        assertArrayEquals(reused.file().bytes(), Files.readAllBytes(written.toPath()));
    }

    @Test
    void theCallHoldsAModuleReadBackOnlyWhileAGroupToComeImportsIt() throws IOException {
        var top         = "module Top { package importer import Importer; String run() = importer.run(); }\n";
        var set         = new ModuleSet(List.of(sourceModule("Top", top, new HashMap<>()), sourceModule("Importer", IMPORTER, new HashMap<>()),
                sourceModule("Library", LIBRARY, new HashMap<>()), sourceModule("Other", "module Other {}\n", new HashMap<>())));
        var held        = new LinkedHashMap<String, Set<String>>();
        var setCompiler = new AtomicReference<ModuleSetCompiler>();
        setCompiler.set(new ModuleSetCompiler(core, set, new ModuleSet.Planner() {
            @Override
            public Plan plan(ModuleSet.Turn turn) {
                held.put(turn.name(), setCompiler.get().outputNames());
                return Plan.COMPILE;
            }

            @Override
            public void finished(ModuleSet.Done done) {}
        }));

        assertTrue(setCompiler.get().compile().succeeded());
        // Library and Importer until Top has compiled, which links Library through Importer, and Top
        // and Other never
        assertEquals(List.of("Library", "Importer", "Top", "Other"), List.copyOf(held.keySet()));
        assertEquals(Map.of("Library", Set.of(), "Importer", Set.of("Library"), "Top", Set.of("Library", "Importer"),
                "Other", Set.of()), held);
        assertEquals(Set.of(), setCompiler.get().outputNames());
    }

    @Test
    void aSourceModuleIsInASetOnceAndItsSuppliersAnswerServesOneLoad() throws IOException {
        SourceModule library = sourceModule("Library", LIBRARY, new HashMap<>());
        assertThrows(IllegalArgumentException.class, () -> new ModuleSet(List.of(library, library)));

        // two source modules that answer one ModuleInfo, and a source module that answers one loaded before
        var info = new ModuleInfo(write("Library", LIBRARY), false);
        assertThrows(IllegalArgumentException.class, () -> compiler.compileModuleSet(new ModuleSet(List.of(
                new SourceModule(() -> info, new ErrorList(25)), new SourceModule(() -> info, new ErrorList(25))))));
        assertThrows(IllegalArgumentException.class,
                () -> compiler.compileModuleSet(new ModuleSet(List.of(new SourceModule(() -> info, new ErrorList(25))))));
        // a source module whose supplier answers a fresh ModuleInfo each time serves call after call
        assertTrue(compiler.compileModuleSet(new ModuleSet(List.of(library))).succeeded());
        assertTrue(compiler.compileModuleSet(new ModuleSet(List.of(library))).succeeded());
    }

    @Test
    void theCallAsksEachSourceModuleForItsSourcesOnlyWhileItRunsOnceToOrderItAndOnceToCompileIt() throws IOException {
        var asked         = new LinkedHashMap<String, AtomicInteger>();
        var sourceModules = new ArrayList<SourceModule>();
        for (Map.Entry<String, String> module : Map.of("Importer", IMPORTER, "Library", LIBRARY).entrySet()) {
            File file = write(module.getKey(), module.getValue());
            var count = new AtomicInteger();
            asked.put(module.getKey(), count);
            sourceModules.add(new SourceModule(() -> {
                count.incrementAndGet();
                return new ModuleInfo(file, false);
            }, new ErrorList(25)));
        }
        var set = new ModuleSet(sourceModules);
        assertEquals(Map.of("Importer", 0, "Library", 0), counts(asked));

        assertTrue(compiler.compileModuleSet(set).succeeded());
        assertEquals(Map.of("Importer", 2, "Library", 2), counts(asked));
        // a module that its group's turn reuses is not asked again
        byte[] earlier = compiledBytes("Library", LIBRARY);
        assertTrue(compiler.compileModuleSet(set, planner(Map.of("Library", Plan.reuse(earlier)), new ArrayList<>())).succeeded());
        assertEquals(Map.of("Importer", 4, "Library", 3), counts(asked));
    }

    @Test
    void aGroupsSourcesLoadAtItsTurnAfterTheGroupBeforeItIsHeard() throws IOException {
        var events        = new ArrayList<String>();
        var sourceModules = new ArrayList<SourceModule>();
        for (List<String> module : List.of(List.of("Top", "module Top { package importer import Importer; String run() = importer.run(); }\n"),
                List.of("Importer", IMPORTER), List.of("Library", LIBRARY))) {
            File file = write(module.get(0), module.get(1));
            sourceModules.add(new SourceModule(() -> {
                events.add("asked " + module.get(0));
                return new ModuleInfo(file, false);
            }, new ErrorList(25)));
        }
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(sourceModules), new ModuleSet.Planner() {
            @Override
            public Plan plan(ModuleSet.Turn turn) {
                return Plan.COMPILE;
            }

            @Override
            public void finished(ModuleSet.Done done) {
                events.add("finished " + done.outcome().name());
            }
        });

        assertTrue(build.succeeded());
        // each once to order them, in the order given; then each group's at its turn, after the one before
        assertEquals(List.of("asked Top", "asked Importer", "asked Library",
                "asked Library", "finished Library", "asked Importer", "finished Importer", "asked Top", "finished Top"), events);
    }

    @Test
    void aModuleWhoseImportsChangeDuringTheCallFailsInsteadOfCompilingOutOfOrder() throws IOException {
        File before = write("Changing", "module Changing { Int run() = 1; }\n");
        File after  = write("Changing", "module Changing { package library import Library; String run() = library.describe(1); }\n");
        var answers = new AtomicInteger();
        var heard   = new ErrorList(25);
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                new SourceModule(() -> new ModuleInfo(answers.getAndIncrement() == 0 ? before : after, false), heard),
                sourceModule("Library", LIBRARY, new HashMap<>()))));

        Outcome changing = build.outcome("Changing").orElseThrow();
        assertEquals(Status.FAILED, changing.status());
        assertEquals(List.of(EmbeddingSupport.ERR_SOURCES_CHANGED), codes(heard));
        assertTrue(heard.getErrors().getFirst().getMessage().endsWith(
                "it imports Library now, which it did not when the set was ordered."),
                heard::toString);
        assertEquals(Status.COMPILED, build.outcome("Library").orElseThrow().status());
    }

    @Test
    void aModuleThatNoLongerLoadsAsOrderedFailsUnderItsOrderedNameAndItsImportersAreSkipped() throws IOException {
        // renamed at its turn, and then no longer a module at all
        for (String turn : List.of(LIBRARY.replace("module Library", "module Renamed"), "not a module\n")) {
            File before = write("Library", LIBRARY);
            File after  = write("Library", turn);
            var answers = new AtomicInteger();
            var heard   = new ErrorList(25);
            var errs    = new HashMap<String, ErrorList>();
            ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                    new SourceModule(() -> new ModuleInfo(answers.getAndIncrement() == 0 ? before : after, false), heard),
                    sourceModule("Importer", IMPORTER, errs))));

            Outcome library  = build.outcome("Library").orElseThrow(() -> new AssertionError(names(build)));
            Outcome importer = build.outcome("Importer").orElseThrow();
            assertAll(turn,
                    () -> assertEquals(Status.FAILED, library.status()),
                    () -> assertTrue(heard.hasSeriousErrors(), heard::toString),
                    () -> assertEquals(Status.SKIPPED, importer.status()),
                    () -> assertEquals(Set.of("Library"), importer.failedDependencies()),
                    () -> assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(errs.get("Importer"))));
        }
    }

    @Test
    void aSupplierThatThrowsOrAnswersNothingEndsTheCall() throws IOException {
        var thrown = new IllegalStateException("no sources");
        var throwing = new ModuleSet(List.of(sourceModule("Library", LIBRARY, new HashMap<>()), new SourceModule(() -> {
            throw thrown;
        }, new ErrorList(25))));
        assertSame(thrown, assertThrows(IllegalStateException.class, () -> compiler.compileModuleSet(throwing)));
        assertThrows(NullPointerException.class,
                () -> compiler.compileModuleSet(new ModuleSet(List.of(new SourceModule(() -> null, new ErrorList(25))))));
    }

    @Test
    void aListenerThatThrowsFailsItsModuleAndTheCallThrowsItOnceTheGroupIsDone() throws IOException {
        var thrown   = new AtomicInteger();
        var throwing = ErrorListener.collecting(err -> {
            throw new IllegalStateException("thrown " + thrown.incrementAndGet());
        });
        var pong     = new ErrorList(25);
        var heard    = new ArrayList<String>();
        var set      = new ModuleSet(List.of(sourceModule("Ping", withLast(PING, BROKEN), throwing), sourceModule("Pong", PONG, pong)));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> compiler.compileModuleSet(set, planner(Map.of(), heard)));

        assertEquals("thrown 1", e.getMessage());
        assertEquals(1, thrown.get());
        // Pong still heard why it was not compiled, and the host still heard both outcomes
        assertEquals(List.of(EmbeddingSupport.ERR_DEPENDENCY_FAILED), codes(pong));
        assertEquals(List.of("plan Ping", "plan Pong", "finished Ping FAILED with", "finished Pong SKIPPED without"), heard);
    }

    @Test
    void aHostThatThrowsOneObjectFromSeveralOfItsMethodsGetsThatObject() throws IOException {
        var thrown   = new IllegalStateException("the host's own failure");
        var throwing = ErrorListener.collecting(err -> {
            throw thrown;
        });
        // from the listeners of two modules of one group
        var both = new ModuleSet(List.of(sourceModule("Ping", withLast(PING, BROKEN), throwing),
                sourceModule("Pong", withLast(PONG, BROKEN), throwing)));
        assertSame(thrown, assertThrows(RuntimeException.class, () -> compiler.compileModuleSet(both)));

        // from a listener and finished(), and from a listener and cancelled()
        for (boolean asked : List.of(false, true)) {
            var heard = new AtomicInteger();
            var one   = new ModuleSet(List.of(sourceModule("Library", withLast(LIBRARY, BROKEN), ErrorListener.collecting(err -> {
                heard.incrementAndGet();
                throw thrown;
            }))));
            assertSame(thrown, assertThrows(RuntimeException.class, () -> compiler.compileModuleSet(one, new ModuleSet.Planner() {
                @Override
                public Plan plan(ModuleSet.Turn turn) {
                    return Plan.COMPILE;
                }

                @Override
                public void finished(ModuleSet.Done done) {
                    throw thrown;
                }

                @Override
                public boolean cancelled() {
                    if (asked && heard.get() > 0) {
                        throw thrown;
                    }
                    return false;
                }
            })));
        }
    }

    @Test
    void whatAListenerThrowsAsTheHostLogsToItOnHearingOfItsModuleReachesTheHost() throws IOException {
        var throwing = ErrorListener.collecting(err -> {
            throw new IllegalStateException("thrown for " + err.getCode());
        });
        var caught   = new ArrayList<String>();
        var set      = new ModuleSet(List.of(sourceModule("Library", LIBRARY, throwing)));
        ModuleSetBuild build = compiler.compileModuleSet(set, new ModuleSet.Planner() {
            @Override
            public Plan plan(ModuleSet.Turn turn) {
                return Plan.COMPILE;
            }

            @Override
            public void finished(ModuleSet.Done done) {
                // as a host's analysis of the module's structures logs to the module's listener
                try {
                    done.errs().log(new ErrorListener.ErrorInfo(Severity.ERROR, "HOST-01", new Object[0], null));
                } catch (IllegalStateException e) {
                    caught.add(e.getMessage());
                }
            }
        });

        assertEquals(List.of("thrown for HOST-01"), caught);
        assertEquals(Status.COMPILED, build.outcome("Library").orElseThrow().status());
    }

    @Test
    void aListenerThatAsksToStopWithoutAnErrorFailsItsModuleAndCancelsNothing() throws IOException {
        // only the planner cancels: a listener's request to stop ends its own module's compile
        var heard = new ArrayList<String>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Library", LIBRARY, ErrorListener.cancellable(new ErrorList(25), () -> true)),
                sourceModule("Ping", "module Ping { Int ping() = 1; }\n", new ErrorList(25)))),
                planner(Map.of(), heard));

        assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status(), build.outcomes()::toString);
        assertEquals(Status.COMPILED, build.outcome("Ping").orElseThrow().status(), build.outcomes()::toString);
    }

    @Test
    void aModuleWhoseListenerAsksToStopForItsOwnErrorsFailedAndWasNotCancelled() throws IOException {
        // an ErrorList asks to stop once it heard a fatal error, or as many errors as it holds
        var fatal  = new ErrorList(25);
        var budget = new ErrorList(1);
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Lost", "module Lost { package missing import Nowhere; Int run() = 1; }\n", fatal),
                sourceModule("Library", withLast(LIBRARY, BROKEN), budget))));

        assertTrue(fatal.isAbortDesired() && budget.isAbortDesired());
        assertEquals(Status.FAILED, build.outcome("Lost").orElseThrow().status(), fatal::toString);
        assertEquals(Status.FAILED, build.outcome("Library").orElseThrow().status(), budget::toString);
    }

    @Test
    void aCancelledCallPlansNothingAndItsModulesHearNothing() throws IOException {
        var heard = new ArrayList<String>();
        var errs  = new HashMap<String, ErrorList>();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Importer", IMPORTER, errs),
                sourceModule("Library", LIBRARY, errs))), planner(Map.of(), heard, () -> true));

        assertTrue(build.outcomes().stream().allMatch(outcome -> outcome.status() == Status.CANCELLED), build.outcomes()::toString);
        assertFalse(build.succeeded());
        // no plan: only the outcomes, in the order given, as modules that did not load have no imports
        assertEquals(List.of("finished Importer CANCELLED without", "finished Library CANCELLED without"), heard);
        assertTrue(errs.values().stream().allMatch(list -> list.getErrors().isEmpty()), errs::toString);
    }

    @Test
    void cancellationDuringOrderingSilencesDuplicateNamesAndMissingSources() throws IOException {
        File      empty = Files.createDirectories(work.resolve("empty")).toFile();
        ErrorList errs  = new ErrorList(25);
        ModuleSet set   = new ModuleSet(List.of(
                sourceModule("First", "module First {}", errs),
                sourceModule("Library", LIBRARY, errs),
                sourceModule("Library", LIBRARY, errs),
                new SourceModule(() -> new ModuleInfo(empty, false), errs)));

        ModuleSetBuild build = compiler.compileModuleSet(set,
                planner(Map.of(), new ArrayList<>(), () -> true));

        assertAll(
                () -> assertEquals(List.of(Status.CANCELLED, Status.CANCELLED,
                                Status.CANCELLED, Status.CANCELLED),
                        build.outcomes().stream().map(Outcome::status).toList()),
                () -> assertEquals(List.of(), codes(errs)));
    }

    @Test
    void cancellationAfterTheFirstDuplicatePreservesOnlyTheErrorAlreadyReported() throws IOException {
        ErrorList first  = new ErrorList(25);
        ErrorList second = new ErrorList(25);
        ModuleSet set    = new ModuleSet(List.of(
                sourceModule("Library", LIBRARY, first),
                sourceModule("Library", LIBRARY, second)));

        ModuleSetBuild build = compiler.compileModuleSet(set,
                planner(Map.of(), new ArrayList<>(), first::hasSeriousErrors));

        assertAll(
                () -> assertEquals(List.of(Status.FAILED, Status.CANCELLED),
                        build.outcomes().stream().map(Outcome::status).toList()),
                () -> assertEquals(List.of(EmbeddingSupport.ERR_DUPLICATE_MODULE), codes(first)),
                () -> assertEquals(List.of(), codes(second)));
    }

    @Test
    void cancellationWhileReloadingAGroupSilencesALaterMissingSource() throws IOException {
        File          ping      = write("Ping", PING);
        File          pong      = write("Pong", PONG);
        File          empty     = Files.createDirectories(work.resolve("empty")).toFile();
        ErrorList     errs      = new ErrorList(25);
        AtomicInteger pingLoads = new AtomicInteger();
        AtomicInteger pongLoads = new AtomicInteger();
        ModuleSet     set       = new ModuleSet(List.of(
                new SourceModule(() -> {
                    pingLoads.incrementAndGet();
                    return new ModuleInfo(ping, false);
                }, errs),
                new SourceModule(() -> {
                    File source = pongLoads.incrementAndGet() == 1 ? pong : empty;
                    return new ModuleInfo(source, false);
                }, errs)));

        // Ping and Pong compile together; cancelling during Ping's second load should spare
        // Pong a second load, even if its source has disappeared
        ModuleSetBuild build = compiler.compileModuleSet(set,
                planner(Map.of(), new ArrayList<>(), () -> pingLoads.get() == 2));

        assertAll(
                () -> assertEquals(1, pongLoads.get()),
                () -> assertEquals(List.of(Status.CANCELLED, Status.CANCELLED),
                        build.outcomes().stream().map(Outcome::status).toList()),
                () -> assertEquals(List.of(), codes(errs)));
    }

    @Test
    void aCancelKeepsWhatCompiledBeforeItCancelsTheRestAndIsNotAskedAgain() throws IOException {
        var heard   = new ArrayList<String>();
        var errs    = new HashMap<String, ErrorList>();
        var cancel  = new AtomicBoolean();
        var answers = new AtomicInteger();
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(
                sourceModule("Importer", IMPORTER, errs),
                sourceModule("Library", LIBRARY, errs))), planner(Map.of(), heard, () -> {
                    // the host cancels as it hears that Library compiled
                    boolean cancelled = cancel.get() || heard.contains("finished Library COMPILED with");
                    cancel.set(cancelled);
                    if (cancelled) {
                        answers.incrementAndGet();
                    }
                    return cancelled;
                }));

        assertEquals(Status.COMPILED, build.outcome("Library").orElseThrow().status(), build.outcomes()::toString);
        assertEquals(Status.CANCELLED, build.outcome("Importer").orElseThrow().status(), build.outcomes()::toString);
        assertEquals(List.of("plan Library", "finished Library COMPILED with", "finished Importer CANCELLED without"), heard);
        assertTrue(errs.values().stream().allMatch(list -> list.getErrors().isEmpty()), errs::toString);
        assertEquals(1, answers.get());
    }

    @Test
    void aFailedModuleStillGivesTheHostWhatItsAttemptProduced() throws IOException {
        var compilations = new HashMap<String, Compilation>();
        var errs = new HashMap<String, ErrorList>();
        compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Library", LIBRARY.replace("\"positive\"", "missing()"), errs))),
                new ModuleSet.Planner() {
                    @Override
                    public Plan plan(ModuleSet.Turn turn) {
                        return Plan.COMPILE;
                    }

                    @Override
                    public void finished(ModuleSet.Done done) {
                        compilations.put(done.outcome().name(), done.compilation());
                    }
                });
        Compilation compilation = compilations.get("Library");
        assertNotNull(compilation);
        assertNull(compilation.module());
        assertNotNull(compilation.file());
        assertNotNull(compilation.parsed());
    }

    @Test
    void theSameSetCompilesToTheSameBytesTwice() throws IOException {
        ModuleSetBuild once  = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Importer", IMPORTER, new HashMap<>()),
                sourceModule("Library", LIBRARY, new HashMap<>()))));
        ModuleSetBuild again = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule("Importer", IMPORTER, new HashMap<>()),
                sourceModule("Library", LIBRARY, new HashMap<>()))));
        List<File> first  = once.write(work.resolve("once").toFile(), Naming.SOURCE_FILE);
        List<File> second = again.write(work.resolve("again").toFile(), Naming.SOURCE_FILE);
        for (int i = 0; i < first.size(); ++i) {
            assertArrayEquals(Files.readAllBytes(first.get(i).toPath()), Files.readAllBytes(second.get(i).toPath()),
                    first.get(i)::getName);
        }
    }

    // ----- helpers -------------------------------------------------------------------------------

    private record Compiled(Outcome outcome, ErrorList errs) {}

    private Compiled compileWith(ModuleSet.Warnings warnings, String source) throws IOException {
        var errs = new ErrorList(25);
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(
                List.of(sourceModule("Warned", source, errs)),
                null, ModuleSet.Options.DEFAULT.withWarnings(warnings)));
        return new Compiled(build.outcomes().getFirst(), errs);
    }

    /**
     * A module in a directory of its own, whose listener goes into {@code errs} under its name.
     */
    private SourceModule sourceModule(String name, String source, Map<String, ErrorList> errs) throws IOException {
        return sourceModule(name, source, errs.computeIfAbsent(name, _ -> new ErrorList(25)));
    }

    /**
     * A module in a directory of its own, whose supplier makes a new ModuleInfo of it each time.
     */
    private SourceModule sourceModule(String name, String source, ErrorListener errs) throws IOException {
        File file = write(name, source);
        return new SourceModule(() -> new ModuleInfo(file, false), errs);
    }

    /**
     * A module in a directory of its own that may see only the modules of the set given.
     */
    private SourceModule seeing(String name, String source, ErrorListener errs, ModuleSet.Visibility visible) throws IOException {
        File file = write(name, source);
        return new SourceModule(() -> new ModuleInfo(file, false), errs, visible);
    }

    /**
     * @return the bytes of the file that the module compiles to, as a host keeps them to reuse it
     */
    private byte[] compiledBytes(String name, String source) throws IOException {
        ModuleSetBuild build = compiler.compileModuleSet(new ModuleSet(List.of(sourceModule(name, source, new HashMap<>()))));
        assertTrue(build.succeeded(), name);
        return build.outcomes().getFirst().file().bytes();
    }

    private File write(String name, String source) throws IOException {
        Path dir = Files.createDirectories(work.resolve("src").resolve(name + "-" + sources++));
        return Files.writeString(dir.resolve(name + ".x"), source).toFile();
    }

    /**
     * @return the module's source with a declaration added before its last brace
     */
    private static String withLast(String module, String declaration) {
        return module.substring(0, module.lastIndexOf('}')) + declaration + "\n";
    }

    private static Map<String, Integer> counts(Map<String, AtomicInteger> asked) {
        var counts = new HashMap<String, Integer>();
        asked.forEach((name, count) -> counts.put(name, count.get()));
        return counts;
    }

    private static List<String> names(ModuleSetBuild build) {
        return build.outcomes().stream().map(Outcome::name).toList();
    }

    private static List<String> codes(ErrorList errs) {
        return errs.getErrors().stream().map(ErrorListener.ErrorInfo::getCode).toList();
    }

    private ModuleSet.Planner planner(Map<String, Plan> plans, List<String> heard) {
        return planner(plans, heard, () -> false);
    }

    /**
     * A planner that says what it heard, as {@link #planner(Map, List)}, and whose host cancels
     * the call once {@code cancelled} answers true.
     */
    private ModuleSet.Planner planner(Map<String, Plan> plans, List<String> heard, BooleanSupplier cancelled) {
        return new ModuleSet.Planner() {
            @Override
            public Plan plan(ModuleSet.Turn turn) {
                heard.add("plan " + turn.name());
                return plans.getOrDefault(turn.name(), Plan.COMPILE);
            }

            @Override
            public void finished(ModuleSet.Done done) {
                Outcome outcome = done.outcome();
                heard.add("finished " + outcome.name() + " " + outcome.status() + (done.compilation() == null ? " without" : " with"));
            }

            @Override
            public boolean cancelled() {
                return cancelled.getAsBoolean();
            }
        };
    }
}
