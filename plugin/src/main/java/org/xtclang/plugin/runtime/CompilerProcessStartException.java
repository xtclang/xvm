package org.xtclang.plugin.runtime;

/**
 * Says that a compiler process could not be started, or ended before it could take a compile. Nothing was compiled, so the
 * compile can run elsewhere.
 */
public final class CompilerProcessStartException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    CompilerProcessStartException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
