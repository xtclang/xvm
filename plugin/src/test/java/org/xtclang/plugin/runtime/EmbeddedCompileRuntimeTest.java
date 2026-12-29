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
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.gradle.api.GradleException;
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
        final XtcLauncherRuntime runtime = runtime();
        final Path out = dir.resolve("out");
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(out), options(true), LOGGER));
            assertTrue(Files.isRegularFile(out.resolve("Hello.xtc")));
            final DirectRuntimeBuildService.CompileRuntimeEntry compile =
                service.findCompileRuntime(runtime, true).orElseThrow();
            assertNoInterpreter(compile);

            // the Runner sets the interpreter's JVM-wide state, in the DIRECT runtime's loader only
            final var modulePath = List.of(modules(), out.toFile());
            final var run = new DirectRunRequest(dir.toFile(), modulePath, false, false, false, "Hello", "run",
                List.of(), List.of());
            assertEquals(0, service.executeRun(runtime, run, LOGGER));
            final DirectRuntimeBuildService.RuntimeEntry direct = service.findDirectRuntime(runtime).orElseThrow();
            assertNotSame(compile.classLoader(), direct.classLoader());
            assertNotNull(interpreterState(direct.classLoader()));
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
        final XtcLauncherRuntime published = runtime();
        final File extracted = Files.copy(published.launcherJar().toPath(),
            Files.createDirectories(dir.resolve("xdk/javatools")).resolve("javatools.jar")).toFile();
        for (final XtcLauncherRuntime runtime : List.of(published,
                new XtcLauncherRuntime("extracted XDK contents", extracted, List.of(extracted)))) {
            final DirectRuntimeBuildService service = newService();
            try {
                assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("out")),
                    options(true), LOGGER));
            } finally {
                service.close();
            }
        }
        try (Stream<Path> copies = Files.list(dir.resolve("copies/javatools"))) {
            assertEquals(1, copies.count());
        }
    }

    @Test
    void aThreadInterruptedAlreadyStartsNoCompile() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("first")),
                options(true), LOGGER));
            final Field hook = beforeCompile(service.findCompileRuntime(runtime, true).orElseThrow());
            final var started = new CountDownLatch(1);
            hook.set(null, (Consumer<CountDownLatch>) cancelled -> started.countDown());
            try {
                final DirectCompileRequest request = helloRequest(dir.resolve("interrupted"));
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
        final XtcLauncherRuntime runtime = runtime();
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("first")),
                options(true), LOGGER));
            final Field hook = beforeCompile(service.findCompileRuntime(runtime, true).orElseThrow());
            final var started = new CountDownLatch(1);
            final var held = new AtomicBoolean();
            // the compile, on its thread, waits until it is cancelled: the test decides by latches alone
            hook.set(null, (Consumer<CountDownLatch>) cancelled -> {
                held.set(true);
                started.countDown();
                awaitUninterruptibly(cancelled);
            });
            final DirectCompileRequest request = helloRequest(dir.resolve("cancelled"));
            final var thrown = new AtomicReference<Throwable>();
            final var logged = new CopyOnWriteArrayList<String>();
            final var task = new Thread(() -> {
                try {
                    service.executeEmbeddedCompile(runtime, request, options(true), recording(logged));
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
            // and it reached the compiler, which did not go on to compile the module
            assertTrue(logged.contains("INFO [plugin] [EMBEDDED] After the cancel: Hello cancelled"), logged::toString);
            // the compile ended, and gave its lease back, before the call returned, and wrote nothing
            assertFalse(Thread.getAllStackTraces().keySet().stream()
                .anyMatch(thread -> thread.getName().equals("xtc-embedded-compile") && thread.isAlive()));
            assertFalse(Files.exists(dir.resolve("cancelled/Hello.xtc")));
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("after")),
                options(true), LOGGER));
            assertEquals(1, moduleCompilers(service.findCompileRuntime(runtime, true).orElseThrow()).size());
        } finally {
            service.close();
        }
    }

    @Test
    void aTaskWaitingForAModuleCompilerFailsAtOnceWhenItsThreadIsInterrupted() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("first")),
                options(true), LOGGER));
            final DirectRuntimeBuildService.CompileRuntimeEntry compile =
                service.findCompileRuntime(runtime, true).orElseThrow();
            final int members = poolSize(compile);
            final List<DirectCompileRequest> holding = new ArrayList<>();
            for (int i = 0; i < members; i++) {
                holding.add(helloRequest(dir.resolve("held" + i)));
            }
            final DirectCompileRequest waiting = helloRequest(dir.resolve("waiting"));
            final Field hook = beforeCompile(compile);
            final var entered = new AtomicInteger();
            final var holdingAll = new CountDownLatch(members);
            final var release = new CountDownLatch(1);
            // the first compiles hold every member of the pool until the test releases them; a later one is not held
            hook.set(null, (Consumer<CountDownLatch>) cancelled -> {
                if (entered.incrementAndGet() <= members) {
                    holdingAll.countDown();
                    awaitUninterruptibly(release);
                }
            });
            final List<AtomicReference<Object>> held = new ArrayList<>();
            final List<Thread> holders = new ArrayList<>();
            final var waited = new AtomicReference<Object>();
            Thread waiter = null;
            try {
                for (final DirectCompileRequest request : holding) {
                    final var result = new AtomicReference<Object>();
                    held.add(result);
                    holders.add(started(service, runtime, request, result));
                }
                // bounds only against a hang: each wait ends at once unless the cancel is broken
                assertTrue(holdingAll.await(1, TimeUnit.MINUTES));
                waiter = started(service, runtime, waiting, waited);
                final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
                while (!waitingForACompiler()) {
                    assertTrue(System.nanoTime() < deadline, "No compile waited for a module compiler");
                    Thread.onSpinWait();
                }
                // as Gradle interrupts a task's thread when the build is cancelled
                waiter.interrupt();
                waiter.join(Duration.ofMinutes(1));
                assertFalse(waiter.isAlive(), "The call did not end when its thread was interrupted");
            } finally {
                release.countDown();
                for (final Thread holder : holders) {
                    holder.join(Duration.ofMinutes(1));
                }
                if (waiter != null) {
                    waiter.join(Duration.ofMinutes(1));
                }
                hook.set(null, null);
            }
            assertTrue(waited.get() instanceof Throwable thrown && causes(thrown).anyMatch(e -> String.valueOf(
                e.getMessage()).contains("Interrupted while waiting for a module compiler")), String.valueOf(waited.get()));
            // the waiting compile never started, and the held ones compiled once released
            assertEquals(members, entered.get());
            assertFalse(Files.exists(dir.resolve("waiting/Hello.xtc")));
            for (int i = 0; i < members; i++) {
                assertEquals(List.of(), held.get(i).get());
                assertTrue(Files.isRegularFile(dir.resolve("held" + i + "/Hello.xtc")));
            }
        } finally {
            service.close();
        }
    }

    private Thread started(final DirectRuntimeBuildService service, final XtcLauncherRuntime runtime,
            final DirectCompileRequest request, final AtomicReference<Object> result) {
        final var thread = new Thread(() -> {
            try {
                result.set(service.executeEmbeddedCompile(runtime, request, options(true), LOGGER));
            } catch (final Throwable e) {
                result.set(e);
            }
        });
        thread.start();
        return thread;
    }

    // whether a thread waits for a member of a pool, every member of which is leased
    private static boolean waitingForACompiler() {
        return Thread.getAllStackTraces().entrySet().stream()
            .anyMatch(thread -> thread.getKey().getState() == Thread.State.WAITING &&
                Stream.of(thread.getValue()).anyMatch(frame -> frame.getClassName().equals(LeasePool.class.getName()) &&
                    frame.getMethodName().equals("acquire")));
    }

    private static int poolSize(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final Field poolSize = compile.compilers().getClass().getDeclaredField("poolSize");
        poolSize.setAccessible(true);
        return poolSize.getInt(compile.compilers());
    }

    // the hook of the compile-only loader's own copy of the compiler's entry points
    private static Field beforeCompile(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final Field hook = compile.compileMethod().getDeclaringClass().getDeclaredField("beforeCompile");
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
    void theCompileOnlyLoaderEnablesAssertionsAsTheTaskDoes() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final DirectRuntimeBuildService service = newService();
        try {
            for (final boolean enabled : List.of(true, false)) {
                assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("out-" + enabled)),
                    options(enabled), LOGGER));
                final PluginRuntimeClassLoader loader =
                    service.findCompileRuntime(runtime, enabled).orElseThrow().classLoader();
                assertEquals(enabled, Class.forName("org.xvm.api.ModuleCompiler", false, loader).desiredAssertionStatus());
            }
            assertNotSame(service.findCompileRuntime(runtime, true).orElseThrow(),
                service.findCompileRuntime(runtime, false).orElseThrow());
        } finally {
            service.close();
        }
    }

    @Test
    void warningsAreReportedDroppedOrErrorsAsTheTaskSays() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final Path source = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Warns.x"),
            "module Warns { Boolean test(Int n) = n.is(Int); }\n");
        final DirectRuntimeBuildService service = newService();
        try {
            for (final String warnings : List.of("reported", "dropped", "errors")) {
                final Path out = dir.resolve(warnings);
                final var request = new DirectCompileRequest(dir.toFile(), out.toFile(), dir.resolve("resources").toFile(),
                    List.of(modules()), List.of(source.toFile()), true, false, false,
                    warnings.equals("dropped"), warnings.equals("errors"), false, "1.0", null);
                final var logged = new ArrayList<String>();
                final List<String> failures =
                    service.executeEmbeddedCompile(runtime, request, options(true), recording(logged));
                assertEquals(warnings.equals("errors"), !failures.isEmpty(), failures::toString);
                assertEquals(!warnings.equals("errors"), Files.exists(out.resolve("Warns.xtc")), warnings);
                assertEquals(!warnings.equals("dropped"),
                    logged.stream().anyMatch(line -> line.startsWith("WARN ") || line.startsWith("ERROR ")), logged::toString);
            }
        } finally {
            service.close();
        }
    }

    @Test
    void aModuleThatDoesNotCompileIsNamedWithWhyAndLeavesNoFile() throws Exception {
        final Path out = dir.resolve("out");
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime(), helloRequest(out), options(true), LOGGER));
            assertTrue(Files.isRegularFile(out.resolve("Hello.xtc")));
            Files.writeString(dir.resolve("src/Hello.x"), "module Hello { void run() { Int x = \"text\"; } }");
            final List<String> failures = service.executeEmbeddedCompile(runtime(), request(List.of(modules()), out,
                dir.resolve("src/Hello.x")), options(true), LOGGER);
            assertEquals(1, failures.size());
            assertTrue(failures.getFirst().startsWith("Hello: failed: "), failures.getFirst());
            assertFalse(Files.exists(out.resolve("Hello.xtc")));
        } finally {
            service.close();
        }
    }

    @Test
    void twoSourceFilesOfOneNameInTwoDirectoriesAreRefusedAndNothingIsWritten() throws Exception {
        final Path out = Files.createDirectories(dir.resolve("out"));
        final Path earlier = Files.writeString(out.resolve("Main.xtc"), "an earlier Main");
        final Path first = Files.writeString(Files.createDirectories(dir.resolve("src/a")).resolve("Main.x"),
            "module First {}\n");
        final Path second = Files.writeString(Files.createDirectories(dir.resolve("src/b")).resolve("Main.x"),
            "module Second {}\n");
        final DirectRuntimeBuildService service = newService();
        try {
            final List<String> failures = service.executeEmbeddedCompile(runtime(),
                request(List.of(modules()), out, List.of(first, second), false), options(true), LOGGER);
            // the module set's write refuses them, naming both modules and the file
            assertEquals(1, failures.size(), failures::toString);
            final String refusal = failures.getFirst();
            assertTrue(refusal.contains("First") && refusal.contains("Second") && refusal.contains(earlier.toString()),
                refusal);
            assertEquals("an earlier Main", Files.readString(earlier));
            assertEquals(List.of("Main.xtc"), List.of(Objects.requireNonNull(out.toFile().list())));

            // named after their modules, they are two files
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime(),
                request(List.of(modules()), out, List.of(first, second), true), options(true), LOGGER));
            assertTrue(Files.isRegularFile(out.resolve("First.xtc")));
            assertTrue(Files.isRegularFile(out.resolve("Second.xtc")));
        } finally {
            service.close();
        }
    }

    @Test
    void aCompilerWhoseCompileThrewIsDroppedAndNotLeasedAgain() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("a")), options(true),
                LOGGER));
            final DirectRuntimeBuildService.CompileRuntimeEntry compile =
                service.findCompileRuntime(runtime, true).orElseThrow();
            final Object first = moduleCompilers(compile).getFirst();
            // a timestamp that is not one ends the leased call with an exception, as a compiler failure would
            final var throwing = new DirectCompileRequest(dir.toFile(), dir.resolve("b").toFile(),
                dir.resolve("resources").toFile(), List.of(modules()), List.of(dir.resolve("src/Hello.x").toFile()), true,
                false, false, false, false, false, "1.0", "not a time");
            assertThrows(RuntimeException.class, () -> service.executeEmbeddedCompile(runtime, throwing, options(true),
                LOGGER));
            assertEquals(List.of(), moduleCompilers(compile));
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("c")), options(true),
                LOGGER));
            assertEquals(1, moduleCompilers(compile).size());
            assertNotSame(first, moduleCompilers(compile).getFirst());
        } finally {
            service.close();
        }
    }

    @Test
    void aKeptRuntimeOutlivesItsBuildWithOneCompilerForEachOfItsMostRecentCores() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final var kept = KeptCompileRuntimes.instance();
        kept.closeAll();
        // five cores of different content: the XDK's modules, each with a file of its own
        final List<File> cores = new ArrayList<>();
        for (int i = 0; i < KeptCompileRuntimes.MAX_CORES + 1; i++) {
            final File core = copyModules(dir.resolve("xdk" + i));
            Files.writeString(core.toPath().resolve("extra.xtc"), "core " + i);
            cores.add(core);
        }
        final DirectRuntimeBuildService first = newService();
        try {
            for (final File core : cores) {
                assertEquals(List.of(), first.executeEmbeddedCompile(runtime, request(List.of(core), dir.resolve("out"),
                    helloSource()), keeping(), 2L << 30, LOGGER));
            }
            assertTrue(first.findCompileRuntime(runtime, true).isEmpty());
        } finally {
            first.close();
        }
        final var entry = (DirectRuntimeBuildService.CompileRuntimeEntry)
            kept.find(DirectRuntimeBuildService.fingerprint(runtime), true).orElseThrow();
        // the four cores compiled against last, each with one compiler
        assertEquals(List.of(KeptCompileRuntimes.MAX_CORES, KeptCompileRuntimes.MAX_CORES), counts(entry));
        assertNoInterpreter(entry);

        final DirectRuntimeBuildService second = newService();
        try {
            assertEquals(List.of(), second.executeEmbeddedCompile(runtime, request(List.of(cores.getLast()),
                dir.resolve("out"), helloSource()), keeping(), 2L << 30, LOGGER));
            assertSame(entry, kept.find(DirectRuntimeBuildService.fingerprint(runtime), true).orElseThrow());
            assertEquals(List.of(KeptCompileRuntimes.MAX_CORES, KeptCompileRuntimes.MAX_CORES), counts(entry));
        } finally {
            second.close();
        }

        // a build in which no compile asks to keep ends with nothing kept
        final DirectRuntimeBuildService third = newService();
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
    void aRuntimeInWhichACompileEndedWithAnErrorIsKeptNoMore() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final var kept = KeptCompileRuntimes.instance();
        kept.closeAll();
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("a")), keeping(),
                2L << 30, LOGGER));
            final var entry = (DirectRuntimeBuildService.CompileRuntimeEntry)
                kept.find(DirectRuntimeBuildService.fingerprint(runtime), true).orElseThrow();
            // as a class whose static initializer failed, which fails each compile that needs it
            final var error = new NoClassDefFoundError("Could not initialize class");
            final Consumer<CountDownLatch> failing = _ -> {
                throw error;
            };
            beforeCompile(entry).set(null, failing);
            final var failure = assertThrows(GradleException.class, () -> service.executeEmbeddedCompile(runtime,
                helloRequest(dir.resolve("b")), keeping(), 2L << 30, LOGGER));
            assertSame(error, failure.getCause());
            assertTrue(kept.find(DirectRuntimeBuildService.fingerprint(runtime), true).isEmpty());

            // the next compile gets a runtime of its own, whose classes are another loader's
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("c")), keeping(),
                2L << 30, LOGGER));
            assertEquals(1, kept.runtimes());
        } finally {
            service.close();
            kept.closeAll();
        }
    }

    @Test
    void aBuildWhoseServiceWasNeverClosedHoldsUpNoLaterBuild() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final var kept = KeptCompileRuntimes.instance();
        kept.closeAll();
        // a build that kept, and whose service was never closed
        final DirectRuntimeBuildService unclosed = newService();
        assertEquals(List.of(), unclosed.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("a")), keeping(),
            2L << 30, LOGGER));
        assertEquals(1, kept.runtimes());
        // the next build, in which no compile keeps, closes what it kept
        final DirectRuntimeBuildService next = newService();
        try {
            assertEquals(List.of(), next.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("b")), options(true),
                LOGGER));
        } finally {
            next.close();
        }
        assertEquals(0, kept.runtimes());
    }

    @Test
    void belowTheHeapMinimumACompileThatAsksToKeepIsBuildScoped() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final var kept = KeptCompileRuntimes.instance();
        kept.closeAll();
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("out")), keeping(),
                DirectRuntimeBuildService.KEEP_MIN_HEAP - 1, LOGGER));
            assertEquals(0, kept.runtimes());
            assertTrue(service.findCompileRuntime(runtime, true).isPresent());
        } finally {
            service.close();
        }
    }

    private Path helloSource() throws IOException {
        return Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
    }

    private static List<?> counts(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        return (List<?>) compile.endBuildMethod().getDeclaringClass()
            .getMethod("counts", compile.compilers().getClass()).invoke(null, compile.compilers());
    }

    @Test
    void compilesWithTheSameCoreShareOneCompilerAndReadTheirOwnDependenciesAnew() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        // two projects, each with the XDK extracted into a directory of its own, as the plugin extracts it
        final File core1 = copyModules(dir.resolve("xdk1"));
        final File core2 = copyModules(dir.resolve("xdk2"));
        final Path libOut = Files.createDirectories(dir.resolve("lib-out"));
        final Path appOut = Files.createDirectories(dir.resolve("app-out"));
        final DirectRuntimeBuildService service = newService();
        try {
            for (final String method : List.of("first", "second")) {
                // the library's method is renamed between the two compiles of the application, which calls it
                final Path lib = Files.writeString(Files.createDirectories(dir.resolve("lib")).resolve("Lib.x"),
                    LIB.replace("METHOD", method));
                final Path app = Files.writeString(Files.createDirectories(dir.resolve("app")).resolve("App.x"),
                    APP.replace("METHOD", method));
                assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                    request(List.of(core1, libOut.toFile()), libOut, lib), options(true), LOGGER));
                assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                    request(List.of(core2, libOut.toFile(), appOut.toFile()), appOut, app), options(true), LOGGER));
                assertTrue(Files.isRegularFile(appOut.resolve("App.xtc")));
                final DirectRuntimeBuildService.CompileRuntimeEntry compile =
                    service.findCompileRuntime(runtime, true).orElseThrow();
                // one compiler for the two copies of the XDK: per module path, it would be two
                assertEquals(1, moduleCompilers(compile).size());
                assertNoInterpreter(compile);
            }
            // the library unchanged: the application's next compile takes its module from the member's inputs
            final DirectRuntimeBuildService.CompileRuntimeEntry compile =
                service.findCompileRuntime(runtime, true).orElseThrow();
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
    void aModuleThatACoreEntryAndALaterEntryBothHoldIsTheCoreEntrysAsOnTheCommandLine() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        // an XDK directory that also holds a library Main, and a later directory with another Main: the command line
        // searches the module path in order, and takes the first
        final File sdk = copyModules(dir.resolve("a-sdk"));
        final Path other = Files.createDirectories(dir.resolve("z-other"));
        final Path out = Files.createDirectories(dir.resolve("user-out"));
        final DirectRuntimeBuildService service = newService();
        try {
            final Path first = Files.writeString(Files.createDirectories(dir.resolve("first")).resolve("Main.x"),
                "module Main { Int value() = 1; }\n");
            final Path second = Files.writeString(Files.createDirectories(dir.resolve("second")).resolve("Main.x"),
                "module Main { Int alternative() = 2; }\n");
            final Path user = Files.writeString(Files.createDirectories(dir.resolve("user")).resolve("User.x"),
                "module User { package main import Main; Int run() = main.value(); }\n");
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, request(List.of(modules()), sdk.toPath(),
                first), options(true), LOGGER));
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, request(List.of(modules()), other, second),
                options(true), LOGGER));

            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, request(List.of(sdk, other.toFile()), out,
                user), options(true), LOGGER));
            assertTrue(Files.isRegularFile(out.resolve("User.xtc")));
        } finally {
            service.close();
        }
    }

    @Test
    void sharedCompilersReadAPrivateCopyOfTheCoreNotTheProjectThatHadItFirst() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final File first = copyModules(dir.resolve("first/xdk"));
        final File second = copyModules(dir.resolve("second/xdk"));
        final Path source = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                request(List.of(first), dir.resolve("out1"), source), options(true), LOGGER));
            // the first project is cleaned: its XDK is gone, and the second project's, of the same content, remains
            try (Stream<Path> files = Files.walk(first.toPath())) {
                for (final Path path : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                request(List.of(second), dir.resolve("out2"), source), options(true), LOGGER));
            assertTrue(Files.isRegularFile(dir.resolve("out2/Hello.xtc")));
            final DirectRuntimeBuildService.CompileRuntimeEntry compile =
                service.findCompileRuntime(runtime, true).orElseThrow();
            assertEquals(1, moduleCompilers(compile).size());
            // one copy of the core, which both compiles read
            try (Stream<Path> cores = Files.list(dir.resolve("copies/cores"))) {
                assertEquals(1, cores.count());
            }
            // held while the runtime's loader and its compilers read them, so that no build removes them
            assertEquals(2, markers().size());
        } finally {
            service.close();
        }
        assertEquals(List.of(), markers());
    }

    // the holders' markers of the javatools and core copies
    private List<Path> markers() throws IOException {
        try (Stream<Path> files = Files.walk(dir.resolve("copies/held"))) {
            return files.filter(Files::isRegularFile).toList();
        }
    }

    // a directory of the XDK's modules of its own, as a project that extracted the XDK has
    private File copyModules(final Path target) throws IOException {
        Files.createDirectories(target);
        try (Stream<Path> files = Files.list(modules().toPath())) {
            for (final Path file : files.filter(path -> path.toString().endsWith(".xtc")).toList()) {
                Files.copy(file, target.resolve(file.getFileName()));
            }
        }
        return target.toFile();
    }

    private DirectCompileRequest helloRequest(final Path out) throws IOException {
        final Path source = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
        return request(List.of(modules()), out, source);
    }

    private DirectCompileRequest request(final List<File> modulePath, final Path out, final Path source) {
        return request(modulePath, out, List.of(source), false);
    }

    private DirectCompileRequest request(final List<File> modulePath, final Path out, final List<Path> sources,
            final boolean qualifiedOutputName) {
        return new DirectCompileRequest(dir.toFile(), out.toFile(), dir.resolve("resources").toFile(), modulePath,
            sources.stream().map(Path::toFile).toList(), true, false, false, false, false, qualifiedOutputName, "1.0",
            null);
    }

    private EmbeddedCompileOptions options(final boolean enableAssertions) {
        return new EmbeddedCompileOptions(enableAssertions, dir.resolve("copies").toFile(), false, BUILDS.get());
    }

    private EmbeddedCompileOptions keeping() {
        return new EmbeddedCompileOptions(true, dir.resolve("copies").toFile(), true, BUILDS.get());
    }

    private static int inputReuses(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final Method reuses = compile.compilers().getClass().getDeclaredMethod("inputReuses");
        reuses.setAccessible(true);
        return (Integer) reuses.invoke(compile.compilers());
    }

    private static List<?> moduleCompilers(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final Method moduleCompilers = compile.compilers().getClass().getDeclaredMethod("moduleCompilers");
        moduleCompilers.setAccessible(true);
        return (List<?>) moduleCompilers.invoke(compile.compilers());
    }

    private static void assertNoInterpreter(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        assertNull(interpreterState(compile.classLoader()));
    }

    // a part of the JVM-wide state that an interpreter sets as it starts, null in a loader in which none has started
    private static Object interpreterState(final ClassLoader loader) throws ReflectiveOperationException {
        return Class.forName("org.xvm.runtime.template.xObject", false, loader).getDeclaredField("INSTANCE").get(null);
    }

    private static XtcLauncherRuntime runtime() throws IOException {
        try (Stream<Path> jars = Files.list(resource("direct-runtime/javatools"))) {
            final File javatools =
                jars.filter(path -> path.toString().endsWith(".jar")).findFirst().orElseThrow().toFile();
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

    // a task's logger that keeps each line logged at a level given as an argument, as a compile's are
    private static Logger recording(final List<String> lines) {
        return (Logger) Proxy.newProxyInstance(Logger.class.getClassLoader(), new Class<?>[] {Logger.class},
            (_, method, arguments) -> {
                if (method.getName().equals("log")) {
                    lines.add(arguments[0] + " " + arguments[1]);
                }
                return method.invoke(LOGGER, arguments);
            });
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
