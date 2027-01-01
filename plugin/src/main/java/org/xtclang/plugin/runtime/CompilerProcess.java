package org.xtclang.plugin.runtime;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.jetbrains.annotations.Nullable;

import org.xtclang.plugin.runtime.CompileMessage.Answer;
import org.xtclang.plugin.runtime.CompileMessage.Cancel;
import org.xtclang.plugin.runtime.CompileMessage.Check;
import org.xtclang.plugin.runtime.CompileMessage.Compile;
import org.xtclang.plugin.runtime.CompileMessage.Done;
import org.xtclang.plugin.runtime.CompileMessage.Line;
import org.xtclang.plugin.runtime.CompileMessage.Request;
import org.xtclang.plugin.runtime.CompileMessage.Running;
import org.xtclang.plugin.runtime.CompileMessage.Thrown;
import org.xtclang.plugin.runtime.CompileMessage.Trim;

/**
 * A compiler in a process of its own, which can outlive the build that started it, so that later compiles find its
 * javatools and libraries loaded. What goes wrong in it, such as running out of memory or a crash of its JVM, fails the
 * compiles that use it and not the Gradle daemon.
 *
 * <p>The process ends when this is closed, or when the daemon ends, however it does, as its input ends then. It is not
 * started again: {@link KeptCompilers} makes another.
 *
 * <p>A thread of its own writes to the process, so that a compile that is cancelled never waits for a process that does
 * not read.
 */
final class CompilerProcess implements EmbeddedCompiler, KeptCompilers.Kept {
    /**
     * How long a process may take to say that it can take a compile. One that fails to start ends, which is noticed at
     * once, so this is only against a hang, and well above what a busy machine needs.
     */
    static final Duration STARTUP = Duration.ofMinutes(5);

    /**
     * How long to wait for a killed process, and for the last of what it printed, which is only against a hang.
     */
    private static final Duration END = Duration.ofMinutes(1);

    /**
     * How long this waits for a process.
     *
     * @param cancel how long a cancelled compile gets to stop at the compiler's next check before the process is ended.
     *               Gradle ends its daemon 10 seconds after a cancel that has not stopped the build, so this has to be
     *               well below that
     * @param quiet  how long a compile may log nothing before the process is asked whether it still runs
     * @param reply  how long the process then gets to answer, which only one that hangs should reach
     */
    record Limits(Duration cancel, Duration quiet, Duration reply) {
        static final Limits DEFAULT = new Limits(Duration.ofSeconds(5), Duration.ofMinutes(1), Duration.ofMinutes(5));
    }

    private static final int QUEUE_CAPACITY = 256;
    private static final int STDERR_LINE_LIMIT = 4096;

    // the exit value of a process that a SIGKILL ended
    private static final int KILLED = 137;
    private static final String KILLED_HINT = " (the system killed it, often for want of memory: a lower embeddedMaxHeap can help)";

    // how much of what the process printed the failure of its compiles quotes, if it ends
    private static final int LAST_LINES = 20;

    private final Path directory;
    private final Limits limits;
    private final Runnable cleanup;
    private final CompileLog log;
    private final Process process;
    private final ObjectOutputStream out;
    private final Thread printed;
    private final Deque<String> lastLines = new ArrayDeque<>();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(
        run -> daemonThread(run, "xtc-compiler-process-requests"));
    private final AtomicLong compiles = new AtomicLong();
    // released once the process can take a compile, or has ended
    private final CountDownLatch ready = new CountDownLatch(1);
    // the answers to each compile in progress, by its id
    private final Map<Long, BlockingQueue<Answer>> answers = new ConcurrentHashMap<>();
    private volatile boolean failed;
    // whether the process has said that it can take a compile; from then on a compile that it was sent may have run
    private volatile boolean started;
    // why this ended the process, if it did not end by itself
    private volatile String reason;
    // how the process ended; set before each compile is told, so that a compile that comes later sees it
    private volatile String ended;

    /**
     * Starts the process.
     *
     * @param command   the command that starts it
     * @param directory its working directory, which should not be a build's, as the process may outlive the build
     * @param limits    how long to wait for the process
     * @param cleanup   runs once the process has ended
     * @param log       the log for what is not a compile's, which has to outlive a task
     * @throws CompilerProcessStartException if it cannot start; the cleanup does not run then
     */
    CompilerProcess(final List<String> command, final Path directory, final Limits limits, final Runnable cleanup,
            final CompileLog log) {
        this.directory = directory;
        this.limits = limits;
        this.cleanup = cleanup;
        this.log = log;
        try {
            this.process = new ProcessBuilder(command).directory(directory.toFile()).start();
        } catch (final IOException e) {
            // without the directory, which has another name each time, so that a build can say the same reason once
            final String why = e.getMessage().replace(" (in directory \"" + directory + "\")", "");
            throw new CompilerProcessStartException("Cannot start the compiler process: " + why, e);
        }
        try {
            this.out = new ObjectOutputStream(new BufferedOutputStream(process.getOutputStream()));
            log.info("[plugin] [EMBEDDED] Started compiler process {}", pid());
            this.printed = daemonThread(this::readPrinted, "xtc-compiler-process-output");
            printed.start();
            daemonThread(this::readAnswers, "xtc-compiler-process-answers").start();
        } catch (final IOException | RuntimeException | Error e) {
            // such as no thread to be had: nobody would use the process, or end it
            process.destroyForcibly();
            // Windows deletes no file that it has open
            process.onExit().completeOnTimeout(process, limits.cancel().toMillis(), TimeUnit.MILLISECONDS).join();
            throw new CompilerProcessStartException("Cannot talk to the compiler process: " + e, e);
        }
    }

