package org.xvm.api;

import java.io.File;
import java.io.PrintWriter;

import org.xvm.api.EmbeddingSupport.ConsoleInput;
import org.xvm.api.EmbeddingSupport.Control;
import org.xvm.api.EmbeddingSupport.EntryPoint;

import org.xvm.asm.ErrorListener;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.runtime.Debugger;

/**
 * The engine that runs modules on the JIT, whose runs {@link JitControl} manages. JIT runs
 * register no consoles, and the JIT has no thread pool of its own.
 */
final class JitEngine
        implements Engine {
    /**
     * Create and start the JIT runtime.
     *
     * @param repository  the core repository to load the runtime's modules from
     */
    JitEngine(ModuleRepository repository) {
        connector = createConnector(repository);
    }

    /**
     * Create the connector of a new JIT runtime, which has no debugger.
     *
     * @param repository  the repository to load the runtime's modules and the program's from
     *
     * @return the connector
     */
    static Connector createConnector(ModuleRepository repository) {
        return JitControl.createConnector(repository);
    }

    @Override
    public Connector connector() {
        return connector;
    }

    @Override
    public Control run(ModuleStructure module, ModuleRepository repository, EntryPoint entry,
                       PrintWriter console, ConsoleInput consoleIn, File rootDir, Debugger debugger,
                       ErrorListener errs) {
        return JitControl.create(connector, module, repository, console, rootDir, errs);
    }

    @Override
    public int registeredConsoles() {
        return 0;
    }

    @Override
    public int runtimeThreads() {
        return 0;
    }

    private final Connector connector;
}
