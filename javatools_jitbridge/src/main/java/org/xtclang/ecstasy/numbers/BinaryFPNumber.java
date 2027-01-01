package org.xtclang.ecstasy.numbers;

import org.xvm.javajit.Ctx;

import org.xvm.type.Number;

/**
 * Native BinaryFPNumber wrapper.
 */
public abstract class BinaryFPNumber extends FPNumber {
    /**
     * @param bits  the raw 32-bit binary floating-point encoding, left-aligned in an int
     *
     * @return zero for either zero, otherwise the sign of the encoding, including NaNs
     */
    public static int $signum(int bits) {
        return (bits & Integer.MAX_VALUE) == 0 ? 0 : bits < 0 ? -1 : 1;
    }

    /**
     * Round to an integral binary value. The default for round() is nearest, ties away;
     * conversions to integers default to truncation instead.
     */
    public static double $roundBinary(double x, Rounding direction) {
        return Number.roundBinary(x, $mode(direction));
    }

    @Override
    protected long $toInteger(Ctx ctx, int width, boolean signed, boolean checked,
                              Rounding direction) {
        return $integer(toFloat64$p(ctx), ctx, width, signed, checked, direction);
    }

    @Override
    public long[] $toWords(Ctx ctx, boolean signed, Rounding direction) {
        return $words(toFloat64$p(ctx), ctx, signed, direction);
    }

    @Override
    public int toDec32$p(Ctx ctx) {
        return Number.convB64toD32(toFloat64$p(ctx));
    }

    @Override
    public long toDec64$p(Ctx ctx) {
        return Number.convB64toD64(toFloat64$p(ctx));
    }

    @Override
    public long toDec128$p(Ctx ctx) {
        return Number.convB64toD128(toFloat64$p(ctx), ctx);
    }

    protected static long $integer(double n, Ctx ctx, int width, boolean signed,
                                 boolean check, Rounding direction) {
        try {
            return Number.binaryInteger(n, ctx, width, signed, check, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }

    protected static long[] $words(double n, Ctx ctx, boolean signed, Rounding direction) {
        try {
            return Number.binaryWords(n, signed, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }
}