    // Only the startup handshake can fail over to another JVM. No request has been sent yet.
    void awaitReady(final Duration timeout) {
        try {
            if (!ready.await(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                stopAndWait("startup timed out");
                throw new CompilerProcessStartException("The compiler process did not start within " +
                    timeout.toSeconds() + " s" + lastPrinted(), null);
            }
            if (!started) {
                throw new CompilerProcessStartException("The compiler process" + ended, null);
            }
        } catch (final InterruptedException e) {
            end("startup was cancelled");
            Thread.currentThread().interrupt();
            throw new CompilerProcessException("Interrupted starting the compiler process", e);
        }
    }

    /**
     * What a compile threw in the process, or why it has no result. Its message is the exception's description.
     */
    static final class CompilerProcessException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private CompilerProcessException(final String message, final @Nullable Throwable cause) {
            super(message, cause);
        }

        @Override
        public String toString() {
            return getMessage();
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>The lines of the compile are logged on this thread, the task's. When the thread is interrupted, as when the
     * build is cancelled, the compile is cancelled and waited for, as the process serves other compiles; one that does
     * not stop in time ends with its process. Either way it fails, even if it was done when the cancel reached it.
     */
    @Override
    public List<String> compile(final EmbeddedCompileRequest request, final CompileLog taskLog) {
        if (Thread.currentThread().isInterrupted()) {
            throw new CompilerProcessException("Interrupted before compiling: no compile was started", null);
        }
        final long id = compiles.incrementAndGet();
        final var own = new ArrayBlockingQueue<Answer>(QUEUE_CAPACITY);
        answers.put(id, own);
        if (ended != null) {
            tellEnded(id);
        }
        try {
            send(new Compile(id, request));
            final List<String> failures = result(await(id, own, taskLog));
            if (Thread.currentThread().isInterrupted()) {
                throw new CompilerProcessException("Interrupted while compiling: the compile was cancelled", null);
            }
            return failures;
        } finally {
            answers.remove(id);
            synchronized (lastLines) {
                if (answers.isEmpty()) {
                    lastLines.clear();
                }
            }
        }
    }

    private Done await(final long id, final BlockingQueue<Answer> own, final CompileLog taskLog) {
        boolean interrupted = false;
        boolean checking = false;
        long deadline = 0;
        try {
            while (true) {
                try {
                    final long remaining = deadline - System.nanoTime();
                    final Answer answer = interrupted && remaining <= 0 ? null :
                        own.poll(interrupted ? remaining : (checking ? limits.reply() : limits.quiet()).toNanos(),
                            TimeUnit.NANOSECONDS);
                    if (answer == null && !interrupted) {
                        if (checking) {
                            throw stopped("it stopped responding");
                        }
                        checking = true;
                        send(new Check(id));
                        continue;
                    }
                    checking = false;
                    switch (answer) {
                        case Running _ -> {}
                        case null -> {
                            throw stopped("a cancelled compile did not stop within " + limits.cancel().toMillis() + " ms");
                        }
                        case Line line -> {
                            if (!interrupted) {
                                try {
                                    taskLog.log(line.level(), line.message(), null);
                                } catch (final RuntimeException | Error failure) {
                                    stopAndWait("the compile log could not be delivered");
                                    throw failure;
                                }
                            }
                        }
                        case Done done -> {
                            return done;
                        }
                    }
                } catch (final InterruptedException _) {
                    if (!interrupted) {
                        interrupted = true;
                        deadline = System.nanoTime() + limits.cancel().toNanos();
                        send(new Cancel(id));
                    }
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ends the process for a compile, which fails with the first reason that the process was ended for
    private CompilerProcessException stopped(final String why) {
        stopAndWait(why);
        return new CompilerProcessException("The compiler process " + pid() + " was ended: " + reason + lastPrinted(), null);
    }

    private void stopAndWait(final String why) {
        end(why);
        // Wait for the operating system, independently of the answer and logging threads. A process that the system cannot
        // end, as one that waits for a dead network drive, must not hold the build.
        final var handle = process.toHandle();
        handle.onExit().completeOnTimeout(handle, END.toMillis(), TimeUnit.MILLISECONDS).join();
        if (handle.isAlive()) {
            log.log(CompileLog.Level.WARN, "[plugin] [EMBEDDED] Compiler process " + pid() + " was killed and still runs", null);
        }
    }

    private List<String> result(final Done done) {
        if (done.failed()) {
            failed = true;
        }
        final Thrown thrown = done.thrown();
        if (thrown != null) {
            throw new CompilerProcessException(thrown.description(),
                thrown.trace().isEmpty() ? null : new CompilerProcessException(thrown.trace(), null));
        }
        return done.failures();
    }

    @Override
    public void trim() {
        send(new Trim());
    }

    @Override
    public boolean isUsable() {
        return !failed && reason == null && process.isAlive();
    }

    @Override
    public void close() {
        // nothing in it is worth waiting for, and its files are deleted once it has ended
        end("it is kept no more");
    }

    /**
     * @return how many compiles the process has had
     */
    long compiles() {
        return compiles.get();
    }

    Path directory() {
        return directory;
    }

    long pid() {
        return process.pid();
    }

    private static Thread daemonThread(final Runnable run, final String name) {
        return Thread.ofPlatform().name(name).daemon().unstarted(run);
    }

    private void send(final Request request) {
        try {
            writer.execute(() -> write(request));
        } catch (final RejectedExecutionException _) {
            // the process has ended, which each compile is told
            log.debug("[plugin] [EMBEDDED] Compiler process {} has ended, and does not get {}", pid(), request);
        }
    }

    private void write(final Request request) {
        try {
            out.writeObject(request);
            // or the stream would hold every request until the process ends
            out.reset();
            out.flush();
        } catch (final ObjectStreamException | RuntimeException | Error e) {
            end("a request to it could not be written: " + e, e);
        } catch (final IOException e) {
            // it has ended, or reads no more; its end says why
            log.debug("[plugin] [EMBEDDED] Cannot write to compiler process {}", pid(), e);
            process.toHandle().destroyForcibly();
        }
    }

    private void readPrinted() {
        try (var lines = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            final var line = new StringBuilder();
            for (int c; (c = lines.read()) != -1;) {
                if (c == '\n') {
                    printedLine(line.toString().stripTrailing());
                    line.setLength(0);
                } else if (line.length() < STDERR_LINE_LIMIT) {
                    line.append((char) c);
                }
            }
            if (!line.isEmpty()) {
                printedLine(line.toString());
            }
        } catch (final Throwable e) {
            // nothing else reads it, and the process stops once the pipe is full
            end("what it prints cannot be read: " + e, e);
        }
    }

    private void printedLine(final String line) {
        synchronized (lastLines) {
            if (!started || !answers.isEmpty()) {
                lastLines.add(line);
                if (lastLines.size() > LAST_LINES) {
                    lastLines.remove();
                }
            }
        }
        log.info("[plugin] [EMBEDDED] Compiler process {}: {}", pid(), line);
    }

    private void readAnswers() {
        try (var in = new ObjectInputStream(new BufferedInputStream(process.getInputStream()))) {
            started = true;
            ready.countDown();
            while (true) {
                final var answer = (Answer) in.readObject();
                final var compile = answers.get(answer.id());
                if (compile != null) {
                    // Apply backpressure while the consumer is live. A failed callback may abandon this queue.
                    while (!compile.offer(answer, 100, TimeUnit.MILLISECONDS)) {
                        if (!process.isAlive() || !answers.containsKey(answer.id())) {
                            break;
                        }
                    }
                }
            }
        } catch (final EOFException _) {
            // it has ended, or will not answer again
            process.toHandle().destroyForcibly();
        } catch (final Throwable e) {
            // an Error too, as each compile waits for this thread
            end("what it wrote is no answer: " + e, e);
        }
        final int exit = process.onExit().join().exitValue();
        ended = (reason == null ? " ended with exit value " + exit + (exit == KILLED ? KILLED_HINT : "") : " was ended: " + reason) + lastPrinted();
        ready.countDown();
        answers.keySet().forEach(this::tellEnded);
        writer.shutdownNow();
        cleanup.run();
    }

    private void end(final String why, final Throwable cause) {
        end(why);
        log.debug("[plugin] [EMBEDDED] Ended compiler process {}", pid(), cause);
    }

    // by its handle: destroying the Process closes its streams, and what it printed last would be lost
    private synchronized void end(final String why) {
        if (reason == null) {
            reason = why;
            if (process.toHandle().destroyForcibly()) {
                try {
                    log.info("[plugin] [EMBEDDED] Ending compiler process {}: {}", pid(), why);
                } catch (final RuntimeException ignored) {
                    // A broken logger must not prevent exit notification or mask a task's original failure.
                }
            }
        }
    }

    private String lastPrinted() {
        try {
            // at the end of its output, so at once
            printed.join(END);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (lastLines) {
            return lastLines.isEmpty() ? "" : ", having printed last:\n    " + String.join("\n    ", lastLines);
        }
    }

    private void tellEnded(final long id) {
        final var compile = answers.get(id);
        if (compile != null) {
            final var done = new Done(id, List.of(), new Thrown("The compiler process " + pid() + ended, ""), true);
            if (!compile.offer(done)) {
                compile.clear();
                compile.offer(done);
            }
        }
    }
}
