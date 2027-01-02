package org.xtclang.plugin.runtime.impl;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.xvm.api.ModuleCompiler;
import org.xvm.api.ModuleSet;
import org.xvm.api.ModuleSetBuild;

import org.xtclang.plugin.runtime.CompileLog;
import org.xtclang.plugin.runtime.CompileLog.Level;
import org.xtclang.plugin.runtime.CompileMessage.Answer;
import org.xtclang.plugin.runtime.CompileMessage.Cancel;
import org.xtclang.plugin.runtime.CompileMessage.Check;
import org.xtclang.plugin.runtime.CompileMessage.Compile;
import org.xtclang.plugin.runtime.CompileMessage.Done;
import org.xtclang.plugin.runtime.CompileMessage.Line;
import org.xtclang.plugin.runtime.CompileMessage.Request;
import org.xtclang.plugin.runtime.CompileMessage.Running;
import org.xtclang.plugin.runtime.CompileMessage.Thrown;
import org.xtclang.plugin.runtime.CompileMessage.Trim;
import org.xtclang.plugin.runtime.DaemonHeap;
import org.xtclang.plugin.runtime.PrivateCopies;

/**
 * The compiler process that {@link org.xtclang.plugin.runtime.CompilerProcess} starts: compiles what it reads from its
 * standard input, each compile on a thread of its own, and answers on its standard output. It ends when its input does:
 * the Gradle daemon ended, however it did. Its class path is the plugin and javatools, without Gradle.
 */
public final class CompilerProcessMain {
    // for what is no compile's: the daemon logs what this prints
    private static final PrintStream ERR = System.err;
    private static final CompileLog LOG = (_, message, _) -> ERR.println(message);

    private final IsolatedEmbeddedCompiler compiler;
    private final Map<Long, Thread> compiles = new ConcurrentHashMap<>();
    private final ObjectOutputStream out;
    private final AtomicBoolean collecting = new AtomicBoolean();

    private CompilerProcessMain(final PrivateCopies copies, final ObjectOutputStream out) {
        this.compiler = new IsolatedEmbeddedCompiler(DaemonHeap.maximum(), copies);
        this.out = out;
    }

    /**
     * @param args the directory of the process's private copies, which has its javatools, and gets its core modules
     */
    public static void main(final String[] args) {
        int exit = 1;
        try {
            final var out = new ObjectOutputStream(new BufferedOutputStream(new FileOutputStream(FileDescriptor.out)));
            // what the compiler prints must not come between the answers
            System.setOut(CompilePrints.stream(Level.LIFECYCLE, ERR));
            System.setErr(CompilePrints.stream(Level.STDERR, ERR));
            final var directory = Path.of(args[0]);
            // Exercise the file access used by the bridge before accepting work. A Gradle-instrumented class
            // can reference daemon-only interceptors that are absent from this process.
            if (!directory.toFile().isDirectory()) {
                throw new IOException("Missing compiler process directory " + directory);
            }
            ModuleCompiler.class.getMethod("compileModuleSet", ModuleSet.class, ModuleSet.Planner.class);
            ModuleSetBuild.class.getMethod("write", File.class, ModuleSetBuild.Naming.class);
            final var compiler = new CompilerProcessMain(new PrivateCopies(directory), out);
            // the start of the answers, which tells the daemon that this can take a compile
            out.flush();
            try (var in = new ObjectInputStream(new BufferedInputStream(System.in))) {
                compiler.serve(in);
            } catch (final EOFException _) {
                // the end of the input: the daemon, which deletes the copies otherwise, may be gone
                exit = 0;
                PrivateCopies.delete(directory, LOG);
            }
        } catch (final Throwable e) {
            e.printStackTrace(ERR);
        }
        // whatever still compiles, nobody waits for
        Runtime.getRuntime().halt(exit);
    }

    private void serve(final ObjectInputStream in) throws IOException, ClassNotFoundException {
        while (true) {
            switch ((Request) in.readObject()) {
                case Compile compile -> {
                    final var thread = new Thread(() -> compile(compile), "xtc-compile-" + compile.id());
                    thread.setUncaughtExceptionHandler((_, e) -> {
                        // which the daemon quotes
                        e.printStackTrace(ERR);
                        Runtime.getRuntime().halt(1);
                    });
                    compiles.put(compile.id(), thread);
                    thread.start();
                }
                case Check check -> {
                    if (compiles.containsKey(check.id())) {
                        send(new Running(check.id()));
                    } else {
                        // A completed request already has its Done on the wire. An orphaned one must fail.
                        send(new Done(check.id(), List.of(), new Thrown("Compiler lost the request", ""), true));
                    }
                }
                case Cancel cancel -> {
                    // none if the compile is done
                    final Thread thread = compiles.get(cancel.id());
                    if (thread != null) {
                        thread.interrupt();
                    }
                }
                case Trim _ -> {
                    compiler.trim(LOG);
                    // most of the heap is garbage now, which an idle JVM neither collects nor gives back to the system
                    if (collecting.compareAndSet(false, true)) {
                        Thread.startVirtualThread(() -> {
                            try {
                                System.gc();
                            } finally {
                                collecting.set(false);
                            }
                        });
                    }
                }
            }
        }
    }

    private void compile(final Compile compile) {
        final CompileLog log = (level, message, thrown) -> send(new Line(compile.id(), level,
            thrown == null ? message : message + System.lineSeparator() + trace(thrown)));
        List<String> failures = List.of();
        Thrown thrown = null;
        try (var _ = CompilePrints.to(log)) {
            failures = List.copyOf(compiler.compile(compile.request(), log));
        } catch (final RuntimeException | Error e) {
            thrown = new Thrown(e.toString(), trace(e));
        }
        send(new Done(compile.id(), failures, thrown, compiler.hasFailed()));
        compiles.remove(compile.id());
    }

    private synchronized void send(final Answer answer) {
        try {
            out.writeObject(answer);
            // or the stream would hold every answer until the process ends
            out.reset();
            out.flush();
        } catch (final IOException | RuntimeException | Error e) {
            // a compile without its answer would wait forever; the end of the process ends each
            e.printStackTrace(ERR);
            Runtime.getRuntime().halt(1);
        }
    }

    private static String trace(final Throwable thrown) {
        final var trace = new StringWriter();
        thrown.printStackTrace(new PrintWriter(trace));
        return trace.toString();
    }
}
