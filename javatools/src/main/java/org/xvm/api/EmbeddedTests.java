package org.xvm.api;

import java.time.Instant;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.xvm.api.EmbeddingSupport.Control;
import org.xvm.api.EmbeddingSupport.EntryPoint;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.LinkedRepository;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.compiler.BuildRepository;

import org.xvm.tool.TestRunner;

import static org.xvm.api.EmbeddingSupport.ERR_UNHANDLED_EXCEPTION;

import static org.xvm.asm.ErrorListener.at;

import static org.xvm.tool.TestRunner.XUNIT_MODULE;

/**
 * A run of a module's xunit tests, for {@link EmbeddingSupport#runTests}: xunit's engine as the main
 * program of a runtime of its own, started as {@code xtc test} starts it.
 *
 * @param whenStarted  when the tests were started
 * @param end          completes with the run's end, once its runtime has ended
 */
record EmbeddedTests(Instant whenStarted, CompletableFuture<End> end)
        implements Control {
    /**
     * The end of a run.
     *
     * @param result  the exit code, or null if the run failed to end with one
     * @param when    when the run ended
     */
    record End(Long result, Instant when) {
        /**
         * The end of a run that is still running.
         */
        static final End NONE = new End(null, null);
    }

    /**
     * Create the repository of the tests' runtime, which keeps its own copy of each module that it
     * loads, as the launcher's does, since a runtime changes the modules that it runs.
     *
     * @param module  the tests' module
     * @param input   the repository of the modules it needs
     * @param core    the XDK's modules
     * @param errs    the ErrorListener for a module that cannot be copied
     *
     * @return the repository to create the runtime's connector with
     */
    static ModuleRepository repository(ModuleStructure module, ModuleRepository input,
                                       ModuleRepository core, ErrorListener errs) {
        var copies = new BuildRepository();
        copies.storeModule(EmbeddingSupport.copyOf(module));

        // xunit's engine compiles a module against the read-only repositories of its runtime
        var libraries = new LinkedRepository(core) {
            @Override
            public boolean isReadOnly() {
                return true;
            }
        };
        return new LinkedRepository(true, errs, copies, input, libraries);
    }

    /**
     * Start the tests.
     *
     * @param connector   the connector of the tests' runtime, which this starts, and shuts down when
     *                    the tests end or cannot be started
     * @param module      the tests' module
     * @param injections  the injections of the run, by name; xunit's engine gets the module's name
     *                    and version with them
     * @param errs        the ErrorListener for a failure of the run after its start
     * @param ended       called once the runtime has ended, after which another may start
     *
     * @return the run
     */
    static EmbeddedTests start(Connector connector, ModuleStructure module,
                               Map<String, List<String>> injections, ErrorListener errs, Runnable ended) {
        Instant started = Instant.now();
        try {
            connector.loadModule(XUNIT_MODULE);
            connector.start(TestRunner.injections(module, injections));
            try (var _ = ConstantPool.withPool(connector.getConstantPool())) {
                connector.invoke0(connector.findMethods(EntryPoint.RUN.name()).iterator().next());
            }
        } catch (RuntimeException | AssertionError e) {
            connector.shutdown();
            throw e;
        }
        return new EmbeddedTests(started, CompletableFuture.supplyAsync(
                () -> awaitEnd(connector, module, errs, ended),
                Thread.ofPlatform().name("xtc-tests").daemon()::start));
    }

    private static End awaitEnd(Connector connector, ModuleStructure module, ErrorListener errs, Runnable ended) {
        Long result = null;
        try {
            result = (long) connector.join();
        } catch (InterruptedException | RuntimeException | AssertionError e) {
            errs.error(ERR_UNHANDLED_EXCEPTION, at(module), e.toString());
        } finally {
            connector.shutdown();
            ended.run();
        }
        return new End(result, Instant.now());
    }

    @Override
    public EntryPoint entryPoint() {
        return EntryPoint.RUN;
    }

    @Override
    public boolean running() {
        return !end.isDone();
    }

    @Override
    public void join() {
        end.join();
    }

    @Override
    public Instant whenStopped() {
        return end.getNow(End.NONE).when();
    }

    @Override
    public Long result() {
        return end.getNow(End.NONE).result();
    }

    @Override
    public void close() {
        join();
    }
}
