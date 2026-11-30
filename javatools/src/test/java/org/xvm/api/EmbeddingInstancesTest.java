package org.xvm.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.io.Writer;

import java.lang.management.ManagementFactory;

import java.net.URISyntaxException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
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
import org.xvm.asm.ModuleStructure;

import org.xvm.compiler.InstantRepository;

import org.xvm.testing.Await;
import org.xvm.testing.Watchdog;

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
    void aClosedInstanceRefusesToCompileAndTheDefaultCannotBeClosed() throws URISyntaxException {
        var support = new EmbeddingSupport(new DirRepository(modules(), true));
        support.close();
        support.close();
        assertTrue(support.isClosed());
        assertThrows(IllegalStateException.class, () -> support.compile(PRINTS, null, new ErrorList(25)));
        assertThrows(IllegalStateException.class, support::ensureConnector);
        assertThrows(UnsupportedOperationException.class, () -> EmbeddingSupport.instance().close());
    }

    @Test
    void anInstanceForAModulePathCompilesAsOneForItsRepository() throws URISyntaxException, IOException {
        try (var forPath = EmbeddingSupport.forModulePath(List.of(modules()))) {
            assertTrue(compiled(forPath, "Prints", PRINTS).length > 0);
            assertThrows(IllegalStateException.class, () -> forPath.configure(new DirRepository(work.toFile(), true), null));
        }
        assertThrows(IllegalArgumentException.class, () -> EmbeddingSupport.forModulePath(List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> EmbeddingSupport.forModulePath(List.of(new File(modules(), "missing"))));
    }

    @Test
    void onlyOneInstanceRunsModulesUntilItIsClosedAndAskingAboutARuntimeStartsNone() throws Exception {
        var repo = new DirRepository(modules(), true);
        try (var idle = new EmbeddingSupport(repo)) {
            // asking about a runtime that the instance never started starts none, so claims nothing
            assertEquals(0, idle.registeredConsoles());
            assertEquals(0, idle.poolThreads());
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
        var control = support.run(spins(support), console(started), null, null, errs);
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
        var module  = spins(support);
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
    void aClosedInstanceRefusesConfigurationAndConfigurationNeedsARepository() throws URISyntaxException {
        var repo   = new DirRepository(modules(), true);
        var closed = new EmbeddingSupport(repo);
        closed.close();
        assertThrows(IllegalStateException.class, () -> closed.configure(repo, null));
        assertThrows(NullPointerException.class, () -> new EmbeddingSupport().configure(null, null));
    }

    @Test
    void anInstanceCompilesOneSetAtATimeAndItsCloseWaitsForTheCompileInProgress() throws Exception {
        var support  = new EmbeddingSupport(new DirRepository(modules(), true));
        var held     = new CountDownLatch(1);
        var release  = new CountDownLatch(1);
        var second   = new AtomicBoolean();
        var heldSet  = set("Held");
        var otherSet = set("Other");
        try (var threads = Executors.newSingleThreadExecutor()) {
            // the first compile holds the instance from its plan until it is released
            var first = threads.submit(() -> support.compileModuleSet(heldSet, planning(() -> {
                held.countDown();
                Await.await(release, "the release of the held compile");
            })));
            assertTrue(Await.await(held, "the held compile"));

            var other   = refusedOnceClosed(() -> support.compileModuleSet(otherSet, planning(() -> second.set(true))));
            var closing = refusedOnceClosed(support::close);
            Await.until(() -> second.get() || waits(other), "the second compile's wait");
            assertFalse(second.get(), "the second compile ran while the first was in progress");
            Await.until(() -> support.isClosed() || waits(closing), "the close's wait");
            assertFalse(support.isClosed(), "the close returned while a compile was in progress");

            release.countDown();
            assertTrue(Await.get(first, "the held compile").succeeded());
            Await.join(other, "the second compile");
            Await.join(closing, "the close");
            assertTrue(support.isClosed());
        }
    }

    @Test
    void instancesOverOneRepositoryObjectCompileOneAtATimeAlsoOnceOneOfThemIsClosed() throws Exception {
        var repo = new DirRepository(modules(), true);
        // the second is configured after it is made, as the default instance is
        try (var first = new EmbeddingSupport(repo); var second = new EmbeddingSupport().configure(repo, null)) {
            assertWaitsForTheHeldCompile(first, second);
            first.close();
            try (var third = new EmbeddingSupport(repo)) {
                assertWaitsForTheHeldCompile(second, third);
            }
        }
    }

    /**
     * Hold a compile of the first instance in its plan, and check that a compile of the second
     * waits on a lock that the held compile holds, without planning anything, until the held one
     * returns, and then compiles.
     */
    private void assertWaitsForTheHeldCompile(EmbeddingSupport first, EmbeddingSupport second) throws Exception {
        var held     = new CountDownLatch(1);
        var release  = new CountDownLatch(1);
        var holder   = new AtomicReference<Thread>();
        var waiter   = new AtomicReference<Thread>();
        var planned  = new AtomicBoolean();
        var heldSet  = set("Held");
        var otherSet = set("Other");
        try (var threads = Executors.newFixedThreadPool(2)) {
            try {
                var firstBuild = threads.submit(() -> first.compileModuleSet(heldSet, planning(() -> {
                    holder.set(Thread.currentThread());
                    held.countDown();
                    Await.await(release, "the release of the held compile");
                })));
                assertTrue(Await.await(held, "the held compile"));

                var secondBuild = threads.submit(() -> {
                    waiter.set(Thread.currentThread());
                    return second.compileModuleSet(otherSet, planning(() -> planned.set(true)));
                });
                Await.until(() -> planned.get() || secondBuild.isDone() || waitsOn(waiter.get(), holder.get()),
                        "the second compile's wait");
                assertFalse(planned.get() || secondBuild.isDone(), "the second compile ran while the first was in progress");

                release.countDown();
                assertTrue(Await.get(firstBuild, "the held compile").succeeded());
                assertTrue(Await.get(secondBuild, "the second compile").succeeded());
                assertTrue(planned.get());
            } finally {
                // a failed check must not leave the first compile held, which the pool's close waits for
                release.countDown();
            }
        }
    }

    /**
     * @return a thread that runs the action, which an instance that the test closed may refuse
     */
    private static Thread refusedOnceClosed(Runnable action) {
        var thread = new Thread(() -> {
            try {
                action.run();
            } catch (IllegalStateException e) {
                // the close came first
            }
        });
        thread.start();
        return thread;
    }

    /**
     * @return true if the thread waits on a lock
     */
    private static boolean waits(Thread thread) {
        return thread.getState() == Thread.State.WAITING;
    }

    /**
     * @return true if the thread, once there is one, waits on a lock that the holder holds
     */
    private static boolean waitsOn(Thread thread, Thread holder) {
        if (thread == null) {
            return false;
        }
        var info = ManagementFactory.getThreadMXBean().getThreadInfo(thread.threadId());
        return info != null && info.getLockOwnerId() == holder.threadId();
    }

    /**
     * @return a set of one module of that name, in a directory of its own
     */
    private ModuleSet set(String name) throws IOException {
        var dir = Files.createDirectories(work.resolve("set").resolve(name));
        var source = Files.writeString(dir.resolve(name + ".x"), "module " + name + " {}\n").toFile();
        return new ModuleSet(List.of(ModuleSet.SourceModule.of(source, List.of(), new ErrorList(25))));
    }

    /**
     * @return a planner that runs the action as it plans each module, and compiles it
     */
    private static ModuleSet.Planner planning(Watchdog.Action action) {
        return new ModuleSet.Planner() {
            @Override
            public ModuleSet.Plan plan(ModuleSet.Turn turn) {
                try {
                    action.run();
                } catch (Throwable e) {
                    throw new IllegalStateException(e);
                }
                return ModuleSet.Plan.COMPILE;
            }

            @Override
            public void finished(ModuleSet.Done done) {}
        };
    }

    /**
     * @return the module {@link #SPINS}, compiled by the instance
     */
    private static ModuleStructure spins(EmbeddingSupport support) {
        var errs   = new ErrorList(25);
        var module = support.compile(SPINS, null, errs);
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
}
