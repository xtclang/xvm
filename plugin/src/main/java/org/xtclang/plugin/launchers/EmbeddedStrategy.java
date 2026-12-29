package org.xtclang.plugin.launchers;

import static org.xtclang.plugin.XtcPluginUtils.failure;

import java.util.List;

import org.gradle.api.logging.Logger;
import org.gradle.api.provider.Provider;

import org.xtclang.plugin.XtcLauncherRuntime;
import org.xtclang.plugin.XtcRunModule;
import org.xtclang.plugin.runtime.DirectRuntimeBuildService;
import org.xtclang.plugin.runtime.EmbeddedCompileOptions;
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
    private final Provider<DirectRuntimeBuildService> directRuntimeService;
    private final XtcLauncherRuntime runtime;
    private final EmbeddedCompileOptions options;

    /**
     * @param runtime the task's javatools runtime, which the task has resolved, as resolving it reads its jars
     */
    public EmbeddedStrategy(final Logger logger, final Provider<DirectRuntimeBuildService> directRuntimeService,
            final XtcLauncherRuntime runtime, final EmbeddedCompileOptions options) {
        this.logger = logger;
        this.directRuntimeService = directRuntimeService;
        this.runtime = runtime;
        this.options = options;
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
        final List<String> failures = directRuntimeService.get().executeEmbeddedCompile(runtime,
            DirectStrategy.createCompileRequest(task), options, logger);
        if (!failures.isEmpty()) {
            throw failure("Compilation failed: {} module(s) did not compile:\n  {}", failures.size(),
                String.join("\n  ", failures));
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
}
