package org.xvm.type;

import java.math.RoundingMode;

import org.xvm.type.Decimal128.HighWord;

/**
 * IEEE 754 binary128 operations. Arguments are low word first. A 128-bit result returns
 * its low word and writes its high word to the caller's {@link HighWord}.
 */
public final class Float128 {
    private Float128() {}

    /**
     * Additional output for divrem: the two words of the remainder.
     */
    public interface Result extends HighWord {
        void setRemainder(long lo, long hi);
    }

    public static final long NaN_HIGH = 0x7FFF_8000_0000_0000L;

    private static final long EXPONENT = 0x7FFF_0000_0000_0000L;
    private static final long FRACTION = 0x0000_FFFF_FFFF_FFFFL;

    public static boolean infinite(long lo, long hi) {
        return lo == 0 && (hi & Long.MAX_VALUE) == EXPONENT;
    }

    public static boolean finite(long lo, long hi) {
        return (hi & EXPONENT) != EXPONENT;
    }

    public static boolean nan(long lo, long hi) {
        return (hi & EXPONENT) == EXPONENT && ((hi & FRACTION) | lo) != 0;
    }

    public static int signum(long lo, long hi) {
        return ((hi & Long.MAX_VALUE) | lo) == 0 ? 0 : hi < 0 ? -1 : 1;
    }

    public static int exponent(long hi) {
        return Number.quadExponent(hi);
    }

    public static long fractionHigh(long hi) {
        return hi & FRACTION;
    }

    public static long neg(long lo, long hi, HighWord out) {
        out.setHigh(hi ^ Long.MIN_VALUE);
        return lo;
    }

    public static boolean equals(long xl, long xh, long yl, long yh) {
        return xl == yl && xh == yh;
    }

    public static int compare(long xl, long xh, long yl, long yh) {
        boolean xNaN = nan(xl, xh);
        boolean yNaN = nan(yl, yh);
        if (xNaN != yNaN) {
            return xNaN ? 1 : -1;
        }
        if ((xh ^ yh) < 0) {
            return xh < 0 ? -1 : 1;
        }
        int order = xh == yh ? Long.compareUnsigned(xl, yl) : Long.compare(xh, yh);
        return xh < 0 ? -order : order;
    }

    // ----- arithmetic ----------------------------------------------------------------------------

    private static long result(HighWord out, long lo, long hi) {
        out.setHigh(hi);
        return lo;
    }

    private static long invalid(HighWord out) {
        return result(out, -1L, Long.MAX_VALUE);
    }

    private static long propagate(HighWord out, long xl, long xh, long yl, long yh) {
        return nan(xl, xh) ? result(out, xl, xh | NaN_HIGH) : result(out, yl, yh | NaN_HIGH);
    }

    private static boolean zero(long lo, long hi) {
        return (lo | (hi & Long.MAX_VALUE)) == 0;
    }

    public static long add(HighWord out, long xl, long xh, long yl, long yh) {
        return sum(out, xl, xh, yl, yh, false);
    }

    public static long sub(HighWord out, long xl, long xh, long yl, long yh) {
        return sum(out, xl, xh, yl, yh, true);
    }

