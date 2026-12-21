package org.xvm.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.io.Writer;

import java.net.URISyntaxException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.api.EmbeddingSupport.ConsoleInput;
import org.xvm.api.EmbeddingSupport.Control;
import org.xvm.api.EmbeddingSupport.EntryPoint;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ErrorListener.ErrorInfo;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.compiler.InstantRepository;

import org.xvm.testing.Await;

/**
 * Two EmbeddingSupport instances in one JVM, each over its own copy of the built libraries, one of
 * the copies changed, compile at the same time without seeing each other: each compiles what its
 * own libraries allow, refuses what only the other's allow, and compiles to the same bytes as it
 * does alone. The change replaces {@code json.xtclang.org} in one copy with a module of that name
 * that has another API.
 */
class EmbeddingInstancesTest {
    private static final String CHANGED_JSON = """
            module json.xtclang.org {
                String marker() = "changed";
            }
            """;

    /**
     * Compiles against the built json, and not against the changed one, which has no Printer.
     */
    private static final String PRINTS = """
            module Prints {
                package json import json.xtclang.org;

                String run() = json.Printer.DEFAULT.render("text");
            }
            """;

    /**
     * Compiles against the changed json, and not against the built one, which has no marker.
     */
    private static final String MARKS = """
            module Marks {
                package json import json.xtclang.org;

                String run() = json.marker();
            }
            """;

    /**
     * A run that never ends on its own, once it has said that it started.
     */
    private static final String SPINS = """
            module Spins {
                service Spinner {
                    Int spins;

                    void spin() {
                        for (Int count = 0; count >= 0; ++count) {
                            ++spins;
                        }
                    }
                }

                void run() {
                    @Inject Console console;
                    console.print("started");
                    new Spinner().spin();
                }
            }
            """;

    /**
     * A run that fails once the host has given it a line.
     */
    private static final String FAILS = """
            module Fails {
                void run() {
                    @Inject Console console;
                    console.readLine();
                    throw new IllegalState("failed");
                }
            }
            """;

    private static final int ROUNDS = 6;

    @TempDir
    Path work;

    @Test
    void instancesWithDifferentCoreRepositoriesCompileAtTheSameTimeWithoutInterfering() throws Exception {
        var built    = modules();
        var original = copy(built, work.resolve("original"));
        var changed  = copy(built, work.resolve("changed"));
        try (var builder = new EmbeddingSupport(new DirRepository(built, true))) {
            var errs = new ErrorList(25);
            var json = builder.compile(CHANGED_JSON, null, errs);
            assertNotNull(json, errs::toString);
            json.getFileStructure().writeTo(changed.resolve("json.xtc").toFile());
        }

        try (var first  = new EmbeddingSupport(new DirRepository(original.toFile(), true));
             var second = new EmbeddingSupport(new DirRepository(changed.toFile(), true))) {
            // alone: each instance compiles what its own libraries allow, and refuses the other's
            byte[] prints = compiled(first, "Prints", PRINTS);
            byte[] marks  = compiled(second, "Marks", MARKS);
            assertFalse(compiles(first, "Marks", MARKS));
            assertFalse(compiles(second, "Prints", PRINTS));

            // together: the same, round after round, each round started on both threads at once
            var start = new CyclicBarrier(2);
            try (var threads = Executors.newFixedThreadPool(2)) {
                var tasks = List.<Callable<Void>>of(
                        () -> rounds(start, first, "Prints", PRINTS, prints, "Marks", MARKS),
                        () -> rounds(start, second, "Marks", MARKS, marks, "Prints", PRINTS));
                var futures = new ArrayList<Future<Void>>();
                tasks.forEach(task -> futures.add(threads.submit(task)));
                for (var future : futures) {
                    Await.get(future, "an instance's compiles");
                }
            }
        }
    }

    /**
     * Compile, round after round, a module that the instance's libraries allow, which must give the
     * same bytes as alone, and one that only the other instance's allow, which must fail.
     */
    private static Void rounds(CyclicBarrier start, EmbeddingSupport support, String name, String source,
                        byte[] expected, String otherName, String otherSource) throws Exception {
        for (int round = 0; round < ROUNDS; ++round) {
            Await.await(start, "the other instance's round");
            assertArrayEquals(expected, compiled(support, name, source), name + " in round " + round);
            assertFalse(compiles(support, otherName, otherSource), otherName + " in round " + round);
        }
        return null;
    }

