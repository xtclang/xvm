package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.runtime.EmbeddedCompileRequest.Printing;

import org.xvm.testing.Await;

/**
 * EMBEDDED compiles in a compiler process that is kept between builds, with a real one. The timeout is only against a
 * hang.
 */
@Timeout(Await.LIVELOCK_SECONDS)
class KeptCompileTest {
    private static final Logger LOG = Logging.getLogger(KeptCompileTest.class);

    @TempDir
    Path dir;

    @BeforeEach
    @AfterEach
    void dropAll() {
        final var dropped = List.copyOf(KeptCompilers.processes().compilers().values());
        KeptCompilers.processes().endBuild(0, false);
        // or the test's JVM may end before the copies are deleted
        dropped.forEach(process -> Await.until(() -> Files.notExists(process.directory()), process.directory()));
    }

    @Test
    void aCompilerProcessOutlivesItsBuildAndWritesWhatTheDaemonDoes() throws Exception {
        final XtcLauncherRuntime runtime = EmbeddedCompileRuntimeTest.runtime();
        final var pids = new ArrayList<Long>();
        for (final String out : List.of("first", "second")) {
            final var logged = new ArrayList<String>();
            assertEquals(List.of(), compileKept(out, "1g", EmbeddedCompileRuntimeTest.recording(logged)));
            assertTrue(logged.stream().anyMatch(line -> line.startsWith("INFO ") && line.contains("Wrote")),
                logged::toString);
            pids.add(kept().pid());
        }
        assertEquals(pids.getFirst(), pids.getLast());

        // a build that does not ask to keep leaves it alone
        final EmbeddedRuntimeBuildService daemon = EmbeddedCompileRuntimeTest.newService();
        try {
            assertEquals(List.of(), daemon.compile(runtime, request("daemon"), true, LOG));
        } finally {
            daemon.close();
        }
        assertEquals(pids.getFirst(), kept().pid());
        final byte[] expected = Files.readAllBytes(dir.resolve("daemon/Hello.xtc"));
        assertArrayEquals(expected, Files.readAllBytes(dir.resolve("first/Hello.xtc")));
        assertArrayEquals(expected, Files.readAllBytes(dir.resolve("second/Hello.xtc")));
    }

    @Test
    void aCompilerProcessThatRunsOutOfMemoryFailsItsCompileSaysSoAndIsKeptNoMore() {
        // a fraction of what the core libraries alone take
        final var failure = assertThrows(GradleException.class, () -> compileKept("out", "8m", LOG));
        assertTrue(failure.getMessage().contains("OutOfMemoryError"), failure.getMessage());
        assertTrue(failure.getMessage().contains("a maximum heap of 8m: embeddedMaxHeap"), failure.getMessage());
        assertFalse(Files.exists(dir.resolve("out/Hello.xtc")));
        assertEquals(Map.of(), KeptCompilers.processes().compilers());
    }

    @Test
    void aCompileWhoseProcessCannotStartSaysWhyAndCompilesNothing() {
        final var failure = assertThrows(CompilerProcessStartException.class, () -> compileKept("out", "1k", LOG));
        assertTrue(failure.getMessage().contains("heap"), failure.getMessage());
        assertFalse(Files.exists(dir.resolve("out/Hello.xtc")));
        assertEquals(Map.of(), KeptCompilers.processes().compilers());
    }

    @Test
    void theProcessKeyIncludesTheEntireOrderedArgumentList() throws IOException {
        final var runtime = EmbeddedCompileRuntimeTest.runtime();
        final var one = new CompilerProcessOptions(java(), List.of("-Dname=a", "-Dname=b"), "1g");
        final var two = new CompilerProcessOptions(java(), List.of("-Dname=b", "-Dname=a"), "1g");
        final var same = new CompilerProcessOptions(java(), List.of("-Dname=a", "-Dname=b"), "1g");
        final var first = CompilerProcesses.processKey(runtime, true, one);
        assertEquals(first, CompilerProcesses.processKey(runtime, true, same));
        assertNotEquals(first, CompilerProcesses.processKey(runtime, true, two));
    }

    @Test
    void aTasksJvmArgumentsThatSizeTheHeapTakePrecedence() {
        assertEquals(List.of("-Xmx3g"), heap(List.of("-Xmx3g"), "2g"));
        assertEquals(List.of(), heap(List.of("-XX:MaxRAMPercentage=50"), "2g"));
        assertEquals(1, heap(List.of("-Xms64m"), null).size());
        assertEquals(1, heap(List.of("-XX:InitialHeapSize=64M"), null).size());
        assertEquals(List.of("-Xmx900g"), heap(List.of("-Xms900g"), null));
        assertThrows(IllegalArgumentException.class, () -> heap(List.of("-Xms64m"), "32m"));
        assertEquals(List.of("-Xmx8g"), heap(List.of("-Xms5g"), "8g"));
        assertEquals(1, heap(List.of("-Xss4m"), null).size());
    }

