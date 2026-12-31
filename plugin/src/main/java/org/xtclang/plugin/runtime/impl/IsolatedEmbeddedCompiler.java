package org.xtclang.plugin.runtime.impl;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;

import org.xvm.api.ModuleCompiler;
import org.xvm.api.ModuleSetBuild;

import org.xtclang.plugin.runtime.CompileLog;
import org.xtclang.plugin.runtime.EmbeddedCompileRequest;
import org.xtclang.plugin.runtime.EmbeddedCompiler;
import org.xtclang.plugin.runtime.PrivateCopies;

/**
 * The compiler of a runtime of EMBEDDED compiles, loaded inside a
 * {@link org.xtclang.plugin.runtime.PluginRuntimeClassLoader} of its own in the daemon, or in a compiler process
 * ({@link CompilerProcessMain}). Neither ever runs a program: a compile goes through
 * {@link ModuleCompiler#compileModuleSet}, which starts no interpreter, so it never sets the interpreter's JVM-wide state.
 * Runs and tests, which set it, run in JVMs of their own.
 */
public final class IsolatedEmbeddedCompiler implements EmbeddedCompiler {
    /**
     * For tests: what a compile does first on its thread, once it holds its lease, given its cancellation, which is
     * counted down when the task's thread is interrupted; so a test can hold a compile, and its member of the pool,
     * until it is cancelled or released, by latches alone.
     */
    static volatile Consumer<CountDownLatch> beforeCompile;

    private static final long POOL_HEAP = 1L << 30;

    // the module compilers that the compiles of this runtime share
    private final EmbeddedCompilers compilers;
    private final Semaphore slots;
    private final PrivateCopies copies;

    /**
     * Makes a compiler with no module compiler yet.
     *
     * @param maxHeap this JVM's configured maximum heap, in bytes, which sizes the pools ({@link #poolSize})
     * @param copies  the private copies, which the core modules are read from
     * @throws IllegalStateException if the javatools classes are not this loader's own
     */
    public IsolatedEmbeddedCompiler(final long maxHeap, final PrivateCopies copies) {
        // a parent that saw javatools would share its classes, and their JVM-wide state, with every other loader
        if (ModuleCompiler.class.getClassLoader() != IsolatedEmbeddedCompiler.class.getClassLoader()) {
            throw new IllegalStateException("The runtime does not load javatools itself: " +
                ModuleCompiler.class.getClassLoader());
        }
        this.compilers = new EmbeddedCompilers(poolSize(maxHeap));
        this.slots = new Semaphore(poolSize(maxHeap), true);
        this.copies = copies;
    }