    @Test
    void instancesOverDifferentCoreRepositoriesAreInsideTheirCompilationsAtTheSameTime() throws Exception {
        var built    = modules();
        var together = new CyclicBarrier(2);
        try (var first   = new EmbeddingSupport(new DirRepository(built, true));
             var second  = new EmbeddingSupport(new DirRepository(built, true));
             var threads = Executors.newFixedThreadPool(2)) {
            // each compilation's first lookup in its input waits for the other compilation's: if the
            // two took turns, the first would never meet the second
            var futures = Stream.of(first, second)
                    .map(support -> threads.submit(() -> {
                        var met   = new AtomicBoolean();
                        var input = new HookedRepository(null, () -> {
                            if (met.compareAndSet(false, true)) {
                                inLookup(() -> Await.await(together, "the other compilation's lookup"));
                            }
                        });
                        var errs  = new ErrorList(25);
                        assertNotNull(support.compile(PRINTS, input, errs), errs::toString);
                        return met.get();
                    }))
                    .toList();
            for (var future : futures) {
                assertTrue(Await.get(future, "a compilation"), "the compilation looked a module up in its input");
            }
        }
    }

    private static byte[] compiled(EmbeddingSupport support, String name, String source) throws IOException {
        var errs   = new ErrorList(25);
        var module = support.compile(source, null, errs);
        assertNotNull(module, () -> name + ": " + errs);
        var out = new ByteArrayOutputStream();
        module.getFileStructure().writeTo(out);
        return out.toByteArray();
    }

    private static boolean compiles(EmbeddingSupport support, String name, String source) {
        var errs   = new ErrorList(25);
        var module = support.compile(source, null, errs);
        assertEquals(module != null, !errs.hasSeriousErrors(), () -> name + ": " + errs);
        return module != null;
    }

    @Test
    void anInstanceForAModulePathCompilesAsOneForItsRepository() throws URISyntaxException, IOException {
        try (var forPath = EmbeddingSupport.forModulePath(List.of(modules()))) {
            assertTrue(compiled(forPath, "Prints", PRINTS).length > 0);
        }
    }

    @Test
    void onlyOneInstanceRunsModulesUntilItIsClosedAndAskingAboutARuntimeStartsNone() throws Exception {
        var repo = new DirRepository(modules(), true);
        try (var idle = new EmbeddingSupport(repo)) {
            // asking about a runtime that the instance never started starts none, so claims nothing
            assertEquals(0, idle.registeredConsoles());
            assertEquals(0, idle.runtimeThreads());
            try (var running = new EmbeddingSupport(repo)) {
                running.ensureConnector();
                var refused = assertThrows(IllegalStateException.class, idle::ensureConnector);
                assertTrue(refused.getMessage().contains("runs modules in this JVM"), refused::getMessage);
            }
            // closing the one that runs lets another start its interpreter
            assertNotNull(idle.ensureConnector());
        }
    }

    @Test
    void ofTwoInstancesThatStartTheirInterpretersAtOnceOneStartsAndTheOtherIsRefused() throws Exception {
        var repo  = new DirRepository(modules(), true);
        var start = new CyclicBarrier(2);
        try (var first   = new EmbeddingSupport(repo);
             var second  = new EmbeddingSupport(repo);
             var threads = Executors.newFixedThreadPool(2)) {
            var futures = Stream.of(first, second)
                    .map(support -> threads.submit(() -> {
                        Await.await(start, "the other instance's start");
                        try {
                            return support.ensureConnector() != null;
                        } catch (IllegalStateException e) {
                            return false;
                        }
                    }))
                    .toList();
            int started = 0;
            for (var future : futures) {
                started += Await.get(future, "an instance's start") ? 1 : 0;
            }
            assertEquals(1, started);
        }
    }