    private List<String> heap(final List<String> jvmArgs, final String maxHeap) {
        return CompilerProcesses.processCommand(new CompilerProcessOptions("java", jvmArgs, maxHeap), true,
            "classes", dir).stream().filter(arg -> arg.startsWith("-Xmx")).toList();
    }

    @Test
    void aCompileThatRunsOutOfTheHeapOfItsJvmArgumentsNamesThem() throws IOException {
        final var options = new CompilerProcessOptions(java(), List.of("-Xmx8m"), "1g");
        final EmbeddedRuntimeBuildService service = keeping();
        try {
            final var failure = assertThrows(GradleException.class, () -> service.compileKept(
                EmbeddedCompileRuntimeTest.runtime(), request("out"), true, options, LOG));
            assertTrue(failure.getMessage().contains("The task's jvmArgs size the heap"), failure.getMessage());
            assertFalse(failure.getMessage().contains("embeddedMaxHeap"), failure.getMessage());
        } finally {
            service.close();
        }
    }

    @Test
    void theDefaultMaximumHeapIsAQuarterOfTheMemoryAndNoMoreThanFourGigabytes() {
        assertEquals("512m", CompilerProcessOptions.defaultMaxHeap(2L << 30));
        assertEquals("4096m", CompilerProcessOptions.defaultMaxHeap(64L << 30));
    }

    @Test
    void aCompilerProcessWhosePrivateCopiesWereDeletedStillCompiles() throws Exception {
        assertEquals(List.of(), compileKept("first", "1g", LOG));
        final CompilerProcess process = kept();
        final Path copies = process.directory();
        // the core modules' copies, as a cleaner of the temporary directory would
        final List<Path> modules = modules(copies);
        assertFalse(modules.isEmpty());
        for (final Path file : modules) {
            Files.delete(file);
        }
        assertEquals(List.of(), compileKept("second", "1g", LOG));
        // the compiler may hold what it loaded from them before
        assertEquals(modules, modules(copies));
        assertEquals(process.pid(), kept().pid());
        assertArrayEquals(Files.readAllBytes(dir.resolve("first/Hello.xtc")),
            Files.readAllBytes(dir.resolve("second/Hello.xtc")));
    }

    private static List<Path> modules(final Path dir) throws IOException {
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(path -> path.toString().endsWith(".xtc")).sorted().toList();
        }
    }

    @Test
    void aCompilerProcessEndsWithItsInputDeletesItsCopiesAndWritesOnlyAnswersWhateverTheJvmLogs() throws Exception {
        final String classPath = System.getProperty("java.class.path") + File.pathSeparator +
            EmbeddedCompileRuntimeTest.runtime().launcherJar();
        final var copies = Files.createTempDirectory(dir, "xtc-embedded-");
        Files.writeString(copies.resolve("copy"), "");
        final var builder = new ProcessBuilder(
            CompilerProcesses.processCommand(process("256m"), true, classPath, copies));
        // which logs to the standard output from the JVM's start on
        builder.environment().put("JAVA_TOOL_OPTIONS", "-Xlog:gc*");
        final Process process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            // the start of a stream of messages, and none
            new ObjectOutputStream(process.getOutputStream()).close();
            final var header = new ByteArrayOutputStream();
            new ObjectOutputStream(header).close();
            // first, as the timeout cannot interrupt a read
            assertEquals(0, process.waitFor());
            assertArrayEquals(header.toByteArray(), process.getInputStream().readAllBytes());
            assertFalse(Files.exists(copies));
        } finally {
            process.destroyForcibly();
        }
    }

    // as one build
    private List<String> compileKept(final String out, final String maxHeap, final Logger logger) throws IOException {
        final EmbeddedRuntimeBuildService service = keeping();
        try {
            return service.compileKept(EmbeddedCompileRuntimeTest.runtime(), request(out), true, process(maxHeap), logger);
        } finally {
            service.close();
        }
    }

    // as a compile task, which sets how many processes its build keeps
    private static EmbeddedRuntimeBuildService keeping() {
        final EmbeddedRuntimeBuildService service = EmbeddedCompileRuntimeTest.newService();
        service.configureRetention(new EmbeddedCompilerSettings(true, null, EmbeddedCompilerSettings.DEFAULT_KEPT, List.of()));
        return service;
    }

    private static CompilerProcess kept() {
        final var compilers = KeptCompilers.processes().compilers().values();
        assertEquals(1, compilers.size());
        return compilers.iterator().next();
    }

    private EmbeddedCompileRequest request(final String out) throws IOException {
        final Path source = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"),
            "module Hello { void run() { @Inject Console console; console.print(\"Hello\"); } }");
        return new EmbeddedCompileRequest(dir.resolve(out).toFile(), dir.resolve("resources").toFile(),
            List.of(EmbeddedCompileRuntimeTest.modules()), List.of(source.toFile()), false, false, false, "1.0", null, true,
            EmbeddedCompileRuntimeTest.marker(dir), Printing.DEFAULT);
    }

    private static CompilerProcessOptions process(final String maxHeap) {
        return new CompilerProcessOptions(java(), List.of("-Xss4m"), maxHeap);
    }

    private static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }
}
