package org.xtclang.plugin.launchers;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.gradle.api.logging.Logger;

import org.xtclang.plugin.XtcRunModule;
import org.xtclang.plugin.tasks.XtcCompileTask;
import org.xtclang.plugin.tasks.XtcLauncherTask;
import org.xtclang.plugin.tasks.XtcRunTask;
import org.xtclang.plugin.tasks.XtcTestTask;

import static org.xtclang.plugin.XtcPluginUtils.failure;

/**
 * Base class for forked (out-of-process) execution strategies.
 * Handles common logic for building ProcessBuilder and executing forked JVM processes.
 */
public abstract class ForkedStrategy implements ExecutionStrategy {

    private static final int EXIT_CODE_ERROR = 1;
    private static final int STD_BUFFER_SIZE = 8192;
    private static final long DESTROY_WAIT_SECONDS = 5;

    /** Which of the process's streams the strategy copies itself, as Gradle's own are not the daemon's file descriptors. */
    protected record StreamPlan(boolean copyStdin, boolean copyStdout, boolean copyStderr) {}

    protected final ExecutionMode mode;
    protected final Logger logger;
    protected final String javaExecutable;

    protected ForkedStrategy(final ExecutionMode mode, final Logger logger, final String javaExecutable) {
        this.mode = mode;
        this.logger = logger;
        this.javaExecutable = javaExecutable;
    }

    @Override
    public ExecutionMode getMode() {
        return this.mode;
    }

    @Override
    public int execute(final XtcCompileTask task) {
        logger.info("[plugin] execute(XtcCompileTask): {}", getDesc());

        try {
            // Use relative paths for forked mode to preserve build caching
            final var programArgs = new ForkedCommandLineBuilder().buildCompilerArgs(task);
            final ProcessBuilder pb = buildProcess(task, programArgs);
            final StreamPlan streamPlan = configureIO(pb, task);

            final Process process = pb.start();

            // Copy streams if needed (when inheritIO doesn't work due to Gradle redirects)
            // We need to wait for stream copying threads to finish.
            // NOTE: The javaexec task does this automatically, but it is hard to configure it as detachable,
            //   and the ProcessBuilder solution is not Java centric, and is more extensible.
            final var streamThreads = copyProcessStreams(process, streamPlan);
            process.getOutputStream().close(); // no input
            final int exitCode = waitForProcess(process);
            for (final var thread : streamThreads) {
                thread.join();
            }

            return exitCode;

        } catch (final IOException e) {
            throw failure(e, "[plugin] Failed to start compiler process");
        } catch (final InterruptedException e) {
            logger.error("[plugin] ERROR: Compiler process was interrupted", e);
            Thread.currentThread().interrupt();
            return EXIT_CODE_ERROR;
        }
    }

