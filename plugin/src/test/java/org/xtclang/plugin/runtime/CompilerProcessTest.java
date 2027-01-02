package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import org.xtclang.plugin.runtime.CompilerProcess.CompilerProcessException;
import org.xtclang.plugin.runtime.CompilerProcess.Limits;
import org.xtclang.plugin.runtime.EmbeddedCompileRequest.Printing;

import org.xvm.testing.Await;

/**
 * What a compiler process does for its compiles when they are cancelled and when it ends, with a process that compiles
 * nothing ({@link FakeCompilerProcess}). The timeouts are only against a hang, on
 * a thread of their own, as a compile takes an interrupt for a cancel.
 */
@Timeout(value = Await.LIVELOCK_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class CompilerProcessTest {
    private static final CompileLog NO_LOG = (_, _, _) -> {};
    // longer than any test, so that only what the test does ends a wait
    private static final Duration LONG = Duration.ofHours(1);
    private static final Limits PATIENT = new Limits(LONG, LONG, LONG);
    private static final Limits CANCELS_AT_ONCE = new Limits(Duration.ZERO, LONG, LONG);

    private final CountDownLatch cleaned = new CountDownLatch(1);
    private CompilerProcess process;

    @AfterEach
    void close() {
        if (process != null) {
            process.close();
        }
    }

    @Test
    void startupHasADeadlineBeforeAnyCompileIsAdmitted() {
        start(PATIENT, "silent");
        final var thrown = assertThrows(CompilerProcessStartException.class, () -> process.awaitReady(Duration.ZERO));
        assertTrue(thrown.getMessage().startsWith("The compiler process did not start within 0 s"), thrown.getMessage());
        assertFalse(process.isUsable());
        assertEquals(0, process.compiles());
    }

    @Test
    void aProcessThatEndsWhileItStartsSaysWhatItPrinted() {
        start(PATIENT, "fails");
        final var thrown = assertThrows(CompilerProcessStartException.class, () -> process.awaitReady(LONG));
        assertTrue(thrown.getMessage().startsWith("The compiler process ended with exit value 7, having printed last:\n"),
            thrown.getMessage());
        assertTrue(thrown.getMessage().endsWith("\n    last words"), thrown.getMessage());
    }

    @Test
    void aBrokenLogWaitsForTheProcessToStopBeforeRethrowing() {
        start(PATIENT);
        final var handle = ProcessHandle.of(process.pid()).orElseThrow();
        final var failure = new IllegalStateException("task logger failed");
        final var thrown = assertThrows(IllegalStateException.class, () ->
            process.compile(request(FakeCompilerProcess.IGNORE_CANCEL, List.of()), (_, _, _) -> {
                throw failure;
            }));
        assertSame(failure, thrown);
        assertFalse(process.isUsable());
        assertFalse(handle.isAlive());
    }

    @Test
    void aLiveProcessThatLosesARequestCannotStallTheBuild() {
        start(new Limits(LONG, Duration.ofMillis(1), Duration.ofMillis(1)));
        final var thrown = assertThrows(CompilerProcessException.class, () -> compile(FakeCompilerProcess.IGNORE_CANCEL));
        assertTrue(thrown.getMessage().contains("stopped responding"), thrown.getMessage());
        assertFalse(process.isUsable());
    }

    @Test
    void aSilentCompileThatAnswersThatItRunsIsNotEnded() {
        start(new Limits(LONG, Duration.ofMillis(1), LONG));
        assertEquals(List.of("checked"), compile(FakeCompilerProcess.DONE_AFTER_CHECKS));
        assertTrue(process.isUsable());
    }

    @Test
    void aFloodOfLogLinesCannotExtendCancellation() throws Exception {
        start(new Limits(Duration.ofMillis(50), LONG, LONG));
        final var thrown = new Cancellable(FakeCompilerProcess.FLOOD).cancel();
        assertTrue(thrown.getMessage().contains("cancelled compile did not stop"), thrown.getMessage());
        assertFalse(process.isUsable());
    }

    @Test
    void compilesShareTheProcessWhichIsCleanedUpAfterOnceItIsClosed() throws Exception {
        start(PATIENT);
        assertEquals(List.of("answered"), compile(FakeCompilerProcess.ANSWER));
        assertEquals(List.of("answered"), compile(FakeCompilerProcess.ANSWER));
        assertEquals(2, process.compiles());
        assertTrue(process.isUsable());
        final var handle = ProcessHandle.of(process.pid()).orElseThrow();
        process.close();
        assertFalse(process.isUsable());
        cleaned.await();
        assertFalse(handle.isAlive());
        final var thrown = assertThrows(CompilerProcessException.class, () -> compile(FakeCompilerProcess.ANSWER));
        assertTrue(thrown.getMessage().contains("was ended: it is kept no more"), thrown.getMessage());
    }

    @Test
    void aCancelledCompileIsWaitedForAndTheProcessServesOthersMeanwhileAndAfter() throws Exception {
        start(PATIENT);
        final var waiting = new Cancellable(FakeCompilerProcess.WAIT_FOR_CANCEL);
        assertEquals(List.of("answered"), compile(FakeCompilerProcess.ANSWER));
        final var thrown = waiting.cancel();
        assertEquals("cancelled", thrown.toString());
        assertEquals("the trace", thrown.getCause().getMessage());
        assertEquals(List.of("answered"), compile(FakeCompilerProcess.ANSWER));
        assertTrue(process.isUsable());
    }

    @Test
    void aCancelledCompileFailsThoughItWasDone() throws Exception {
        start(PATIENT);
        final var thrown = new Cancellable(FakeCompilerProcess.SUCCEED_ON_CANCEL).cancel();
        assertEquals("Interrupted while compiling: the compile was cancelled", thrown.getMessage());
        assertTrue(process.isUsable());
    }

    @Test
    void aCancelledCompileThatDoesNotStopEndsWithItsProcess() throws Exception {
        start(CANCELS_AT_ONCE);
        final var thrown = new Cancellable(FakeCompilerProcess.IGNORE_CANCEL).cancel();
        assertTrue(thrown.getMessage().startsWith("The compiler process " + process.pid() +
            " was ended: a cancelled compile did not stop within 0 ms"), thrown.getMessage());
        assertFalse(process.isUsable());
    }

    @Test
    void aCompileThatTheProcessDoesNotReadCanBeCancelled() throws Exception {
        start(CANCELS_AT_ONCE);
        final var stalled = new Cancellable(FakeCompilerProcess.READ_NO_MORE);
        // more than any pipe holds
        final var unread = new Cancellable(request(FakeCompilerProcess.ANSWER,
            IntStream.range(0, 50_000).mapToObj(i -> new File("source" + i)).toList()));
        final var thrown = unread.cancel();
        assertTrue(thrown.getMessage().contains("a cancelled compile did not stop"), thrown.getMessage());
        assertEquals(thrown.getMessage(), stalled.thrown().getMessage());
    }

    @Test
    void anInterruptedThreadStartsNoCompile() {
        start(PATIENT);
        Thread.currentThread().interrupt();
        assertThrows(CompilerProcessException.class, () -> compile(FakeCompilerProcess.ANSWER));
        assertTrue(Thread.interrupted());
        assertEquals(0, process.compiles());
    }

    @Test
    void aProcessThatEndsFailsItsCompilesWithWhatItPrintedLast() throws Exception {
        start(PATIENT);
        final var other = new Cancellable(FakeCompilerProcess.WAIT_FOR_CANCEL);
        final var thrown = assertThrows(CompilerProcessException.class, () -> compile(FakeCompilerProcess.EXIT));
        // the JVM may print a line of its own before
        assertTrue(thrown.getMessage().startsWith("The compiler process " + process.pid() +
            " ended with exit value 7, having printed last:\n"), thrown.getMessage());
        assertTrue(thrown.getMessage().endsWith("\n    last words"), thrown.getMessage());
        assertEquals(thrown.getMessage(), other.thrown().getMessage());
        assertFalse(process.isUsable());
        cleaned.await();
    }

    @Test
    void aProcessWhoseOutputIsNoMessageIsEnded() {
        start(PATIENT);
        final var thrown = assertThrows(CompilerProcessException.class,
            () -> compile(FakeCompilerProcess.PRINT_TO_ANSWERS));
        assertTrue(thrown.getMessage().contains("was ended: what it wrote is no answer: "), thrown.getMessage());
        assertFalse(process.isUsable());
    }

    @Test
    void anInternalErrorMakesTheProcessUnusableThoughItRuns() {
        start(PATIENT);
        assertEquals(List.of("internal error"), compile(FakeCompilerProcess.INTERNAL_ERROR));
        assertFalse(process.isUsable());
        assertTrue(ProcessHandle.of(process.pid()).orElseThrow().isAlive());
    }

    @Test
    void trimmingReachesTheProcess() {
        start(PATIENT);
        process.trim();
        assertEquals(List.of("trims 1"), compile(FakeCompilerProcess.COUNT_TRIMS));
    }

    @Test
    void aProcessThatCannotStartSaysWhy() {
        final var thrown = assertThrows(CompilerProcessStartException.class, () -> new CompilerProcess(List.of("no-such-java"),
            directory(), PATIENT, () -> {}, NO_LOG));
        assertTrue(thrown.getMessage().startsWith("Cannot start the compiler process: Cannot run program \"no-such-java\": "),
            thrown.getMessage());
    }

    // a compile on a thread of its own, which has been sent, and read unless the process reads no more, when this is made
    private final class Cancellable {
        private final FutureTask<CompilerProcessException> compile;
        private final Thread thread;

        private Cancellable(final String what) throws InterruptedException {
            final var arrived = new CountDownLatch(1);
            compile = new FutureTask<>(() -> {
                try {
                    return assertThrows(CompilerProcessException.class,
                        () -> process.compile(request(what, List.of()), (_, _, _) -> arrived.countDown()));
                } finally {
                    // a compile that ends before it arrives fails its test at once
                    arrived.countDown();
                }
            });
            thread = new Thread(compile);
            thread.start();
            arrived.await();
        }

        private Cancellable(final EmbeddedCompileRequest request) {
            final long before = process.compiles();
            compile = new FutureTask<>(() -> assertThrows(CompilerProcessException.class,
                () -> process.compile(request, NO_LOG)));
            thread = new Thread(compile);
            thread.start();
            // counted once an interrupt can no longer keep it from starting
            while (process.compiles() == before && thread.isAlive()) {
                Thread.onSpinWait();
            }
        }

        private CompilerProcessException cancel() throws Exception {
            thread.interrupt();
            return thrown();
        }

        private CompilerProcessException thrown() throws Exception {
            return compile.get();
        }
    }

    // with an argument, one that never says that it can take a compile
    private void start(final Limits limits, final String... args) {
        final var command = Stream.concat(Stream.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp", System.getProperty("java.class.path"), FakeCompilerProcess.class.getName()), Stream.of(args)).toList();
        process = new CompilerProcess(command, directory(), limits, cleaned::countDown, NO_LOG);
    }

    private List<String> compile(final String what) {
        return process.compile(request(what, List.of()), NO_LOG);
    }

    private static Path directory() {
        return Path.of(System.getProperty("java.io.tmpdir"));
    }

    private static EmbeddedCompileRequest request(final String what, final List<File> sources) {
        final var file = new File("unused");
        return new EmbeddedCompileRequest(file, file, List.of(), sources, false, false, false, what, null, true, file, Printing.DEFAULT);
    }
}
