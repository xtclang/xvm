package org.xtclang.plugin.runtime;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.xtclang.plugin.runtime.CompileMessage.Cancel;
import org.xtclang.plugin.runtime.CompileMessage.Check;
import org.xtclang.plugin.runtime.CompileMessage.Compile;
import org.xtclang.plugin.runtime.CompileMessage.Done;
import org.xtclang.plugin.runtime.CompileMessage.Line;
import org.xtclang.plugin.runtime.CompileMessage.Running;
import org.xtclang.plugin.runtime.CompileMessage.Thrown;
import org.xtclang.plugin.runtime.CompileMessage.Trim;

/**
 * A process for {@link CompilerProcessTest} that does what each request's version says, without a compiler.
 */
final class FakeCompilerProcess {
    static final String ANSWER = "answer";
    static final String INTERNAL_ERROR = "internal";
    static final String WAIT_FOR_CANCEL = "wait";
    static final String SUCCEED_ON_CANCEL = "late";
    static final String IGNORE_CANCEL = "ignore";
    static final String READ_NO_MORE = "stall";
    static final String FLOOD = "flood";
    static final String EXIT = "exit";
    static final String PRINT_TO_ANSWERS = "print";
    static final String COUNT_TRIMS = "trims";
    static final String DONE_AFTER_CHECKS = "checks";

    private FakeCompilerProcess() {
    }

    /**
     * @param args none, or for a process that never says that it can take a compile, "silent" or "fails", which ends
     */
    public static void main(final String[] args) throws Exception {
        if (List.of(args).contains("fails")) {
            fail();
        }
        if (args.length > 0) {
            new CountDownLatch(1).await();
        }
        final PrintStream raw = System.out;
        final var out = new ObjectOutputStream(raw);
        out.flush();
        String waiting = "";
        int trims = 0;
        int checks = 0;
        final var in = new ObjectInputStream(System.in);
        while (true) {
            switch (in.readObject()) {
                case Compile compile -> {
                    final String what = compile.request().xtcVersion();
                    out.writeObject(new Line(compile.id(), CompileLog.Level.INFO, what));
                    switch (what) {
                        case ANSWER -> out.writeObject(new Done(compile.id(), List.of("answered"), null, false));
                        case COUNT_TRIMS -> out.writeObject(new Done(compile.id(), List.of("trims " + trims), null, false));
                        case INTERNAL_ERROR ->
                            out.writeObject(new Done(compile.id(), List.of("internal error"), null, true));
                        case FLOOD -> {
                            while (true) {
                                out.writeObject(new Line(compile.id(), CompileLog.Level.INFO, "still working"));
                                out.reset();
                                out.flush();
                            }
                        }
                        case EXIT -> fail();
                        case PRINT_TO_ANSWERS -> raw.println("no message");
                        case READ_NO_MORE -> {
                            out.flush();
                            new CountDownLatch(1).await();
                        }
                        default -> waiting = what;
                    }
                }
                case Check check -> {
                    if (waiting.equals(DONE_AFTER_CHECKS)) {
                        out.writeObject(++checks < 3 ? new Running(check.id())
                            : new Done(check.id(), List.of("checked"), null, false));
                    }
                }
                case Cancel cancel -> {
                    switch (waiting) {
                        case WAIT_FOR_CANCEL ->
                            out.writeObject(new Done(cancel.id(), List.of(), new Thrown("cancelled", "the trace"), false));
                        case SUCCEED_ON_CANCEL -> out.writeObject(new Done(cancel.id(), List.of(), null, false));
                        default -> {
                        }
                    }
                }
                case Trim _ -> trims++;
                case Object other -> throw new IOException("Unexpected: " + other);
            }
            out.flush();
        }
    }

    private static void fail() {
        System.err.println("last words");
        Runtime.getRuntime().halt(7);
    }
}
