package org.xvm.api;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;

import java.time.Instant;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

import java.util.function.Consumer;

import org.xvm.api.EmbeddingSupport.ConsoleInput;
import org.xvm.api.EmbeddingSupport.Control;
import org.xvm.api.EmbeddingSupport.EntryPoint;

import org.xvm.asm.ErrorListener;
import org.xvm.asm.FileStructure;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.asm.constants.ModuleConstant;

import org.xvm.runtime.Debugger;
import org.xvm.runtime.MainContainer;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;

import org.xvm.runtime.template.collections.xTuple.TupleHandle;

import org.xvm.runtime.template.text.xString;
import org.xvm.runtime.template.text.xString.StringHandle;

import org.xvm.runtime.template.xNullable;

import org.xvm.runtime.template.numbers.xInt64;

import org.xvm.runtime.template._native.io.xExternalConsole;
import org.xvm.runtime.template._native.mgmt.xCoreRepository;
import org.xvm.runtime.template._native.reflect.xRTModuleTemplate;

import static org.xvm.asm.ErrorListener.at;

import static org.xvm.api.EmbeddingSupport.ERR_ENTRY_METHOD;
import static org.xvm.api.EmbeddingSupport.ERR_UNHANDLED_EXCEPTION;
import static org.xvm.api.EmbeddingSupport.WARN_ARGUMENTS_IGNORED;

/**
 * Interpreter-backed management and monitoring for one runner task.
 */
