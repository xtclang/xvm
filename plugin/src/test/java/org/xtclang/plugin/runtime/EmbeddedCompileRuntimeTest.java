package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.services.BuildServiceParameters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xtclang.plugin.XtcLauncherRuntime;

/**
 * EMBEDDED compiles against the XDK's modules, and DIRECT runs beside them: the compiles start no interpreter, and they
 * share no class loader, so no runtime state, with the runs. The javatools jar and the modules are test resources, which
 * the plugin's build resolves, so these tests always run.
 */
class EmbeddedCompileRuntimeTest {
    private static final Logger LOGGER = Logging.getLogger(EmbeddedCompileRuntimeTest.class);
    // the builds, by their start, one per service
    private static final AtomicLong BUILDS = new AtomicLong();
    private static final String MODULE = """
        module Hello {
            void run() {
                @Inject Console console;
                assert 6 * 7 == 42;
                console.print("Hello from an EMBEDDED compile");
            }
        }
        """;

    private static final String LIB = """
        module Lib {
            const Greeter(String text) {
                String hello() {
                    return text;
                }

                String METHOD() {
                    return text + "!";
                }
            }
        }
        """;
    private static final String APP = """
        module App {
            package lib import Lib;

            void run() {
                @Inject Console console;
                console.print(new lib.Greeter("Hello").METHOD());
            }
        }
        """;

    @TempDir
    Path dir;

