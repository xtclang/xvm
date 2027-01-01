package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.nConst;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;

/**
 * Native shell for "ecstasy.numbers.IntLiteral".
 */
@JitGenerated
public class IntLiteral extends nConst {
    @JitGenerated
    public IntLiteral(Ctx ctx) {
        super(ctx);
    }

    /**
     * Native implementation of:
     *     {@code construct(String text)}
     */
    public static IntLiteral $new(Ctx ctx, String text) {
        IntLiteral literal = new IntLiteral(ctx);
        construct(ctx, literal, text);
        return literal;
    }

    @JitGenerated
    public static void construct(Ctx ctx, IntLiteral literal, String text) {
        throw new AssertionError("replaced by the JIT");
    }

    /**
     * Expose the signed Ecstasy conversion to native callers.
     */
    @JitGenerated
    public IntN toIntN(Ctx ctx) {
        throw new AssertionError("replaced by the JIT");
    }
}
