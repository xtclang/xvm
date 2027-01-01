package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.nType;

import org.xtclang.ecstasy.collections.ArrayᐸBitᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;

import org.xvm.javajit.builders.FPNumberBuilder;
import org.xvm.javajit.builders.NumberBuilder;

/**
 * Native FloatN construction. The JIT supplies the bit-array constructor.
 */
@JitGenerated
public abstract class FloatN extends BinaryFPNumber {
    /**
     * Native implementation of:
     *     {@code construct(String text)}
     */
    @JitGenerated(NumberBuilder.StringConstructor.class)
    public static FloatN $new(Ctx ctx, String text) {
        throw new AssertionError("replaced by the JIT");
    }

    @JitGenerated(FPNumberBuilder.BitArrayConstructor.class)
    public static FloatN $new(Ctx ctx, ArrayᐸBitᐳ bits) {
        throw new AssertionError("replaced by the JIT");
    }

    @JitGenerated
    protected abstract ArrayᐸBitᐳ bits$get(Ctx ctx);

    /**
     * Native implementation of:
     *     {@code static <CompileType extends FloatN>
     *             Boolean equals(CompileType value1, CompileType value2)}
     */
    public static boolean equals$p(Ctx ctx, nType type, FloatN value1, FloatN value2) {
        return nFloating.sameBits(ctx, value1.bits$get(ctx), value2.bits$get(ctx));
    }
}
