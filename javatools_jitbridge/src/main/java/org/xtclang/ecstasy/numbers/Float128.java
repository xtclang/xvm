package org.xtclang.ecstasy.numbers;

import org.xvm.javajit.Ctx;

import org.xvm.type.Number;

/**
 * Native Float128 wrapper. The JIT passes the low word first and returns the high word in
 * {@link Ctx#i0}. Only boxed values require a Float128 object.
 */
public class Float128 extends BinaryFPNumber {
    public final long $lowBits;
    public final long $highBits;

    private Float128(long lo, long hi) {
        $lowBits  = lo;
        $highBits = hi;
    }

    public static Float128 $box(long lo, long hi) {
        return new Float128(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code static Float128 zero()}
     */
    public static long zero$p(Ctx ctx) {
        ctx.i0 = 0;
        return 0;
    }

    /**
     * Native implementation of:
     *     {@code static Float128 one()}
     */
    public static long one$p(Ctx ctx) {
        ctx.i0 = 0x3FFF_0000_0000_0000L;
        return 0;
    }

    @Override
    public boolean $isSigned() {
        return $highBits < 0;
    }

    @Override
    public boolean $isInfinite() {
        return $infinite($lowBits, $highBits);
    }

    @Override
    public boolean $isNaN() {
        return $nan($lowBits, $highBits);
    }

    /**
     * Native implementation of:
     *     {@code Boolean infinity.get()}
     */
    public static boolean $infinite(long lo, long hi) {
        return org.xvm.type.Float128.infinite(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Boolean finite.get()}
     */
    public static boolean $finite(long lo, long hi) {
        return org.xvm.type.Float128.finite(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Boolean NaN.get()}
     */
    public static boolean $nan(long lo, long hi) {
        return org.xvm.type.Float128.nan(lo, hi);
    }

    public static int $signum(long lo, long hi) {
        return org.xvm.type.Float128.signum(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code IntNumber exponent.get()}
     */
    public static IntNumber $exponent(long lo, long hi) {
        return Int64.$box(org.xvm.type.Float128.exponent(hi));
    }

    /**
     * Native implementation of:
     *     {@code IntNumber significand.get()}
     */
    public static IntNumber $significand(long lo, long hi) {
        return Int128.$box(lo, org.xvm.type.Float128.fractionHigh(hi));
    }

    /**
     * Native implementation of:
     *     {@code (Boolean negative, Int128 significand, Int exponent) split()}
     */
    public static boolean $split(long lo, long hi, Ctx ctx) {
        ctx.i0 = lo;
        ctx.i1 = org.xvm.type.Float128.fractionHigh(hi);
        ctx.i2 = org.xvm.type.Float128.exponent(hi);
        return hi < 0;
    }

    /**
     * Native implementation of:
     *     {@code Float128 neg()}
     */
    public static long $neg(long lo, long hi, Ctx ctx) {
        return org.xvm.type.Float128.neg(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends Number>
     *             Boolean equals(CompileType value1, CompileType value2)}
     */
    public static boolean $equals(long xl, long xh, long yl, long yh) {
        return org.xvm.type.Float128.equals(xl, xh, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends Number>
     *             Ordered compare(CompileType value1, CompileType value2)}
     */
    public static int $compare(long xl, long xh, long yl, long yh) {
        return org.xvm.type.Float128.compare(xl, xh, yl, yh);
    }

    // ----- arithmetic ----------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float128 add(Float128 n)}
     */
    public static long $add(Ctx ctx, long xl, long xh, long yl, long yh) {
        return org.xvm.type.Float128.add(ctx, xl, xh, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Float128 sub(Float128 n)}
     */
    public static long $sub(Ctx ctx, long xl, long xh, long yl, long yh) {
        return org.xvm.type.Float128.sub(ctx, xl, xh, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Float128 mul(Float128 n)}
     */
    public static long $mul(Ctx ctx, long xl, long xh, long yl, long yh) {
        return org.xvm.type.Float128.mul(ctx, xl, xh, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Float128 div(Float128 n)}
     */
    public static long $div(Ctx ctx, long xl, long xh, long yl, long yh) {
        return org.xvm.type.Float128.div(ctx, xl, xh, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code (Number quotient, Number remainder) divrem(Number n)}
     */
    public static long $divrem(long xl, long xh, Ctx ctx, long yl, long yh) {
        return org.xvm.type.Float128.divrem(xl, xh, ctx, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Number remainder(Number n)}
     */
    public static long $remainder(long xl, long xh, Ctx ctx, long yl, long yh) {
        return org.xvm.type.Float128.remainder(xl, xh, ctx, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Float128 mod(Float128 n)}
     */
    public static long $mod(Ctx ctx, long xl, long xh, long yl, long yh) {
        return org.xvm.type.Float128.mod(ctx, xl, xh, yl, yh);
    }

    // ----- rounding, scaling and adjacent values -------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float128 floor()}
     */
    public static long $floor(long lo, long hi, Ctx ctx) {
        return org.xvm.type.Float128.floor(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Float128 ceil()}
     */
    public static long $ceil(long lo, long hi, Ctx ctx) {
        return org.xvm.type.Float128.ceil(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Float128 round(Rounding direction = TiesToAway)}
     */
    public static long $round(long lo, long hi, Ctx ctx, Rounding direction) {
        return org.xvm.type.Float128.round(lo, hi, ctx, $mode(direction));
    }

    /**
     * Native implementation of:
     *     {@code Float128 scaleByPow(Int n)}
     */
    public static long $scaleByPow(long lo, long hi, Ctx ctx, long n) {
        return org.xvm.type.Float128.scaleByPow(lo, hi, ctx, n);
    }

    /**
     * Native implementation of:
     *     {@code Float128 nextUp()}
     */
    public static long $nextUp(long lo, long hi, Ctx ctx) {
        return org.xvm.type.Float128.nextUp(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Float128 nextDown()}
     */
    public static long $nextDown(long lo, long hi, Ctx ctx) {
        return org.xvm.type.Float128.nextDown(lo, hi, ctx);
    }

    // ----- roots ---------------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float128 sqrt()}
     */
    public static long $sqrt(long lo, long hi, Ctx ctx) {
        return org.xvm.type.Float128.sqrt(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Float128 cbrt()}
     */
    public static long $cbrt(long lo, long hi, Ctx ctx) {
        return org.xvm.type.Float128.cbrt(lo, hi, ctx);
    }

    /**
     * Scale the radicand so that the integer root has 113 significant bits, a guard bit
     * and a sticky bit. Even the root of the least subnormal is a normal number.
     */
    // ----- conversions ---------------------------------------------------------------------------

    @Override
    public float toFloat32$p(Ctx ctx) {
        return Number.convB128toB32($lowBits, $highBits);
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return Number.convB128toB64($lowBits, $highBits);
    }

    @Override
    public int toDec32$p(Ctx ctx) {
        return Number.convB128toD32($lowBits, $highBits);
    }

    @Override
    public long toDec64$p(Ctx ctx) {
        return Number.convB128toD64($lowBits, $highBits);
    }

    @Override
    public long toDec128$p(Ctx ctx) {
        return Number.convB128toD128($lowBits, $highBits, ctx);
    }

    @Override
    protected long $toInteger(Ctx ctx, int width, boolean signed, boolean checked,
                              Rounding direction) {
        return $integer($lowBits, $highBits, ctx, width, signed, checked, direction);
    }

    @Override
    public long[] $toWords(Ctx ctx, boolean signed, Rounding direction) {
        return $words($lowBits, $highBits, ctx, signed, direction);
    }

    private static long $integer(long lo, long hi, Ctx ctx, int width, boolean signed,
                                 boolean check, Rounding direction) {
        try {
            return Number.binaryInteger(lo, hi, ctx, width, signed, check, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }

    private static long[] $words(long lo, long hi, Ctx ctx, boolean signed, Rounding direction) {
        try {
            return Number.binaryWords(lo, hi, signed, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }
}
