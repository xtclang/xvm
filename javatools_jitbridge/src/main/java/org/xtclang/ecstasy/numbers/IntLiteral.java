package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.nConst;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;

/**
 * Native shell for "ecstasy.numbers.IntLiteral".
 */
@JitGenerated
public class IntLiteral extends nConst {
    private IntLiteral() {
        super(null);
    }

    /**
     * Expose the signed Ecstasy conversion to native callers.
     */
    @JitGenerated
    public IntN toIntN(Ctx ctx, boolean async) {
        throw new AssertionError("replaced by the JIT");
    }
}
