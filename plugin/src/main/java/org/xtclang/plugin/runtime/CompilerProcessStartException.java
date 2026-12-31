package org.xtclang.plugin.runtime;

/**
 * Says that a compiler process could not be started, or ended before it could take a compile. Nothing was compiled, so the
 * compile can run elsewhere.
 */
public final class CompilerProcessStartException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final boolean cancelled;

    CompilerProcessStartException(final String message, final Throwable cause) {
        this(message, cause, false);
    }

    CompilerProcessStartException(final String message, final Throwable cause, final boolean cancelled) {
        super(message, cause);
        this.cancelled = cancelled;
    }

    /**
     * @return whether the process was ended for another compile that was cancelled, so that the next one may well start
     */
    boolean isCancelled() {
        return cancelled;
    }
}
