package org.xvm.compiler.ast.bindings;

import static java.util.Objects.requireNonNull;

/**
 * The collectors of one compilation attempt's tooling facts, which travel together through the
 * compiler: the calls that validation selects and the facts at explicit cursors.
 *
 * @param invocations  the attempt-owned call-fact collector, or its NONE instance to
 *                     disable collection
 * @param cursors      the attempt-owned cursor-fact collector, or its NONE instance to
 *                     disable collection
 */
public record BindingCollectors(InvocationBinding.Collector invocations, CursorBinding.Collector cursors) {
    /**
     * Ordinary compiler clients collect no tooling facts.
     */
    public static final BindingCollectors NONE =
            new BindingCollectors(InvocationBinding.Collector.NONE, CursorBinding.Collector.NONE);

    public BindingCollectors {
        requireNonNull(invocations, "invocations");
        requireNonNull(cursors, "cursors");
    }
}
