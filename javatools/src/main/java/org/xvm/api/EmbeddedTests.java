package org.xvm.api;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

import java.time.Instant;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.xvm.api.EmbeddingSupport.EntryPoint;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.FileStructure;
import org.xvm.asm.LinkedRepository;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.Version;
import org.xvm.asm.VersionTree;

import org.xvm.compiler.BuildRepository;

import org.xvm.runtime.Debugger;

import static org.xvm.tool.TestRunner.XUNIT_MODULE;
import static org.xvm.tool.TestRunner.XUNIT_MODULE_ARG;
import static org.xvm.tool.TestRunner.XUNIT_MODULE_VERSION_ARG;

/**
 * A run of a module's xunit tests, for {@link EmbeddingSupport#runTests}: xunit's engine as the main
 * program of a runtime of its own, started as {@code xtc test} starts it. It has what that gives the
 * tests, and nothing is injected or withheld here.
 */
final class EmbeddedTests
        implements EmbeddingSupport.Control {
    /**
     * Start the tests.
     *
     * @param input       the repository of the tests' module and the modules it needs
     * @param core        the XDK's modules
     * @param module      the tests' module
     * @param injections  the injections of the run, by name
     * @param debugger    the run's debugger, or null
     * @param ended       called once the runtime has ended, after which another may start
     */
    EmbeddedTests(ModuleRepository input, ModuleRepository core, ModuleStructure module,
                  Map<String, List<String>> injections, Debugger debugger, Runnable ended) {
        var values  = new LinkedHashMap<>(injections);
        var version = module.getVersionString();
        values.put(XUNIT_MODULE_ARG, List.of(module.getName()));
        values.put(XUNIT_MODULE_VERSION_ARG, version == null ? List.of() : List.of(version));

        this.ended     = ended;
        this.connector = new InterpreterConnector(
                new LinkedRepository(copyOf(module), input, new ReadOnly(core)));
        try {
            connector.setDebugger(debugger == null ? Debugger.NONE : debugger);
            connector.loadModule(XUNIT_MODULE);
            connector.start(values);
            try (var _ = ConstantPool.withPool(connector.getConstantPool())) {
                connector.invoke0(connector.findMethods(EntryPoint.RUN.name()).iterator().next());
            }
        } catch (RuntimeException | AssertionError e) {
            connector.shutdown();
            throw e;
        }
        Thread.ofPlatform().name("xtc-tests").daemon().start(this::awaitEnd);
    }

    /**
     * @return a repository of the module as it is when read from its file: one that the compiler just
     *         made cannot run as it is, and the runtime changes the one that it runs
     */
    private static ModuleRepository copyOf(ModuleStructure module) {
        var bytes      = new ByteArrayOutputStream();
        var repository = new BuildRepository();
        try {
            module.getFileStructure().writeTo(bytes);
            repository.storeModule(new FileStructure(new ByteArrayInputStream(bytes.toByteArray())).getModule());
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to prepare module " + module.getName(), e);
        }
        return repository;
    }

    private void awaitEnd() {
        try {
            result = (long) connector.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            stopped = Instant.now();
            connector.shutdown();
            ended.run();
            done.complete(null);
        }
    }

    @Override
    public EntryPoint entryPoint() {
        return EntryPoint.RUN;
    }

    @Override
    public boolean running() {
        return !done.isDone();
    }

    @Override
    public void join() {
        done.join();
    }

    @Override
    public Instant whenStarted() {
        return started;
    }

    @Override
    public Instant whenStopped() {
        return stopped;
    }

    @Override
    public Long result() {
        return result;
    }

    @Override
    public void close() {
        join();
    }

    /**
     * The XDK's modules as the libraries they are: xunit's engine compiles a module against the
     * read-only repositories of its runtime.
     */
    private record ReadOnly(ModuleRepository modules)
            implements ModuleRepository {
        @Override
        public boolean isReadOnly() {
            return true;
        }

        @Override
        public Set<String> getModuleNames() {
            return modules.getModuleNames();
        }

        @Override
        public VersionTree<Boolean> getAvailableVersions(String name) {
            return modules.getAvailableVersions(name);
        }

        @Override
        public ModuleStructure loadModule(String name) {
            return modules.loadModule(name);
        }

        @Override
        public ModuleStructure loadModule(String name, Version version, boolean exact) {
            return modules.loadModule(name, version, exact);
        }

        @Override
        public void storeModule(ModuleStructure module) {
            throw new UnsupportedOperationException("The XDK's modules are read-only");
        }
    }

    private final InterpreterConnector    connector;
    private final Runnable                ended;
    private final Instant                 started = Instant.now();
    private final CompletableFuture<Void> done    = new CompletableFuture<>();

    private volatile Instant stopped;
    private volatile Long    result;
}