class InterpreterControl
        implements EmbeddingSupport.Control {
    /**
     * Create and start the shared interpreter connector that hosts the runner module.
     */
    static Connector createConnector(ModuleRepository repository) {
        InterpreterConnector connector = new InterpreterConnector(repository);
        connector.setDebugger(Debugger.NONE);
        connector.loadModule("runner.xtclang.org");
        connector.start(null);
        return connector;
    }

    /**
     * Create and start a control for the specified module.
     *
     * @param entry       the entry method to invoke and its arguments
     * @param consoleIn   the console's input, or {@link EmbeddingSupport.ConsoleInput#NONE};
     *                    used only with a console
     * @param debugger    the run's debugger, or null; it is set before the task starts and
     *                    replaced by {@link Debugger#NONE} when the run ends or is closed
     * @param onClose     told of the control once its first {@link #close()} has released the
     *                    run, on the thread that closed it, before another close returns
     */
    static EmbeddingSupport.Control create(Connector connector, ModuleStructure module,
                                           ModuleRepository repository, EntryPoint entry,
                                           PrintWriter console, ConsoleInput consoleIn,
                                           File rootDir, Debugger debugger, ErrorListener errs,
                                           Consumer<Control> onClose) {
        if (!(connector instanceof InterpreterConnector interpreter)) {
            throw new IllegalArgumentException("An InterpreterConnector is required");
        }

        Instant started   = Instant.now();
        Long    consoleId = null;

        try {
            FileStructure   file = prepareModule(interpreter, module, repository);
            MainContainer   main = interpreter.getMainContainer();
            MethodStructure method;
            try {
                method = EmbeddingSupport.entryMethod(file.getModule(), entry);
            } catch (IllegalArgumentException e) {
                // the method is why the run does not start, as the command-line runner reports it;
                // its container was never the problem
                errs.error(ERR_ENTRY_METHOD, at(module), e.getMessage());
                return null;
            }
            if (!entry.args().isEmpty() && method.getParamCount() == 0) {
                // the arguments are dropped, with the command-line runner's warning
                errs.warn(WARN_ARGUMENTS_IGNORED, at(module), entry.name());
            }

            if (console != null) {
                consoleId = xExternalConsole.register(interpreter.getNativeContainer(), console,
                        consoleIn::readLine);
            }

            ObjectHandle hModule     = xRTModuleTemplate.makeHandle(main, file.getModule());
            ObjectHandle hRepository = xCoreRepository.INSTANCE.makeHandle(repository);
            ObjectHandle hConsoleId  = consoleId == null
                    ? xNullable.NULL
                    : xInt64.makeHandle(consoleId);
            ObjectHandle hRootDir    = rootDir == null
                    ? xNullable.NULL
                    : xString.makeHandle(rootDir.getAbsolutePath());
            ObjectHandle hMethod     = xString.makeHandle(entry.name());
            ObjectHandle hArgs       = EmbeddingSupport.passesArguments(method, entry)
                    ? xString.makeArrayHandle(entry.args().toArray(String[]::new))
                    : xNullable.NULL;

            ObjectHandle hTaskId = postRequest(
                    interpreter, "registerTask",
                    hModule, hRepository, hConsoleId, hRootDir, hMethod, hArgs).join();
            long taskId = ((JavaLong) hTaskId).getValue();

            CompletableFuture<Void> completion = new CompletableFuture<>();
            InterpreterControl      control    = new InterpreterControl(interpreter, module, entry,
                    rootDir, errs, taskId, consoleId, debugger, started, completion, onClose);
            if (debugger != null) {
                // the runner's own code is not the program; breakpoints are in place before the
                // program's first op
                debugger.setHost(main);
                interpreter.setDebugger(debugger);
            }

            postRequest(interpreter, "startTask", hTaskId).whenComplete((r, e) -> {
                if (e == null) {
                    TupleHandle tuple   = (TupleHandle) r;
                    long        result  = ((JavaLong) tuple.m_ahValue[0]).getValue();
                    String      failure = ((StringHandle) tuple.m_ahValue[1]).getStringValue();
                    control.finish(result, failure);
                } else {
                    control.finish(-1, e.toString());
                }
            }).whenComplete((r, e) -> {
                if (e == null) {
                    completion.complete(null);
                } else {
                    completion.completeExceptionally(e);
                }
            });
            return control;
        } catch (RuntimeException e) {
            unregisterConsole(interpreter, consoleId);
            throw e;
        }
    }

    private static FileStructure prepareModule(InterpreterConnector connector, ModuleStructure module,
                                               ModuleRepository repository) {
        FileStructure file;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            module.getFileStructure().writeTo(bytes);
            ModuleStructure moduleCopy = new FileStructure(
                    new ByteArrayInputStream(bytes.toByteArray()), true, false).getModule();
            file = connector.getNativeContainer().createFileStructure(moduleCopy);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to prepare module " + module.getName(), e);
        }

        ModuleConstant idMissing = file.linkModules(repository, true);
        if (idMissing != null) {
            throw new IllegalStateException("Unable to load module " + idMissing.getName());
        }
        return file;
    }

    private static CompletableFuture<ObjectHandle> postRequest(
            InterpreterConnector connector, String methodName, ObjectHandle... arguments) {
        return connector.getMainContainer().invokeAsync(methodName, arguments);
    }

    private InterpreterControl(InterpreterConnector connector, ModuleStructure module,
                               EntryPoint entry, File rootDir, ErrorListener errs, long taskId,
                               Long consoleId, Debugger debugger, Instant started,
                               CompletableFuture<Void> completion, Consumer<Control> onClose) {
        this.connector  = connector;
        this.module     = module;
        this.entry      = entry;
        this.rootDir    = rootDir;
        this.errs       = errs;
        this.taskId     = taskId;
        this.consoleId  = consoleId;
        this.debugger   = debugger;
        this.started    = started;
        this.completion = completion;
        this.onClose    = onClose;
    }

    /**
     * Replace this run's debugger, if it still is the runtime's, by {@link Debugger#NONE}, which
     * releases a program it holds stopped.
     */
    private void releaseDebugger() {
        if (debugger != null) {
            connector.replaceDebugger(debugger, Debugger.NONE);
        }
    }

    private void finish(long result, String failure) {
        try {
            if (failure.isEmpty()) {
                this.result = result;
            } else {
                this.result = null;
                REPORTING.set(this);
                try {
                    errs.error(ERR_UNHANDLED_EXCEPTION, at(module), failure);
                } finally {
                    REPORTING.remove();
                }
            }
        } finally {
            this.stopped = Instant.now();
            this.running = false;
            unregisterConsole(connector, consoleId);
            releaseDebugger();
        }
    }

    private static void unregisterConsole(InterpreterConnector connector, Long consoleId) {
        if (consoleId != null) {
            xExternalConsole.unregister(connector.getNativeContainer(), consoleId);
        }
    }

    @Override
    public EntryPoint entryPoint() {
        return entry;
    }

    @Override
    public boolean running() {
        return running;
    }

    @Override
    public void join() {
        completion.join();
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

    /**
     * @param connector  a runtime
     *
     * @return true if the current thread reports the end of a run on that runtime to the run's
     *         listener: the run is not complete until the report returns
     */
    static boolean reportingEndOf(Connector connector) {
        var run = REPORTING.get();
        return run != null && run.connector == connector;
    }

    @Override
    public void close() {
        if (REPORTING.get() == this) {
            throw new IllegalStateException("A run cannot be closed while it reports its own end");
        }
        if (!closed.compareAndSet(false, true)) {
            // another close stops and releases the run: return once it is done, not while the
            // run may still be going
            whenClosed.join();
            return;
        }

        try {
            if (debugger != null) {
                // a stopped program ends where it is, without running on until the runner kills it
                debugger.terminate();
            }
            releaseDebugger();
            if (running) {
                try {
                    postRequest(connector, "killTask", xInt64.makeHandle(taskId)).join();
                } catch (CompletionException e) {
                    // the run can end after the check above and before the runner gets the
                    // request, which then finds no task to stop
                    if (!"terminated".equals(taskStatus())) {
                        throw e;
                    }
                }
            }
            // wait for completion without rethrowing its failure so close() can release resources
            completion.exceptionally(_ -> null).join();

            if (rootDir == null) {
                postRequest(connector, "deleteTaskDirectory", xInt64.makeHandle(taskId),
                        xString.makeHandle(module.getSimpleName())).join();
            }
        } finally {
            try {
                onClose.accept(this);
            } finally {
                whenClosed.complete(null);
            }
        }
    }

    /**
     * @return the runner's status of the task: "running", "stopped" or "terminated" once the
     *         task has ended and is no longer registered
     */
    private String taskStatus() {
        return ((StringHandle) postRequest(connector, "taskStatus", xInt64.makeHandle(taskId))
                .join()).getStringValue();
    }

    /**
     * The run whose end the current thread reports to the run's listener, if any.
     */
    private static final ThreadLocal<InterpreterControl> REPORTING = new ThreadLocal<>();

    private final InterpreterConnector    connector;
    private final ModuleStructure         module;
    private final EntryPoint              entry;
    private final File                    rootDir;
    private final ErrorListener           errs;
    private final long                    taskId;
    private final Long                    consoleId;
    private final Debugger                debugger;
    private final Instant                 started;
    private final CompletableFuture<Void> completion;
    private final Consumer<Control>       onClose;
    private final AtomicBoolean           closed     = new AtomicBoolean();
    private final CompletableFuture<Void> whenClosed = new CompletableFuture<>();

    private volatile boolean running = true;
    private volatile Instant stopped;
    private volatile Long    result;
}
