package org.xtclang.plugin.launchers;

import static org.xtclang.plugin.XtcPluginUtils.failure;

import java.util.List;

import org.gradle.api.logging.Logger;

import org.jetbrains.annotations.Nullable;

import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.XtcRunModule;
import org.xtclang.plugin.runtime.CompilerProcessOptions;
import org.xtclang.plugin.runtime.CompilerProcessStartException;
import org.xtclang.plugin.runtime.EmbeddedCompileRequest;
import org.xtclang.plugin.runtime.EmbeddedRuntimeBuildService;
import org.xtclang.plugin.tasks.XtcCompileTask;
import org.xtclang.plugin.tasks.XtcRunTask;
import org.xtclang.plugin.tasks.XtcTestTask;

/**
 * Embedded compile strategy: compiles a compile task's modules as one module set through the embedding API, in the daemon
 * or in a compiler process that later builds use too. Neither ever runs a program. Run and test tasks cannot use it: they
 * run in JVMs of their own.
 */
public class EmbeddedStrategy implements ExecutionStrategy {
    private final Logger logger;
    private final EmbeddedRuntimeBuildService service;
    private final XtcLauncherRuntime runtime;
    private final boolean enableAssertions;
    private final @Nullable CompilerProcessOptions process;
    private final @Nullable ExecutionStrategy forked;

    /**
     * Compiles in the daemon for the current build.
     */
    public EmbeddedStrategy(final Logger logger, final EmbeddedRuntimeBuildService service,
            final XtcLauncherRuntime runtime, final boolean enableAssertions) {
        this(logger, service, runtime, enableAssertions, null, null);
    }

    /**
     * @param runtime          the task's javatools runtime, which the task has resolved, as resolving it reads its jars
     * @param enableAssertions whether the compiler runs with assertions enabled, as the task's {@code enableAssertions}
     *                         gives a forked compile {@code -ea}; they check the compiler's work and do not change its
     *                         output (#825)
     * @param process          the JVM of the compiler process to compile in, which later builds use too; null to compile
     *                         in the daemon
     * @param forked           compiles instead if that process cannot be started
     */
    public EmbeddedStrategy(final Logger logger, final EmbeddedRuntimeBuildService service,
            final XtcLauncherRuntime runtime, final boolean enableAssertions,
            final @Nullable CompilerProcessOptions process, final @Nullable ExecutionStrategy forked) {
        this.logger = logger;
        this.service = service;
        this.runtime = runtime;
        this.enableAssertions = enableAssertions;
        this.process = process;
        this.forked = forked;
    }

    @Override
    public ExecutionMode getMode() {
        return ExecutionMode.EMBEDDED;
    }

    /**
     * @return 0; a compile in which a module did not compile fails, naming each such module and why
     */
    @Override
    public int execute(final XtcCompileTask task) {
        logger.info("[plugin] Compiling in {} through the embedding API", process == null ? "the daemon" : "a compiler process");
        final EmbeddedCompileRequest request = createCompileRequest(task);
        final List<String> failures;
        try {
            failures = process == null
                ? service.compile(runtime, request, enableAssertions, logger)
                : service.compileKept(runtime, request, enableAssertions, process, logger);
        } catch (final CompilerProcessStartException e) {
            if (forked == null) {
                throw e;
            }
            service.logFallback(e.getMessage(), logger);
            logger.info("[plugin] Compiling {} ATTACHED", task.getPath(), e);
            return forked.execute(task);
        }
        if (!failures.isEmpty()) {
            throw failure("Compilation failed:\n  {}", String.join("\n  ", failures));
        }
        return 0;
    }

    @Override
    public int execute(final XtcRunTask task, final XtcRunModule runConfig) {
        throw new UnsupportedOperationException("EMBEDDED mode is for compile tasks only");
    }

    @Override
    public int execute(final XtcTestTask task, final XtcRunModule runConfig) {
        throw new UnsupportedOperationException("EMBEDDED mode is for compile tasks only");
    }

    static EmbeddedCompileRequest createCompileRequest(final XtcCompileTask task) {
        final String rawVersion = task.getXtcVersion().getOrNull();
        final String semanticVersion = rawVersion == null || rawVersion.isBlank()
            ? null
            : XtcCompileTask.semanticVersion(rawVersion);
        return new EmbeddedCompileRequest(
            task.getOutputDirectoryInternal().getAsFile(),
            task.getResourceDirectoryInternal().getAsFile(),
            task.resolveFullModulePath(),
            List.copyOf(task.resolveXtcSourceFiles()),
            task.getDisableWarnings().get(),
            task.getStrict().get(),
            task.getQualifiedOutputName().get(),
            semanticVersion,
            task.getTimestamp().getOrNull(),
            task.getIncompletePublication()
        );
    }
}
