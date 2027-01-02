package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.services.BuildServiceParameters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.runtime.EmbeddedCompileRequest.Printing;

import org.xvm.testing.Await;

/**
 * EMBEDDED compiles against the XDK's modules, which start no interpreter. The javatools jar and the modules are test
 * resources, which the plugin's build resolves, so these tests always run.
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
    void embeddedCompilesStartNoInterpreter() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final Path out = dir.resolve("out");
        final EmbeddedRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.compile(runtime, helloRequest(out), true, LOG));
            assertTrue(Files.isRegularFile(out.resolve("Hello.xtc")));
            final EmbeddedRuntimeBuildService.RuntimeEntry compile =
                service.findRuntime(runtime, true).orElseThrow();
            assertNoInterpreter(compile);

            // what an interpreter sets in its own loader, so that the check above can fail
            final URL[] javatools = {runtime.launcherJar().toURI().toURL()};
            try (var loader = new URLClassLoader(javatools, getClass().getClassLoader())) {
                final Class<?> listener = loader.loadClass("org.xvm.asm.ErrorListener");
                final Object errs = Proxy.newProxyInstance(loader, new Class<?>[] {listener}, (_, method, arguments) -> {
                    throw new AssertionError(method + Arrays.toString(arguments));
                });
                final Object core = loader.loadClass("org.xvm.asm.DirRepository")
                    .getConstructor(File.class, boolean.class, listener).newInstance(modules(), true, errs);
                final Object interpreter = loader.loadClass("org.xvm.api.InterpreterConnector")
                    .getConstructor(loader.loadClass("org.xvm.asm.ModuleRepository")).newInstance(core);
                assertNotNull(interpreterState(loader));
                loader.loadClass("org.xvm.api.Connector").getMethod("shutdown").invoke(interpreter);
            }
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
            assertSame(EmbeddedCompileRequest.class, loader.loadClass(EmbeddedCompileRequest.class.getName()));
            try (EmbeddedCompiler made = loader.loadClass("org.xtclang.plugin.runtime.impl.IsolatedEmbeddedCompiler")
                    .asSubclass(EmbeddedCompiler.class)
                    .getConstructor(long.class, PrivateCopies.class)
                    .newInstance(Runtime.getRuntime().maxMemory(), new PrivateCopies())) {
                assertSame(loader, made.getClass().getClassLoader());
            }
        }
    }

    @Test
    void javatoolsJarsOfOneContentUnderOtherNamesShareOneCopy() throws Exception {
        final XtcLauncherRuntime published = runtime();
        final File extracted = Files.copy(published.launcherJar().toPath(),
            Files.createDirectories(dir.resolve("xdk/javatools")).resolve("javatools.jar")).toFile();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            for (final XtcLauncherRuntime runtime : List.of(published,
                    new XtcLauncherRuntime("extracted XDK contents", extracted, List.of(extracted)))) {
                assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("out")),
                    true, LOG));
            }
            // the jar's, and the core's
            assertEquals(2, copies(service).size());
        } finally {
            service.close();
        }
    }

    @Test
    void aThreadInterruptedAlreadyStartsNoCompile() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("first")),
                true, LOG));
            final Field hook = beforeCompile(service.findRuntime(runtime, true).orElseThrow());
            final var started = new CountDownLatch(1);
            hook.set(null, (Consumer<CountDownLatch>) cancelled -> started.countDown());
            try {
                final EmbeddedCompileRequest request = helloRequest(dir.resolve("interrupted"));
                Thread.currentThread().interrupt();
                assertThrows(RuntimeException.class, () -> service.compile(runtime, request,
                    true, LOG));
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
    void aModuleIsOlderThanAnEditDuringItsCompile() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("first")), true, LOG));
            final Field hook = beforeCompile(service.findRuntime(runtime, true).orElseThrow());
            final var edited = new AtomicReference<Instant>();
            hook.set(null, (Consumer<CountDownLatch>) _ -> edited.set(Instant.now()));
            try {
                assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("second")), true, LOG));
            } finally {
                hook.set(null, null);
            }
            final Instant written = Files.getLastModifiedTime(dir.resolve("second/Hello.xtc")).toInstant();
            assertFalse(written.isAfter(edited.get()), () -> written + " after " + edited.get());
        } finally {
            service.close();
        }
    }

    @Test
    void aRunningCompileIsCancelledWhenItsTasksThreadIsInterruptedAndEndsFirst() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("first")),
                true, LOG));
            final Field hook = beforeCompile(service.findRuntime(runtime, true).orElseThrow());
            final var started = new CountDownLatch(1);
            final var held = new AtomicBoolean();
            // the compile, on its thread, waits until it is cancelled: the test decides by latches alone
            hook.set(null, (Consumer<CountDownLatch>) cancelled -> {
                held.set(true);
                started.countDown();
                awaitUninterruptibly(cancelled);
            });
            final EmbeddedCompileRequest request = helloRequest(dir.resolve("cancelled"));
            final var thrown = new AtomicReference<Throwable>();
            final var logged = new CopyOnWriteArrayList<String>();
            final var task = new Thread(() -> {
                try {
                    service.compile(runtime, request, true, recording(logged));
                } catch (final Throwable e) {
                    thrown.set(e);
                } finally {
                    // a call that fails before its compile holds lets the test go on, and fail, instead of waiting
                    started.countDown();
                }
            });
            try {
                task.start();
                Await.await(started);
                if (!held.get()) {
                    Await.join(task);
                    fail("The call ended before the hook held its compile", thrown.get());
                }
                // as Gradle interrupts a task's thread when the build is cancelled
                task.interrupt();
                Await.join(task, "the call, whose thread was interrupted");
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
            assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("after")),
                true, LOG));
            assertEquals(1, moduleCompilers(service.findRuntime(runtime, true).orElseThrow()).size());
        } finally {
            service.close();
        }
    }

    @Test
    void aTaskWaitingForAModuleCompilerFailsAtOnceWhenItsThreadIsInterrupted() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("first")),
                true, LOG));
            final EmbeddedRuntimeBuildService.RuntimeEntry compile =
                service.findRuntime(runtime, true).orElseThrow();
            final int members = poolSize(compile);
            final var holding = new ArrayList<EmbeddedCompileRequest>();
            for (int i = 0; i < members; i++) {
                holding.add(helloRequest(dir.resolve("held" + i)));
            }
            final EmbeddedCompileRequest waiting = helloRequest(dir.resolve("waiting"));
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
            final var held = new ArrayList<AtomicReference<Object>>();
            final var holders = new ArrayList<Thread>();
            final var waited = new AtomicReference<Object>();
            Thread waiter = null;
            try {
                for (final EmbeddedCompileRequest request : holding) {
                    final var result = new AtomicReference<Object>();
                    held.add(result);
                    holders.add(started(service, runtime, request, result));
                }
                Await.await(holdingAll);
                waiter = started(service, runtime, waiting, waited);
                final Thread interrupted = waiter;
                Await.until(() -> interrupted.getState() == Thread.State.WAITING, "a compile that waits for a module compiler");
                // as Gradle interrupts a task's thread when the build is cancelled
                waiter.interrupt();
                Await.join(waiter, "the call, whose thread was interrupted");
            } finally {
                release.countDown();
                for (final Thread holder : holders) {
                    Await.join(holder);
                }
                if (waiter != null) {
                    Await.join(waiter);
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

    private Thread started(final EmbeddedRuntimeBuildService service, final XtcLauncherRuntime runtime,
            final EmbeddedCompileRequest request, final AtomicReference<Object> result) {
        final var thread = new Thread(() -> {
            try {
                result.set(service.compile(runtime, request, true, LOG));
            } catch (final Throwable e) {
                result.set(e);
            }
        });
        thread.start();
        return thread;
    }

    private static int poolSize(final EmbeddedRuntimeBuildService.RuntimeEntry compile) throws Exception {
        final Object compilers = compilers(compile);
        final Field poolSize = compilers.getClass().getDeclaredField("poolSize");
        poolSize.setAccessible(true);
        return poolSize.getInt(compilers);
    }

    // the compiler's pools, of a type that only the runtime's loader knows
    private static Object compilers(final EmbeddedRuntimeBuildService.RuntimeEntry compile) throws Exception {
        final Field compilers = compile.compiler().getClass().getDeclaredField("compilers");
        compilers.setAccessible(true);
        return compilers.get(compile.compiler());
    }

    // the hook of the runtime loader's own copy of the compiler's class
    private static Field beforeCompile(final EmbeddedRuntimeBuildService.RuntimeEntry compile) throws Exception {
        final Field hook = compile.compiler().getClass().getDeclaredField("beforeCompile");
        hook.setAccessible(true);
        return hook;
    }

    private static void awaitUninterruptibly(final CountDownLatch latch) {
        while (true) {
            try {
                Await.await(latch);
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
        final EmbeddedRuntimeBuildService service = newService();
        try {
            for (final boolean enabled : List.of(true, false)) {
                assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("out-" + enabled)),
                    enabled, LOG));
                final URLClassLoader loader =
                    service.findRuntime(runtime, enabled).orElseThrow().classLoader();
                assertEquals(enabled, Class.forName("org.xvm.api.ModuleCompiler", false, loader).desiredAssertionStatus());
            }
            assertNotSame(service.findRuntime(runtime, true).orElseThrow(),
                service.findRuntime(runtime, false).orElseThrow());
        } finally {
            service.close();
        }
    }

    @Test
    void warningsAreReportedDroppedOrErrorsAsTheTaskSays() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final Path source = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Warns.x"),
            "module Warns { Boolean test(Int n) = n.is(Int); }\n");
        final EmbeddedRuntimeBuildService service = newService();
        try {
            for (final String warnings : List.of("reported", "dropped", "errors")) {
                final Path out = dir.resolve(warnings);
                final var request = new EmbeddedCompileRequest(out.toFile(), dir.resolve("resources").toFile(),
                    List.of(modules()), List.of(source.toFile()),
                    warnings.equals("dropped"), warnings.equals("errors"), false, "1.0", null, true, marker(dir), Printing.DEFAULT);
                final var logged = new ArrayList<String>();
                final List<String> failures =
                    service.compile(runtime, request, true, recording(logged));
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
        final var input = Files.createDirectories(dir.resolve("input"));
        Files.writeString((inCore ? core.toPath() : input).resolve("broken.xtc"), "not a compiled module");
        final EmbeddedRuntimeBuildService service = newService();
        try {
            // the core's repository reads the file for the first compile only
            for (final String warnings : List.of("reported", "again", "dropped", "errors")) {
                final Path out = dir.resolve(warnings);
                final var request = new EmbeddedCompileRequest(out.toFile(), dir.resolve("resources").toFile(),
                    List.of(core, input.toFile()), List.of(source.toFile()),
                    warnings.equals("dropped"), warnings.equals("errors"), false, "1.0", null, true, marker(dir), Printing.DEFAULT);
                final var logged = new ArrayList<String>();
                final List<String> failures =
                    service.compile(runtime, request, true, recording(logged));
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

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void replacingAModuleWithTheSameSizeAndTimeInvalidatesTheCore(final boolean unreadable) throws Exception {
        final File sdk = copyModules(dir.resolve("sdk"));
        final Path bad = Files.writeString(sdk.toPath().resolve("bad.xtc"), "invalid");
        if (unreadable) {
            assumeTrue(bad.getFileSystem().supportedFileAttributeViews().contains("posix"));
            Files.setPosixFilePermissions(bad, PosixFilePermissions.fromString("---------"));
            // root reads it anyway
            assumeFalse(Files.isReadable(bad));
        }
        final var lib = Files.createDirectories(dir.resolve("lib")).resolve("Lib.x");
        final Path app = Files.writeString(Files.createDirectories(dir.resolve("app")).resolve("App.x"),
            APP.replace("METHOD", "first"));
        final Path module = sdk.toPath().resolve("Lib.xtc");
        final var service = newService();
        try {
            final var runtime = runtime();
            final Supplier<EmbeddedCompileRequest> dependency = () -> request(List.of(modules()), sdk.toPath(), lib);
            final Supplier<EmbeddedCompileRequest> consumer = () -> request(List.of(sdk), dir.resolve("out"), app);
            Files.writeString(lib, LIB.replace("METHOD", "first"));
            assertEquals(List.of(), service.compile(runtime, dependency.get(), true, LOG));
            assertEquals(List.of(), service.compile(runtime, consumer.get(), true, LOG));
            final long size = Files.size(module);
            final var time = Files.getLastModifiedTime(module);
            Files.writeString(lib, LIB.replace("METHOD", "other"));
            assertEquals(List.of(), service.compile(runtime, dependency.get(), true, LOG));
            assertEquals(size, Files.size(module));
            Files.setLastModifiedTime(module, time);
            final var failures = service.compile(runtime, consumer.get(), true, LOG);
            assertTrue(failures.stream().anyMatch(reason -> reason.contains("COMPILER-56")), failures::toString);
            assertFalse(Files.exists(dir.resolve("out/App.xtc")));
        } finally {
            service.close();
        }
    }

    @Test
    void aCoreEntryThatHoldsAModuleTwiceIsReadWhereItIsAndSharesNoCompiler() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            // one Main in the XDK's directory shares its core; a second file with Main, as compiles with and without
            // qualified names leave, makes the choice between the two the directory's, which a copy need not repeat
            final File sdk = copyModules(dir.resolve("sdk"));
            final Path main = Files.writeString(Files.createDirectories(dir.resolve("main")).resolve("Main.x"),
                "module Main {}\n");
            assertEquals(List.of(), service.compile(runtime, request(List.of(modules()), sdk.toPath(),
                main), true, LOG));
            assertTrue(compiledAgainst(service, runtime, sdk).contains("against 1 core and 0 input entries"));
            Files.copy(sdk.toPath().resolve("Main.xtc"), sdk.toPath().resolve("other.xtc"));
            assertTrue(compiledAgainst(service, runtime, sdk).contains("against 0 core and 1 input entries"));
        } finally {
            service.close();
        }
    }

    // what a compile with one module path entry logs of its module path
    private String compiledAgainst(final EmbeddedRuntimeBuildService service, final XtcLauncherRuntime runtime,
            final File entry) throws IOException {
        final Path hello = Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
        final var logged = new ArrayList<String>();
        assertEquals(List.of(), service.compile(runtime,
            request(List.of(entry), dir.resolve("out"), hello), true, recording(logged)));
        return logged.stream().filter(line -> line.contains(" module(s) in ")).findFirst().orElseThrow();
    }

    @Test
    void aCompileWritesNothingWhereAnEarlierOneDidNotFinish() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            final Path out = dir.resolve("out");
            assertEquals(List.of(), service.compile(runtime, helloRequest(out), true, LOG));
            final byte[] before = Files.readAllBytes(out.resolve("Hello.xtc"));
            final Path source = Files.writeString(dir.resolve("src/Hello.x"), "module Hello { Int changed() = 1; }");
            final var request = request(List.of(modules()), out, source);
            Files.createFile(request.publicationMarker().toPath());
            final List<String> failures = service.compile(runtime, request, true, LOG);
            assertTrue(failures.stream().anyMatch(failure -> failure.contains("cannot be written")), failures::toString);
            assertArrayEquals(before, Files.readAllBytes(out.resolve("Hello.xtc")));
        } finally {
            service.close();
        }
    }

    @Test
    void aModuleThatDoesNotCompileIsNamedWithWhyAndLeavesNoFile() throws Exception {
        final Path out = dir.resolve("out");
        final EmbeddedRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.compile(runtime(), helloRequest(out), true, LOG));
            assertTrue(Files.isRegularFile(out.resolve("Hello.xtc")));
            Files.writeString(dir.resolve("src/Hello.x"), "module Hello { void run() { Int x = \"text\"; } }");
            final List<String> failures = service.compile(runtime(), request(List.of(modules()), out,
                dir.resolve("src/Hello.x")), true, LOG);
            assertEquals(1, failures.size());
            assertTrue(failures.getFirst().startsWith("Hello: failed: "), failures.getFirst());
            assertFalse(Files.exists(out.resolve("Hello.xtc")));
        } finally {
            service.close();
        }
    }

    @Test
    void twoSourceFilesOfOneNameInTwoDirectoriesAreRefusedAndNothingIsWritten() throws Exception {
        final var out = Files.createDirectories(dir.resolve("out"));
        final Path earlier = Files.writeString(out.resolve("Main.xtc"), "an earlier Main");
        final Path first = Files.writeString(Files.createDirectories(dir.resolve("src/a")).resolve("Main.x"),
            "module First {}\n");
        final Path second = Files.writeString(Files.createDirectories(dir.resolve("src/b")).resolve("Main.x"),
            "module Second {}\n");
        final EmbeddedRuntimeBuildService service = newService();
        try {
            final List<String> failures = service.compile(runtime(),
                request(List.of(modules()), out, List.of(first, second), false), true, LOG);
            // the module set's write refuses them, naming both modules and the file
            assertEquals(1, failures.size(), failures::toString);
            final String refusal = failures.getFirst();
            assertTrue(refusal.contains("First") && refusal.contains("Second") && refusal.contains(earlier.toString()),
                refusal);
            assertEquals("an earlier Main", Files.readString(earlier));
            assertEquals(List.of("Main.xtc"), List.of(Objects.requireNonNull(out.toFile().list())));

            // named after their modules, they are two files
            assertEquals(List.of(), service.compile(runtime(),
                request(List.of(modules()), out, List.of(first, second), true), true, LOG));
            assertTrue(Files.isRegularFile(out.resolve("First.xtc")));
            assertTrue(Files.isRegularFile(out.resolve("Second.xtc")));
        } finally {
            service.close();
        }
    }

    @Test
    void aCompilerWhoseCompileThrewIsDroppedAndNotLeasedAgain() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("a")), true,
                LOG));
            final EmbeddedRuntimeBuildService.RuntimeEntry compile =
                service.findRuntime(runtime, true).orElseThrow();
            final Object first = moduleCompilers(compile).getFirst();
            // a timestamp that is not one ends the leased call with an exception, as a compiler failure would
            final var throwing = new EmbeddedCompileRequest(dir.resolve("b").toFile(),
                dir.resolve("resources").toFile(), List.of(modules()), List.of(dir.resolve("src/Hello.x").toFile()),
                false, false, false, "1.0", "not a time", true, marker(dir), Printing.DEFAULT);
            assertThrows(RuntimeException.class, () -> service.compile(runtime, throwing, true,
                LOG));
            assertEquals(List.of(), moduleCompilers(compile));
            assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("c")), true,
                LOG));
            assertEquals(1, moduleCompilers(compile).size());
            assertNotSame(first, moduleCompilers(compile).getFirst());
        } finally {
            service.close();
        }
    }

    @Test
    void aRuntimeKeepsTheCompilersOfItsFourMostRecentCores() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        // cores of different content: the XDK's modules, each with a file of its own
        final var cores = new ArrayList<File>();
        for (int i = 0; i < 5; i++) {
            final File core = copyModules(dir.resolve("xdk" + i));
            Files.writeString(core.toPath().resolve("extra.xtc"), "core " + i);
            cores.add(core);
        }
        final EmbeddedRuntimeBuildService service = newService();
        try {
            for (final File core : cores) {
                assertEquals(List.of(), service.compile(runtime, request(List.of(core), dir.resolve("out"), helloSource()),
                    true, LOG));
            }
            final var entry = service.findRuntime(runtime, true).orElseThrow();
            assertEquals(4, moduleCompilers(entry).size());
            final Object newest = moduleCompilers(entry).getLast();
            final Object compilers = compilers(entry);
            final Method trim = compilers.getClass().getDeclaredMethod("trim");
            trim.setAccessible(true);
            // the core that the fifth displaced, once
            assertEquals(1, ((List<?>) trim.invoke(compilers)).size());
            assertEquals(List.of(), trim.invoke(compilers));
            assertEquals(4, moduleCompilers(entry).size());

            final var logged = new ArrayList<String>();
            assertEquals(List.of(), service.compile(runtime, request(List.of(cores.getLast()), dir.resolve("out"),
                helloSource()), true, recording(logged)));
            // the first compile read the core's file that is no module, and this one hears of it too
            assertEquals(1, logged.stream().filter(line -> line.startsWith("WARN ") && line.contains("extra.xtc")).count(),
                logged::toString);
            assertEquals(4, moduleCompilers(entry).size());
            assertSame(newest, moduleCompilers(entry).getLast());
        } finally {
            service.close();
        }
    }

    @Test
    void aCompilerHasFailedOnceACompileEndedWithAnErrorWhichTheFailureNames() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.compile(runtime, helloRequest(dir.resolve("a")), true, LOG));
            final var entry = service.findRuntime(runtime, true).orElseThrow();
            assertFalse(hasFailed(entry));
            // as a class whose static initializer failed, which fails each compile that needs it
            final var error = new NoClassDefFoundError("Could not initialize class");
            final Consumer<CountDownLatch> failing = _ -> {
                throw error;
            };
            beforeCompile(entry).set(null, failing);
            final var failure = assertThrows(GradleException.class, () -> service.compile(runtime,
                helloRequest(dir.resolve("b")), true, LOG));
            assertSame(error, failure.getCause());
            assertTrue(failure.getMessage().endsWith(error.toString()), failure.getMessage());
            assertTrue(hasFailed(entry));
        } finally {
            service.close();
        }
    }

    @Test
    void aCompilerHasFailedOnceAnErrorWasReportedAsADiagnostic() throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final EmbeddedRuntimeBuildService service = newService();
        try {
            // loads the compiler's classes up to the first error of the source, which is not the compiler's
            final var source = Files.createDirectories(dir.resolve("wrong")).resolve("Hello.x");
            Files.writeString(source, "module Hello { void run() { Int y = 1; Int x = \"text\"; } }");
            assertEquals(1, service.compile(runtime, request(List.of(modules()), dir.resolve("a"), source), true, LOG).size());
            final var entry = service.findRuntime(runtime, true).orElseThrow();
            assertFalse(hasFailed(entry));

            // from here on the runtime finds no class that it has not loaded: the same source without its error parses,
            // and generating its code is an Error, which the compiler catches and reports for the module
            entry.classLoader().close();
            Files.writeString(source, "module Hello { void run() { Int y = 1; } }");
            final List<String> failures = service.compile(runtime, request(List.of(modules()), dir.resolve("b"), source),
                true, LOG);
            assertEquals(1, failures.size());
            assertTrue(failures.getFirst().contains("NoClassDefFoundError"), failures::toString);
            assertTrue(hasFailed(entry));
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
        final var libOut = Files.createDirectories(dir.resolve("lib-out"));
        final var appOut = Files.createDirectories(dir.resolve("app-out"));
        final EmbeddedRuntimeBuildService service = newService();
        try {
            for (final String method : List.of("first", "second")) {
                // the library's method is renamed between the two compiles of the application, which calls it
                final Path lib = Files.writeString(Files.createDirectories(dir.resolve("lib")).resolve("Lib.x"),
                    LIB.replace("METHOD", method));
                final Path app = Files.writeString(Files.createDirectories(dir.resolve("app")).resolve("App.x"),
                    APP.replace("METHOD", method));
                assertEquals(List.of(), service.compile(runtime,
                    request(List.of(core1, libOut.toFile()), libOut, lib), true, LOG));
                assertEquals(List.of(), service.compile(runtime,
                    request(List.of(core2, libOut.toFile(), appOut.toFile()), appOut, app), true, LOG));
                assertTrue(Files.isRegularFile(appOut.resolve("App.xtc")));
                final EmbeddedRuntimeBuildService.RuntimeEntry compile =
                    service.findRuntime(runtime, true).orElseThrow();
                // one compiler for the two copies of the XDK: per module path, it would be two
                assertEquals(1, moduleCompilers(compile).size());
                assertNoInterpreter(compile);
            }
            // the library unchanged: the application's next compile takes its module from the member's inputs
            final EmbeddedRuntimeBuildService.RuntimeEntry compile =
                service.findRuntime(runtime, true).orElseThrow();
            final int reuses = inputReuses(compile);
            final var logged = new CopyOnWriteArrayList<String>();
            assertEquals(List.of(), service.compile(runtime,
                request(List.of(core2, libOut.toFile(), appOut.toFile()), appOut, dir.resolve("app/App.x")), true,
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
        final var other = Files.createDirectories(dir.resolve("z-other"));
        final var out = Files.createDirectories(dir.resolve("user-out"));
        final EmbeddedRuntimeBuildService service = newService();
        try {
            final Path first = Files.writeString(Files.createDirectories(dir.resolve("first")).resolve("Main.x"),
                "module Main { Int value() = 1; }\n");
            final Path second = Files.writeString(Files.createDirectories(dir.resolve("second")).resolve("Main.x"),
                "module Main { Int alternative() = 2; }\n");
            final Path user = Files.writeString(Files.createDirectories(dir.resolve("user")).resolve("User.x"),
                "module User { package main import Main; Int run() = main.value(); }\n");
            assertEquals(List.of(), service.compile(runtime, request(List.of(modules()), sdk.toPath(),
                first), true, LOG));
            assertEquals(List.of(), service.compile(runtime, request(List.of(modules()), other, second),
                true, LOG));

            assertEquals(List.of(), service.compile(runtime, request(List.of(sdk, other.toFile()), out,
                user), true, LOG));
            assertTrue(Files.isRegularFile(out.resolve("User.xtc")));
        } finally {
            service.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"a.xtc", "z.xtc"})
    void ofTwoFilesWithTheSameModuleTheNewestIsCompiledAgainst(final String newest) throws Exception {
        final XtcLauncherRuntime runtime = runtime();
        final var libraries = Files.createDirectories(dir.resolve("libraries"));
        final EmbeddedRuntimeBuildService service = newService();
        try {
            for (final String name : List.of("a.xtc", "z.xtc")) {
                final boolean isNewest = name.equals(newest);
                final var library = Files.createDirectories(dir.resolve("library-" + name));
                final Path source = Files.writeString(library.resolve("Main.x"),
                    isNewest ? "module Main { Int value() = 1; }\n" : "module Main { Int alternative() = 2; }\n");
                assertEquals(List.of(), service.compile(runtime, request(List.of(modules()), library, source), true, LOG));
                final Path module = Files.move(library.resolve("Main.xtc"), libraries.resolve(name));
                Files.setLastModifiedTime(module, FileTime.fromMillis(isNewest ? 2_000 : 1_000));
            }
            final Path user = Files.writeString(Files.createDirectories(dir.resolve("user")).resolve("User.x"),
                "module User { package main import Main; Int run() = main.value(); }\n");

            assertEquals(List.of(), service.compile(runtime,
                request(List.of(modules(), libraries.toFile()), dir.resolve("out"), user), true, LOG));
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
        final EmbeddedRuntimeBuildService service = newService();
        try {
            assertEquals(List.of(), service.compile(runtime,
                request(List.of(first), dir.resolve("out1"), source), true, LOG));
            // the first project is cleaned: its XDK is gone, and the second project's, of the same content, remains
            try (Stream<Path> files = Files.walk(first.toPath())) {
                for (final Path path : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
            assertEquals(List.of(), service.compile(runtime,
                request(List.of(second), dir.resolve("out2"), source), true, LOG));
            assertTrue(Files.isRegularFile(dir.resolve("out2/Hello.xtc")));
            final EmbeddedRuntimeBuildService.RuntimeEntry compile =
                service.findRuntime(runtime, true).orElseThrow();
            assertEquals(1, moduleCompilers(compile).size());
            // one copy of the core, which both compiles read, and one of the javatools jar
            assertEquals(2, copies(service).size());
        } finally {
            service.close();
        }
        assertFalse(Files.exists(service.copiesRoot()));
    }

    // the private copies of the build's javatools and cores
    private static List<Path> copies(final EmbeddedRuntimeBuildService service) throws IOException {
        try (Stream<Path> copies = Files.list(service.copiesRoot())) {
            return copies.toList();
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

    private Path helloSource() throws IOException {
        return Files.writeString(Files.createDirectories(dir.resolve("src")).resolve("Hello.x"), MODULE);
    }

    private static boolean hasFailed(final EmbeddedRuntimeBuildService.RuntimeEntry compile) throws Exception {
        final Method failed = compile.compiler().getClass().getDeclaredMethod("hasFailed");
        failed.setAccessible(true);
        return (boolean) failed.invoke(compile.compiler());
    }

    private EmbeddedCompileRequest helloRequest(final Path out) throws IOException {
        return request(List.of(modules()), out, helloSource());
    }

    private EmbeddedCompileRequest request(final List<File> modulePath, final Path out, final Path source) {
        return request(modulePath, out, List.of(source), false);
    }

    private EmbeddedCompileRequest request(final List<File> modulePath, final Path out, final List<Path> sources,
            final boolean qualifiedOutputName) {
        return new EmbeddedCompileRequest(out.toFile(), dir.resolve("resources").toFile(), modulePath,
            sources.stream().map(Path::toFile).toList(), false, false, qualifiedOutputName, "1.0", null, true, marker(dir), Printing.DEFAULT);
    }

    // of its own for each request, as a compile task has none left from an earlier compile
    static File marker(final Path dir) {
        try {
            return Files.createTempDirectory(dir, "marker").resolve("incomplete").toFile();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int inputReuses(final EmbeddedRuntimeBuildService.RuntimeEntry compile) throws Exception {
        final Object compilers = compilers(compile);
        final Method reuses = compilers.getClass().getDeclaredMethod("inputReuses");
        reuses.setAccessible(true);
        return (Integer) reuses.invoke(compilers);
    }

    private static List<?> moduleCompilers(final EmbeddedRuntimeBuildService.RuntimeEntry compile) throws Exception {
        final Object compilers = compilers(compile);
        final Method moduleCompilers = compilers.getClass().getDeclaredMethod("moduleCompilers");
        moduleCompilers.setAccessible(true);
        return (List<?>) moduleCompilers.invoke(compilers);
    }

    private static void assertNoInterpreter(final EmbeddedRuntimeBuildService.RuntimeEntry compile) throws Exception {
        assertNull(interpreterState(compile.classLoader()));
    }

    // a part of the JVM-wide state that an interpreter sets as it starts, null in a loader in which none has started
    private static Object interpreterState(final ClassLoader loader) throws ReflectiveOperationException {
        return Class.forName("org.xvm.runtime.template.xObject", false, loader).getDeclaredField("INSTANCE").get(null);
    }

    static XtcLauncherRuntime runtime() throws IOException {
        try (Stream<Path> jars = Files.list(resource("embedded-runtime/javatools"))) {
            final File javatools =
                jars.filter(path -> path.toString().endsWith(".jar")).findFirst().orElseThrow().toFile();
            return new XtcLauncherRuntime("test javatools", javatools, List.of(javatools));
        }
    }

    // the XDK's modules: ecstasy and mack, the bridge, and web with the modules it needs
    static File modules() {
        return resource("embedded-runtime/modules").toFile();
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
    static Logger recording(final List<String> lines) {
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
    static EmbeddedRuntimeBuildService newService() {
        return new EmbeddedRuntimeBuildService() {
            @Override
            public BuildServiceParameters.None getParameters() {
                return null;
            }
        };
    }
}
