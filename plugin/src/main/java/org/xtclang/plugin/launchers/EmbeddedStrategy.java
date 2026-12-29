package org.xtclang.plugin.launchers;

import static org.xtclang.plugin.XtcPluginUtils.failure;

import java.util.List;

import org.gradle.api.logging.Logger;
import org.gradle.api.provider.Provider;

import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.XtcRunModule;
import org.xtclang.plugin.runtime.EmbeddedCompileRequest;
import org.xtclang.plugin.runtime.EmbeddedRuntimeBuildService;
import org.xtclang.plugin.tasks.XtcCompileTask;
import org.xtclang.plugin.tasks.XtcRunTask;
import org.xtclang.plugin.tasks.XtcTestTask;

/**
 * Embedded (in-daemon) compile strategy: compiles a compile task's modules as one module set through the embedding
 * API, in a compile-only runtime that never runs a program. Run and test tasks do not use it: they keep going through
 * the Runner.
 */
public class EmbeddedStrategy implements ExecutionStrategy {
    private final Logger logger;
    private final Provider<EmbeddedRuntimeBuildService> embeddedRuntimeService;
    private final XtcLauncherRuntime runtime;
    private final boolean enableAssertions;

    /**
     * @param runtime          the task's javatools runtime, which the task has resolved, as resolving it reads its jars
     * @param enableAssertions whether the compiler runs with assertions enabled, as the task's {@code enableAssertions}
     *                         gives a forked compile {@code -ea}; they check the compiler's work and do not change its
     *                         output (#825)
     */
    public EmbeddedStrategy(final Logger logger, final Provider<EmbeddedRuntimeBuildService> embeddedRuntimeService,
            final XtcLauncherRuntime runtime, final boolean enableAssertions) {
        this.logger = logger;
        this.embeddedRuntimeService = embeddedRuntimeService;
        this.runtime = runtime;
        this.enableAssertions = enableAssertions;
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
        logger.info("[plugin] Compiling in the daemon through the embedding API");
        final List<String> failures = embeddedRuntimeService.get().executeEmbeddedCompile(runtime,
            createCompileRequest(task), enableAssertions, logger);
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
            task.getTimestamp().getOrNull()
        );
    }
}