    private static long sum(HighWord out, long xl, long xh, long yl, long yh, boolean subtract) {
        if (nan(xl, xh) || nan(yl, yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        if (subtract) {
            yh ^= Long.MIN_VALUE;
        }
        if (infinite(xl, xh)) {
            return infinite(yl, yh) && xh != yh ? invalid(out) : result(out, xl, xh);
        }
        if (infinite(yl, yh)) {
            return result(out, yl, yh);
        }

        // align the smaller magnitude to the larger one; exact cancellation gives +0
        long x = xh & Long.MAX_VALUE;
        long y = yh & Long.MAX_VALUE;
        if (x < y || x == y && Long.compareUnsigned(xl, yl) < 0) {
            return sum(out, yl, yh, xl, xh, false);
        }
        if (zero(yl, yh)) {
            return result(out, xl, zero(xl, xh) ? xh & yh : xh);
        }
        boolean negative = xh < 0;
        boolean opposite = (xh ^ yh) < 0;
        int scale = Number.quadScale(xh);
        int gap   = scale - Number.quadScale(yh);

        // keep a guard bit, a round bit and a sticky bit; the extra bit permits one
        // left shift after subtraction when alignment discarded significant bits
        xh = Number.quadSignificand(xh) << 3 | xl >>> 61;
        yh = Number.quadSignificand(yh) << 3 | yl >>> 61;
        xl <<= 3;
        yl <<= 3;
        if (gap > 0) {
            long tail = Number.binaryTail(yl, yh, gap);
            yl = Number.shiftedLow(yl, yh, gap) | (tail == 0 ? 0 : 1);
            yh = gap < 64 ? yh >>> gap : 0;
        }
        if (opposite) {
            xh -= yh + (Long.compareUnsigned(xl, yl) < 0 ? 1 : 0);
            xl -= yl;
            if ((xl | xh) == 0) {
                return result(out, 0, 0);
            }
        } else {
            xl += yl;
            xh += yh + (Long.compareUnsigned(xl, yl) < 0 ? 1 : 0);
        }
        return Number.toQuad(out, negative, xl, xh, scale - 3);
    }

    public static long mul(HighWord out, long xl, long xh, long yl, long yh) {
        if (nan(xl, xh) || nan(yl, yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        long sign = (xh ^ yh) & Long.MIN_VALUE;
        if (infinite(xl, xh) || infinite(yl, yh)) {
            return zero(xl, xh) || zero(yl, yh)
                    ? invalid(out) : result(out, 0, sign | EXPONENT);
        }

        int scale = Number.quadScale(xh) + Number.quadScale(yh);
        xh = Number.quadSignificand(xh);
        yh = Number.quadSignificand(yh);
        if ((xl | yl) == 0) {
            return Number.toQuad(out, sign != 0, xh * yh, Math.multiplyHigh(xh, yh), scale + 128);
        }

        // the exact product can occupy 226 bits
        long[] product = IntWords.multiply(new long[] {xl, xh}, new long[] {yl, yh});
        return Number.wordsToQuad(out, product, sign != 0, scale);
    }

    public static long div(HighWord out, long xl, long xh, long yl, long yh) {
        if (nan(xl, xh) || nan(yl, yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        long sign = (xh ^ yh) & Long.MIN_VALUE;
        if (infinite(xl, xh) || zero(yl, yh)) {
            return infinite(yl, yh) || zero(xl, xh)
                    ? invalid(out) : result(out, 0, sign | EXPONENT);
        }
        if (infinite(yl, yh) || zero(xl, xh)) {
            return result(out, 0, sign);
        }

        int scale = Number.quadScale(xh) - Number.quadScale(yh);
        return Number.ratioToQuad(out, sign != 0, new long[] {xl, Number.quadSignificand(xh)},
                new long[] {yl, Number.quadSignificand(yh)}, scale);
    }

    public static long divrem(long xl, long xh, Result out, long yl, long yh) {
        if (!finite(xl, xh) || !finite(yl, yh) || zero(yl, yh)) {
            long q = div(out, xl, xh, yl, yh);
            long h = out.getHigh();
            long r = remainder(xl, xh, out, yl, yh);
            out.setRemainder(r, out.getHigh());
            return result(out, q, h);
        }
        return divideIntegral(out, xl, xh, yl, yh, out);
    }

    public static long remainder(long xl, long xh, HighWord out, long yl, long yh) {
        if (nan(xl, xh) || nan(yl, yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        if (infinite(xl, xh) || zero(yl, yh)) {
            return invalid(out);
        }
        return infinite(yl, yh) ? result(out, xl, xh)
                                 : divideIntegral(out, xl, xh, yl, yh, null);
    }

    /**
     * Divide the aligned significands before rounding the integral quotient. The remainder
     * is exact and retains the dividend's sign, including for a zero result.
     */
    private static long divideIntegral(HighWord out, long xl, long xh, long yl, long yh,
                                       Result remainder) {
        long x = xh & Long.MAX_VALUE;
        long y = yh & Long.MAX_VALUE;
        if (x < y || x == y && Long.compareUnsigned(xl, yl) < 0) {
            if (remainder == null) {
                return result(out, xl, xh);
            }
            remainder.setRemainder(xl, xh);
            return result(out, 0, (xh ^ yh) & Long.MIN_VALUE);
        }

        int scale = Number.quadScale(yh);
        int shift = Number.quadScale(xh) - scale;
        long[] a = IntWords.shift(new long[] {xl, Number.quadSignificand(xh)}, shift);
        long[] b = {yl, Number.quadSignificand(yh)};
        long[][] qr = IntWords.divide(a, b);
        long r = Number.wordsToQuad(out, qr[1], xh < 0, scale);
        if (remainder == null) {
            return r;
        }
        remainder.setRemainder(r, out.getHigh());
        return Number.wordsToQuad(out, qr[0], (xh ^ yh) < 0, 0);
    }

    public static long mod(HighWord out, long xl, long xh, long yl, long yh) {
        if (infinite(yl, yh) && !nan(xl, xh)) {
            return invalid(out);
        }
        long rl = remainder(xl, xh, out, yl, yh);
        long rh = out.getHigh();
        if ((xh ^ yh) >= 0 || nan(rl, rh)) {
            return rl;
        }
        if (zero(rl, rh)) {
            return result(out, 0, yh & Long.MIN_VALUE);
        }
        long m = add(out, rl, rh, yl, yh);
        // the divisor itself is excluded, even if the correction rounded back to it
        return m == yl && out.getHigh() == yh ? towardZero(yl, yh, out) : m;
    }

    private static long towardZero(long lo, long hi, HighWord out) {
        return result(out, lo - 1, hi - (lo == 0 ? 1 : 0));
    }

    // ----- rounding, scaling and adjacent values -------------------------------------------------

    public static long floor(long lo, long hi, HighWord out) {
        return round(lo, hi, out, RoundingMode.FLOOR);
    }

    public static long ceil(long lo, long hi, HighWord out) {
        return round(lo, hi, out, RoundingMode.CEILING);
    }

    public static long round(long lo, long hi, HighWord out, RoundingMode direction) {
        if (Number.quadScale(hi) >= 0) {
            return result(out, lo, nan(lo, hi) ? hi | NaN_HIGH : hi);
        }

        // only magnitudes below 2^112 can have a fractional part; preserve the sign of zero
        lo = Number.convB128toI128(lo, hi, out, false,
                direction == null ? RoundingMode.HALF_UP : direction);
        return (lo | out.getHigh()) == 0 ? result(out, 0, hi & Long.MIN_VALUE)
                                  : Number.convI128toB128(lo, out.getHigh(), out);
    }

    public static long scaleByPow(long lo, long hi, HighWord out, long n) {
        if (!finite(lo, hi)) {
            return result(out, lo, nan(lo, hi) ? hi | NaN_HIGH : hi);
        }
        // bound the addition well beyond the entire exponent range, including subnormals
        int scale = Number.quadScale(hi) + Math.clamp(n, -65536, 65536);
        return Number.toQuad(out, hi < 0, lo, Number.quadSignificand(hi), scale);
    }

    public static long nextUp(long lo, long hi, HighWord out) {
        return adjacent(lo, hi, out, true);
    }

    public static long nextDown(long lo, long hi, HighWord out) {
        return adjacent(lo, hi, out, false);
    }

    private static long adjacent(long lo, long hi, HighWord out, boolean up) {
        if (nan(lo, hi)) {
            return result(out, lo, hi | NaN_HIGH);
        }
        if (zero(lo, hi)) {
            return result(out, 1, up ? 0 : Long.MIN_VALUE);
        }
        if (up == (hi < 0)) {
            return towardZero(lo, hi, out);
        }
        return infinite(lo, hi) ? result(out, lo, hi)
                                 : result(out, lo + 1, hi + (lo == -1 ? 1 : 0));
    }

    // ----- roots ---------------------------------------------------------------------------------

    public static long sqrt(long lo, long hi, HighWord out) {
        return root(lo, hi, out, 2);
    }

    public static long cbrt(long lo, long hi, HighWord out) {
        return root(lo, hi, out, 3);
    }

    /**
     * Scale the radicand so that the integer root has 113 significant bits, a guard bit
     * and a sticky bit. Even the root of the least subnormal is a normal number.
     */
    private static long root(long lo, long hi, HighWord out, int degree) {
        if (nan(lo, hi)) {
            return result(out, lo, hi | NaN_HIGH);
        }
        if (zero(lo, hi)) {
            return result(out, lo, hi);
        }
        if (hi < 0 && degree == 2) {
            return invalid(out);
        }
        if (infinite(lo, hi)) {
            return result(out, lo, hi);
        }

        long[] m = {lo, Number.quadSignificand(hi)};
        int exp   = Number.quadScale(hi);
        int scale = Math.floorDiv(IntWords.bits(m) - 1 + exp, degree) - 114;
        long[] a  = IntWords.shift(m, exp - degree * scale);

        // integer Newton iteration from above, starting at 2^115
        long[] x = {0, 1L << 51};
        while (true) {
            long[] divisor = degree == 2 ? x : IntWords.multiply(x, x);
            long[][] qr = IntWords.divide(a, divisor);
            long[] q = qr[0];
            int cmp = IntWords.compare(q, x);
            if (cmp >= 0) {
                // x is the floor of the root; fold any fractional part into the sticky bit
                long low = cmp == 0 && IntWords.zero(qr[1]) ? x[0] : x[0] | 1;
                return Number.toQuad(out, hi < 0, low, x[1], scale);
            }

            if (degree == 2) {
                x = IntWords.shift(IntWords.add(x, q, false), -1);
            } else {
                long[] sum = IntWords.add(IntWords.shift(x, 1), q, false);
                x = IntWords.divide(sum, new long[] {3})[0];
            }
        }
    }
}
