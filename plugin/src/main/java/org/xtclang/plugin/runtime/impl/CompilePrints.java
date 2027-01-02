package org.xtclang.plugin.runtime.impl;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.xtclang.plugin.runtime.CompileLog;
import org.xtclang.plugin.runtime.CompileLog.Level;

/**
 * What the compiler prints itself, as with {@code System.out.println}, in a compiler process: each line goes to the log
 * of the compile whose thread, or a thread that it started, prints it. What no compile prints goes where it went before.
 */
final class CompilePrints extends OutputStream {
    private static final InheritableThreadLocal<Lines> COMPILE = new InheritableThreadLocal<>();

    private final PrintStream others;

    private CompilePrints(final PrintStream others) {
        this.others = others;
    }

    /**
     * @param others gets what no compile prints
     * @return a stream for {@code System.out} and {@code System.err}
     */
    static PrintStream stream(final PrintStream others) {
        return new PrintStream(new CompilePrints(others), true, StandardCharsets.UTF_8);
    }

    /**
     * Sends what this thread prints, and the threads that it starts from now on, to a compile's log.
     *
     * @return to be closed when the compile is done; it logs a last line that did not end
     */
    static Lines to(final CompileLog log) {
        final var lines = new Lines(log);
        COMPILE.set(lines);
        return lines;
    }

    @Override
    public void write(final int b) {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(final byte[] bytes, final int from, final int count) {
        final Lines lines = COMPILE.get();
        if (lines == null) {
            others.write(bytes, from, count);
            others.flush();
        } else {
            lines.add(bytes, from, count);
        }
    }

    /**
     * The lines that one compile prints.
     */
    static final class Lines implements AutoCloseable {
        private final CompileLog log;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();

        private Lines(final CompileLog log) {
            this.log = log;
        }

        private synchronized void add(final byte[] bytes, final int from, final int count) {
            for (int i = from; i < from + count; i++) {
                if (bytes[i] == '\n') {
                    end();
                } else {
                    line.write(bytes[i]);
                }
            }
        }

        private void end() {
            log.log(Level.LIFECYCLE, line.toString(StandardCharsets.UTF_8).stripTrailing(), null);
            line.reset();
        }

        @Override
        public synchronized void close() {
            COMPILE.remove();
            if (line.size() > 0) {
                end();
            }
        }
    }
}
