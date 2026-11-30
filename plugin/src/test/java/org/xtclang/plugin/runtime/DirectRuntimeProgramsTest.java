package org.xtclang.plugin.runtime;

import static java.util.concurrent.TimeUnit.SECONDS;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;

import org.junit.jupiter.api.Test;

/**
 * The runs and tests of one DIRECT runtime take turns ({@link DirectRuntimeBuildService#runProgram}): the interpreter's
 * state is static, so two runs in one class loader would mix each other's objects. The runtime's executor here is
 * {@link FakeExecutor}, whose first program holds until the test lets it go, so the overlap is decided by latches and
 * the lock's queue, not by timing; the limit only ends a test that would otherwise hang.
 */
class DirectRuntimeProgramsTest {
    private static final long LIMIT_SECONDS = 60;
    private static final Logger LOGGER = Logging.getLogger(DirectRuntimeProgramsTest.class);

    /**
     * The programs of the running test, which {@link FakeExecutor}'s entry points report to.
     */
    private static volatile Programs programs;

    @Test
    void aTestWaitsForARunInTheSameRuntimeToEnd() throws Exception {
        programs = new Programs();
        final var entry = DirectRuntimeBuildService.loadRuntimeEntry(new FakeExecutorLoader());
        final var first = start("first", () -> DirectRuntimeBuildService.runProgram(entry, entry.runMethod(),
            runRequest("first"), LOGGER));
        assertTrue(programs.firstStarted.await(LIMIT_SECONDS, SECONDS), "the first run did not start");

        final var second = start("second", () -> DirectRuntimeBuildService.runProgram(entry, entry.testMethod(),
            testRequest("second"), LOGGER));
        // queued behind the first, or, without the turns, started beside it
        awaitUntil(() -> entry.programs().hasQueuedThread(second.thread()) || programs.started.contains("second"));
        assertEquals(List.of("first"), programs.started, "the test started while the run was going");

        programs.releaseFirst.countDown();
        assertEquals(0, first.task().get(LIMIT_SECONDS, SECONDS));
        assertEquals(0, second.task().get(LIMIT_SECONDS, SECONDS));
        assertEquals(List.of("first", "second"), programs.started);
        assertEquals(1, programs.mostAtOnce.get());
    }

    @Test
    void aRunWaitingForAnotherFailsWithoutRunningWhenInterrupted() throws Exception {
        programs = new Programs();
        final var entry = DirectRuntimeBuildService.loadRuntimeEntry(new FakeExecutorLoader());
        final var first = start("first", () -> DirectRuntimeBuildService.runProgram(entry, entry.runMethod(),
            runRequest("first"), LOGGER));
        assertTrue(programs.firstStarted.await(LIMIT_SECONDS, SECONDS), "the first run did not start");

        final var stillInterrupted = new AtomicBoolean();
        final var second = start("second", () -> {
            try {
                return DirectRuntimeBuildService.runProgram(entry, entry.runMethod(), runRequest("second"), LOGGER);
            } finally {
                stillInterrupted.set(Thread.currentThread().isInterrupted());
            }
        });
        awaitUntil(() -> entry.programs().hasQueuedThread(second.thread()) || programs.started.contains("second"));
        assertEquals(List.of("first"), programs.started, "the second run started while the first was going");

        second.thread().interrupt();
        final var failure = assertThrowsFrom(second.task());
        assertInstanceOf(GradleException.class, failure);
        assertInstanceOf(InterruptedException.class, failure.getCause());
        assertTrue(stillInterrupted.get(), "the waiting thread's interrupt was cleared");

        programs.releaseFirst.countDown();
        assertEquals(0, first.task().get(LIMIT_SECONDS, SECONDS));
        assertEquals(List.of("first"), programs.started);
    }

    private static DirectRunRequest runRequest(final String name) {
        return new DirectRunRequest(new File("."), List.of(), false, false, false, name, "run", List.of());
    }

    private static DirectTestRequest testRequest(final String name) {
        return new DirectTestRequest(new File("."), new File("."), List.of(), false, false, false, name, "run",
            List.of(), List.of(), List.of(), List.of(), null);
    }

    private static Started start(final String name, final Callable<Integer> program) {
        final var task = new FutureTask<>(program);
        final var thread = new Thread(task, "program-" + name);
        thread.setDaemon(true);
        thread.start();
        return new Started(thread, task);
    }

    private static void awaitUntil(final BooleanSupplier condition) throws InterruptedException {
        final long deadline = System.nanoTime() + SECONDS.toNanos(LIMIT_SECONDS);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "neither queued nor started within the limit");
            Thread.sleep(10);
        }
    }

    private static Throwable assertThrowsFrom(final FutureTask<Integer> task) throws Exception {
        try {
            task.get(LIMIT_SECONDS, SECONDS);
        } catch (final ExecutionException e) {
            return e.getCause();
        }
        throw new AssertionError("the interrupted run returned instead of failing");
    }

    private record Started(Thread thread, FutureTask<Integer> task) {
    }

    /**
     * What the programs of one test did: which started, in order, and how many ran at once at most. The one named
     * "first" holds until {@link #releaseFirst} counts down.
     */
    private static final class Programs {
        private final CountDownLatch firstStarted = new CountDownLatch(1);
        private final CountDownLatch releaseFirst = new CountDownLatch(1);
        private final List<String> started = new CopyOnWriteArrayList<>();
        private final AtomicInteger running = new AtomicInteger();
        private final AtomicInteger mostAtOnce = new AtomicInteger();

        int run(final String name) throws InterruptedException {
            mostAtOnce.accumulateAndGet(running.incrementAndGet(), Math::max);
            started.add(name);
            try {
                if ("first".equals(name)) {
                    firstStarted.countDown();
                    assertTrue(releaseFirst.await(LIMIT_SECONDS, SECONDS), "the first run was never let go");
                }
                return 0;
            } finally {
                running.decrementAndGet();
            }
        }
    }

    /**
     * Stands in for the isolated executor, with the entry points that {@link DirectRuntimeBuildService#loadRuntimeEntry}
     * looks up.
     */
    public static final class FakeExecutor {
        private FakeExecutor() {
        }

        public static Object newLibraryModules() {
            return new Object();
        }

        public static int executeCompile(final DirectCompileRequest request, final Logger logger, final Object libraries) {
            return 0;
        }

        public static int executeRun(final DirectRunRequest request, final Logger logger) throws InterruptedException {
            return programs.run(request.moduleName());
        }

        public static int executeTest(final DirectTestRequest request, final Logger logger) throws InterruptedException {
            return programs.run(request.moduleName());
        }

        public static void releaseLoader() {
        }
    }

    private static final class FakeExecutorLoader extends URLClassLoader {
        private FakeExecutorLoader() {
            super(new URL[0]);
        }

        @Override
        public Class<?> loadClass(final String name) {
            return FakeExecutor.class;
        }
    }
}
