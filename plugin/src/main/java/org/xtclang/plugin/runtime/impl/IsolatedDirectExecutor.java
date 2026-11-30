package org.xtclang.plugin.runtime.impl;

import org.gradle.api.logging.Logger;

import org.xvm.api.Connector;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ModuleRepository;
import org.xvm.runtime.template._native.temporal.xLocalClock;
import org.xvm.tool.Console;
import org.xvm.tool.Launcher;
import org.xvm.tool.Launcher.LauncherException;
import org.xvm.tool.LauncherOptions.RunnerOptions;
import org.xvm.tool.LauncherOptions.TestRunnerOptions;
import org.xvm.tool.Runner;
import org.xvm.tool.TestRunner;
import org.xvm.util.Severity;

import org.xtclang.plugin.runtime.DirectCompileRequest;
import org.xtclang.plugin.runtime.DirectRunRequest;
import org.xtclang.plugin.runtime.DirectTestRequest;

/**
 * These entry points are loaded inside {@link org.xtclang.plugin.runtime.PluginRuntimeClassLoader}.
 * That is why this class is allowed to use the real javatools APIs directly while the outer
 * Gradle task classes are not.
 */
public final class IsolatedDirectExecutor {
    private static final int DEFAULT_ERROR_LIMIT = 100;

    /**
     * Whether a run or test has started in this class loader. The first runtime that one boots starts the timer thread
     * that {@link #releaseLoader} stops; without a run, there is nothing to stop.
     */
    private static volatile boolean programsRan;

    private IsolatedDirectExecutor() {
    }

    /**
     * Returns the library modules that the compiles of one build share, for {@link #executeCompile}.
     *
     * @return the shared library modules
     */
    public static LibraryModules newLibraryModules() {
        return new LibraryModules();
    }

    /**
     * Compiles as the command line does, with {@code Launcher.launch}'s handling of failures, but against the library
     * modules that the earlier compiles of this build loaded. The compiles that share them run one at a time.
     *
     * @param request         the compile
     * @param logger          the logger of the task
     * @param libraries       what {@link #newLibraryModules()} returned
     * @return the exit code
     */
    public static int executeCompile(final DirectCompileRequest request, final Logger logger,
            final LibraryModules libraries) {
        final var err = new ErrorList(DEFAULT_ERROR_LIMIT);
        final var console = createConsole(logger);
        final var options = new IsolatedLauncherOptionsBuilder().buildCompilerOptions(request);
        synchronized (libraries) {
            final int fileReads = libraries.fileReads();
            final int reuses = libraries.reuses();
            final int exitCode = launch(new SharedLibraryCompiler(options, console, err, libraries), console);
            logger.info("[plugin] [DIRECT] Library module files: {} read, {} reused from earlier compiles of this build",
                libraries.fileReads() - fileReads, libraries.reuses() - reuses);
            return exitCode;
        }
    }

    // As Launcher.launch() runs a launcher
    private static int launch(final Launcher<?> launcher, final Console console) {
        try {
            return launcher.run();
        } catch (final LauncherException e) {
            if (e.isError()) {
                console.log(Severity.ERROR, e.getMessage());
            }
            return e.getExitCode();
        } catch (final Throwable e) {
            console.log(Severity.ERROR, e, "Unhandled exception");
            return 1;
        }
    }

    public static int executeRun(final DirectRunRequest request, final Logger logger) {
        final var err = new ErrorList(DEFAULT_ERROR_LIMIT);
        final var console = createConsole(logger);
        final var options = new IsolatedLauncherOptionsBuilder().buildRunnerOptions(request);
        programsRan = true;
        return new ReleasingRunner(options, console, err, logger).run();
    }

    public static int executeTest(final DirectTestRequest request, final Logger logger) {
        final var err = new ErrorList(DEFAULT_ERROR_LIMIT);
        final var console = createConsole(logger);
        final var options = new IsolatedLauncherOptionsBuilder().buildTestRunnerOptions(request);
        programsRan = true;
        return new ReleasingTestRunner(options, console, err, logger).run();
    }

    /**
     * Stops what the runs in this class loader share, once the last of them has ended: the thread of the timer that
     * every runtime in the loader schedules its alarms and wake-ups on ({@code xLocalClock.TIMER}). Each run's own
     * runtime is shut down when the run ends.
     */
    public static void releaseLoader() {
        if (programsRan) {
            xLocalClock.TIMER.cancel();
        }
    }

    /**
     * Shuts the runtime of a run down once the run has ended, so that its worker threads, and with them this class
     * loader, don't outlive it.
     *
     * @param connector  the run's connector; null if the run ended before it made one
     */
    private static void shutdown(final Connector connector, final Logger logger) {
        if (connector == null) {
            return;
        }
        try {
            connector.shutdown();
        } catch (final NoSuchMethodError e) {
            // a javatools from before Connector.shutdown(): its runtime stays until the daemon ends
            logger.info("[plugin] [DIRECT] This javatools can't shut a run's runtime down: {}", e.getMessage());
        }
    }

    /**
     * A runner that shuts its run's runtime down when the run ends.
     */
    private static final class ReleasingRunner extends Runner {
        private final Logger logger;
        private Connector connector;

        ReleasingRunner(final RunnerOptions options, final Console console, final ErrorList err, final Logger logger) {
            super(options, console, err);
            this.logger = logger;
        }

        @Override
        protected Connector createBaseConnector(final ModuleRepository repo, final boolean isJit) {
            connector = super.createBaseConnector(repo, isJit);
            return connector;
        }

        @Override
        protected int process() {
            try {
                return super.process();
            } finally {
                shutdown(connector, logger);
            }
        }
    }

    /**
     * A test runner that shuts its run's runtime down when the run ends.
     */
    private static final class ReleasingTestRunner extends TestRunner {
        private final Logger logger;
        private Connector connector;

        ReleasingTestRunner(final TestRunnerOptions options, final Console console, final ErrorList err,
                final Logger logger) {
            super(options, console, err);
            this.logger = logger;
        }

        @Override
        protected Connector createBaseConnector(final ModuleRepository repo, final boolean isJit) {
            connector = super.createBaseConnector(repo, isJit);
            return connector;
        }

        @Override
        protected int process() {
            try {
                return super.process();
            } finally {
                shutdown(connector, logger);
            }
        }
    }

    private static Console createConsole(final Logger logger) {
        return new Console() {
            @Override
            public String log(final Severity severity, final String template, final Object... params) {
                final String message = Console.formatTemplate(template, params);
                switch (severity) {
                    case ERROR, FATAL -> logger.error(message);
                    case WARNING -> logger.warn(message);
                    case INFO -> logger.lifecycle(message);
                    default -> logger.info(message);
                }
                return message;
            }
        };
    }
}
