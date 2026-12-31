package org.xtclang.plugin.runtime;

import java.io.Serializable;
import java.util.List;

import org.jetbrains.annotations.Nullable;

/**
 * What the plugin and a compiler process say to each other. Both ends have the same plugin, so the messages are
 * serialized as they are.
 */
public sealed interface CompileMessage extends Serializable {
    /**
     * What the plugin asks.
     */
    sealed interface Request extends CompileMessage {
    }

    /**
     * What the process answers to the compile of the given id: {@link Line}s, a {@link Running}
     * for each {@link Check} while it runs, and then one {@link Done}.
     */
    sealed interface Answer extends CompileMessage {
        /**
         * @return the id of the compile
         */
        long id();
    }

    /**
     * Compile a task's modules.
     */
    record Compile(long id, EmbeddedCompileRequest request) implements Request {
    }

    /**
     * Stop the compile of that id, which answers as any other.
     */
    record Cancel(long id) implements Request {
    }

    /**
     * Check that a quiet compile is still running.
     */
    record Check(long id) implements Request {
    }

    record Running(long id) implements Answer {
    }

    /**
     * Drop what later builds do not need. It has no answer.
     */
    record Trim() implements Request {
    }

    /**
     * A line for the task's log, with the stack trace of what was logged with it, if anything was.
     */
    record Line(long id, CompileLog.Level level, String message) implements Answer {
    }

    /**
     * The end of a compile.
     *
     * @param failures each module that did not compile, and why
     * @param thrown   what the compile threw; null if nothing
     * @param failed   whether a compile failed with an exception or an internal error of the compiler, so that no later compile
     *                 should use the process
     */
    record Done(long id, List<String> failures, @Nullable Thrown thrown, boolean failed) implements Answer {
    }

    /**
     * An exception as text, as its class may not be known to the plugin.
     */
    record Thrown(String description, String trace) implements Serializable {
    }
}
