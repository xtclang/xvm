package org.xtclang.plugin.runtime;

import java.util.List;

import org.gradle.api.logging.Logger;

/**
 * The compiler of a compile-only runtime of EMBEDDED compiles. The plugin's class loader has this interface, which the
 * runtime's {@link PluginRuntimeClassLoader} shares, and that loader has the class that implements it, with a javatools
 * of its own; so the plugin calls it as any other object, and only making it takes reflection.
 */
public interface EmbeddedCompiler extends AutoCloseable {
    /**
     * Compiles a compile task's modules as one module set, and writes the modules' files once the call is done.
     *
     * @param request the compile
     * @param options what the compile takes from its task besides the request
     * @param logger  the logger of the task, which gets each module's diagnostics
     * @return for each module that did not compile, its name and why; empty if all compiled
     */
    List<String> compile(DirectCompileRequest request, EmbeddedCompileOptions options, Logger logger);

    /**
     * Drops what the compiler loaded, once its compiles in progress, if any, are done.
     */
    @Override
    void close();
}
