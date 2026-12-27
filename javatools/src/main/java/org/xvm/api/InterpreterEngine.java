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

import org.xvm.runtime.template._native.io.xExternalConsole;

/**
 * The engine that runs modules on the interpreter: one interpreter runtime, which hosts the runner
 * module that starts each run.
 */
final class InterpreterEngine
        implements Engine {
    /**
     * Create and start the interpreter runtime and its runner module.
     *
     * @param repository  the core repository to load the runtime's modules from
     */
    InterpreterEngine(ModuleRepository repository) {
        connector = new InterpreterConnector(repository);
        connector.setDebugger(Debugger.NONE);
        connector.loadModule("runner.xtclang.org");
        connector.start(null);
    }

    /**
     * Create the connector of a new interpreter runtime, which is not started.
     *
     * @param repository  the repository to load the runtime's modules and the program's from
     * @param debugger    the runtime's debugger
     *
     * @return the connector
     */
    static Connector createConnector(ModuleRepository repository, Debugger debugger) {
        var connector = new InterpreterConnector(repository);
        connector.setDebugger(debugger);
        return connector;
    }

    @Override
    public Connector connector() {
        return connector;
    }

    @Override
    public Control run(ModuleStructure module, ModuleRepository repository, EntryPoint entry,
                       PrintWriter console, ConsoleInput consoleIn, File rootDir, Debugger debugger,
                       ErrorListener errs) {
        return InterpreterControl.create(connector, module, repository, entry, console, consoleIn,
                rootDir, debugger, errs);
    }

    @Override
    public int registeredConsoles() {
        return xExternalConsole.registeredCount(connector.getNativeContainer());
    }

    @Override
    public int runtimeThreads() {
        return connector.getNativeContainer().f_runtime.f_executorXVM.getPoolSize();
    }

    private final InterpreterConnector connector;
}
