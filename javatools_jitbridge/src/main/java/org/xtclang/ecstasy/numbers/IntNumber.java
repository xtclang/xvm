package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.Sequential;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Native IntNumber wrapper.
 */
@JitGenerated
public abstract class IntNumber
        extends Number
        implements Sequential {

    /**
     * @return the low word of a fixed-width integer
     */
    protected long $lowWord() {
        throw new UnsupportedOperationException();
    }

    /**
     * @return the high word, extending smaller integers to 128 bits
     */
    protected long $highWord(long low) {
        return this instanceof UIntNumber ? 0 : low >> 63;
    }

    @Override
    public int toDec32$p(Ctx ctx) {
        return (int) $toDecimal(ctx, 32);
    }

    @Override
    public long toDec64$p(Ctx ctx) {
        return $toDecimal(ctx, 64);
    }

    @Override
    public long toDec128$p(Ctx ctx) {
        return $toDecimal(ctx, 128);
    }

    private long $toDecimal(Ctx ctx, int bits) {
        long lo = $lowWord();
        return org.xvm.type.Number.integerToDecimal(ctx, lo, $highWord(lo),
                !(this instanceof UIntNumber), bits);
    }

    @Override
    public float toFloat32$p(Ctx ctx) {
        return (float) $toBinary(true);
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return $toBinary(false);
    }

    private double $toBinary(boolean single) {
        long lo = $lowWord();
        long hi = $highWord(lo);
        return org.xvm.type.Number.integerToBinary(lo, hi,
                hi < 0 && !(this instanceof UIntNumber), single);
    }

    /**
     * Native implementation of:
     *     {@code Number add(Number n)}
     */
    @JitName
    @JitGenerated
    public IntNumber add(Ctx ctx, IntNumber that) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber and(IntNumber that)}
     */
    @JitName
    @JitGenerated
    public IntNumber and(Ctx ctx, IntNumber that) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber not()}
     */
    @JitName
    @JitGenerated
    public IntNumber not(Ctx ctx) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber or(IntNumber that)}
     */
    @JitName
    @JitGenerated
    public IntNumber or(Ctx ctx, IntNumber that) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber nextValue()}
     */
    @JitName
    @JitGenerated
    public IntNumber nextValue(Ctx ctx) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber prevValue()}
     */
    @JitName
    @JitGenerated
    public IntNumber prevValue(Ctx ctx) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber shiftAllRight(Int count)}
     */
    @JitName
    @JitGenerated
    public IntNumber shiftAllRight(Ctx ctx, Int64 count) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber shiftLeft(Int count)}
     */
    @JitName
    @JitGenerated
    public IntNumber shiftLeft(Ctx ctx, Int64 count) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber shiftRight(Int count)}
     */
    @JitName
    @JitGenerated
    public IntNumber shiftRight(Ctx ctx, Int64 count) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code Sequential skip(Int steps)}
     */
    @JitName
    @JitGenerated
    public Sequential skip$p(Ctx ctx, long steps) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber skip(Int steps)}
     */
    @JitName
    @JitGenerated
    public IntNumber skip(Ctx ctx, Int64 steps) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code Int stepsTo(Sequential that)}
     */
    @JitName
    @JitGenerated
    public Int64 stepsTo(Ctx ctx, Sequential that) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code Int stepsTo(IntNumber that)}
     */
    @JitName
    @JitGenerated
    public Int64 stepsTo(Ctx ctx, IntNumber that) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code Number sub(Number n)}
     */
    @JitName
    @JitGenerated
    public IntNumber sub(Ctx ctx, IntNumber that) {
        return null;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber xor(IntNumber that)}
     */
    @JitName
    @JitGenerated
    public IntNumber xor(Ctx ctx, IntNumber that) {
        return null;
    }

    protected static long $integer(Ctx ctx, long[] words, boolean sourceSigned, int width,
                                   boolean signed, boolean check) {
        try {
            return org.xvm.type.Number.integer(words, sourceSigned, ctx, width, signed, check);
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }
}