    /**
     * The members of each core's pool ({@link EmbeddedCompilers}): two, which compile the XDK's libraries in about 15 s
     * instead of 19 s with one, at about 250 MB more peak heap; one in a JVM with less than 1 GiB of heap.
     * It is also the most compiles that run at a time, whatever their cores.
     *
     * @param maxHeap the JVM's maximum heap, in bytes
     * @return the pool size
     */
    static int poolSize(final long maxHeap) {
        return maxHeap < POOL_HEAP ? 1 : 2;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The files are named as the command line names them in an output directory ({@link ModuleSetBuild#write}). The
     * set compiles on a member of the pool for its core ({@link ModulePathSplit}), over the core's private copy, which
     * the compiles with that core share, and its other module path entries are the set's input, whose modules the member
     * keeps by content for its later compiles ({@link ModuleSetCompile}).
     *
     * <p>The compile runs on a thread of its own, so that an interrupt of the task's thread never reaches the compiler:
     * the task's thread turns it into a cancel, which the compiler sees through the call's planner. The compile's
     * diagnostics reach the task's logger when it is done. The task's thread makes the copy and leases the member, so
     * that a task whose thread is interrupted, as when the build is cancelled, while it waits for a member fails at
     * once and starts no compile. If it is interrupted while the compile runs, the compile is cancelled, writes no
     * files unless it had begun to, and is waited for, so that its lease is given back before the task fails; a thread
     * interrupted already fails at once, and starts no compile. In a compiler process, the thread that {@link
     * CompilerProcessMain} starts for a compile takes the place of the task's thread, and a cancel interrupts it.
     */
    @Override
    public List<String> compile(final EmbeddedCompileRequest request, final CompileLog logger) {
        if (Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("Interrupted before compiling: no compile was started");
        }
        try {
            slots.acquire();
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a module compiler: no compile was started", e);
        }
        try {
            return compileRequest(request, logger);
        } catch (final Error e) {
            // also one from copying the module path or making a compiler
            compilers.failed();
            throw e;
        } finally {
            slots.release();
        }
    }

    private List<String> compileRequest(final EmbeddedCompileRequest request, final CompileLog logger) {
        final long start = System.nanoTime();
        final ModulePathSplit split;
        try {
            split = new ModulePathSplitter(copies, logger, compilers).split(request.modulePath(), request.outputDir());
        } catch (final RuntimeException e) {
            // such as a damaged private copy that cannot be made again, which would fail each later compile too
            compilers.failed();
            throw e;
        }
        try (EmbeddedCompilers.Lease lease = compilers.lease(split)) {
            // before the compile starts, so that one that never ends has said what it compiles, and with what
            logger.info("[plugin] [EMBEDDED] Compiling {} module(s) to {}, after {} ms reading the module path and" +
                " waiting for a compiler, on one of {} module compiler(s)", request.sourceFiles().size(),
                request.outputDir(), (System.nanoTime() - start) / 1_000_000, compilers.moduleCompilers().size());
            logger.debug("[plugin] [EMBEDDED] {}, on {}", request, split);
            // the same one in two compiles is one that the second reuses, with what it has loaded
            logger.debug("[plugin] [EMBEDDED] Module compiler: {}", Objects.toIdentityString(lease.compiler()));
            // a lease that need not wait does not look at an interrupt
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            // counted down once, when the compile is cancelled
            final var cancelled = new CountDownLatch(1);
            final var modules = new ModuleSetCompile(request, split, lease, cancelled);
            final var compile = new FutureTask<List<String>>(() -> {
                final Consumer<CountDownLatch> hook = beforeCompile;
                if (hook != null) {
                    hook.accept(cancelled);
                }
                try {
                    return modules.compile();
                } catch (final RuntimeException | Error e) {
                    lease.failed();
                    throw e;
                }
            });
            final var thread = new Thread(compile, "xtc-embedded-compile");
            thread.start();
            try {
                return compile.get();
            } catch (final InterruptedException e) {
                cancelled.countDown();
                joinUninterruptibly(thread);
                Thread.currentThread().interrupt();
                logger.info("[plugin] [EMBEDDED] Interrupted: waited for the cancelled compile to end");
                if (compile.state() == Future.State.FAILED) {
                    e.addSuppressed(compile.exceptionNow());
                }
                throw new IllegalStateException("Interrupted while compiling: the compile was cancelled", e);
            } catch (final ExecutionException e) {
                switch (e.getCause()) {
                    case RuntimeException cause -> throw cause;
                    case Error cause -> throw cause;
                    default -> throw new IllegalStateException(e.getCause());
                }
            } finally {
                modules.replayLog(logger);
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a module compiler: no compile was started", e);
        }
    }

    /**
     * @return true if a compile threw or hit an internal error, so that no later build should use this
     */
    boolean hasFailed() {
        return compilers.hasFailed();
    }

    /**
     * Ends a build, for a compiler that is kept for later ones ({@link EmbeddedCompilers#trim}), and deletes the private
     * copies of the cores that it drops. No compile is in progress then.
     *
     * @param log hears of each copy that is deleted
     */
    void trim(final CompileLog log) {
        compilers.trim().forEach(core -> copies.remove(core, log));
    }

    @Override
    public void close() {
        compilers.close();
    }

    // waits for the compile, whose cancellation makes every module stop, so that its lease is given back after it
    private static void joinUninterruptibly(final Thread thread) {
        boolean interrupted = false;
        while (thread.isAlive()) {
            try {
                thread.join();
            } catch (final InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