    @Override
    public int execute(final XtcRunTask task, final XtcRunModule runConfig) {
        logger.info("[plugin] execute(XtcRunTask): {} (runConfig: {})", getDesc(), runConfig);

        try {
            final var programArgs = new ForkedCommandLineBuilder().buildRunnerArgs(task, runConfig);
            final var pb = buildProcess(task, programArgs);
            final StreamPlan streamPlan = configureIO(pb, task);
            final Process process = pb.start();
            // Copy streams if needed (when inheritIO doesn't work due to Gradle redirects)
            final List<Thread> streamThreads = copyProcessStreams(process, streamPlan);
            final int exitCode = streamPlan.copyStdin() ? waitWithInput(process) : waitForProcess(process);
            for (final Thread thread : streamThreads) {
                thread.join();
            }
            return exitCode;
        } catch (final IOException e) {
            logger.error("[plugin] Failed to start runner process", e);
            return -1;
        } catch (final InterruptedException e) {
            logger.error("[plugin] Runner process was interrupted", e);
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    @Override
    public int execute(final XtcTestTask task, final XtcRunModule runConfig) {
        logger.info("[plugin] execute(XtcTestTask): {} (runConfig: {})", getDesc(), runConfig);

        try {
            final var programArgs = new ForkedCommandLineBuilder().buildTestRunnerArgs(task, runConfig);
            final var pb = buildProcess(task, programArgs);
            final StreamPlan streamPlan = configureIO(pb, task);
            final Process process = pb.start();
            // Copy streams if needed (when inheritIO doesn't work due to Gradle redirects)
            final List<Thread> streamThreads = copyProcessStreams(process, streamPlan);
            process.getOutputStream().close(); // no input
            final int exitCode = waitForProcess(process);
            for (final Thread thread : streamThreads) {
                thread.join();
            }
            return exitCode;
        } catch (final IOException e) {
            logger.error("[plugin] Failed to start test runner process", e);
            return -1;
        } catch (final InterruptedException e) {
            logger.error("[plugin] Test runner process was interrupted", e);
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    private ProcessBuilder buildProcess(final XtcLauncherTask<?> task, final String[] programArgs) {
        logger.info("[plugin] [{}] *** launching; javaExecutable from toolchain: {}", mode, javaExecutable);
        final var projectDir = task.getProjectDirectory().get().getAsFile();
        final var runtime = task.resolveLauncherRuntime();
        final var command = new ArrayList<String>();
        command.add(javaExecutable);
        command.addAll(task.getAllJvmArgs().get());
        command.add("-cp");
        command.add(runtime.asClasspathArgument());
        command.add(task.getJavaLauncherClassName());
        command.addAll(Arrays.asList(programArgs));
        final var pb = new ProcessBuilder(command).directory(projectDir);
        logger.info("[plugin] [{}] Using launcher runtime '{}' with {} entries", mode, runtime.source(), runtime.classpath().size());
        if (task.hasVerboseLogging()) {
            logForkedCommand(task, command);
        }
        return pb;
    }

    private void logForkedCommand(final XtcLauncherTask<?> task, final List<String> command) {
        final var message = new StringBuilder();
        message.append("[plugin] Forked process command:\n");
        message.append("[plugin]   task      : ").append(task.getPath()).append('\n');
        message.append("[plugin]   work dir  : ").append(task.getProjectDirectory().get().getAsFile().getAbsolutePath()).append('\n');
        message.append("[plugin]   command   :\n");
        appendWrapped(message, String.join(" ", command), 100);
        logger.lifecycle(message.toString().stripTrailing());
    }

    private void appendWrapped(final StringBuilder message, final String text, final int maxWidth) {
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + maxWidth, text.length());
            if (end < text.length()) {
                final int breakAt = text.lastIndexOf(' ', end);
                if (breakAt > start) {
                    end = breakAt;
                }
            }
            message.append("[plugin]     ").append(text, start, end).append('\n');
            start = end;
            while (start < text.length() && text.charAt(start) == ' ') {
                start++;
            }
        }
    }

    /**
     * Configure I/O for the forked process (inheritIO vs redirect to files).
     * Subclasses override this to implement attached vs detached behavior.
     *
     * @return true if streams should be manually copied (for ATTACHED mode), false otherwise
     */
    protected abstract StreamPlan configureIO(ProcessBuilder pb, XtcLauncherTask<?> task) throws IOException;

    /**
     * Copies process stdout/stderr to System.out/err in background threads.
     * This is necessary when Gradle has redirected file descriptors and inheritIO() doesn't work.
     * Uses byte-buffer based copying (like Gradle's implementation) for better performance and
     * to capture all output including partial lines.
     *
     * @param process the process whose streams to copy
     * @return list of threads copying the streams
     */
    protected List<Thread> copyProcessStreams(final Process process, final StreamPlan streamPlan) {
        record StreamCopy(InputStream input, OutputStream output, String name) {}

        final var streams = new ArrayList<StreamCopy>(2);
        if (streamPlan.copyStdout()) {
            streams.add(new StreamCopy(process.getInputStream(), System.out, "stdout"));
        }
        if (streamPlan.copyStderr()) {
            streams.add(new StreamCopy(process.getErrorStream(), System.err, "stderr"));
        }

        final var threads = new ArrayList<Thread>(streams.size());
        for (final var stream : streams) {
            final var thread = new Thread(() -> {
                try {
                    final byte[] buffer = new byte[STD_BUFFER_SIZE]; // 8KB buffer like Gradle
                    int bytesRead;
                    while ((bytesRead = stream.input.read(buffer)) != -1) {
                        stream.output.write(buffer, 0, bytesRead);
                        stream.output.flush();
                    }
                } catch (final IOException e) {
                    logger.warn("[plugin] Error copying {}: {}", stream.name, e.getMessage());
                } finally {
                    try {
                        stream.input.close();
                    } catch (final IOException e) {
                        logger.warn("[plugin] copyProcessString; problem closing {}: {} (ignored)", stream.name, e.getMessage());
                    }
                }
            }, stream.name);
            thread.start();
            threads.add(thread);
        }
        return threads;
    }

    /**
     * Waits for the process as {@link #waitForProcess} does, and gives it the build's input meanwhile. The copying stops
     * with the process, so that what Gradle has not passed on yet is left for the next program. What is piped into Gradle
     * may all reach the first one, and programs that run at the same time share the input in no certain way.
     */
    private int waitWithInput(final Process process) throws InterruptedException {
        final var thread = new Thread(() -> {
            // closed at the end of the input, which the program then sees too
            try (var input = process.getOutputStream()) {
                final byte[] buffer = new byte[STD_BUFFER_SIZE];
                int bytesRead;
                while ((bytesRead = System.in.read(buffer)) != -1) {
                    input.write(buffer, 0, bytesRead);
                    input.flush();
                }
            } catch (final IOException | RuntimeException e) {
                // the program has ended, or the interrupt below, which Gradle's input throws as an unchecked exception
                logger.debug("[plugin] Stopped copying stdin: {}", e.getMessage());
            }
        }, "stdin");
        // a read of an input that cannot be interrupted must not keep the JVM alive
        thread.setDaemon(true);
        thread.start();
        try {
            return waitForProcess(process);
        } finally {
            thread.interrupt();
        }
    }

    /**
     * Wait for process completion and return exit code.
     * Subclasses override for detached processes that don't wait.
     */
    protected int waitForProcess(final Process process) throws InterruptedException {
        try {
            return process.waitFor();
        } catch (final InterruptedException e) {
            // A canceled build interrupts its task, and the program must not outlive it
            logger.lifecycle("[plugin] The build was canceled; stopping process {}", process.pid());
            destroy(process);
            throw e;
        }
    }

    /**
     * Ends a process and its descendants, forcibly if they have not ended after a few seconds.
     */
    protected static void destroy(final Process process) {
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
        try {
            if (!process.waitFor(DESTROY_WAIT_SECONDS, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        } catch (final InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Get the log message describing this strategy.
     * TODO: Move the descriptions to ExecutionMode, along with its name
     */
    protected abstract String getDesc();

    protected static File configuredRedirectFile(final XtcLauncherTask<?> task, final boolean isStdout) {
        final String configuredPath = org.xtclang.plugin.XtcPluginUtils.expandTimestampPlaceholder(
            isStdout ? task.getStdoutPath().get() : task.getStderrPath().get()
        );
        final var file = new File(configuredPath);
        return file.isAbsolute() ? file : new File(task.getProjectDirectory().get().getAsFile(), configuredPath);
    }

    protected void ensureParentDirectoryExists(final File file) {
        final File parentDir = file.getParentFile();
        if (parentDir != null && !parentDir.exists() && !parentDir.mkdirs()) {
            throw failure("failed to create directory for redirected output: {}", parentDir.getAbsolutePath());
        }
    }
}
