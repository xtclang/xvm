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
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.services.BuildServiceParameters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.xtclang.plugin.XtcLauncherRuntime;

/**
 * EMBEDDED compiles against the XDK's modules, and DIRECT runs beside them: the compiles start no interpreter, and they
 * share no class loader, so no runtime state, with the runs. The javatools jar and the modules are test resources, which
 * the plugin's build resolves, so these tests always run.
 */
class EmbeddedCompileRuntimeTest {
    private static final Logger LOG = Logging.getLogger(EmbeddedCompileRuntimeTest.class);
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
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(out), options(true), LOG));
            assertTrue(Files.isRegularFile(out.resolve("Hello.xtc")));
            final DirectRuntimeBuildService.CompileRuntimeEntry compile =
                service.findCompileRuntime(runtime, true).orElseThrow();
            assertNoInterpreter(compile);

            // the Runner sets the interpreter's JVM-wide state, in the DIRECT runtime's loader only
            final var modulePath = List.of(modules(), out.toFile());
            final var run = new DirectRunRequest(dir.toFile(), modulePath, false, false, false, "Hello", "run",
                List.of(), List.of());
            assertEquals(0, service.executeRun(runtime, run, LOG));
            final DirectRuntimeBuildService.RuntimeEntry direct = service.findDirectRuntime(runtime).orElseThrow();
            assertNotSame(compile.classLoader(), direct.classLoader());
            assertNotNull(interpreterState(direct.classLoader()));
            assertNoInterpreter(compile);

            // a compile after the run is as clean
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("again")),
                options(true), LOG));
            assertNoInterpreter(compile);
        } finally {
            service.close();
        }
    }

    @Test
    void theSelectedXdkOwnsItsClassesAndDiagnosticsWhenTheBuildAlsoHasJavatools() throws Exception {
        final URL jar = runtime().launcherJar().toURI().toURL();
        final URL plugin = PluginRuntimeClassLoader.class.getProtectionDomain().getCodeSource().getLocation();
        final var resources = List.of("errors.properties", "implicit.x", "build-info.properties");
        for (final String resource : resources) {
            Files.writeString(dir.resolve(resource), "parent=other version");
        }
        try (var parent = new URLClassLoader(new URL[] {dir.toUri().toURL(), jar}, getClass().getClassLoader());
             var loader = new PluginRuntimeClassLoader(new URL[] {plugin, jar}, parent)) {
            final String compiler = "org.xvm.api.ModuleCompiler";
            assertSame(parent, parent.loadClass(compiler).getClassLoader());
            assertSame(loader, loader.loadClass(compiler).getClassLoader());
            assertSame(loader, loader.loadClass("org.xvm.asm.ErrorListener").getClassLoader());
            for (final String resource : resources) {
                assertNotNull(loader.findResource(resource), resource);
                assertEquals(loader.findResource(resource), loader.getResource(resource));
            }
            assertSame(EmbeddedCompileOptions.class, loader.loadClass(EmbeddedCompileOptions.class.getName()));
            try (EmbeddedCompiler made = loader.loadClass("org.xtclang.plugin.runtime.impl.IsolatedEmbeddedCompiler")
                    .asSubclass(EmbeddedCompiler.class)
                    .getConstructor(long.class)
                    .newInstance(Runtime.getRuntime().maxMemory())) {
                assertSame(loader, made.getClass().getClassLoader());
            }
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
                    options(true), LOG));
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
                options(true), LOG));
            final Field hook = beforeCompile(service.findCompileRuntime(runtime, true).orElseThrow());
            final var started = new CountDownLatch(1);
            hook.set(null, (Consumer<CountDownLatch>) cancelled -> started.countDown());
            try {
                final DirectCompileRequest request = helloRequest(dir.resolve("interrupted"));
                Thread.currentThread().interrupt();
                assertThrows(RuntimeException.class, () -> service.executeEmbeddedCompile(runtime, request,
                    options(true), LOG));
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
                options(true), LOG));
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
                options(true), LOG));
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
                options(true), LOG));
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
                result.set(service.executeEmbeddedCompile(runtime, request, options(true), LOG));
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
        final Object compilers = compilers(compile);
        final Field poolSize = compilers.getClass().getDeclaredField("poolSize");
        poolSize.setAccessible(true);
        return poolSize.getInt(compilers);
    }

    // the compiler's pools, of a type that only the compile-only loader knows
    private static Object compilers(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final Field compilers = compile.compiler().getClass().getDeclaredField("compilers");
        compilers.setAccessible(true);
        return compilers.get(compile.compiler());
    }

    // the hook of the compile-only loader's own copy of the compiler's class
    private static Field beforeCompile(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final Field hook = compile.compiler().getClass().getDeclaredField("beforeCompile");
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
                    options(enabled), LOG));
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

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void everyCompileHearsOfALibraryThatCannotBeReadAsItsTaskTreatsWarnings(final boolean inCore) throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final Path source = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
        final File core = copyModules(dir.resolve("core"));
        final Path input = Files.createDirectories(dir.resolve("input"));
        Files.writeString((inCore ? core.toPath() : input).resolve("broken.xtc"), "not a compiled module");
        final DirectRuntimeBuildService service = newService();
        try {
            // the core's repository reads the file for the first compile only
            for (final String warnings : List.of("reported", "again", "dropped", "errors")) {
                final Path out = dir.resolve(warnings);
                final var request = new DirectCompileRequest(dir.toFile(), out.toFile(), dir.resolve("resources").toFile(),
                    List.of(core, input.toFile()), List.of(source.toFile()), true, false, false,
                    warnings.equals("dropped"), warnings.equals("errors"), false, "1.0", null);
                final var logged = new ArrayList<String>();
                final List<String> failures =
                    service.executeEmbeddedCompile(runtime, request, options(true), recording(logged));
                assertEquals(warnings.equals("errors"),
                    failures.stream().anyMatch(failure -> failure.contains("broken.xtc")), failures::toString);
                assertEquals(!warnings.equals("errors"), Files.exists(out.resolve("Hello.xtc")), warnings);
                assertEquals(warnings.equals("dropped") ? 0 : 1, logged.stream()
                    .filter(line -> line.startsWith("WARN ") && line.contains("broken.xtc")).count(), logged::toString);
                assertTrue(logged.stream().anyMatch(line -> line.startsWith("DEBUG ") &&
                    line.contains("Cannot read the modules of") && line.contains("broken.xtc")), logged::toString);
            }
        } finally {
            service.close();
        }
    }

    @Test
    void aCoreEntryThatHoldsAModuleTwiceIsReadWhereItIsAndSharesNoCompiler() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final DirectRuntimeBuildService service = newService();
        try {
            // one Main in the XDK's directory shares its core; a second file with Main, as compiles with and without
            // qualified names leave, makes the choice between the two the directory's, which a copy need not repeat
            final File sdk = copyModules(dir.resolve("sdk"));
            final Path main = Files.writeString(Files.createDirectories(dir.resolve("main")).resolve("Main.x"),
                "module Main {}\n");
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, request(List.of(modules()), sdk.toPath(),
                main), options(true), LOG));
            assertTrue(compiledAgainst(service, runtime, sdk).contains("against 1 core and 0 input entries"));
            Files.copy(sdk.toPath().resolve("Main.xtc"), sdk.toPath().resolve("other.xtc"));
            assertTrue(compiledAgainst(service, runtime, sdk).contains("against 0 core and 1 input entries"));
        } finally {
            service.close();
        }
    }

    // what a compile with one module path entry logs of its module path
    private String compiledAgainst(final DirectRuntimeBuildService service, final XtcLauncherRuntime runtime,
            final File entry) throws IOException {
        final Path hello = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
        final var logged = new ArrayList<String>();
        assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
            request(List.of(entry), dir.resolve("out"), hello), options(true), recording(logged)));
        return logged.stream().filter(line -> line.contains(" module(s) in ")).findFirst().orElseThrow();
    }

    @Test
    void aModuleThatDoesNotCompileIsNamedWithWhyAndLeavesNoFile() throws Exception {
        final Path out = dir.resolve("out");
        final DirectRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime(), helloRequest(out), options(true), LOG));
            assertTrue(Files.isRegularFile(out.resolve("Hello.xtc")));
            Files.writeString(dir.resolve("src/Hello.x"), "module Hello { void run() { Int x = \"text\"; } }");
            final List<String> failures = service.executeEmbeddedCompile(runtime(), request(List.of(modules()), out,
                dir.resolve("src/Hello.x")), options(true), LOG);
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
                request(List.of(modules()), out, List.of(first, second), false), options(true), LOG);
            // the module set's write refuses them, naming both modules and the file
            assertEquals(1, failures.size(), failures::toString);
            final String refusal = failures.getFirst();
            assertTrue(refusal.contains("First") && refusal.contains("Second") && refusal.contains(earlier.toString()),
                refusal);
            assertEquals("an earlier Main", Files.readString(earlier));
            assertEquals(List.of("Main.xtc"), List.of(Objects.requireNonNull(out.toFile().list())));

            // named after their modules, they are two files
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime(),
                request(List.of(modules()), out, List.of(first, second), true), options(true), LOG));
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
                LOG));
            final DirectRuntimeBuildService.CompileRuntimeEntry compile =
                service.findCompileRuntime(runtime, true).orElseThrow();
            final Object first = moduleCompilers(compile).getFirst();
            // a timestamp that is not one ends the leased call with an exception, as a compiler failure would
            final var throwing = new DirectCompileRequest(dir.toFile(), dir.resolve("b").toFile(),
                dir.resolve("resources").toFile(), List.of(modules()), List.of(dir.resolve("src/Hello.x").toFile()), true,
                false, false, false, false, false, "1.0", "not a time");
            assertThrows(RuntimeException.class, () -> service.executeEmbeddedCompile(runtime, throwing, options(true),
                LOG));
            assertEquals(List.of(), moduleCompilers(compile));
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, helloRequest(dir.resolve("c")), options(true),
                LOG));
            assertEquals(1, moduleCompilers(compile).size());
            assertNotSame(first, moduleCompilers(compile).getFirst());
        } finally {
            service.close();
        }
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
                    request(List.of(core1, libOut.toFile()), libOut, lib), options(true), LOG));
                assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                    request(List.of(core2, libOut.toFile(), appOut.toFile()), appOut, app), options(true), LOG));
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
            final var logged = new CopyOnWriteArrayList<String>();
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                request(List.of(core2, libOut.toFile(), appOut.toFile()), appOut, dir.resolve("app/App.x")), options(true),
                recording(logged)));
            assertTrue(inputReuses(compile) > reuses);
            // and its log says so, and what became of the module
            assertTrue(logged.contains("DEBUG [plugin] [EMBEDDED] Reused " + libOut.resolve("Lib.xtc")), logged::toString);
            assertTrue(logged.contains("DEBUG [plugin] [EMBEDDED] Turn of App, which needs of this set: []"), logged::toString);
            assertTrue(logged.stream().anyMatch(line -> line.startsWith("INFO [plugin] [EMBEDDED] App: compiled, ")),
                logged::toString);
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
                first), options(true), LOG));
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, request(List.of(modules()), other, second),
                options(true), LOG));

            assertEquals(List.of(), service.executeEmbeddedCompile(runtime, request(List.of(sdk, other.toFile()), out,
                user), options(true), LOG));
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
                request(List.of(first), dir.resolve("out1"), source), options(true), LOG));
            // the first project is cleaned: its XDK is gone, and the second project's, of the same content, remains
            try (Stream<Path> files = Files.walk(first.toPath())) {
                for (final Path path : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
            assertEquals(List.of(), service.executeEmbeddedCompile(runtime,
                request(List.of(second), dir.resolve("out2"), source), options(true), LOG));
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
        return new EmbeddedCompileOptions(enableAssertions, dir.resolve("copies").toFile());
    }

    private static int inputReuses(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final Object compilers = compilers(compile);
        final Method reuses = compilers.getClass().getDeclaredMethod("inputReuses");
        reuses.setAccessible(true);
        return (Integer) reuses.invoke(compilers);
    }

    private static List<?> moduleCompilers(final DirectRuntimeBuildService.CompileRuntimeEntry compile) throws Exception {
        final Object compilers = compilers(compile);
        final Method moduleCompilers = compilers.getClass().getDeclaredMethod("moduleCompilers");
        moduleCompilers.setAccessible(true);
        return (List<?>) moduleCompilers.invoke(compilers);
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
                switch (method.getName()) {
                    case "log" -> lines.add(arguments[0] + " " + arguments[1]);
                    case "debug" -> lines.add("DEBUG " + Arrays.deepToString(arguments));
                    default -> {
                    }
                }
                return method.invoke(LOG, arguments);
            });
    }

    // a service of a build of its own, as the next build's service is
    private static DirectRuntimeBuildService newService() {
        return new DirectRuntimeBuildService() {
            @Override
            public BuildServiceParameters.None getParameters() {
                return null;
            }
        };
    }
}