    @Test
    void closingAnInstanceStopsItsRunThatIsStillGoingBeforeItsRuntimeEnds() throws Exception {
        var repo    = new DirRepository(modules(), true);
        var support = new EmbeddingSupport(repo);
        var started = new CountDownLatch(1);
        var errs    = new ErrorList(25);
        var control = support.run(module(support, SPINS), console(started), null, null, errs);
        assertNotNull(control, errs::toString);
        assertTrue(Await.await(started, "the run's start"));

        Await.run("the instance's close", support::close);
        assertFalse(control.running());
        Await.run("the run's end", control::join);
        // its runtime is gone: another instance may run
        try (var next = new EmbeddingSupport(repo)) {
            assertNotNull(next.ensureConnector());
        }
    }

    @Test
    void aCloseThatComesWhileARunStartsWaitsForTheRunAndThenStopsIt() throws Exception {
        var support = new EmbeddingSupport(new DirRepository(modules(), true));
        var module  = module(support, SPINS);
        var heard   = new CopyOnWriteArrayList<ErrorInfo>();
        var closing = new CopyOnWriteArrayList<Thread>();
        // the run's start warns, while it starts, that run() takes no arguments: the close comes then,
        // on another thread, and the start goes on once that close waits, or is done
        ErrorListener errs = ErrorListener.collecting(err -> {
            heard.add(err);
            if (err.getCode().equals(EmbeddingSupport.WARN_ARGUMENTS_IGNORED)) {
                var close = new Thread(support::close, "close");
                closing.add(close);
                close.start();
                Await.until(() -> close.getState() == Thread.State.BLOCKED || close.getState() == Thread.State.TERMINATED,
                        "the close's wait");
            }
        });
        Control control = Await.call("the run's start", () -> support.runMethod(new InstantRepository(module),
                module.getName(), null, new EntryPoint("run", List.of("ignored")), console(new CountDownLatch(1)),
                ConsoleInput.NONE, null, errs));

        assertNotNull(control, heard::toString);
        assertTrue(heard.stream().noneMatch(err -> err.getCode().equals(EmbeddingSupport.ERR_CREATE_APP_CONTAINER)),
                heard::toString);
        Await.join(closing.getFirst(), "the close");
        assertTrue(support.isClosed());
        assertFalse(control.running());
        assertThrows(IllegalStateException.class, () -> support.run(module, console(new CountDownLatch(1)), null, null, errs));
    }

    @Test
    void aRunWhoseEntryMethodIsMissingIsRefusedAndLeavesNoRunForTheCloseToStop() throws Exception {
        var support = new EmbeddingSupport(new DirRepository(modules(), true));
        var module  = module(support, SPINS);
        var errs    = new ErrorList(25);
        Control control = support.runMethod(new InstantRepository(module), module.getName(), null,
                new EntryPoint("missing", List.of()), console(new CountDownLatch(1)), ConsoleInput.NONE, null, errs);

        assertNull(control);
        assertTrue(errs.getErrors().stream().anyMatch(err -> err.getCode().equals(EmbeddingSupport.ERR_ENTRY_METHOD)),
                errs::toString);
        Await.run("the instance's close", support::close);
        assertTrue(support.isClosed());
    }

