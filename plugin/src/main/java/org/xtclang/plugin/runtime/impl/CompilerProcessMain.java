package org.xtclang.plugin.runtime.impl;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.xtclang.plugin.runtime.CompileLog;
import org.xtclang.plugin.runtime.CompileMessage.Answer;
import org.xtclang.plugin.runtime.CompileMessage.Cancel;
import org.xtclang.plugin.runtime.CompileMessage.Compile;
import org.xtclang.plugin.runtime.CompileMessage.Done;
import org.xtclang.plugin.runtime.CompileMessage.Line;
import org.xtclang.plugin.runtime.CompileMessage.Request;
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
    private static final CompileLog LOG = (_, message, _) -> System.err.println(message);

    private final IsolatedEmbeddedCompiler compiler;
    private final Map<Long, Thread> compiles = new ConcurrentHashMap<>();
    private final ObjectOutputStream out;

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
            System.setOut(System.err);
            final Path directory = Path.of(args[0]);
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
            e.printStackTrace();
        }
        // whatever still compiles, nobody waits for
        Runtime.getRuntime().halt(exit);
    }

    private void serve(final ObjectInputStream in) throws IOException, ClassNotFoundException {
        while (true) {
            switch ((Request) in.readObject()) {
                case Compile compile -> {
                    final var thread = new Thread(() -> compile(compile), "xtc-compile-" + compile.id());
                    compiles.put(compile.id(), thread);
                    thread.start();
                }
                case Cancel cancel -> {
                    // none if the compile is done
                    final Thread thread = compiles.get(cancel.id());
                    if (thread != null) {
                        thread.interrupt();
                    }
                }
                case Trim trim -> {
                    compiler.trim(trim.maxCores(), LOG);
                    // most of the heap is garbage now, which an idle JVM neither collects nor gives back to the system
                    System.gc();
                }
            }
        }
    }

    private void compile(final Compile compile) {
        final CompileLog log = (level, message, thrown) -> send(new Line(compile.id(), level,
            thrown == null ? message : message + System.lineSeparator() + trace(thrown)));
        List<String> failures = List.of();
        Thrown thrown = null;
        try {
            failures = List.copyOf(compiler.compile(compile.request(), log));
        } catch (final RuntimeException | Error e) {
            thrown = new Thrown(e.toString(), trace(e));
        }
        compiles.remove(compile.id());
        send(new Done(compile.id(), failures, thrown, compiler.hasFailed()));
    }

    private synchronized void send(final Answer answer) {
        try {
            out.writeObject(answer);
            // or the stream would hold every answer until the process ends
            out.reset();
            out.flush();
        } catch (final IOException | RuntimeException | Error e) {
            // a compile without its answer would wait forever; the end of the process ends each
            e.printStackTrace();
            Runtime.getRuntime().halt(1);
        }
    }

    private static String trace(final Throwable thrown) {
        final var trace = new StringWriter();
        thrown.printStackTrace(new PrintWriter(trace));
        return trace.toString();
    }
}
