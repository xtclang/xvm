package org.xvm.api;

import java.io.File;
import java.io.PrintWriter;

import java.util.List;
import java.util.Map;

import org.xvm.api.EmbeddingSupport.ConsoleInput;
import org.xvm.api.EmbeddingSupport.Control;
import org.xvm.api.EmbeddingSupport.EntryPoint;

import org.xvm.asm.ErrorListener;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.runtime.Debugger;

/**
 * What runs modules for {@link EmbeddingSupport}: a runtime, started when the engine is made, that
 * starts each run and makes the run's {@link Control}.
 */
interface Engine {
    /**
     * @return the connector of the engine's runtime
     */
    Connector connector();

    /**
     * Start a run of a module on the engine's runtime.
     *
     * @param module      the module to run
     * @param repository  the repository to load the module's dependencies from
     * @param entry       the entry method to invoke and its arguments
     * @param console     (optional) the PrintWriter for the run's console
     * @param consoleIn   the input for the run's console, or {@link ConsoleInput#NONE}; used only
     *                    with a console
     * @param rootDir     (optional) the root directory for the run's file system
     * @param injections  the run's own "String" and {@code List<String>} injections, by name;
     *                    none for a run of the JIT, which refuses them before it gets here
     * @param debugger    (optional) the run's debugger; it is set before the run starts and
     *                    replaced by {@link Debugger#NONE} when the run ends or is closed
     * @param errs        the ErrorListener for the run's errors
     *
     * @return the run's Control, or null if the run did not start, in which case the reason is
     *         reported to "errs"
     */
    Control run(ModuleStructure module, ModuleRepository repository, EntryPoint entry,
                PrintWriter console, ConsoleInput consoleIn, File rootDir,
                Map<String, List<String>> injections, Debugger debugger, ErrorListener errs);

    /**
     * @return the number of external consoles that runs registered and that are still registered
     */
    int registeredConsoles();

    /**
     * @return the number of threads in the runtime's pool
     */
    int runtimeThreads();
}