    @Test
    void closingARunOrItsInstanceFromTheReportOfTheRunsEndIsRefusedAndTheRunEnds() throws Exception {
        var support  = new EmbeddingSupport(new DirRepository(modules(), true));
        var module   = module(support, FAILS);
        var control  = new AtomicReference<Control>();
        var refusals = new CopyOnWriteArrayList<IllegalStateException>();
        // both closes would wait for the run, which does not end until this report returns
        ErrorListener errs = ErrorListener.collecting(err -> {
            if (err.getCode().equals(EmbeddingSupport.ERR_UNHANDLED_EXCEPTION)) {
                for (Runnable close : List.<Runnable>of(control.get()::close, support::close)) {
                    try {
                        close.run();
                    } catch (IllegalStateException e) {
                        refusals.add(e);
                    }
                }
            }
        });
        // the run fails once it has its line, which it gets once its control is known here
        var known = new CountDownLatch(1);
        ConsoleInput input = _ -> {
            try {
                Await.await(known, "the run's control");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
            return "line";
        };
        control.set(support.runMethod(new InstantRepository(module), module.getName(), null,
                new EntryPoint("run", List.of()), console(new CountDownLatch(1)), input, null, errs));
        assertNotNull(control.get());
        known.countDown();

        Await.run("the run's end", control.get()::join);
        assertEquals(2, refusals.size(), refusals::toString);
        assertFalse(support.isClosed());
        Await.run("the instance's close", support::close);
    }

    @Test
    void aCloseWhileARunLooksUpItsModuleWaitsForTheLookupAndThenNothingReadsTheCoreRepository() throws Exception {
        var closed    = new AtomicBoolean();
        var lateReads = new AtomicInteger();
        var support   = new EmbeddingSupport(new HookedRepository(new DirRepository(modules(), true), () -> {
            if (closed.get()) {
                lateReads.incrementAndGet();
            }
        }));
        var looking   = new CountDownLatch(1);
        var looked    = new CountDownLatch(1);
        var input     = new HookedRepository(null, () -> {
            looking.countDown();
            inLookup(() -> Await.await(looked, "the end of the lookup"));
        });
        var errs      = new ErrorList(25);
        try (var threads = Executors.newSingleThreadExecutor()) {
            var run = threads.submit(() -> support.runMethod(input, "Absent", null, new EntryPoint("run", List.of()),
                    console(new CountDownLatch(1)), ConsoleInput.NONE, null, errs));
            Await.await(looking, "the run's lookup");
            var close = new Thread(() -> {
                support.close();
                closed.set(true);
            }, "close");
            close.start();
            // the lookup ends once the close waits for it, or is done
            Await.until(() -> close.getState() == Thread.State.BLOCKED || !close.isAlive(), "the close's wait");
            looked.countDown();
            assertNull(Await.get(run, "the run's lookup"));
            Await.join(close, "the close");
        }

        assertTrue(errs.getErrors().stream().anyMatch(err -> err.getCode().equals(EmbeddingSupport.ERR_NO_APP_MODULE)),
                errs::toString);
        assertEquals(0, support.footprint().modules());
        assertEquals(0, lateReads.get(), "reads of the core repository after the close returned");
        assertThrows(IllegalStateException.class, () -> support.runMethod(input, "Absent", null,
                new EntryPoint("run", List.of()), console(new CountDownLatch(1)), ConsoleInput.NONE, null, errs));
    }

    private static ModuleStructure module(EmbeddingSupport support, String source) {
        var errs   = new ErrorList(25);
        var module = support.compile(source, null, errs);
        assertNotNull(module, errs::toString);
        return module;
    }

    /**
     * @return a console that counts the latch down once the run has printed "started"
     */
    private static PrintWriter console(CountDownLatch started) {
        return new PrintWriter(new Writer() {
            private final StringBuilder text = new StringBuilder();

            @Override
            public synchronized void write(char[] chars, int offset, int length) {
                text.append(chars, offset, length);
                if (text.indexOf("started") >= 0) {
                    started.countDown();
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        }, true);
    }

    private static File modules() throws URISyntaxException {
        var modules = EmbeddingInstancesTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
        return new File(modules.toURI());
    }

    private static Path copy(File from, Path to) throws IOException {
        Files.createDirectories(to);
        try (Stream<Path> files = Files.list(from.toPath())) {
            files.forEach(file -> {
                try {
                    Files.copy(file, to.resolve(file.getFileName()));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
        return to;
    }

    /**
     * Wait, inside a repository's lookup, which cannot throw a checked exception.
     */
    private static void inLookup(Callable<?> waiting) {
        try {
            waiting.call();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A repository that runs its hook before each lookup, and then looks in its delegate; without a
     * delegate, it holds no modules.
     */
    private record HookedRepository(ModuleRepository delegate, Runnable hook)
            implements ModuleRepository {
        @Override
        public Set<String> getModuleNames() {
            hook.run();
            return delegate == null ? Set.of() : delegate.getModuleNames();
        }

        @Override
        public ModuleStructure loadModule(String name) {
            hook.run();
            return delegate == null ? null : delegate.loadModule(name);
        }

        @Override
        public void storeModule(ModuleStructure module) {
            throw new UnsupportedOperationException("read-only");
        }
    }
}
