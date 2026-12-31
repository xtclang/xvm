package org.xtclang.plugin.runtime;

import java.util.List;

import org.gradle.api.logging.Logger;

/**
 * The compiler of a runtime of EMBEDDED compiles, in the daemon or in a process of its own ({@link CompilerProcess}). In
 * the daemon, the plugin's class loader has this interface, which the runtime's {@link PluginRuntimeClassLoader} shares,
 * and that loader has the class that implements it, with a javatools of its own; so the plugin calls it as any other
 * object, and only making it takes reflection.
 */
public interface EmbeddedCompiler extends AutoCloseable {
    /**
     * Compiles a compile task's modules as one module set, and writes the modules' files once the call is done.
     *
     * @param request the compile
     * @param log     the log of the task, which gets each module's diagnostics
     * @return for each module that did not compile, its name and why; empty if all compiled
     */
    List<String> compile(EmbeddedCompileRequest request, CompileLog log);

    /**
     * Gradle-side entry point for callers passing a task logger.
     */
    default List<String> compile(final EmbeddedCompileRequest request, final Logger logger) {
        return compile(request, EmbeddedRuntimeBuildService.compileLog(logger));
    }

    /**
     * Drops what the compiler loaded. In the daemon, a compile in progress keeps what it uses until it is done. A compiler
     * process ends at once, and a compile in it fails, so {@link KeptCompilers} closes it only when none uses it.
     */
    @Override
    void close();
}
