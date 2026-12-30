package org.xvm.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;

import java.lang.management.ManagementFactory;

import java.net.URISyntaxException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import java.util.function.Function;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.api.EmbeddingSupport.Compilation;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.compiler.BuildRepository;
import org.xvm.compiler.Source;

import org.xvm.testing.Await;

/**
 * Compilers over different core repositories compile at the same time, each against its own
 * libraries, and compilations over one core repository object, module sets included, take turns,
 * whichever compiler runs them. Two copies of the built libraries, one of them changed, are the different core
 * repositories: the change replaces {@code json.xtclang.org} in one copy with a module of that
 * name that has another API.
 */
class ModuleCompilerTest {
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

    private static final int ROUNDS = 6;

    @TempDir
    Path work;

    @Test
    void compilersWithDifferentCoreRepositoriesCompileAtTheSameTimeWithoutInterfering() throws Exception {
        var built    = modules();
        var original = copy(built, work.resolve("original"));
        var changed  = copy(built, work.resolve("changed"));
        var errs     = new ErrorList(25);
        var json     = new ModuleCompiler(new DirRepository(built, true, XdkModules.FAIL_ON_UNREADABLE))
                .compile(CHANGED_JSON, null, errs);
        assertNotNull(json, errs::toString);
        json.getFileStructure().writeTo(changed.resolve("json.xtc").toFile());

        var first  = new ModuleCompiler(new DirRepository(original.toFile(), true, XdkModules.FAIL_ON_UNREADABLE));
        var second = new ModuleCompiler(new DirRepository(changed.toFile(), true, XdkModules.FAIL_ON_UNREADABLE));
        // alone: each compiler compiles what its own libraries allow, and refuses the other's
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
                Await.get(future, "a compiler's compiles");
            }
        }
    }

    /**
     * Compile, round after round, a module that the compiler's libraries allow, which must give the
     * same bytes as alone, and one that only the other compiler's allow, which must fail.
     */
    private static Void rounds(CyclicBarrier start, ModuleCompiler compiler, String name, String source,
                               byte[] expected, String otherName, String otherSource) throws Exception {
        for (int round = 0; round < ROUNDS; ++round) {
            Await.await(start, "the other compiler's round");
            assertArrayEquals(expected, compiled(compiler, name, source), name + " in round " + round);
            assertFalse(compiles(compiler, otherName, otherSource), otherName + " in round " + round);
        }
        return null;
    }

    @Test
    void compilersOverDifferentCoreRepositoriesAreInsideTheirCompilationsAtTheSameTime() throws Exception {
        var built    = modules();
        var together = new CyclicBarrier(2);
        var first    = new ModuleCompiler(new DirRepository(built, true, XdkModules.FAIL_ON_UNREADABLE));
        var second   = new ModuleCompiler(new DirRepository(built, true, XdkModules.FAIL_ON_UNREADABLE));
        try (var threads = Executors.newFixedThreadPool(2)) {
            // each compilation's first lookup in its input waits for the other compilation's: if the
            // two took turns, the first would never meet the second
            var futures = Stream.of(first, second)
                    .map(compiler -> threads.submit(() -> {
                        var met   = new AtomicBoolean();
                        var input = new HookedRepository(() -> {
                            if (met.compareAndSet(false, true)) {
                                inLookup(() -> Await.await(together, "the other compilation's lookup"));
                            }
                        });
                        var errs  = new ErrorList(25);
                        assertNotNull(compiler.compile(PRINTS, input, errs), errs::toString);
                        return met.get();
                    }))
                    .toList();
            for (var future : futures) {
                assertTrue(Await.get(future, "a compilation"), "the compilation looked a module up in its input");
            }
        }
    }

    @Test
    void compilationsOverOneCoreRepositoryObjectTakeTurnsWhicheverCompilerRunsThem() throws Exception {
        var repo     = new DirRepository(modules(), true, XdkModules.FAIL_ON_UNREADABLE);
        var compiler = new ModuleCompiler(repo);
        var support  = new EmbeddingSupport().configure(repo, null);
        assertTakesTurns(hook -> () -> compiled(compiler, "Prints", PRINTS, new HookedRepository(hook)),
                hook -> () -> {
                    var errs = new ErrorList(25);
                    assertNotNull(support.compile(PRINTS, new HookedRepository(hook), errs), errs::toString);
                    return null;
                });
    }

    @Test
    void aModuleSetTakesItsTurnWithTheOtherCompilationsOverItsCoreRepositoryObject() throws Exception {
        var repo     = new DirRepository(modules(), true, XdkModules.FAIL_ON_UNREADABLE);
        var compiler = new ModuleCompiler(repo);
        EmbeddingSupport support = new EmbeddingSupport().configure(repo, null);
        ModuleSet heldSet  = set("Held");
        ModuleSet otherSet = set("Other");
        assertTakesTurns(hook -> () -> assertBuilds(compiler.compileModuleSet(heldSet, planning(hook))),
                hook -> () -> assertBuilds(support.compileModuleSet(otherSet, planning(hook))));
    }

    @Test
    void fileCompilationHoldsTheCoreLockUntilItsModuleIsStored() throws Exception {
        File           file   = Files.writeString(work.resolve("Prints.x"), PRINTS).toFile();
        DirRepository  core   = new DirRepository(modules(), true, XdkModules.FAIL_ON_UNREADABLE);
        ModuleCompiler first  = new ModuleCompiler(core);
        ModuleCompiler second = new ModuleCompiler(core);

        assertTakesTurns(hook -> () -> {
            BuildRepository output = new BuildRepository() {
                @Override
                public void storeModule(ModuleStructure module) {
                    hook.run();
                    super.storeModule(module);
                }
            };
            ErrorList errs = new ErrorList();
            assertTrue(first.compile(file, null, output, errs), errs::toString);
            assertNotNull(output.loadModule("Prints"));
            return null;
        }, hook -> () -> compiled(second, "Prints", PRINTS, new HookedRepository(hook)));
    }

    @Test
    void cancellationAfterEmissionRetainsAnalysisButDoesNotPublishTheModule() throws Exception {
        ModuleCompiler compiler = new ModuleCompiler(new DirRepository(modules(), true, XdkModules.FAIL_ON_UNREADABLE));
        ErrorListener  errs     = cancelAfterEmission();
        Compilation    result   = compiler.compileModule(new Source(PRINTS), null, errs);

        assertTrue(errs.isAbortDesired());
        assertFalse(errs.hasSeriousErrors(), errs::toString);
        assertFalse(result.succeeded());
        assertNull(result.module());
        assertNotNull(result.file());
        assertNotNull(result.ast());
        assertFalse(result.callBindings().isEmpty());

        File            file   = Files.writeString(work.resolve("Prints.x"), PRINTS).toFile();
        BuildRepository output = new BuildRepository();
        assertFalse(compiler.compile(file, null, output, cancelAfterEmission()));
        assertTrue(output.getModuleNames().isEmpty());
    }

    /**
     * The compiler checks the host's errors after processing the module, just before its final
     * cancellation check. Request cancellation there without depending on the number of polls.
     */
    private static ErrorListener cancelAfterEmission() {
        AtomicBoolean cancelled = new AtomicBoolean();
        ErrorList errors = new ErrorList() {
            @Override
            public boolean hasSeriousErrors() {
                cancelled.set(true);
                return super.hasSeriousErrors();
            }
        };
        return ErrorListener.cancellable(errors, cancelled::get);
    }

    /**
     * Hold a compilation of the first in its hook, and check that a compilation of the second
     * waits on a lock that the held one holds, without reaching its own hook, until the held one
     * returns, and then runs.
     *
     * @param first   makes a compilation that runs the hook it is given inside itself
     * @param second  makes the compilation that must wait, which runs its hook inside itself
     */
    private static void assertTakesTurns(Function<Runnable, Callable<?>> first, Function<Runnable, Callable<?>> second)
            throws Exception {
        var held    = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder  = new AtomicReference<Thread>();
        var waiter  = new AtomicReference<Thread>();
        var reached = new AtomicBoolean();
        var holding = first.apply(() -> {
            if (holder.compareAndSet(null, Thread.currentThread())) {
                held.countDown();
                inLookup(() -> Await.await(release, "the release of the held compilation"));
            }
        });
        var waiting = second.apply(() -> reached.set(true));
        try (var threads = Executors.newFixedThreadPool(2)) {
            try {
                var heldCompile = threads.submit(holding);
                assertTrue(Await.await(held, "the held compilation"));

                var secondCompile = threads.submit(() -> {
                    waiter.set(Thread.currentThread());
                    return waiting.call();
                });
                Await.until(() -> reached.get() || secondCompile.isDone() || waitsOn(waiter.get(), holder.get()),
                        "the second compilation's wait");
                assertFalse(reached.get() || secondCompile.isDone(),
                        "the second compilation ran while the first was in progress");

                release.countDown();
                Await.get(heldCompile, "the held compilation");
                Await.get(secondCompile, "the second compilation");
                assertTrue(reached.get());
            } finally {
                // a failed check must not leave the first compilation held, which the executor's close waits for
                release.countDown();
            }
        }
    }

    @Test
    void aCompilerForAModulePathCompilesAsOneForItsRepository() throws URISyntaxException, IOException {
        assertTrue(compiled(ModuleCompiler.forModulePath(List.of(modules()), XdkModules.FAIL_ON_UNREADABLE),
                "Prints", PRINTS).length > 0);
    }

    private static byte[] compiled(ModuleCompiler compiler, String name, String source) throws IOException {
        return compiled(compiler, name, source, null);
    }

    private static byte[] compiled(ModuleCompiler compiler, String name, String source, ModuleRepository input)
            throws IOException {
        var errs   = new ErrorList(25);
        var module = compiler.compile(source, input, errs);
        assertNotNull(module, () -> name + ": " + errs);
        var out = new ByteArrayOutputStream();
        module.getFileStructure().writeTo(out);
        return out.toByteArray();
    }

    private static boolean compiles(ModuleCompiler compiler, String name, String source) {
        var errs   = new ErrorList(25);
        var module = compiler.compile(source, null, errs);
        assertEquals(module != null, !errs.hasSeriousErrors(), () -> name + ": " + errs);
        return module != null;
    }

    private static Void assertBuilds(ModuleSetBuild build) {
        assertTrue(build.succeeded(), build::toString);
        return null;
    }

    /**
     * @return a set of one module of that name, in a directory of its own
     */
    private ModuleSet set(String name) throws IOException {
        Path dir    = Files.createDirectories(work.resolve("set").resolve(name));
        File source = Files.writeString(dir.resolve(name + ".x"), "module " + name + " {}\n").toFile();
        return new ModuleSet(List.of(ModuleSet.SourceModule.of(source, List.of(), new ErrorList(25))));
    }

    /**
     * @return a planner that runs the hook as it plans each module, and compiles it
     */
    private static ModuleSet.Planner planning(Runnable hook) {
        return new ModuleSet.Planner() {
            @Override
            public ModuleSet.Plan plan(ModuleSet.Turn turn) {
                hook.run();
                return ModuleSet.Plan.COMPILE;
            }

            @Override
            public void finished(ModuleSet.Done done) {}
        };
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

    private static File modules() throws URISyntaxException {
        var modules = ModuleCompilerTest.class.getResource("/xdk-modules");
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
     * A repository without modules that runs its hook before each lookup.
     */
    private record HookedRepository(Runnable hook)
            implements ModuleRepository {
        @Override
        public Set<String> getModuleNames() {
            hook.run();
            return Set.of();
        }

        @Override
        public ModuleStructure loadModule(String name) {
            hook.run();
            return null;
        }

        @Override
        public void storeModule(ModuleStructure module) {
            throw new UnsupportedOperationException("read-only");
        }
    }
}
