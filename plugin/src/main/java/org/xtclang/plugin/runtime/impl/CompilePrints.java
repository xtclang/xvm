package org.xtclang.plugin.runtime.impl;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;

import org.xtclang.plugin.runtime.CompileLog;
import org.xtclang.plugin.runtime.CompileLog.Level;

/**
 * What the compiler prints itself, as with {@code System.out.println}, in a compiler process: each line goes to the log
 * of the compile whose thread, or a thread that it started, prints it. What no compile prints goes where it went before.
 */
final class CompilePrints extends OutputStream {
    private static final InheritableThreadLocal<Compile> COMPILE = new InheritableThreadLocal<>();

    private final Level level;
    private final PrintStream others;

    private CompilePrints(final Level level, final PrintStream others) {
        this.level = level;
        this.others = others;
    }

    /**
     * @param level  the level of what a compile prints to it, which tells standard error from standard output
     * @param others gets what no compile prints
     * @return a stream for {@code System.out} or {@code System.err}
     */
    static PrintStream stream(final Level level, final PrintStream others) {
        return new PrintStream(new CompilePrints(level, others), true, StandardCharsets.UTF_8);
    }

    /**
     * Sends what this thread prints, and the threads that it starts from now on, to a compile's log.
     *
     * @return to be closed when the compile is done; it logs the last lines that did not end
     */
    static Compile to(final CompileLog log) {
        final var compile = new Compile(log);
        COMPILE.set(compile);
        return compile;
    }

    @Override
    public void write(final int b) {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(final byte[] bytes, final int from, final int count) {
        final Compile compile = COMPILE.get();
        if (compile == null) {
            others.write(bytes, from, count);
            others.flush();
        } else {
            compile.add(level, bytes, from, count);
        }
    }

    /**
     * What one compile prints, whose line of each stream ends apart from the other's.
     */
    static final class Compile implements AutoCloseable {
        private final CompileLog log;
        private final Map<Level, ByteArrayOutputStream> lines = new EnumMap<>(Level.class);

        private Compile(final CompileLog log) {
            this.log = log;
        }

        private synchronized void add(final Level level, final byte[] bytes, final int from, final int count) {
            final var line = lines.computeIfAbsent(level, _ -> new ByteArrayOutputStream());
            for (int i = from; i < from + count; i++) {
                if (bytes[i] == '\n') {
                    end(level, line);
                } else {
                    line.write(bytes[i]);
                }
            }
        }

        private void end(final Level level, final ByteArrayOutputStream line) {
            // the carriage return is part of the end of a line on Windows
            log.log(level, line.toString(StandardCharsets.UTF_8).replaceFirst("\r$", ""), null);
            line.reset();
        }

        @Override
        public synchronized void close() {
            COMPILE.remove();
            lines.forEach((level, line) -> {
                if (line.size() > 0) {
                    end(level, line);
                }
            });
        }
    }
}