    @Test
    void embeddedCompilesStartNoInterpreterAndShareNoLoaderWithDirectRuns() throws Exception {
        final var runtime = runtime();
        final var out = dir.resolve("out");
        final var service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(out), options(true), LOGGER));
            assertTrue(Files.isRegularFile(out.resolve("Hello.xtc")));
            final var compile = service.findCompileRuntime(runtime, true).orElseThrow();
            assertNoInterpreter(compile);

            // the Runner sets the interpreter's JVM-wide state, in the DIRECT runtime's loader only
            final var modulePath = List.of(modules(), out.toFile());
            final var run = new DirectRunRequest(dir.toFile(), modulePath, false, false, false, "Hello", "run",
                List.of(), List.of());
            assertEquals(0, service.executeRun(runtime, run, LOGGER));
            final var direct = service.findDirectRuntime(runtime).orElseThrow();
            assertNotSame(compile.classLoader(), direct.classLoader());
            assertNotNull(staticField(direct.classLoader(), "org.xvm.runtime.template.xObject", "INSTANCE"));
            assertNoInterpreter(compile);

            // a compile after the run is as clean
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("again")),
                options(true), LOGGER));
            assertNoInterpreter(compile);
        } finally {
            service.close();
        }
    }

    @Test
    void javatoolsJarsOfOneContentUnderOtherNamesShareOneCopy() throws Exception {
        final var published = runtime();
        final var extracted = Files.copy(published.launcherJar().toPath(),
            Files.createDirectories(dir.resolve("xdk/javatools")).resolve("javatools.jar")).toFile();
        for (final var runtime : List.of(published,
                new XtcLauncherRuntime("extracted XDK contents", extracted, List.of(extracted)))) {
            final var service = newService();
            try {
                assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("out")),
                    options(true), LOGGER));
            } finally {
                service.close();
            }
        }
        try (var copies = Files.list(dir.resolve("copies/javatools"))) {
            assertEquals(1, copies.count());
        }
    }

    @Test
    void aThreadInterruptedAlreadyStartsNoCompile() throws Exception {
        final var runtime = runtime();
        final var service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("first")),
                options(true), LOGGER));
            final var hook = beforeCompile(service.findCompileRuntime(runtime, true).orElseThrow());
            final var started = new CountDownLatch(1);
            hook.set(null, (Consumer<CountDownLatch>) cancelled -> started.countDown());
            try {
                final var request = helloRequest(dir.resolve("interrupted"));
                Thread.currentThread().interrupt();
                assertThrows(RuntimeException.class, () -> service.executeEmbeddedCompile(runtime, request,
                    options(true), LOGGER));
                assertTrue(Thread.interrupted());
                assertEquals(1, started.getCount());
                assertFalse(Files.exists(dir.resolve("interrupted/Hello.xtc")));
            } finally {
                hook.set(null, null);
            }
        } finally {
            service.close();
        }
    }

    @Test
    void aRunningCompileIsCancelledWhenItsTasksThreadIsInterruptedAndEndsFirst() throws Exception {
        final var runtime = runtime();
        final var service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("first")),
                options(true), LOGGER));
            final var hook = beforeCompile(service.findCompileRuntime(runtime, true).orElseThrow());
            final var started = new CountDownLatch(1);
            final var held = new AtomicBoolean();
            // the compile, on its thread, waits until it is cancelled: the test decides by latches alone
            hook.set(null, (Consumer<CountDownLatch>) cancelled -> {
                held.set(true);
                started.countDown();
                awaitUninterruptibly(cancelled);
            });
            final var request = helloRequest(dir.resolve("cancelled"));
            final var thrown = new AtomicReference<Throwable>();
            final var task = new Thread(() -> {
                try {
                    service.executeEmbeddedCompile(runtime, request, options(true), LOGGER);
                } catch (final Throwable e) {
                    thrown.set(e);
                } finally {
                    // a call that fails before its compile holds lets the test go on, and fail, instead of waiting
                    started.countDown();
                }
            });
            try {
                task.start();
                // bounds only against a hang: each wait ends at once unless the cancel is broken
                assertTrue(started.await(1, TimeUnit.MINUTES));
                if (!held.get()) {
                    task.join(Duration.ofMinutes(1));
                    fail("The call ended before the hook held its compile", thrown.get());
                }
                // as Gradle interrupts a task's thread when the build is cancelled
                task.interrupt();
                task.join(Duration.ofMinutes(1));
                assertFalse(task.isAlive(), "The call did not end when its thread was interrupted");
            } finally {
                hook.set(null, null);
            }
            // the cancel, not another failure of the call
            assertTrue(causes(thrown.get()).anyMatch(e -> String.valueOf(e.getMessage())
                .contains("Interrupted while compiling: the compile was cancelled")), String.valueOf(thrown.get()));
            // the compile ended, and gave its lease back, before the call returned, and wrote nothing
            assertFalse(Thread.getAllStackTraces().keySet().stream()
                .anyMatch(thread -> thread.getName().equals("xtc-embedded-compile") && thread.isAlive()));
            assertFalse(Files.exists(dir.resolve("cancelled/Hello.xtc")));
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("after")),
                options(true), LOGGER));
            assertEquals(1, instances(service.findCompileRuntime(runtime, true).orElseThrow()).size());
        } finally {
            service.close();
        }
    }

    // the hook of the compile-only loader's own copy of the compiler's entry points
    private static Field beforeCompile(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final var hook = compile.compileMethod().getDeclaringClass().getDeclaredField("beforeCompile");
        hook.setAccessible(true);
        return hook;
    }

    // at most a minute, only against a hang: the compile's thread, which is not a daemon thread, would keep the test's
    // JVM from ending if its cancel never came
    private static void awaitUninterruptibly(final CountDownLatch latch) {
        final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
        while (true) {
            try {
                latch.await(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                return;
            } catch (final InterruptedException e) {
                // the compile's thread is never interrupted: its task's thread is
            }
        }
    }

    private static Stream<Throwable> causes(final Throwable thrown) {
        return Stream.iterate(thrown, Objects::nonNull, Throwable::getCause);
    }

    @Test
    void aJavatoolsWithoutTheFieldsThatTheInterpreterCheckReadsSkipsTheCheck() throws Exception {
        final var runtime = runtime();
        final var service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("out")),
                options(true), LOGGER));
            final var compile = service.findCompileRuntime(runtime, true).orElseThrow();
            final var check = compile.startedInterpreterMethod().getDeclaringClass().getDeclaredMethod(
                "startedInterpreter", compile.compilers().getClass(), String.class, String.class);
            check.setAccessible(true);
            assertNull(check.invoke(null, compile.compilers(), "NO_SUCH_FIELD", "connector"));
            assertEquals(Boolean.FALSE, check.invoke(null, compile.compilers(), "RUNTIME_OWNER", "connector"));
        } finally {
            service.close();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRuntimeInWhichAnInterpreterStartedIsNotUsedAgain() throws Exception {
        final var runtime = runtime();
        final var service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("a")),
                options(true), LOGGER));
            final var tainted = service.findCompileRuntime(runtime, true).orElseThrow();
            // as an interpreter would: the embedding's one-runtime claim taken in the compile-only loader
            final var owner = tainted.classLoader().loadClass("org.xvm.api.EmbeddingSupport")
                .getDeclaredField("RUNTIME_OWNER");
            owner.setAccessible(true);
            ((AtomicReference<Object>) owner.get(null)).set(new Object());
            assertThrows(RuntimeException.class, () -> service.executeEmbeddedCompile(runtime,
                helloRequest(dir.resolve("b")), options(true), LOGGER));
            assertTrue(service.findCompileRuntime(runtime, true).isEmpty());
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("c")),
                options(true), LOGGER));
            assertNotSame(tainted, service.findCompileRuntime(runtime, true).orElseThrow());
        } finally {
            service.close();
        }
    }

    @Test
    void theCompileOnlyLoaderEnablesAssertionsAsTheTaskDoes() throws Exception {
        final var runtime = runtime();
        final var service = newService();
        try {
            for (final boolean enabled : List.of(true, false)) {
                assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("out-" + enabled)),
                    options(enabled), LOGGER));
                final var loader = service.findCompileRuntime(runtime, enabled).orElseThrow().classLoader();
                assertEquals(enabled, Class.forName("org.xvm.api.EmbeddingSupport", false, loader).desiredAssertionStatus());
            }
            assertNotSame(service.findCompileRuntime(runtime, true).orElseThrow(),
                service.findCompileRuntime(runtime, false).orElseThrow());
        } finally {
            service.close();
        }
    }

    @Test
    void aModuleThatDoesNotCompileIsNamedWithWhyAndLeavesNoFile() throws Exception {
        final var out = dir.resolve("out");
        final var service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime(), helloRequest(out), options(true), LOGGER));
            assertTrue(Files.isRegularFile(out.resolve("Hello.xtc")));
            Files.writeString(dir.resolve("src/Hello.x"), "module Hello { void run() { Int x = \"text\"; } }");
            final var failures = service.executeEmbeddedCompile(runtime(), request(List.of(modules()), out,
                dir.resolve("src/Hello.x")), options(true), LOGGER);
            assertEquals(1, failures.size());
            assertTrue(failures.getFirst().startsWith("Hello: failed: "), failures.getFirst());
            assertFalse(Files.exists(out.resolve("Hello.xtc")));
        } finally {
            service.close();
        }
    }

    @Test
    void anInstanceWhoseCompileThrewIsClosedAndNotLeasedAgain() throws Exception {
        final var runtime = runtime();
        final var service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("a")), options(true),
                LOGGER));
            final var compile = service.findCompileRuntime(runtime, true).orElseThrow();
            final var first = instances(compile).getFirst();
            // a timestamp that is not one ends the leased call with an exception, as a compiler failure would
            final var throwing = new DirectCompileRequest(dir.toFile(), dir.resolve("b").toFile(),
                dir.resolve("resources").toFile(), List.of(modules()), List.of(dir.resolve("src/Hello.x").toFile()), true,
                false, false, false, false, false, "1.0", "not a time");
            assertThrows(RuntimeException.class, () -> service.executeEmbeddedCompile(runtime, throwing, options(true),
                LOGGER));
            assertTrue((Boolean) first.getClass().getMethod("isClosed").invoke(first));
            assertEquals(List.of(), instances(compile));
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("c")), options(true),
                LOGGER));
            assertEquals(1, instances(compile).size());
            assertNotSame(first, instances(compile).getFirst());
        } finally {
            service.close();
        }
    }

    @Test
    void aKeptRuntimeOutlivesItsBuildWithOneInstanceForEachOfItsMostRecentCores() throws Exception {
        final var runtime = runtime();
        final var kept = KeptCompileRuntimes.instance();
        kept.closeAll();
        // five cores of different content: the XDK's modules, each with a file of its own
        final List<File> cores = new ArrayList<>();
        for (int i = 0; i < KeptCompileRuntimes.MAX_CORES + 1; i++) {
            final var core = copyModules(dir.resolve("xdk" + i));
            Files.writeString(core.toPath().resolve("extra.xtc"), "core " + i);
            cores.add(core);
        }
        final var first = newService();
        try {
            for (final var core : cores) {
                assertEquals(List.of(), first.executeEmbeddedCompile(runtime, request(List.of(core), dir.resolve("out"),
                    helloSource()), keeping(), 2L << 30, LOGGER));
            }
            assertTrue(first.findCompileRuntime(runtime, true).isEmpty());
        } finally {
            first.close();
        }
        final var entry = (DirectRuntimeBuildService.CompileRuntimeEntry)
            kept.find(DirectRuntimeBuildService.fingerprint(runtime), true).orElseThrow();
        // the four cores compiled against last, each with one instance
        assertEquals(List.of(KeptCompileRuntimes.MAX_CORES, KeptCompileRuntimes.MAX_CORES), counts(entry));
        assertNoInterpreter(entry);

        final var second = newService();
        try {
            assertEquals(List.of(), second.executeEmbeddedCompile(runtime, request(List.of(cores.getLast()),
                dir.resolve("out"), helloSource()), keeping(), 2L << 30, LOGGER));
            assertSame(entry, kept.find(DirectRuntimeBuildService.fingerprint(runtime), true).orElseThrow());
            assertEquals(List.of(KeptCompileRuntimes.MAX_CORES, KeptCompileRuntimes.MAX_CORES), counts(entry));
        } finally {
            second.close();
        }

        // a build in which no compile asks to keep ends with nothing kept
        final var third = newService();
        try {
            assertEquals(List.of(), third.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("out")), options(true),
                LOGGER));
        } finally {
            third.close();
        }
        assertTrue(kept.find(DirectRuntimeBuildService.fingerprint(runtime), true).isEmpty());
        assertEquals(0, kept.runtimes());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aKeptRuntimeInWhichAnInterpreterStartedIsNotKept() throws Exception {
        final var runtime = runtime();
        final var kept = KeptCompileRuntimes.instance();
        kept.closeAll();
        final var service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("a")), keeping(),
                2L << 30, LOGGER));
            final var tainted = (DirectRuntimeBuildService.CompileRuntimeEntry)
                kept.find(DirectRuntimeBuildService.fingerprint(runtime), true).orElseThrow();
            final var owner = tainted.classLoader().loadClass("org.xvm.api.EmbeddingSupport")
                .getDeclaredField("RUNTIME_OWNER");
            owner.setAccessible(true);
            ((AtomicReference<Object>) owner.get(null)).set(new Object());
            assertThrows(RuntimeException.class, () -> service.executeEmbeddedCompile(runtime,
                helloRequest(dir.resolve("b")), keeping(), 2L << 30, LOGGER));
            assertTrue(kept.find(DirectRuntimeBuildService.fingerprint(runtime), true).isEmpty());
        } finally {
            service.close();
        }
        assertEquals(0, kept.runtimes());
    }

    @Test
    void aBuildWhoseServiceWasNeverClosedHoldsUpNoLaterBuild() throws Exception {
        final var runtime = runtime();
        final var kept = KeptCompileRuntimes.instance();
        kept.closeAll();
        // a build that kept, and whose service was never closed
        final var unclosed = newService();
        assertEquals(List.of(), unclosed.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("a")), keeping(),
            2L << 30, LOGGER));
        assertEquals(1, kept.runtimes());
        // the next build, in which no compile keeps, closes what it kept
        final var next = newService();
        try {
            assertEquals(List.of(), next.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("b")), options(true),
                LOGGER));
        } finally {
            next.close();
        }
        assertEquals(0, kept.runtimes());
    }

    private Path helloSource() throws IOException {
        return Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
    }

    private static List<?> counts(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        return (List<?>) compile.endBuildMethod().getDeclaringClass()
            .getMethod("counts", compile.compilers().getClass()).invoke(null, compile.compilers());
    }

    @Test
    void compilesWithTheSameCoreShareOneInstanceAndReadTheirOwnDependenciesAnew() throws Exception {
        final var runtime = runtime();
        // two projects, each with the XDK extracted into a directory of its own, as the plugin extracts it
        final var core1 = copyModules(dir.resolve("xdk1"));
        final var core2 = copyModules(dir.resolve("xdk2"));
        final var libOut = Files.createDirectories(dir.resolve("lib-out"));
        final var appOut = Files.createDirectories(dir.resolve("app-out"));
        final var service = newService();
        try {
            for (final String method : List.of("first", "second")) {
                // the library's method is renamed between the two compiles of the application, which calls it
                final var lib = Files.writeString(Files.createDirectories(dir.resolve("lib")).resolve("Lib.x"),
                    LIB.replace("METHOD", method));
                final var app = Files.writeString(Files.createDirectories(dir.resolve("app")).resolve("App.x"),
                    APP.replace("METHOD", method));
                assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                    request(List.of(core1, libOut.toFile()), libOut, lib), options(true), LOGGER));
                assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                    request(List.of(core2, libOut.toFile(), appOut.toFile()), appOut, app), options(true), LOGGER));
                assertTrue(Files.isRegularFile(appOut.resolve("App.xtc")));
                final var compile = service.findCompileRuntime(runtime, true).orElseThrow();
                // one instance for the two copies of the XDK: per module path, it would be two
                assertEquals(1, instances(compile).size());
                assertNoInterpreter(compile);
            }
            // the library unchanged: the application's next compile takes its module from the member's inputs
            final var compile = service.findCompileRuntime(runtime, true).orElseThrow();
            final int reuses = inputReuses(compile);
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                request(List.of(core2, libOut.toFile(), appOut.toFile()), appOut, dir.resolve("app/App.x")), options(true),
                LOGGER));
            assertTrue(inputReuses(compile) > reuses);
        } finally {
            service.close();
        }
    }

    @Test
    void sharedInstancesReadAPrivateCopyOfTheCoreNotTheProjectThatHadItFirst() throws Exception {
        final var runtime = runtime();
        final var first = copyModules(dir.resolve("first/xdk"));
        final var second = copyModules(dir.resolve("second/xdk"));
        final var source = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
        final var service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                request(List.of(first), dir.resolve("out1"), source), options(true), LOGGER));
            // the first project is cleaned: its XDK is gone, and the second project's, of the same content, remains
            try (var files = Files.walk(first.toPath())) {
                for (final var path : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                request(List.of(second), dir.resolve("out2"), source), options(true), LOGGER));
            assertTrue(Files.isRegularFile(dir.resolve("out2/Hello.xtc")));
            final var compile = service.findCompileRuntime(runtime, true).orElseThrow();
            assertEquals(1, instances(compile).size());
            // one copy of the core, which both compiles read
            try (var cores = Files.list(dir.resolve("copies/cores"))) {
                assertEquals(1, cores.count());
            }
            // held while the runtime's loader and its instances read them, so that no build removes them
            assertEquals(2, markers().size());
        } finally {
            service.close();
        }
        assertEquals(List.of(), markers());
    }

    // the holders' markers of the javatools and core copies
    private List<Path> markers() throws IOException {
        try (var files = Files.walk(dir.resolve("copies/held"))) {
            return files.filter(Files::isRegularFile).toList();
        }
    }

    // a directory of the XDK's modules of its own, as a project that extracted the XDK has
    private File copyModules(final Path target) throws IOException {
        Files.createDirectories(target);
        try (var files = Files.list(modules().toPath())) {
            for (final var file : files.filter(path -> path.toString().endsWith(".xtc")).toList()) {
                Files.copy(file, target.resolve(file.getFileName()));
            }
        }
        return target.toFile();
    }

    private DirectCompileRequest helloRequest(final Path out) throws IOException {
        final var source = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
        return request(List.of(modules()), out, source);
    }

    private DirectCompileRequest request(final List<File> modulePath, final Path out, final Path source) {
        return new DirectCompileRequest(dir.toFile(), out.toFile(), dir.resolve("resources").toFile(), modulePath,
            List.of(source.toFile()), true, false, false, false, false, false, "1.0", null);
    }

    private EmbeddedCompileOptions options(final boolean enableAssertions) {
        return new EmbeddedCompileOptions(enableAssertions, dir.resolve("copies").toFile(), false, BUILDS.get());
    }

    private EmbeddedCompileOptions keeping() {
        return new EmbeddedCompileOptions(true, dir.resolve("copies").toFile(), true, BUILDS.get());
    }

    private static int inputReuses(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final var reuses = compile.compilers().getClass().getDeclaredMethod("inputReuses");
        reuses.setAccessible(true);
        return (Integer) reuses.invoke(compile.compilers());
    }

    private static List<?> instances(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final var instances = compile.compilers().getClass().getDeclaredMethod("instances");
        instances.setAccessible(true);
        return (List<?>) instances.invoke(compile.compilers());
    }

    private static void assertNoInterpreter(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final var loader = compile.classLoader();
        assertFalse(loader.hasLoaded(DirectRuntimeBuildService.INTERPRETER_CLASS));
        assertFalse(loader.hasLoaded("org.xvm.api.InterpreterConnector"));
        assertNull(((AtomicReference<?>) staticField(loader, "org.xvm.api.EmbeddingSupport", "RUNTIME_OWNER")).get());
        assertFalse((Boolean) compile.startedInterpreterMethod().invoke(null, compile.compilers()));
    }

    private static Object staticField(final ClassLoader loader, final String className, final String fieldName)
            throws ReflectiveOperationException {
        final var field = Class.forName(className, false, loader).getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(null);
    }

    private static XtcLauncherRuntime runtime() throws IOException {
        try (var jars = Files.list(resource("direct-runtime/javatools"))) {
            final var javatools = jars.filter(path -> path.toString().endsWith(".jar")).findFirst().orElseThrow().toFile();
            return new XtcLauncherRuntime("test javatools", javatools, List.of(javatools));
        }
    }

    // the XDK's modules: ecstasy and mack, the bridge, and web with the modules it needs
    private static File modules() {
        return resource("direct-runtime/modules").toFile();
    }

    private static Path resource(final String path) {
        try {
            return Path.of(Objects.requireNonNull(EmbeddedCompileRuntimeTest.class.getResource("/" + path),
                "Missing test resource " + path).toURI());
        } catch (final URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    // a service of a build of its own, as the next build's service is; the compiles' options carry that build
    private static DirectRuntimeBuildService newService() {
        BUILDS.incrementAndGet();
        return new DirectRuntimeBuildService() {
            @Override
            public BuildServiceParameters.None getParameters() {
                return null;
            }
        };
    }
}
