package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.OutOfBounds;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.util.Hash;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.TEN;
import static java.math.BigInteger.valueOf;

/**
 * Native Dec128 wrapper and IEEE 754 decimal128 operations.
 *
 * <p>The JIT passes each value low word first. Operations producing a Dec128 return its
 * low word and store its high word in {@link Ctx#i0}. Only boxing creates a Dec128.
 */
public class Dec128 extends DecimalFPNumber {
    /**
     * The most significant 64-bits of a decimal value for positive zero.
     */
    public static final long $POS_ZERO_MS64BITS = 0x2208000000000000L;
    /**
     * The most significant 64-bits of a decimal value for negative zero.
     */
    public static final long $NEG_ZERO_MS64BITS = 0xA208000000000000L;

    /**
     * The sign bit for the high 64 bits of a 128-bit IEEE 754 decimal.
     */
    private static final long $SIGN_BIT = 1L << 63;

    /**
     * The amount to shift the G3 bit in the high 64 bits of a 128-bit IEEE 754 decimal.
     */
    private static final int $G3_SHIFT = 59;

    /**
     * The bit mask for the G0-G3 bits of the high 64 bits of a 128-bit IEEE 754 decimal.
     */
    private static final long $G0_G3_MASK = 0b1111L << $G3_SHIFT;

    /**
     * The amount to shift the G4 bit in the high 64 bits of a 128-bit IEEE 754 decimal
     */
    private static final int $G4_SHIFT = 58;

    /**
     * The value for the G0-G4 bits in the high 64 bits of a 128-bit IEEE 754 decimal that indicate
     * that the decimal value is infinite.
     */
    private static final long $G0_G4_INF = 0b11110L << $G4_SHIFT;

    /**
     * The value for the G0-G4 bits of the high 64 bits of a 128-bit IEEE 754 decimal that indicate
     * that the decimal value is "Not a Number" (NaN).
     */
    private static final long $G0_G4_NAN = 0b11111L << $G4_SHIFT;

    /**
     * The amount to shift the G5 bit in the high 64 bits of a 128-bit IEEE 754 decimal.
     */
    private static final int $G5_SHIFT = 57;

    /**
     * The value of the G5 bit in the high 64 bits of a 128-bit IEEE 754 decimal that indicates that
     * the decimal is a signaling NaN, if the decimal is a NaN.
     */
    private static final long $G5_SIGNAL = 1L << $G5_SHIFT;

    /**
     * The high 64 bits of the 128-bit decimal value for positive infinity.
     */
    public static final long $POS_INFINITY_HIGH = $G0_G4_INF;

    /**
     * The high 64 bits of the 128-bit decimal value for negative infinity.
     */
    public static final long $NEG_INFINITY_HIGH = $SIGN_BIT | $G0_G4_INF;

    /**
     * The decimal value for a "quiet" Not-A-Number (NaN).
     */
    public static final long $NaN_HIGH = $G0_G4_NAN;

    /**
     * The decimal value for a signaling Not-A-Number (NaN).
     */
    public static final long $SNaN_HIGH = $G0_G4_NAN | $G5_SIGNAL;

    /**
     * A 64-bit Java {@code long} containing the high 64 bits of an IEEE-754-2008 128-bit decimal
     */
    public final long $highBits;

    /**
     * A 64-bit Java {@code long} containing the low 64 bits of an IEEE-754-2008 128-bit decimal
     */
    public final long $lowBits;

    /**
     * Construct a decimal value from two Java {@code long} value whose format is that of an
     * IEEE-754-2008 128-bit decimal.
     *
     * @param lowBits   a 64-bit Java {@code long} containing the low 64 bits of an IEEE-754-2008
     *                  128-bit decimal
     * @param highBits  a 64-bit Java {@code long} containing the high 64 bits of an IEEE-754-2008
     *                  128-bit decimal
     */
    public Dec128(long lowBits, long highBits) {
        $highBits = highBits;
        $lowBits  = lowBits;
    }

    // ----- JIT methods ---------------------------------------------------------------------------

    /**
     * Obtain a Dec128 for two 64-bit "primitive" long values.
     *
     * @return a Dec128 reference
     */
    public static Dec128 $box(long lowBits, long highBits) {
        return new Dec128(lowBits, highBits);
    }

    // Ecstasy prints negative zero without a scale and NaNs without a sign or payload.
    private static java.lang.String $format(long lo, long hi) {
        if ($nan(hi)) {
            return $signaling(hi) ? "sNaN" : "NaN";
        }
        return hi < 0 && $isZero(lo, hi) ? "-0" : $toString(lo, hi);
    }

    @Override
    public java.lang.String toString() {
        return $format($lowBits, $highBits);
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(long lo, long hi, Ctx ctx) {
        return String.of(ctx, $format(lo, hi));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(long lo, long hi, Ctx ctx) {
        return $nan(hi) || hi < 0 && $isZero(lo, hi)
                ? $format(lo, hi).length() : $stringLength(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public static AppenderᐸCharᐳ appendTo$p(
            long lo, long hi, Ctx ctx, AppenderᐸCharᐳ appender) {
        java.lang.String text = $format(lo, hi);
        for (int i = 0, n = text.length(); i < n; ++i) {
            appender = appender.add$p(ctx, text.charAt(i));
        }
        return appender;
    }

    /**
     * Native implementation of:
     *     {@code Boolean infinity.get()}
     */
    public static boolean infinity$get$p(long lo, long hi, Ctx ctx) {
        return $infinite(hi);
    }

    /**
     * Native implementation of:
     *     {@code Boolean finite.get()}
     */
    public static boolean finite$get$p(long lo, long hi, Ctx ctx) {
        return $finite(hi);
    }

    /**
     * Native implementation of:
     *     {@code Boolean NaN.get()}
     */
    public static boolean NaN$get$p(long lo, long hi, Ctx ctx) {
        return $nan(hi);
    }

    // ----- IEEE 754 decimal128 interchange format ------------------------------------------------

    public static final boolean $SIGNED = true;

    public static final int $BIT_LENGTH             = 128;
    public static final int $BYTE_LENGTH            = 16;
    public static final int $RADIX                  = 10;
    public static final int $PRECISION              = 34;
    public static final int $EMAX                   = 6144;
    public static final int $EMIN                   = 1 - $EMAX;
    public static final int $BIAS                   = 6176;
    public static final int $SIGNIFICAND_BIT_LENGTH = 110;
    public static final int $EXPONENT_BIT_LENGTH    = 12;
    public static final int $MIN_EXPONENT           = -$BIAS;
    public static final int $MAX_EXPONENT           = $EMAX - $PRECISION + 1;

    // Keep the six low declets (18 decimal digits) together. The seventh declet straddles
    // the two words. The upper limb holds the other 16 digits, including the leading digit.
    private static final long $BASE  = 1_000_000_000_000_000_000L;
    private static final long $LIMIT =    10_000_000_000_000_000L;
    private static final long $MASK  = (1L << 46) - 1;

    private static final short[] $ENCODE = new short[1000];
    private static final short[] $DECODE = new short[1024];
    private static final long[]  $POW10  = new long[19];
    private static final BigInteger[] $POWERS = new BigInteger[104];

    static {
        for (int i = 0; i < $ENCODE.length; ++i) {
            $ENCODE[i] = (short) $intToDeclet(i);
        }
        for (int i = 0; i < $DECODE.length; ++i) {
            $DECODE[i] = (short) $decletToInt(i);
        }
        $POW10[0] = 1;
        for (int i = 1; i < $POW10.length; ++i) {
            $POW10[i] = $POW10[i - 1] * 10;
        }
        $POWERS[0] = ONE;
        for (int i = 1; i < $POWERS.length; ++i) {
            $POWERS[i] = $POWERS[i - 1].multiply(TEN);
        }
    }

    private static BigInteger $pow10(int n) {
        return n < $POWERS.length ? $POWERS[n] : TEN.pow(n);
    }

    private static int $digits(BigInteger n) {
        int estimate = (int) (n.bitLength() * 0.3010299956639812);
        return n.compareTo($pow10(estimate)) < 0 ? Math.max(1, estimate) : estimate + 1;
    }

    private static int $digits(long n) {
        int estimate = (64 - Long.numberOfLeadingZeros(n)) * 1233 >>> 12;
        return n < $POW10[estimate] ? Math.max(1, estimate) : estimate + 1;
    }

    private static int $digits(long upper, long lower) {
        return upper == 0 ? $digits(lower) : 18 + $digits(upper);
    }

    /**
     * Native implementation of:
     *     {@code Boolean finite.get()}
     */
    public static boolean $finite(long hi) {
        return (hi & $POS_INFINITY_HIGH) != $POS_INFINITY_HIGH;
    }

    public static boolean $infinite(long hi) {
        return (hi & $NaN_HIGH) == $POS_INFINITY_HIGH;
    }

    public static boolean $nan(long hi) {
        return (hi & $NaN_HIGH) == $NaN_HIGH;
    }

    public static boolean $signaling(long hi) {
        return (hi & $SNaN_HIGH) == $SNaN_HIGH;
    }

    public static boolean $isZero(long lo, long hi) {
        int g = (int) (hi >>> 58) & 31;
        return lo == 0 && (hi & $MASK) == 0 && g < 24 && (g & 7) == 0;
    }

    public static boolean $isCanonical(long lo, long hi) {
        if ($infinite(hi)) {
            return lo == 0 && (hi & Long.MAX_VALUE) == $POS_INFINITY_HIGH;
        }
        if ($nan(hi) && (hi & ~($SIGN_BIT | $SNaN_HIGH | $MASK)) != 0) {
            return false;
        }
        long t = hi << 4 | lo >>> 60;
        return $encode($low(lo)) == (lo & ((1L << 60) - 1))
                && $encode($decode(0, t)) == (t & ((1L << 50) - 1));
    }

    public static int $signum(long lo, long hi) {
        return $isZero(lo, hi) ? 0 : hi < 0 ? -1 : 1;
    }

    public static boolean $isSubnormal(long lo, long hi) {
        return $finite(hi) && !$isZero(lo, hi)
                && $getExponent(hi) + $digits($upper(lo, hi), $low(lo)) <= $EMIN;
    }

    public static boolean $isNormal(long lo, long hi) {
        return $finite(hi) && !$isZero(lo, hi) && !$isSubnormal(lo, hi);
    }

    public static int $getExponent(long hi) {
        int g = (int) ($ensureFiniteHighBits(hi) >>> 58) & 31;
        int e = g < 24 ? g >>> 3 : (g >>> 1) & 3;
        return (e << 12 | (int) (hi >>> 46) & 4095) - $BIAS;
    }

    private static long $upper(long lo, long hi) {
        int  g = (int) (hi >>> 58) & 31;
        long c = g < 24 ? g & 7 : 8 | (g & 1);
        return $decode(c, hi << 4 | lo >>> 60);
    }

    private static long $low(long lo) {
        return $decode($DECODE[(int) (lo >>> 50) & 1023], lo);
    }

    private static long $decode(long c, long t) {
        c = c * 1000 + $DECODE[(int) (t >>> 40) & 1023];
        c = c * 1000 + $DECODE[(int) (t >>> 30) & 1023];
        c = c * 1000 + $DECODE[(int) (t >>> 20) & 1023];
        c = c * 1000 + $DECODE[(int) (t >>> 10) & 1023];
        return c * 1000 + $DECODE[(int) t & 1023];
    }

    private static long $encode(long c) {
        long t = 0;
        for (int i = 0; c != 0; i += 10) {
            t |= (long) $ENCODE[(int) (c % 1000)] << i;
            c /= 1000;
        }
        return t;
    }

    private static long $pack(Ctx ctx, boolean negative, long upper, long lower, int q) {
        assert upper >= 0 && upper < $LIMIT && lower >= 0 && lower < $BASE;
        assert q >= $MIN_EXPONENT && q <= $MAX_EXPONENT;
        int  e = q + $BIAS;
        long d = upper / ($LIMIT / 10);
        long g = d < 8 ? (e >>> 12) << 3 | d : 24 | (e >>> 12) << 1 | (d & 1);
        long t = $encode(upper % ($LIMIT / 10));
        ctx.i0 = (negative ? $SIGN_BIT : 0) | g << 58 | (long) (e & 4095) << 46 | t >>> 4;
        return t << 60 | $encode(lower);
    }

    private static long $special(Ctx ctx, boolean negative, long header) {
        ctx.i0 = header | (negative ? $SIGN_BIT : 0);
        return 0;
    }

    private static long $payload(Ctx ctx, long lo, long hi, boolean signal) {
        long t = $encode($decode(0, hi << 4 | lo >>> 60));
        ctx.i0 = (hi & $SIGN_BIT) | (signal ? $SNaN_HIGH : $NaN_HIGH) | t >>> 4;
        return t << 60 | $encode($low(lo));
    }

    private static long $quiet(Ctx ctx, long lo, long hi) {
        return $payload(ctx, lo, hi, false);
    }

    private static long $propagate(Ctx ctx, long xl, long xh, long yl, long yh) {
        return $signaling(xh) || !$signaling(yh) && $nan(xh)
                ? $quiet(ctx, xl, xh) : $quiet(ctx, yl, yh);
    }

    public static long $canonical(Ctx ctx, long lo, long hi) {
        return $finite(hi) ? $pack(ctx, hi < 0, $upper(lo, hi), $low(lo), $getExponent(hi))
                : $nan(hi) ? $payload(ctx, lo, hi, $signaling(hi))
                : $special(ctx, hi < 0, $POS_INFINITY_HIGH);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 neg()}
     */
    public static long $neg(Ctx ctx, long lo, long hi) {
        ctx.i0 = hi ^ $SIGN_BIT;
        return lo;
    }

    /**
     * Native implementation of:
     *     {@code Dec128 abs()}
     */
    public static long $abs(Ctx ctx, long lo, long hi) {
        ctx.i0 = hi & Long.MAX_VALUE;
        return lo;
    }

    public static long $copySign(Ctx ctx, long lo, long hi, long signHigh) {
        ctx.i0 = (hi & Long.MAX_VALUE) | (signHigh & $SIGN_BIT);
        return lo;
    }

    private static BigInteger $coefficient(long upper, long lower) {
        return upper == 0 ? valueOf(lower) : valueOf(upper).multiply($POWERS[18]).add(valueOf(lower));
    }

    public static BigInteger $getSignificand(long lo, long hi) {
        $ensureFiniteHighBits(hi);
        return $coefficient($upper(lo, hi), $low(lo));
    }

    private static long $pack(Ctx ctx, boolean negative, BigInteger c, int q) {
        if (c.bitLength() <= 63 && c.longValue() < $BASE) {
            return $pack(ctx, negative, 0, c.longValue(), q);
        }
        BigInteger[] parts = c.divideAndRemainder($POWERS[18]);
        return $pack(ctx, negative, parts[0].longValue(), parts[1].longValue(), q);
    }

    // ----- rounding and exponent limits -----------------------------------------------------------

    private static long $zero(Ctx ctx, boolean negative, int q) {
        return $pack(ctx, negative, 0, 0, Math.clamp(q, $MIN_EXPONENT, $MAX_EXPONENT));
    }

    private static long $finish(Ctx ctx, boolean negative, BigInteger c, int q) {
        return $finish(ctx, negative, c, q, false);
    }

    /**
     * Round once, including at the subnormal boundary. A nonzero tail following the last
     * retained guard digit distinguishes a midpoint from a value just above it.
     */
    private static long $finish(Ctx ctx, boolean negative, BigInteger c, int q, boolean sticky) {
        assert c.signum() >= 0;
        if (c.signum() == 0) {
            return $zero(ctx, negative, q);
        }
        int digits = $digits(c);
        int drop = Math.max(digits - $PRECISION, $MIN_EXPONENT - q);
        if (drop > digits) {
            return $zero(ctx, negative, $MIN_EXPONENT);
        }
        if (drop > 0) {
            BigInteger scale = $pow10(drop);
            BigInteger[] qr = c.divideAndRemainder(scale);
            c = qr[0];
            int cmp = qr[1].shiftLeft(1).compareTo(scale);
            if (cmp > 0 || cmp == 0 && (sticky || c.testBit(0))) {
                c = c.add(ONE);
            }
            q += drop;
            if (c.equals($POWERS[$PRECISION])) {
                c = $POWERS[$PRECISION - 1];
                ++q;
            }
        }
        if (q > $MAX_EXPONENT) {
            if (q > $EMAX || $digits(c) + q - $MAX_EXPONENT > $PRECISION) {
                return $special(ctx, negative, $POS_INFINITY_HIGH);
            }
            c = c.multiply($pow10(q - $MAX_EXPONENT));
            q = $MAX_EXPONENT;
        }
        return $pack(ctx, negative, c, q);
    }

    // A sum of aligned limbs can carry one extra digit. Small products can carry two.
    private static long $reduce(Ctx ctx, boolean negative, long upper, long lower, int q) {
        return $reduce(ctx, negative, upper, lower, q, false);
    }

    private static long $reduce(Ctx ctx, boolean negative, long upper, long lower, int q,
                                boolean sticky) {
        if (q < $MIN_EXPONENT || q > $MAX_EXPONENT) {
            return $finish(ctx, negative, $coefficient(upper, lower), q, sticky);
        }
        if (upper >= $LIMIT) {
            long scale = upper < 10 * $LIMIT ? 10 : 100;
            long rest = lower % scale;
            lower = upper % scale * ($BASE / scale) + lower / scale;
            upper /= scale;
            q += scale == 10 ? 1 : 2;
            if (rest * 2 > scale || rest * 2 == scale && (sticky || (lower & 1) != 0)) {
                if (++lower == $BASE) {
                    lower = 0;
                    if (++upper == $LIMIT) {
                        upper /= 10;
                        ++q;
                    }
                }
            }
            if (q > $MAX_EXPONENT) {
                return $special(ctx, negative, $POS_INFINITY_HIGH);
            }
        }
        return $pack(ctx, negative, upper, lower, q);
    }

    // ----- arithmetic ----------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec128 add(Dec128 n)}
     */
    public static long $add(Ctx ctx, long xl, long xh, long yl, long yh) {
        if (!$finite(xh) || !$finite(yh)) {
            if ($nan(xh) || $nan(yh)) {
                return $propagate(ctx, xl, xh, yl, yh);
            }
            if ($infinite(xh) && $infinite(yh) && (xh ^ yh) < 0) {
                return $special(ctx, false, $NaN_HIGH);
            }
            return $special(ctx, ($infinite(xh) ? xh : yh) < 0, $POS_INFINITY_HIGH);
        }
        int qx = $getExponent(xh);
        int qy = $getExponent(yh);
        if (qx < qy) {
            return $addFinite(ctx, yh < 0, $upper(yl, yh), $low(yl), qy,
                    xh < 0, $upper(xl, xh), $low(xl), qx);
        }
        return $addFinite(ctx, xh < 0, $upper(xl, xh), $low(xl), qx,
                yh < 0, $upper(yl, yh), $low(yl), qy);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 sub(Dec128 n)}
     */
    public static long $sub(Ctx ctx, long xl, long xh, long yl, long yh) {
        return $nan(yh) ? $propagate(ctx, xl, xh, yl, yh)
                        : $add(ctx, xl, xh, yl, yh ^ $SIGN_BIT);
    }

    // Align at the smaller quantum when both coefficients fit in two limbs.
    private static long $addFinite(Ctx ctx, boolean negA, long ah, long al, int qa,
                                  boolean negB, long bh, long bl, int qb) {
        int gap = qa - qb;
        if (gap != 0 && (ah | al) != 0) {
            if (gap > 18 || ah >= $POW10[18 - gap]) {
                return $sum(ctx, negA, $coefficient(ah, al), qa, negB, $coefficient(bh, bl), qb);
            }
            long scale = $POW10[gap];
            long split = $POW10[18 - gap];
            ah = ah * scale + al / split;
            al = al % split * scale;
        }
        long hi;
        long lo;
        if (negA == negB) {
            hi = ah + bh;
            lo = al + bl;
            if (lo >= $BASE) {
                ++hi;
                lo -= $BASE;
            }
            if (hi >= $BASE) {
                return $finish(ctx, negA, $coefficient(hi, lo), qb);
            }
        } else {
            hi = ah - bh;
            lo = al - bl;
            if (hi < 0 || hi == 0 && lo < 0) {
                hi = -hi;
                lo = -lo;
                negA = negB;
            }
            if (lo < 0) {
                --hi;
                lo += $BASE;
            }
            if ((hi | lo) == 0) {
                negA = false;
            }
        }
        return $reduce(ctx, negA, hi, lo, qb);
    }

    // Either operand can be an unrounded 68-digit product. Beyond a gap of 104 places
    // even that product can only affect rounding through a carry, a borrow or a tie.
    private static long $sum(Ctx ctx, boolean negA, BigInteger a, int qa,
                            boolean negB, BigInteger b, int qb) {
        if (qa < qb) {
            return $sum(ctx, negB, b, qb, negA, a, qa);
        }
        if (a.signum() == 0) {
            return $finish(ctx, negB && (negA || b.signum() != 0), b, qb);
        }
        int gap = Math.min(104, qa - qb);
        a = a.multiply($pow10(gap));
        BigInteger c = negA == negB ? a.add(b) : a.subtract(b);
        boolean negative = c.signum() == 0 ? negA && negB : negA ^ (c.signum() < 0);
        return $finish(ctx, negative, c.abs(), qa - gap);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 mul(Dec128 n)}
     */
    public static long $mul(Ctx ctx, long xl, long xh, long yl, long yh) {
        boolean negative = (xh ^ yh) < 0;
        if (!$finite(xh) || !$finite(yh)) {
            if ($nan(xh) || $nan(yh)) {
                return $propagate(ctx, xl, xh, yl, yh);
            }
            return $isZero(xl, xh) || $isZero(yl, yh) ? $special(ctx, false, $NaN_HIGH)
                    : $special(ctx, negative, $POS_INFINITY_HIGH);
        }
        int q = $getExponent(xh) + $getExponent(yh);
        long ah = $upper(xl, xh);
        long bh = $upper(yl, yh);
        long a = $low(xl);
        long b = $low(yl);
        // When only one operand has an upper limb, its contribution to the product
        // goes entirely into the upper limb. Split the low limbs at 10^9 to keep the
        // cross products and their sum in a signed long.
        if ((ah | bh) == 0 || (ah == 0 || bh == 0) && $digits(ah, a) + $digits(bh, b) <= 36) {
            long base = 1_000_000_000;
            long cross = a / base * (b % base) + b / base * (a % base);
            long lo = a % base * (b % base) + cross % base * base;
            long hi = a / base * (b / base) + cross / base + ah * b + bh * a;
            if (lo >= $BASE) {
                ++hi;
                lo -= $BASE;
            }
            return $reduce(ctx, negative, hi, lo, q);
        }
        return $finish(ctx, negative, $coefficient(ah, a).multiply($coefficient(bh, b)), q);
    }

    public static long $fma(long xl, long xh, Ctx ctx, long yl, long yh, long zl, long zh) {
        if ($signaling(xh) || $signaling(yh)) {
            return $propagate(ctx, xl, xh, yl, yh);
        }
        if ($signaling(zh)) {
            return $quiet(ctx, zl, zh);
        }
        if ($nan(xh) || $nan(yh)) {
            return $propagate(ctx, xl, xh, yl, yh);
        }
        if ($nan(zh)) {
            return $quiet(ctx, zl, zh);
        }
        if (!$finite(xh) || !$finite(yh)) {
            long product = $mul(ctx, xl, xh, yl, yh);
            return $add(ctx, product, ctx.i0, zl, zh);
        }
        if ($infinite(zh)) {
            return $canonical(ctx, zl, zh);
        }
        BigInteger product = $getSignificand(xl, xh).multiply($getSignificand(yl, yh));
        return $sum(ctx, (xh ^ yh) < 0, product, $getExponent(xh) + $getExponent(yh),
                zh < 0, $getSignificand(zl, zh), $getExponent(zh));
    }

    /**
     * Native implementation of:
     *     {@code Dec128 div(Dec128 n)}
     */
    public static long $div(Ctx ctx, long xl, long xh, long yl, long yh) {
        boolean negative = (xh ^ yh) < 0;
        if ($nan(xh) || $nan(yh)) {
            return $propagate(ctx, xl, xh, yl, yh);
        }
        if ($infinite(yh)) {
            return $infinite(xh) ? $special(ctx, false, $NaN_HIGH)
                                 : $zero(ctx, negative, $MIN_EXPONENT);
        }
        if ($infinite(xh) || $isZero(yl, yh)) {
            return $isZero(xl, xh) ? $special(ctx, false, $NaN_HIGH)
                                   : $special(ctx, negative, $POS_INFINITY_HIGH);
        }
        int q = $getExponent(xh) - $getExponent(yh);
        if ($isZero(xl, xh)) {
            return $zero(ctx, negative, q);
        }
        if (xl == yl && (xh << 1) == (yh << 1)) {
            return $pack(ctx, negative, 0, 1, 0);
        }

        long ah = $upper(xl, xh);
        long al = $low(xl);
        long bh = $upper(yl, yh);
        long bl = $low(yl);

        // Normalize both coefficients to 34 digits, so 0.1 < a/b < 10. Bring down
        // eight digits, then nine at a time. This gives 35 or 36 digits including
        // the guard digit, with each quotient chunk strictly below 10^9.
        int ax = $PRECISION - $digits(ah, al);
        int bx = $PRECISION - $digits(bh, bl);
        if (ax >= 18) {
            ah = al * $POW10[ax - 18];
            al = 0;
        } else {
            ah = ah * $POW10[ax] + al / $POW10[18 - ax];
            al = al % $POW10[18 - ax] * $POW10[ax];
        }
        if (bx >= 18) {
            bh = bl * $POW10[bx - 18];
            bl = 0;
        } else {
            bh = bh * $POW10[bx] + bl / $POW10[18 - bx];
            bl = bl % $POW10[18 - bx] * $POW10[bx];
        }
        int preferred = q;
        q += bx - ax;

        long base = 1_000_000_000;
        long upper = 0;
        long lower = 0;
        for (int i = 0; i < 4; ++i) {
            long scale = i == 0 ? 100_000_000 : base;
            long split = i == 0 ? 10_000_000_000L : base;
            // The high limbs alone estimate each chunk to within one unit, since
            // bh is at least 10^15. Correct it using the exact two-limb remainder.
            long digit = (long) ((double) ah * scale / bh);
            long p = bl % base * digit;
            long t = bl / base * digit + p / base;

            // The high products may overflow. Their difference fits in a long
            // because the residual is between -b and 2b.
            ah = ah * scale + al / split - bh * digit - t / base;
            al = al % split * scale - (t % base * base + p % base);
            if (al < 0) {
                --ah;
                al += $BASE;
            }
            if (ah < 0) {
                --digit;
                ah += bh;
                al += bl;
                if (al >= $BASE) {
                    ++ah;
                    al -= $BASE;
                }
            } else if (ah > bh || ah == bh && al >= bl) {
                ++digit;
                ah -= bh;
                al -= bl;
                if (al < 0) {
                    --ah;
                    al += $BASE;
                }
            }
            assert ah >= 0 && (ah < bh || ah == bh && al < bl);
            assert digit >= 0 && digit < base;
            upper = upper * scale + lower / split;
            lower = lower % split * scale + digit;
            q -= i == 0 ? 8 : 9;
            if ((ah | al) == 0 && q <= preferred) {
                // Remove trailing zeros only for exact quotients, stopping at the
                // preferred exponent even if more zeros could be removed.
                while (q < preferred && lower % 10 == 0) {
                    lower = lower / 10 + upper % 10 * ($BASE / 10);
                    upper /= 10;
                    ++q;
                }
                return $reduce(ctx, negative, upper, lower, q);
            }
        }
        return $reduce(ctx, negative, upper, lower, q, true);
    }

    /**
     * Bring down up to nine digits. The estimate is below 10^9 before rounding, so its
     * error is less than one unit. Subtraction modulo 2^64 recovers the exact residual
     * even when both products overflow, since the residual lies between -b and 2b.
     */
    private static long $chunk(long remainder, long scale, long digits, long b) {
        long estimate = (long) (((double) remainder * scale + digits) / b);
        long residual = remainder * scale + digits - estimate * b;
        return residual < 0 ? estimate - 1 : residual >= b ? estimate + 1 : estimate;
    }

    private static long $exact(Ctx ctx, boolean negative, BigInteger c, int q, int preferred) {
        while (q < preferred && !c.testBit(0)) {
            BigInteger[] qr = c.divideAndRemainder(TEN);
            if (qr[1].signum() != 0) {
                break;
            }
            c = qr[0];
            ++q;
        }
        return $finish(ctx, negative, c, q);
    }

    public static long $quotient(long xl, long xh, Ctx ctx, long yl, long yh) {
        if (!$finite(xh) || !$finite(yh) || $isZero(yl, yh)) {
            return $div(ctx, xl, xh, yl, yh);
        }
        boolean negative = (xh ^ yh) < 0;
        int gap = $getExponent(xh) - $getExponent(yh);
        if ($isZero(xl, xh) || gap < -$PRECISION) {
            return $zero(ctx, negative, 0);
        }
        BigInteger a = $getSignificand(xl, xh);
        BigInteger b = $getSignificand(yl, yh);
        if (gap < 0) {
            return $pack(ctx, negative, a.divide(b.multiply($pow10(-gap))), 0);
        }
        // Digits beyond the guard digit only matter if the integral quotient has
        // a nonzero tail. Discard any fractional part before testing that tail.
        int shift = Math.min(gap, 2 * $PRECISION + 1);
        BigInteger[] qr = a.multiply($pow10(shift)).divideAndRemainder(b);
        int tail = gap - shift;
        boolean sticky = tail > 0 && qr[1].signum() != 0 && (tail >= $PRECISION
                || qr[1].multiply($pow10(tail)).compareTo(b) >= 0);
        return $finish(ctx, negative, qr[0], tail, sticky);
    }

    /**
     * Native implementation of:
     *     {@code (Number quotient, Number remainder) divrem(Number n)}
     */
    public static long $divrem(long xl, long xh, Ctx ctx, long yl, long yh) {
        long rl = $remainder(xl, xh, ctx, yl, yh);
        long rh = ctx.i0;
        long ql = $quotient(xl, xh, ctx, yl, yh);
        ctx.i1 = rl;
        ctx.i2 = rh;
        return ql;
    }

    /**
     * Native implementation of:
     *     {@code Number remainder(Number n)}
     */
    public static long $remainder(long xl, long xh, Ctx ctx, long yl, long yh) {
        return $remainder(ctx, xl, xh, yl, yh, false);
    }

    public static long $ieeeRemainder(long xl, long xh, Ctx ctx, long yl, long yh) {
        return $remainder(ctx, xl, xh, yl, yh, true);
    }

    private static long $remainder(Ctx ctx, long xl, long xh, long yl, long yh, boolean nearest) {
        if ($nan(xh) || $nan(yh)) {
            return $propagate(ctx, xl, xh, yl, yh);
        }
        if ($infinite(xh) || $isZero(yl, yh)) {
            return $special(ctx, false, $NaN_HIGH);
        }
        if ($infinite(yh)) {
            return $canonical(ctx, xl, xh);
        }
        int q = $getExponent(yh);
        int gap = $getExponent(xh) - q;
        if (gap == 0) {
            return $alignedRemainder(ctx, xh < 0, $upper(xl, xh), $low(xl),
                    $upper(yl, yh), $low(yl), q, nearest);
        }
        if (gap < -$PRECISION) {
            return $canonical(ctx, xl, xh);
        }
        BigInteger a = $getSignificand(xl, xh);
        BigInteger b = $getSignificand(yl, yh);
        if (gap < 0) {
            b = b.multiply($pow10(-gap));
            q += gap;
        }
        BigInteger modulus = nearest ? b.shiftLeft(1) : b;
        if (gap > 0) {
            a = a.multiply(gap <= 68 ? $pow10(gap) : TEN.modPow(valueOf(gap), modulus));
        }
        BigInteger r = a.remainder(modulus);
        boolean odd = r.compareTo(b) >= 0;
        if (odd) {
            r = r.subtract(b);
        }
        if (nearest) {
            int cmp = r.shiftLeft(1).compareTo(b);
            if (cmp > 0 || cmp == 0 && odd) {
                r = r.subtract(b);
            }
        }
        return $pack(ctx, xh < 0 ^ r.signum() < 0, r.abs(), q);
    }

    /**
     * Reduce two coefficients at the same quantum by binary long division. Each shift
     * crosses the decimal limb boundary exactly because the base is even. The final
     * subtraction gives the quotient's parity for IEEE remainder.
     */
    private static long $alignedRemainder(Ctx ctx, boolean negative, long ah, long al,
                                         long bh, long bl, int q, boolean nearest) {
        boolean odd;
        if ((ah | bh) == 0) {
            odd = (al / bl & 1) != 0;
            al %= bl;
        } else {
            int shifts = 0;
            while (bh < ah || bh == ah && bl < al) {
                bh *= 2;
                bl *= 2;
                if (bl >= $BASE) {
                    ++bh;
                    bl -= $BASE;
                }
                ++shifts;
            }
            while (true) {
                odd = ah > bh || ah == bh && al >= bl;
                if (odd) {
                    ah -= bh;
                    al -= bl;
                    if (al < 0) {
                        --ah;
                        al += $BASE;
                    }
                }
                if (shifts-- == 0) {
                    break;
                }
                bl = bl / 2 + (bh & 1) * ($BASE / 2);
                bh /= 2;
            }
        }
        if (nearest) {
            long hi = bh - ah;
            long lo = bl - al;
            if (lo < 0) {
                --hi;
                lo += $BASE;
            }
            if (ah > hi || ah == hi && (al > lo || al == lo && odd)) {
                return $pack(ctx, !negative, hi, lo, q);
            }
        }
        return $pack(ctx, negative, ah, al, q);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 mod(Dec128 n)}
     */
    public static long $mod(Ctx ctx, long xl, long xh, long yl, long yh) {
        if ($infinite(yh) && !$nan(xh)) {
            return $special(ctx, false, $NaN_HIGH);
        }
        if ($finite(xh) && $finite(yh) && !$isZero(yl, yh) && $upper(yl, yh) == 0) {
            int q = $getExponent(yh);
            int gap = $getExponent(xh) - q;
            long ah = $upper(xl, xh);
            long al = $low(xl);
            long b = $low(yl);
            if (gap < 0) {
                if (-gap > 18 - $digits(b)) {
                    return $modWide(ctx, xl, xh, yl, yh);
                }
                b *= $POW10[-gap];
                q += gap;
            } else if (gap > 18) {
                return $modWide(ctx, xl, xh, yl, yh);
            }

            long r = ah % b;
            if (r == 0) {
                r = al % b;
            } else {
                long base = 1_000_000_000;
                r = r * base + al / base - $chunk(r, base, al / base, b) * b;
                r = r * base + al % base - $chunk(r, base, al % base, b) * b;
            }
            while (gap > 0) {
                int shift = Math.min(gap, 9);
                long scale = $POW10[shift];
                r = r * scale - $chunk(r, scale, 0, b) * b;
                gap -= shift;
            }
            if (r != 0 && (xh ^ yh) < 0) {
                r = b - r;
            }
            return $pack(ctx, yh < 0, 0, r, q);
        }
        return $modWide(ctx, xl, xh, yl, yh);
    }

    private static long $modWide(Ctx ctx, long xl, long xh, long yl, long yh) {
        long rl = $remainder(xl, xh, ctx, yl, yh);
        long rh = ctx.i0;
        if ($nan(rh) || (xh ^ yh) >= 0) {
            return rl;
        }
        if ($isZero(rl, rh)) {
            return $neg(ctx, rl, rh);
        }
        long m = $add(ctx, yl, yh, rl, rh);
        // Ecstasy excludes the divisor even when the corrected result rounds back to it.
        return $compare(m, ctx.i0, yl, yh) == 0 ? $next(yl, yh, ctx, yh < 0) : m;
    }

    // ----- rounding, scaling and adjacent values --------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec128 floor()}
     */
    public static long $floor(long lo, long hi, Ctx ctx) {
        return $round(lo, hi, ctx, Rounding.TowardNegative.$INSTANCE);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 ceil()}
     */
    public static long $ceil(long lo, long hi, Ctx ctx) {
        return $round(lo, hi, ctx, Rounding.TowardPositive.$INSTANCE);
    }

    private static boolean $roundUp(Rounding direction, boolean negative, long quotient,
                                   long remainder, long divisor) {
        if (remainder == 0 || direction instanceof Rounding.TowardZero) {
            return false;
        }
        if (direction instanceof Rounding.TowardPositive) {
            return !negative;
        }
        if (direction instanceof Rounding.TowardNegative) {
            return negative;
        }
        return remainder * 2 > divisor || remainder * 2 == divisor
                && (!(direction instanceof Rounding.TiesToEven) || (quotient & 1) != 0);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 round(Rounding direction = TiesToAway)}
     */
    public static long $round(long lo, long hi, Ctx ctx, Rounding direction) {
        if ($nan(hi)) {
            return $quiet(ctx, lo, hi);
        }
        if ($infinite(hi) || $getExponent(hi) >= 0) {
            return $canonical(ctx, lo, hi);
        }
        return $roundTo(lo, hi, ctx, 0, direction);
    }

    public static long $quantize(long xl, long xh, Ctx ctx, long yl, long yh, Rounding direction) {
        if ($nan(xh) || $nan(yh)) {
            return $propagate(ctx, xl, xh, yl, yh);
        }
        if ($infinite(xh) || $infinite(yh)) {
            return $infinite(xh) && $infinite(yh) ? $canonical(ctx, xl, xh)
                    : $special(ctx, false, $NaN_HIGH);
        }
        return $roundTo(xl, xh, ctx, $getExponent(yh), direction);
    }

    private static long $roundTo(long lo, long hi, Ctx ctx, int q, Rounding direction) {
        long upper = $upper(lo, hi);
        long lower = $low(lo);
        int drop = q - $getExponent(hi);
        if (drop == 0 || (upper | lower) == 0) {
            return $pack(ctx, hi < 0, upper, lower, q);
        }
        if (drop < 0) {
            if ($digits(upper, lower) - drop > $PRECISION) {
                return $special(ctx, false, $NaN_HIGH);
            }
            return $pack(ctx, hi < 0, $coefficient(upper, lower).multiply($pow10(-drop)), q);
        }
        lower = $integerLow(upper, lower, drop, hi < 0,
                direction == null ? Rounding.TiesToAway.$INSTANCE : direction);
        upper = drop >= 18 ? 0 : upper / $POW10[drop];
        if (lower == $BASE) {
            ++upper;
            lower = 0;
        }
        return $pack(ctx, hi < 0, upper, lower, q);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 scaleByPow(Int n)}
     */
    public static long $scaleByPow(long lo, long hi, Ctx ctx, long n) {
        if (!$finite(hi)) {
            return $nan(hi) ? $quiet(ctx, lo, hi) : $canonical(ctx, lo, hi);
        }
        int q = $getExponent(hi) + Math.clamp(n, -2 * $BIAS, 2 * $BIAS);
        return $reduce(ctx, hi < 0, $upper(lo, hi), $low(lo), q);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 nextUp()}
     */
    public static long $nextUp(long lo, long hi, Ctx ctx) {
        return $next(lo, hi, ctx, true);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 nextDown()}
     */
    public static long $nextDown(long lo, long hi, Ctx ctx) {
        return $next(lo, hi, ctx, false);
    }

    private static long $next(long lo, long hi, Ctx ctx, boolean up) {
        if ($nan(hi)) {
            return $quiet(ctx, lo, hi);
        }
        boolean negative = hi < 0;
        boolean increase = up != negative;
        if ($infinite(hi)) {
            return increase ? $canonical(ctx, lo, hi)
                            : $pack(ctx, negative, $LIMIT - 1, $BASE - 1, $MAX_EXPONENT);
        }
        if ($isZero(lo, hi)) {
            return $pack(ctx, !up, 0, 1, $MIN_EXPONENT);
        }
        long upper = $upper(lo, hi);
        long lower = $low(lo);
        int q = $getExponent(hi);
        int shift = Math.min(q - $MIN_EXPONENT, $PRECISION - $digits(upper, lower));
        q -= shift;
        if (shift >= 18) {
            upper = lower * $POW10[shift - 18];
            lower = 0;
        } else if (shift > 0) {
            upper = upper * $POW10[shift] + lower / $POW10[18 - shift];
            lower = lower % $POW10[18 - shift] * $POW10[shift];
        }
        if (increase) {
            if (++lower == $BASE) {
                lower = 0;
                ++upper;
            }
            return $reduce(ctx, negative, upper, lower, q);
        }
        if (lower == 0) {
            if (upper == $LIMIT / 10 && q > $MIN_EXPONENT) {
                return $pack(ctx, negative, $LIMIT - 1, $BASE - 1, q - 1);
            }
            --upper;
            lower = $BASE;
        }
        return $pack(ctx, negative, upper, lower - 1, q);
    }

    // ----- roots ---------------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec128 sqrt()}
     */
    public static long $sqrt(long lo, long hi, Ctx ctx) {
        return $root(lo, hi, ctx, 2);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 cbrt()}
     */
    public static long $cbrt(long lo, long hi, Ctx ctx) {
        return $root(lo, hi, ctx, 3);
    }

    private static long $root(long lo, long hi, Ctx ctx, int degree) {
        if ($nan(hi)) {
            return $quiet(ctx, lo, hi);
        }
        if (degree == 2 && hi < 0 && !$isZero(lo, hi)) {
            return $special(ctx, false, $NaN_HIGH);
        }
        if ($infinite(hi)) {
            return $canonical(ctx, lo, hi);
        }
        int q = $getExponent(hi);
        int preferred = Math.floorDiv(q, degree);
        if ($isZero(lo, hi)) {
            return $zero(ctx, hi < 0, preferred);
        }
        BigInteger c = $getSignificand(lo, hi);
        int e = Math.floorDiv(q + $digits(c) - 1, degree) - $PRECISION + 1;
        BigInteger n = c.multiply($pow10(q - degree * e));
        BigInteger r;
        boolean exact;
        if (degree == 2) {
            BigInteger[] parts = n.sqrtAndRemainder();
            r = parts[0];
            exact = parts[1].signum() == 0;
            if (parts[1].compareTo(r) > 0) {
                r = r.add(ONE);
            }
        } else {
            // Integer Newton iteration from above, followed by an exact midpoint test.
            r = ONE.shiftLeft((n.bitLength() + 2) / 3);
            while (true) {
                BigInteger next = r.shiftLeft(1).add(n.divide(r.multiply(r))).divide(valueOf(3));
                if (next.compareTo(r) >= 0) {
                    break;
                }
                r = next;
            }
            exact = r.pow(3).equals(n);
            if (r.shiftLeft(1).add(ONE).pow(3).compareTo(n.shiftLeft(3)) < 0) {
                r = r.add(ONE);
            }
        }
        return exact ? $exact(ctx, hi < 0, r, e, preferred) : $finish(ctx, hi < 0, r, e);
    }

    // ----- ordering and hashing ------------------------------------------------------------------

    private static int $rank(long hi) {
        return $nan(hi) ? -2 : $finite(hi) ? 0 : hi < 0 ? -1 : 1;
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends Number>
     *             Ordered compare(CompileType value1, CompileType value2)}
     */
    public static int $compare(long xl, long xh, long yl, long yh) {
        if (!$finite(xh) || !$finite(yh)) {
            return Integer.compare($rank(xh), $rank(yh));
        }
        int sign = xh < 0 ? -1 : 1;
        if ($isZero(xl, xh)) {
            return $isZero(yl, yh) ? 0 : yh < 0 ? 1 : -1;
        }
        if ((xh ^ yh) < 0 || $isZero(yl, yh)) {
            return sign;
        }
        long ah = $upper(xl, xh);
        long bh = $upper(yl, yh);
        long al = $low(xl);
        long bl = $low(yl);
        int gap = $getExponent(xh) - $getExponent(yh);
        if (gap != 0) {
            int order = gap + $digits(ah, al) - $digits(bh, bl);
            if (order != 0) {
                return sign * Integer.signum(order);
            }
            if (gap < 0) {
                return -$compare(yl, yh, xl, xh);
            }
            if (gap >= 18) {
                ah = al * $POW10[gap - 18];
                al = 0;
            } else {
                ah = ah * $POW10[gap] + al / $POW10[18 - gap];
                al = al % $POW10[18 - gap] * $POW10[gap];
            }
        }
        return sign * (ah == bh ? Long.compare(al, bl) : Long.compare(ah, bh));
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends Number>
     *             Boolean equals(CompileType value1, CompileType value2)}
     */
    public static boolean $equals(long xl, long xh, long yl, long yh) {
        return xl == yl && xh == yh || $compare(xl, xh, yl, yh) == 0;
    }

    public static boolean $isEqual(long xl, long xh, long yl, long yh) {
        return !$nan(xh) && !$nan(yh) && $equals(xl, xh, yl, yh);
    }

    @Override
    public int $compareForObjectOrder(DecimalFPNumber that) {
        return that instanceof Dec128 dec
                ? $compare($lowBits, $highBits, dec.$lowBits, dec.$highBits)
                : super.$compareForObjectOrder(that);
    }

    @Override
    public int $numericHashCode() {
        return $hashCode($lowBits, $highBits);
    }

    public static int $hashCode(long lo, long hi) {
        if (!$finite(hi) || $isZero(lo, hi)) {
            return $rank(hi);
        }
        long upper = $upper(lo, hi);
        long lower = $low(lo);
        int q = $getExponent(hi);
        while (lower % 10 == 0) {
            lower = lower / 10 + (upper % 10) * ($BASE / 10);
            upper /= 10;
            ++q;
        }
        // Match the normalized BigDecimal hash without constructing a Java decimal.
        long low = upper * $BASE + lower;
        long high = $binaryHigh(upper, lower, low);
        int hash = Hash.of((int) (high >>> 32), 0);
        hash = Hash.of((int) high, hash);
        hash = Hash.of((int) (low >>> 32), hash);
        hash = Hash.of((int) low, hash);
        return Hash.of(-q, hi < 0 ? -hash : hash);
    }

    // ----- FPNumber ------------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Int precision.get()}
     */
    public static long $precision(long lo, long hi, Ctx ctx) {
        return $PRECISION;
    }

    /**
     * Native implementation of:
     *     {@code Int significandBitLength.get()}
     */
    public static long $significandBitLength(long lo, long hi, Ctx ctx) {
        return $SIGNIFICAND_BIT_LENGTH;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber exponent.get()}
     */
    public static IntNumber $exponent(long lo, long hi, Ctx ctx) {
        return Int64.$box($getExponent(hi));
    }

    /**
     * Native implementation of:
     *     {@code IntNumber significand.get()}
     */
    public static IntNumber $significand(long lo, long hi, Ctx ctx) {
        long upper = $upper(lo, $ensureFiniteHighBits(hi));
        long lower = $low(lo);
        long low = upper * $BASE + lower;
        return Int128.$box(low, $binaryHigh(upper, lower, low));
    }

    private static long $binaryHigh(long upper, long lower, long low) {
        return Math.multiplyHigh(upper, $BASE) + (Long.compareUnsigned(low, lower) < 0 ? 1 : 0);
    }

    /**
     * Native implementation of:
     *     {@code (Boolean negative, Int128 significand, Int exponent) split()}
     */
    public static boolean $split(long lo, long hi, Ctx ctx) {
        long upper = $upper(lo, hi);
        long lower = $low(lo);
        ctx.i0 = upper * $BASE + lower;
        ctx.i1 = $binaryHigh(upper, lower, ctx.i0);
        ctx.i2 = $getExponent(hi);
        return hi < 0;
    }

    // ----- integer conversions -------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Int toInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toInt(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return toInt64$FP$p(lo, hi, ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt toUInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toUInt(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return toUInt64$FP$p(lo, hi, ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Byte toByte(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toByte(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return toUInt8$FP$p(lo, hi, ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int8 toInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt8$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(lo, hi, ctx, 8, true, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt16$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(lo, hi, ctx, 16, true, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt32$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(lo, hi, ctx, 32, true, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt64$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return $toInteger(lo, hi, ctx, 64, true, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt128$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return $toInteger(lo, hi, ctx, 128, true, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toNibble$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(lo, hi, ctx, 4, false, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt8$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(lo, hi, ctx, 8, false, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt16$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(lo, hi, ctx, 16, false, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt32$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(lo, hi, ctx, 32, false, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt64$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return $toInteger(lo, hi, ctx, 64, false, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt128$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return $toInteger(lo, hi, ctx, 128, false, checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    public static IntN toIntN$FP$p(long lo, long hi, Ctx ctx, Rounding direction) {
        if (!$finite(hi)) {
            throw $invalidInteger(ctx, $format(lo, hi), true, 0);
        }
        return IntN.$box($toBigInteger(lo, hi, direction));
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    public static UIntN toUIntN$FP$p(long lo, long hi, Ctx ctx, Rounding direction) {
        if (!$finite(hi) || hi < 0) {
            throw $invalidInteger(ctx, $format(lo, hi), false, 0);
        }
        return UIntN.$box($toBigInteger(lo, hi, direction));
    }

    public static long $of(Ctx ctx, boolean negative, BigInteger significand, int exponent) {
        if (significand.signum() < 0) {
            throw new IllegalArgumentException("Negative significand");
        }
        return $finish(ctx, negative, significand, Math.min(exponent, $EMAX + 1));
    }

    public static long $fromLong(Ctx ctx, long value) {
        // split before taking the magnitude so that Long.MIN_VALUE is representable
        return $pack(ctx, value < 0, Math.abs(value / $BASE), Math.abs(value % $BASE), 0);
    }

    public static long $fromUnsignedLong(Ctx ctx, long value) {
        long upper = Long.divideUnsigned(value, $BASE);
        return $pack(ctx, false, upper, value - upper * $BASE, 0);
    }

    public static long $fromBigInteger(Ctx ctx, BigInteger value) {
        return $finish(ctx, value.signum() < 0, value.abs(), 0);
    }

    @Override
    public BigInteger $toBigInteger(Rounding direction) {
        return $toBigInteger($lowBits, $highBits, direction);
    }

    public static BigInteger $toBigInteger(long lo, long hi, Rounding direction) {
        if (!$finite(hi)) {
            throw new ArithmeticException("Non-finite decimal");
        }
        long upper = $upper(lo, hi);
        long lower = $low(lo);
        int  q     = $getExponent(hi);
        if (q < 0) {
            lower = $integerLow(upper, lower, -q, hi < 0, direction);
            upper /= $POW10[Math.min(-q, 18)];
        }
        BigInteger value = $coefficient(upper, lower);
        if (q > 0 && value.signum() != 0) {
            value = value.multiply($pow10(q));
        }
        return hi < 0 ? value.negate() : value;
    }

    /**
     * Remove fractional digits and return the rounded low limb. A carry into the next limb
     * is represented by a low limb equal to $BASE. The caller combines the limbs by addition.
     */
    private static long $integerLow(long upper, long lower, int drop, boolean negative,
            Rounding direction) {
        long quotient;
        long remainder;
        long divisor;
        if (drop <= 18) {
            divisor   = $POW10[drop];
            quotient  = upper % divisor * $POW10[18 - drop] + lower / divisor;
            remainder = lower % divisor;
        } else {
            // retain the contribution of the low limb to an otherwise exact midpoint
            divisor   = $POW10[Math.min(drop - 18, 17)];
            quotient  = upper / divisor;
            remainder = upper % divisor * 10 + (lower == 0 ? 0 : 1);
            divisor  *= 10;
        }
        // integer conversions default to TowardZero
        return direction != null && remainder != 0
                && $roundUp(direction, negative, quotient, remainder, divisor)
                ? quotient + 1 : quotient;
    }

    public static long $toLong(long lo, long hi) {
        if (!$finite(hi)) {
            throw new ArithmeticException("Non-finite decimal");
        }
        return $toInteger(lo, hi, null, 64, true, false, null);
    }

    private static long $toInteger(long lo, long hi, Ctx ctx, int width, boolean signed,
            boolean checked, Rounding direction) {
        // Ecstasy rejects negative inputs to unsigned conversions even when truncating
        boolean negative = hi < 0;
        if (!$finite(hi) || !signed && negative) {
            throw $invalidInteger(ctx, $format(lo, hi), signed, width);
        }
        long upper = $upper(lo, hi);
        long lower = $low(lo);
        int  q     = $getExponent(hi);
        if (q < 0) {
            lower = $integerLow(upper, lower, -q, negative, direction);
            upper /= $POW10[Math.min(-q, 18)];
            q = 0;
        } else if (q > 0) {
            if (upper == 0 && lower == 0 || !checked && q >= width) {
                if (width == 128) {
                    ctx.i0 = 0;
                }
                return 0;
            }
            if (checked && q > 38) {
                throw $invalidInteger(ctx, $format(lo, hi), signed, width);
            }
            if (upper == 0 && q <= 18 && lower <= Long.MAX_VALUE / $POW10[q]) {
                lower *= $POW10[q];
                q = 0;
            }
        }

        if (checked && (upper != 0 || q > 0) || width == 128 && q > 0) {
            BigInteger value = $coefficient(upper, lower).multiply($pow10(q));
            if (negative) {
                value = value.negate();
            }
            if (checked && value.bitLength() > (signed ? width - 1 : width)) {
                throw $invalidInteger(ctx, $format(lo, hi), signed, width);
            }
            return width == 128 ? Int128.$fromBigInteger(ctx, value) : value.longValue();
        }

        long bits = upper * $BASE + lower;
        if (width == 128) {
            // every unscaled coefficient fits in 113 bits
            long high = $binaryHigh(upper, lower, bits);
            ctx.i0 = negative ? ~high + (bits == 0 ? 1 : 0) : high;
            return negative ? -bits : bits;
        }
        if (checked && width < 64) {
            long max = signed ? (1L << (width - 1)) - (negative ? 0 : 1) : (1L << width) - 1;
            if (bits > max) {
                throw $invalidInteger(ctx, $format(lo, hi), signed, width);
            }
        }

        // unchecked conversion only needs the low bits of the scaled value
        while (q > 18) {
            bits *= $BASE;
            q -= 18;
        }
        bits *= $POW10[q];
        bits = (negative ? -bits : bits) << (64 - width);
        return signed ? bits >> (64 - width) : bits >>> (64 - width);
    }

    // ----- decimal conversions -------------------------------------------------------------------

    public static int $toDec32(long lo, long hi) {
        return (int) $narrow(lo, hi, true);
    }

    public static long $toDec64(long lo, long hi) {
        return $narrow(lo, hi, false);
    }

    private static long $narrow(long lo, long hi, boolean small) {
        if (!$finite(hi)) {
            if (small) {
                int sign = hi < 0 ? Integer.MIN_VALUE : 0;
                return sign | ($nan(hi) ? Dec32.$NaN | (int) $encode($low(lo) % 1_000_000)
                                       : Dec32.$POS_INFINITY);
            }
            long sign = hi & Long.MIN_VALUE;
            return sign | ($nan(hi) ? Dec64.$NaN | $encode($low(lo) % $POW10[15])
                                    : Dec64.$POS_INFINITY);
        }

        int  q     = $getExponent(hi);
        long upper = $upper(lo, hi);
        long c     = $low(lo);
        if (upper != 0) {
            // keep 18 digits so even decimal64 discards at least two; the low digit
            // carries the sticky bit without disturbing the rounding digit
            int  drop  = $digits(upper);
            long scale = $POW10[drop];
            long tail  = c % scale;
            c = upper * $POW10[18 - drop] + c / scale;
            if (tail != 0) {
                c |= 1;
            }
            q += drop;
        }
        return small ? Dec32.$of(hi < 0, c, q) : Dec64.$of(hi < 0, c, q);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    public static int toDec32$p(long lo, long hi, Ctx ctx) {
        return $toDec32(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public static long toDec64$p(long lo, long hi, Ctx ctx) {
        return $toDec64(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     */
    public static long toDec128$p(long lo, long hi, Ctx ctx) {
        ctx.i0 = hi;
        return lo;
    }

    @Override
    public int toDec32$p(Ctx ctx) {
        return $toDec32($lowBits, $highBits);
    }

    @Override
    public long toDec64$p(Ctx ctx) {
        return $toDec64($lowBits, $highBits);
    }

    @Override
    public long toDec128$p(Ctx ctx) {
        return toDec128$p($lowBits, $highBits, ctx);
    }

    // ----- binary conversions --------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float16 toFloat16()}
     */
    public static short $toFloat16(long lo, long hi, Ctx ctx) {
        return (short) $toFloat16(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code BFloat16 toBFloat16()}
     */
    public static short $toBFloat16(long lo, long hi, Ctx ctx) {
        return (short) $toBFloat16(lo, hi);
    }

    @Override
    public float toFloat32$p(Ctx ctx) {
        return $toFloat($lowBits, $highBits);
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return $toDouble($lowBits, $highBits);
    }

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double $toDouble(long lo, long hi) {
        return Double.longBitsToDouble($toBits(11, 52, lo, hi));
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float $toFloat(long lo, long hi) {
        return Float.intBitsToFloat((int) $toBits(8, 23, lo, hi));
    }

    public static int $toFloat16(long lo, long hi) {
        return (int) $toBits(5, 10, lo, hi);
    }

    public static int $toBFloat16(long lo, long hi) {
        return (int) $toBits(8, 7, lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 toFloat8e5()}
     */
    public static int $toFloat8e5(long lo, long hi) {
        return (int) $toBits(5, 2, lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Float8e4 toFloat8e4()}
     */
    public static int $toFloat8e4(long lo, long hi) {
        return (int) $toBits(4, 3, lo, hi);
    }

    public static long $fromDouble(Ctx ctx, double value) {
        return $fromBits(ctx, 11, 52, Double.doubleToRawLongBits(value));
    }

    public static long $fromFloat(Ctx ctx, float value) {
        return $fromBits(ctx, 8, 23, Float.floatToRawIntBits(value));
    }

    public static long $fromFloat16(Ctx ctx, int bits) {
        return $fromBits(ctx, 5, 10, bits);
    }

    public static long $fromBFloat16(Ctx ctx, int bits) {
        return $fromBits(ctx, 8, 7, bits);
    }

    public static long $fromFloat8e5(Ctx ctx, int bits) {
        return $fromBits(ctx, 5, 2, bits);
    }

    public static long $fromFloat8e4(Ctx ctx, int bits) {
        return $fromBits(ctx, 4, 3, bits);
    }

    private static long $toBits(int exponentBits, int fractionBits, long lo, long hi) {
        int  bias = (1 << (exponentBits - 1)) - 1;
        long sign = 1L << (exponentBits + fractionBits);
        // E4M3FN saturates at 448 and reserves only the last encoding for NaN
        long overflow = exponentBits == 4 ? 0x7E : sign - (1L << fractionBits);
        long s = hi < 0 ? sign : 0;
        if (!$finite(hi)) {
            return s | ($nan(hi) ? sign - 1 : overflow);
        }

        int  q     = $getExponent(hi);
        long upper = $upper(lo, hi);
        long lower = $low(lo);
        // even a full 34-digit coefficient cannot reach half the smallest double below
        // this range; avoid constructing large powers of five for extreme exponents
        if (upper == 0 && lower == 0 || q < -357) {
            return s;
        }
        if (q > 308) {
            return s | overflow;
        }

        if (fractionBits == 52 && upper == 0 && Math.abs(q) <= 22) {
            double scale = $BINARY_POW10[Math.abs(q)];
            double c = lower;
            double value = q < 0 ? c / scale : c * scale;
            if (q == 0 || (long) c == lower) {
                return s | Double.doubleToRawLongBits(value);
            }
            if (q < 0) {
                // compensate for conversion of a 17- or 18-digit coefficient to double;
                // the exact scale and fused residual leave only rounding errors of the
                // order of an ulp of the correction, well inside the midpoint guard
                long delta = lower - (long) c;
                value += (Math.fma(-value, scale, c) + delta) / scale;
                double residual = Math.fma(-value, scale, c) + delta;
                double step = residual < 0 ? value - Math.nextDown(value) : Math.ulp(value);
                if (Math.abs(residual) < 0.499999 * step * scale) {
                    return s | Double.doubleToRawLongBits(value);
                }
            }
        }
        if (fractionBits == 23 && Math.abs(q) <= 22) {
            // the scale is exact and all finite float candidates are normal; constructing
            // and scaling the coefficient in double costs fewer than eight double ulps;
            // near a float midpoint compute the exact quotient below
            double scale = $BINARY_POW10[Math.abs(q)];
            double c = (double) upper * $BASE + lower;
            double value = q < 0 ? c / scale : c * scale;
            long tail = Double.doubleToRawLongBits(value) & ((1L << 29) - 1);
            if (Math.abs(tail - (1L << 28)) > 8) {
                return s | Float.floatToRawIntBits((float) value);
            }
        }
        return s | $encodeBinary($coefficient(upper, lower), q, bias, fractionBits, overflow);
    }

    /**
     * Write c * 10^q as (n/d) * 2^q. Round the quotient in units of the last bit of the target
     * significand, clamping the exponent before rounding to handle subnormals.
     */
    private static long $encodeBinary(BigInteger n, int q, int bias, int fractionBits,
            long overflow) {
        BigInteger d = BigInteger.ONE;
        if (q < 0) {
            d = $FIVE.pow(-q);
        } else if (q > 0) {
            n = n.multiply($FIVE.pow(q));
        }

        int e = n.bitLength() - d.bitLength();
        if (e < 0 ? n.shiftLeft(-e).compareTo(d) < 0 : n.compareTo(d.shiftLeft(e)) < 0) {
            --e;
        }
        e += q;
        if (e > (bias == 7 ? 8 : bias)) {
            return overflow;
        }
        if (e < -bias - fractionBits) {
            return 0;
        }
        e = Math.max(e, 1 - bias);

        int shift = q + fractionBits - e;
        if (shift > 0) {
            n = n.shiftLeft(shift);
        } else if (shift < 0) {
            d = d.shiftLeft(-shift);
        }
        BigInteger[] qr  = n.divideAndRemainder(d);
        long         m   = qr[0].longValueExact();
        int          cmp = qr[1].shiftLeft(1).compareTo(d);
        if (cmp > 0 || cmp == 0 && (m & 1) != 0) {
            ++m;
        }

        // adding the implicit bit back into the exponent also handles carries and subnormals
        return Math.min(overflow, ((long) (e + bias - 1) << fractionBits) + m);
    }

    private static long $fromBits(Ctx ctx, int exponentBits, int fractionBits, long bits) {
        int bias = (1 << (exponentBits - 1)) - 1;
        long sign = 1L << (exponentBits + fractionBits);
        long implicit = 1L << fractionBits;
        long overflow = exponentBits == 4 ? 0x7E : sign - implicit;
        boolean negative = (bits & sign) != 0;
        long    mag      = bits & (sign - 1);
        if (mag == 0) {
            return $pack(ctx, negative, 0, 0, 0);
        }
        if (mag > overflow || mag == overflow && bias != 7) {
            return $special(ctx, negative, mag == overflow ? $POS_INFINITY_HIGH : $NaN_HIGH);
        }

        int  field = (int) (mag >>> fractionBits);
        long m     = mag & (implicit - 1);
        if (field != 0) {
            m |= implicit;
        }
        int e = Math.max(1, field) - bias - fractionBits;

        // cancel powers of two before converting 2^-k to 5^k * 10^-k
        if (e < 0) {
            int cancel = Math.min(-e, Long.numberOfTrailingZeros(m));
            m >>>= cancel;
            e += cancel;
        }
        if (e >= 0 && e < Long.numberOfLeadingZeros(m)) {
            long c = m << e;
            return $pack(ctx, negative, c / $BASE, c % $BASE, 0);
        }
        if (e < 0 && -e < $POW5.length && m <= Long.MAX_VALUE / $POW5[-e]) {
            long c = m * $POW5[-e];
            return $pack(ctx, negative, c / $BASE, c % $BASE, e);
        }

        BigInteger c = BigInteger.valueOf(m);
        return e < 0
                ? $finish(ctx, negative, c.multiply($FIVE.pow(-e)), e)
                : $finish(ctx, negative, c.shiftLeft(e), 0);
    }

    private static final BigInteger $FIVE  = BigInteger.valueOf(5);
    private static final long[]     $POW5  = new long[28];
    private static final double[]   $BINARY_POW10 = new double[23];

    static {
        $POW5[0] = 1;
        for (int i = 1; i < $POW5.length; ++i) {
            $POW5[i] = $POW5[i - 1] * 5;
        }
        $BINARY_POW10[0] = 1;
        for (int i = 1; i < $BINARY_POW10.length; ++i) {
            $BINARY_POW10[i] = $BINARY_POW10[i - 1] * 10;
        }
    }

    // ----- text interchange ----------------------------------------------------------------------

    public static long $parse(java.lang.String text, Ctx ctx) {
        boolean negative = text.startsWith("-");
        int i = negative || text.startsWith("+") ? 1 : 0;
        int end = text.length();
        if (i < end && Character.isLetter(text.charAt(i))) {
            java.lang.String special = text.substring(i);
            if (special.equalsIgnoreCase("Infinity") || special.equalsIgnoreCase("Inf")) {
                return $special(ctx, negative, $POS_INFINITY_HIGH);
            }
            boolean signal = special.regionMatches(true, 0, "sNaN", 0, 4);
            if (signal || special.regionMatches(true, 0, "NaN", 0, 3)) {
                long upper = 0;
                long payload = 0;
                for (i += signal ? 4 : 3; i < end; ++i) {
                    int digit = text.charAt(i) - '0';
                    upper = upper * 10 + payload / ($BASE / 10);
                    payload = payload % ($BASE / 10) * 10 + digit;
                    if (digit < 0 || digit > 9 || upper >= $LIMIT / 10) {
                        throw new NumberFormatException(text);
                    }
                }
                long t = $encode(upper);
                ctx.i0 = (negative ? $SIGN_BIT : 0) | (signal ? $SNaN_HIGH : $NaN_HIGH) | t >>> 4;
                return t << 60 | $encode(payload);
            }
            throw new NumberFormatException(text);
        }

        boolean point = false;
        boolean digits = false;
        boolean sticky = false;
        long upper = 0;
        long c = 0;
        long q = 0;
        for (; i < end; ++i) {
            char ch = text.charAt(i);
            if (ch == '.' && !point) {
                point = true;
            } else if (ch >= '0' && ch <= '9') {
                digits = true;
                if (point) {
                    --q;
                }
                if (upper < $LIMIT) {
                    upper = upper * 10 + c / ($BASE / 10);
                    c = c % ($BASE / 10) * 10 + ch - '0';
                } else {
                    ++q;
                    sticky |= ch != '0';
                }
            } else {
                break;
            }
        }
        if (!digits) {
            throw new NumberFormatException(text);
        }
        if (i < end) {
            char marker = text.charAt(i++);
            if (marker != 'e' && marker != 'E') {
                throw new NumberFormatException(text);
            }
            boolean minus = i < end && text.charAt(i) == '-';
            if (minus || i < end && text.charAt(i) == '+') {
                ++i;
            }
            if (i == end) {
                throw new NumberFormatException(text);
            }
            long exp = 0;
            for (; i < end; ++i) {
                int digit = text.charAt(i) - '0';
                if (digit < 0 || digit > 9) {
                    throw new NumberFormatException(text);
                }
                exp = Math.min(1L << 32, exp * 10 + digit);
            }
            q += minus ? -exp : exp;
        }
        int exponent = Math.clamp(q, -100_000, 100_000);
        return sticky ? $finish(ctx, negative, $coefficient(upper, c), exponent, true)
                      : $reduce(ctx, negative, upper, c, exponent);
    }

    private static int $length(boolean negative, int n, int q) {
        int sign = negative ? 1 : 0;
        if (q == 0) {
            return sign + n;
        }
        int point = n + q;
        if (q < 0 && point >= -5) {
            return sign + (point <= 0 ? 2 - q : n + 1);
        }
        // Scientific notation includes a signed exponent and, for multiple digits, a point.
        return sign + n + (n > 1 ? 1 : 0) + 2 + $digits(Math.abs(point - 1));
    }

    public static int $stringLength(long lo, long hi) {
        return $finite(hi) ? $length(hi < 0, $digits($upper(lo, hi), $low(lo)), $getExponent(hi))
                           : $toString(lo, hi).length();
    }

    public static java.lang.String $toString(long lo, long hi) {
        boolean negative = hi < 0;
        if ($infinite(hi)) {
            return negative ? "-Infinity" : "Infinity";
        }
        if ($nan(hi)) {
            BigInteger payload = $coefficient($decode(0, hi << 4 | lo >>> 60), $low(lo));
            return (negative ? "-" : "") + ($signaling(hi) ? "sNaN" : "NaN")
                    + (payload.signum() == 0 ? "" : payload);
        }
        int  q     = $getExponent(hi);
        long upper = $upper(lo, hi);
        long c     = $low(lo);
        if (q == 0 && upper == 0) {
            return negative && c == 0 ? "-0" : Long.toString(negative ? -c : c);
        }

        int    n     = $digits(upper, c);
        int    point = n + q;
        char[] text  = new char[$length(negative, n, q)];
        int    i     = text.length;
        if (q > 0 || point < -5) {
            int e = Math.abs(point - 1);
            do {
                text[--i] = (char) ('0' + e % 10);
                e /= 10;
            } while (e > 0);
            text[--i] = point > 1 ? '+' : '-';
            text[--i] = 'E';
            point = 1;
        }
        // Fill from the least significant digit so that zeros in the quantum are preserved.
        int remaining = 18;
        while (n > 0) {
            if (remaining-- == 0) {
                c = upper;
            }
            text[--i] = (char) ('0' + c % 10);
            c /= 10;
            if (--n == point && point > 0) {
                text[--i] = '.';
            }
        }
        if (point <= 0) {
            while (point++ < 0) {
                text[--i] = '0';
            }
            text[--i] = '.';
            text[--i] = '0';
        }
        if (negative) {
            text[--i] = '-';
        }
        assert i == 0;
        return new java.lang.String(text);
    }

    // ----- elementary functions ------------------------------------------------------------------

    // Allow for cancellation in ln(1 + x), powers near one and inverse functions near ±1.
    // These series approximate the result, without a correct-rounding guarantee for every input.
    private static final int $SCALE = 112;
    private static final BigInteger $UNIT = TEN.pow($SCALE);
    private static final BigInteger $SQUARE = $UNIT.multiply($UNIT);
    private static final BigInteger $LN2 = new BigInteger(
            "693147180559945309417232121458176568075500134360255254120680009493393621969" +
            "6947156058633269964186875420014810205");
    private static final BigInteger $LN10 = new BigInteger(
            "230258509299404568401799145468436420760110148862877297603332790096757260967" +
            "73524802359972050895982983419677840422");

    // Keep twice the working precision for ordinary arguments. Only the largest arguments
    // need the rest of the 6272 fractional digits of 2π, loaded on first use below.
    private static final java.lang.String $PERIOD_PREFIX =
            "628318530717958647692528676655900576839433879875021164194988918461563281257" +
            "241799725606965068423413596429617302656461329418768921910116446345071881625" +
            "696223490056820540387704221111928924589790986076392885762195133186689225695";
    private static final BigInteger $PERIOD = new BigInteger($PERIOD_PREFIX);
    private static final BigInteger $FIXED_PI = $PERIOD.divide($UNIT).shiftRight(1);
    private static final BigInteger $HALF_PI = $FIXED_PI.shiftRight(1);
    private static final BigInteger $TO_RADIANS = $FIXED_PI.divide(valueOf(180));
    private static final BigInteger $TO_DEGREES = $ratio($UNIT.multiply(valueOf(180)), $FIXED_PI);
    private static volatile BigInteger $widePeriod;

    // Below 10^-20, cubic and higher terms cannot change the rounded input. For a ratio
    // of two decimals, retain more terms to distinguish values near a rounding midpoint.
    private static final BigInteger $TINY = TEN.pow($SCALE - 20);
    private static final BigInteger $TINY_RATIO = TEN.pow($SCALE - 38);
    private static final BigInteger $LARGE = $UNIT.multiply(valueOf(90));
    private static final BigInteger $EXP_LIMIT = $UNIT.multiply(valueOf(15_000));

    private static BigInteger $fixed(long xl, long xh) {
        int exp = $getExponent(xh) + $SCALE;
        if (exp <= -$PRECISION) {
            return BigInteger.ZERO;
        }
        BigInteger c = $getSignificand(xl, xh);
        if (xh < 0) {
            c = c.negate();
        }
        return exp >= 0 ? c.multiply($pow10(exp)) : c.divide($pow10(-exp));
    }

    private static BigInteger $product(BigInteger a, BigInteger b) {
        return a.multiply(b).divide($UNIT);
    }

    private static BigInteger $ratio(BigInteger a, BigInteger b) {
        return a.multiply($UNIT).divide(b);
    }

    private static long $rounded(Ctx ctx, BigInteger a) {
        return a.signum() == 0 ? $special(ctx, false, $POS_ZERO_MS64BITS)
                               : $finish(ctx, a.signum() < 0, a.abs(), -$SCALE);
    }

    // ----- exponentials and logarithms ----------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec128 exp()}
     */
    public static long $exp(long xl, long xh, Ctx ctx) {
        if ($nan(xh)) {
            return $quiet(ctx, xl, xh);
        }
        if ($infinite(xh)) {
            return $special(ctx, false, xh < 0 ? $POS_ZERO_MS64BITS : $POS_INFINITY_HIGH);
        }
        return $isZero(xl, xh) ? $pack(ctx, false, 0, 1, 0)
                               : $exponential(ctx, $fixed(xl, xh), false, false);
    }

    /**
     * Keep the power of ten separate to retain the full subnormal range. The sign and
     * optional division by two are applied before rounding for pow, sinh and cosh.
     */
    private static long $exponential(Ctx ctx, BigInteger x, boolean negative, boolean halve) {
        if (x.abs().compareTo($EXP_LIMIT) > 0) {
            return x.signum() < 0 ? $pack(ctx, negative, 0, 0, $MIN_EXPONENT)
                                  : $special(ctx, negative, $POS_INFINITY_HIGH);
        }
        BigInteger[] parts = x.divideAndRemainder($LN10);
        BigInteger result = $expReduced(parts[1]);
        return $finish(ctx, negative, halve ? result.shiftRight(1) : result,
                parts[0].intValue() - $SCALE);
    }

    /**
     * Compute exp(x / 256) by Taylor series, then square eight times. Callers ensure |x| ≤ 180.
     */
    private static BigInteger $expReduced(BigInteger x) {
        BigInteger r = x.shiftRight(8);
        BigInteger sum = $UNIT;
        BigInteger term = $UNIT;
        for (int i = 1; term.signum() != 0; i++) {
            term = $product(term, r).divide(valueOf(i));
            sum = sum.add(term);
        }
        for (int i = 0; i < 8; i++) {
            sum = $product(sum, sum);
        }
        return sum;
    }

    /**
     * Native implementation of:
     *     {@code Dec128 log()}
     */
    public static long $log(long xl, long xh, Ctx ctx) {
        return $logarithm(xl, xh, ctx, $UNIT);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 log2()}
     */
    public static long $log2(long xl, long xh, Ctx ctx) {
        return $logarithm(xl, xh, ctx, $LN2);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 log10()}
     */
    public static long $log10(long xl, long xh, Ctx ctx) {
        return $logarithm(xl, xh, ctx, $LN10);
    }

    private static long $logarithm(long xl, long xh, Ctx ctx, BigInteger baseLog) {
        if ($nan(xh)) {
            return $quiet(ctx, xl, xh);
        }
        if ($isZero(xl, xh)) {
            return $special(ctx, true, $POS_INFINITY_HIGH);
        }
        if (xh < 0 || $infinite(xh)) {
            return $special(ctx, false, xh < 0 ? $NaN_HIGH : $POS_INFINITY_HIGH);
        }

        // recognize exact integer results, including all the cohorts of one
        BigInteger c = $getSignificand(xl, xh);
        int exp = $getExponent(xh);
        while (c.mod(TEN).signum() == 0) {
            c = c.divide(TEN);
            exp++;
        }
        if (c.equals(ONE) && (exp == 0 || baseLog.equals($LN10))) {
            return $pack(ctx, exp < 0, 0, Math.abs(exp), 0);
        }
        if (baseLog.equals($LN2) && exp <= 0 && -exp <= c.bitLength()) {
            int shift = c.getLowestSetBit();
            if (c.shiftRight(shift).equals(valueOf(5).pow(-exp))) {
                int result = shift + exp;
                return $pack(ctx, result < 0, 0, Math.abs(result), 0);
            }
        }
        BigInteger ln = $log(c, exp);
        return $rounded(ctx, baseLog.equals($UNIT) ? ln : $ratio(ln, baseLog));
    }

    /**
     * Reduce the coefficient to m in [1, 2) using its highest bit, then use
     * ln(m) = 2 atanh((m - 1) / (m + 1)). The series argument is at most 1/3.
     */
    private static BigInteger $log(BigInteger coeff, int exp) {
        int bit = coeff.bitLength() - 1;
        BigInteger power = ONE.shiftLeft(bit);
        BigInteger t = $ratio(coeff.subtract(power), coeff.add(power));
        return $oddSeries(t, false).shiftLeft(1).add($LN2.multiply(valueOf(bit)))
                .add($LN10.multiply(valueOf(exp)));
    }

    /**
     * Sum x + x³/3 + x⁵/5 + … for atanh, or the alternating series for atan.
     */
    private static BigInteger $oddSeries(BigInteger x, boolean alternate) {
        BigInteger step = $product(x, x);
        if (alternate) {
            step = step.negate();
        }
        BigInteger sum = x;
        BigInteger power = x;
        for (int i = 3; power.signum() != 0; i += 2) {
            power = $product(power, step);
            sum = sum.add(power.divide(valueOf(i)));
        }
        return sum;
    }

    /**
     * Native implementation of:
     *     {@code Dec128 pow(Dec128 n)}
     */
    public static long $pow(long xl, long xh, Ctx ctx, long yl, long yh) {
        if ($signaling(xh) || $signaling(yh)) {
            return $propagate(ctx, xl, xh, yl, yh);
        }
        if ($isZero(yl, yh) || $nan(yh) && !$nan(xh)
                && $compare(xl, xh, 1, $POS_ZERO_MS64BITS) == 0) {
            return $pack(ctx, false, 0, 1, 0);
        }
        if ($nan(xh) || $nan(yh)) {
            return $propagate(ctx, xl, xh, yl, yh);
        }
        if ($infinite(yh)) {
            int cmp = $compare(xl, xh & Long.MAX_VALUE, 1, $POS_ZERO_MS64BITS);
            return cmp == 0 ? $pack(ctx, false, 0, 1, 0)
                    : $special(ctx, false, (cmp < 0) == (yh < 0)
                            ? $POS_INFINITY_HIGH : $POS_ZERO_MS64BITS);
        }

        // preserve parity even for integral powers that do not fit in a long
        BigInteger n = $getSignificand(yl, yh);
        int exp = $getExponent(yh);
        while (exp < 0 && n.mod(TEN).signum() == 0) {
            n = n.divide(TEN);
            exp++;
        }
        boolean negative = xh < 0 && exp == 0 && n.testBit(0);
        if ($isZero(xl, xh) || $infinite(xh)) {
            return $special(ctx, negative, $isZero(xl, xh) == (yh < 0)
                    ? $POS_INFINITY_HIGH : $POS_ZERO_MS64BITS);
        }
        if (xh < 0 && exp < 0) {
            return $special(ctx, false, $NaN_HIGH);
        }
        if (exp == -1 && n.equals(valueOf(5)) && yh >= 0) {
            return $sqrt(xl, xh, ctx);
        }
        if (exp == 1 && n.compareTo(valueOf(6)) <= 0) {
            n = n.multiply(TEN);
            exp--;
        }
        if (exp == 0 && n.compareTo(valueOf(64)) <= 0) {
            int power = n.intValue();
            if (power == 1) {
                return yh < 0 ? $div(ctx, 1, $POS_ZERO_MS64BITS, xl, xh)
                              : $canonical(ctx, xl, xh);
            }
            if (power == 2 && yh >= 0) {
                return $mul(ctx, xl, xh, xl, xh);
            }
            return $integerPower(ctx, negative, xl, xh, yh < 0 ? -power : power);
        }
        if ($compare(xl, xh & Long.MAX_VALUE, 1, $POS_ZERO_MS64BITS) == 0) {
            return $pack(ctx, negative, 0, 1, 0);
        }

        BigInteger ln = $log($getSignificand(xl, xh), $getExponent(xh));
        return $exponential(ctx, $product(ln, $fixed(yl, yh)), negative, false);
    }

    /**
     * Compute small integer powers exactly, including halfway cases. For negative powers
     * keep at least two guard digits and account for the remainder in the final rounding.
     */
    private static long $integerPower(Ctx ctx, boolean negative, long xl, long xh, int n) {
        int exp = $getExponent(xh) * n;
        BigInteger c = $getSignificand(xl, xh).pow(Math.abs(n));
        if (n > 0) {
            return $finish(ctx, negative, c, exp);
        }

        int digits = $digits(c) + $PRECISION + 1;
        BigInteger[] parts = $pow10(digits).divideAndRemainder(c);
        exp -= digits;
        c = parts[0];
        if (parts[1].signum() != 0) {
            return $finish(ctx, negative, c, exp, true);
        }
        while (c.mod(TEN).signum() == 0) {
            c = c.divide(TEN);
            exp++;
        }
        return $finish(ctx, negative, c, exp);
    }

    // ----- trigonometric functions ---------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec128 sin()}
     */
    public static long $sin(long xl, long xh, Ctx ctx) {
        if (!$finite(xh)) {
            return $nan(xh) ? $quiet(ctx, xl, xh) : $special(ctx, false, $NaN_HIGH);
        }
        BigInteger a = $fixed(xl, xh);
        return a.abs().compareTo($TINY) < 0 ? $canonical(ctx, xl, xh)
                : $rounded(ctx, $sinCos($reduceAngle(a), false));
    }

    /**
     * Native implementation of:
     *     {@code Dec128 cos()}
     */
    public static long $cos(long xl, long xh, Ctx ctx) {
        if (!$finite(xh)) {
            return $nan(xh) ? $quiet(ctx, xl, xh) : $special(ctx, false, $NaN_HIGH);
        }
        return $isZero(xl, xh) ? $pack(ctx, false, 0, 1, 0)
                : $rounded(ctx, $sinCos($reduceAngle($fixed(xl, xh)), true));
    }

    /**
     * Native implementation of:
     *     {@code Dec128 tan()}
     */
    public static long $tan(long xl, long xh, Ctx ctx) {
        if (!$finite(xh)) {
            return $nan(xh) ? $quiet(ctx, xl, xh) : $special(ctx, false, $NaN_HIGH);
        }
        BigInteger a = $fixed(xl, xh);
        if (a.abs().compareTo($TINY) < 0) {
            return $canonical(ctx, xl, xh);
        }
        a = $reduceAngle(a);
        return $rounded(ctx, $ratio($sinCos(a, false), $sinCos(a, true)));
    }

    /**
     * Reduce to [-π, π]. Scaling both operands before the remainder preserves the phase
     * even after removing 6145 integer digits from the largest finite argument.
     */
    private static BigInteger $reduceAngle(BigInteger a) {
        if (a.abs().compareTo($FIXED_PI) > 0) {
            if (a.abs().compareTo($SQUARE) < 0) {
                a = a.multiply($UNIT).remainder($PERIOD).divide($UNIT);
            } else {
                BigInteger widen = $pow10(6272 - $SCALE);
                a = a.multiply(widen).remainder($getWidePeriod()).divide(widen);
            }
            if (a.abs().compareTo($FIXED_PI) > 0) {
                a = a.subtract($FIXED_PI.shiftLeft(1).multiply(valueOf(a.signum())));
            }
        }
        return a;
    }

    /**
     * The exact integer floor(2π × 10^6272). Defer its construction until an argument
     * exceeds the range of the shorter period.
     */
    private static BigInteger $getWidePeriod() {
        BigInteger period = $widePeriod;
        if (period == null) {
            period = new BigInteger($PERIOD_PREFIX +
                    "129646757356633054240381829129713384692069722090865329642678721452049828" +
                    "254744917401321263117634976304184192565850818343072873578518072002266106" +
                    "109764093304276829390388302321886611454073151918390618437223476386522358" +
                    "621023709614892475992549913470377150544978245587636602389825966734672488" +
                    "131328617204278989279044947438140435972188740554107843435258635350476934" +
                    "963693533881026400113625429052712165557154268551557921834727435744293688" +
                    "180244990686029309917074210158455937851784708403991222425804392172806883" +
                    "631962725954954261992103741442269999999674595609990211946346563219263719" +
                    "004891891069381660528504461650668937007052386237634202000627567750577317" +
                    "506641676284123435533829460719650698085751093746231912572776470757518750" +
                    "391556371556106434245361322600385575322239181843284039787619051440213097" +
                    "172655773187230676365593646060390407060370593799154724519882778249944355" +
                    "056695826303114971448490830139190165906623372345571177815019676350927492" +
                    "987863851012080185540334227801969764802571672320712741532020942036388591" +
                    "119239789353567489889651075954945369420809506929241609336851813898258662" +
                    "735405797830420950432411393204811607630038702250676486007117528049499294" +
                    "652782839854520853984559356470956327201868344328243984917263006057236594" +
                    "911141349967701098917717385399138185442159501860591064233068997440551192" +
                    "047296133099823976366959550713273961485308505572510363683514934578195554" +
                    "558760016329412003229049838434643442954470028288394713709632272231470510" +
                    "426695148369893687704664781478828666909552483372503796713897112419843844" +
                    "436854510050851377534358098920330693360997725446558357217156876765593595" +
                    "336290820190776757272190136012845025041023478596979216825697725389120848" +
                    "393057004442132237261348855724407838989009424742757392191272874383457493" +
                    "552931514792482778173166529199162678095605518019893152815790253893679670" +
                    "519141965164524104497881545343895653696520295398180528027278887491061013" +
                    "640699250490349879930286285961838131850187444339292303141971677482119577" +
                    "191954595099786032350785693627653736773788554831198371185049190791886209" +
                    "994504936169197454728939169730767347244525219824921610248776878090248827" +
                    "309952556159543138287199540025923217888338973711169681270684414445165697" +
                    "729631691205701203368547890453493535779050427704509990933345564797291319" +
                    "223270977246115491299607118726913634864822503015213895890219319218805045" +
                    "775942178629133827373445749788112020300661723585736184174952183564987717" +
                    "801942981935197052273109956378625956964336599789744531760971512802854095" +
                    "511026475928290304749246872908571688959053173564210228270947147904622685" +
                    "433220427193907246288590496987437422029153080718055986880748401462115707" +
                    "812439677489561695697936664289142773750388701286043690638209696201074122" +
                    "936134983855638239587990412283932685750888128749024743638435999678203183" +
                    "912362935028538247949788181437298846392313589041619029310045046320776386" +
                    "028418752427571191327787557416607813958415469344436512519932300284300613" +
                    "607689546909840521082933185040299488570146503733200426486817638142097266" +
                    "346929930290781159253712201101621331759399632714947276810514291820579412" +
                    "828022194241256087807951903135431540084067573987201446111752635271884374" +
                    "625029424106585638365237225173464315839682969765832894121915054139144418" +
                    "351342334458219633818305603470134254971664457436704187079314502421671583" +
                    "027397641828884201350206693422062825342227398173170327966300394033030233" +
                    "703428753152367031130176981997971996477469105666327101529583707178645237" +
                    "097926426586617971412840935051814183096283309971892327436054196398861984" +
                    "897791514256578118464665219459942416886714653097876478238651949273346116" +
                    "720828562776606407649807517970487488340582655312361875468880614149384224" +
                    "038260406607603952422022008985864303216848897192753396779045736956624710" +
                    "531642628991537145248668837860793728524868215464539560561463783088220208" +
                    "936465054324021053045442233207933311461850942211157075269336413062197930" +
                    "538372411295386251411727132403711620145872131975297223582090669770069222" +
                    "731537350649888333607925315957543711216910593082533081706122868886371735" +
                    "395029132281360140047575531826880342549894084112446107798912262814225400" +
                    "081570946653987816290932929176159454165336612686571757139661047161786613" +
                    "151481359091432755050840422991152316280050025245718826043294310195851846" +
                    "198159309475225103531350271503565933290955834900225992297806092798942659" +
                    "242146808750379147192291780387794262235808595657129500640639738302805741" +
                    "617198096021882429444263589529554524482850970908066431437061228457627517" +
                    "008612664350365959732447434431832154333850949747797330989890022930812568" +
                    "673278758007953853134429277061347219314241836152766543328325497776015738" +
                    "512058045694420806344237216408380008459323423927558426751502299190031320" +
                    "992637258945309472850461635407350318134700470145670811340807734870272444" +
                    "495431783009906196889786661926817561538651987956108386828947548836852625" +
                    "972161997773748265209443139032479317291460432631963863903347076259483354" +
                    "589573448458493087336019613538564765613799280096487080740283262993179588" +
                    "184864757938141395588447250164433779147675972460031875529433024578715720" +
                    "317632351156594704668920856302525440746862930639555483206398133108375279" +
                    "585866883904308268379897088946913476632499868382636296185555420772775468" +
                    "635441509130906441554184240381033219256098185272039519765632266463332730" +
                    "572386533726721254713526070895525607009015544710942117190974055816287124" +
                    "802903436124928725358912255063626815666067250846556788995076487441167062" +
                    "295423985212762669355375939194061966782615421974081718267492828856455452" +
                    "693189409491756955744038554305614635358154143144268894612114014669848738" +
                    "622767009863262568085024385130359613882270560262940260956328757703705818" +
                    "570904023316786839312426982868319125173173114110538099304197160677014448" +
                    "529658794571695663261155551213777528924964937158520790705546960609605801" +
                    "175215165020949418328792272535208985125484084166417132238125090867442630" +
                    "719169013754492058032375335904812326850451543908583259838612910755982807" +
                    "468086575052577792799175895145834928527149105081581829027142227388218238" +
                    "786503821520416504052375970637754116859451833556262993980180384233943474" +
                    "556953694537216980067540484858330260100103366467287007790340597878446690");
            $widePeriod = period;
        }
        return period;
    }

    /**
     * Evaluate the sine or cosine series on [-π, π].
     */
    private static BigInteger $sinCos(BigInteger angle, boolean cosine) {
        BigInteger step = $product(angle, angle).negate();
        BigInteger term = cosine ? $UNIT : angle;
        BigInteger sum = term;
        for (int i = cosine ? 2 : 3; term.signum() != 0; i += 2) {
            term = $product(term, step).divide(valueOf(i * (i - 1)));
            sum = sum.add(term);
        }
        return sum;
    }

    /**
     * Native implementation of:
     *     {@code Dec128 asin()}
     */
    public static long $asin(long xl, long xh, Ctx ctx) {
        return $inverse(xl, xh, ctx, false);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 acos()}
     */
    public static long $acos(long xl, long xh, Ctx ctx) {
        return $inverse(xl, xh, ctx, true);
    }

    private static long $inverse(long xl, long xh, Ctx ctx, boolean cosine) {
        if ($nan(xh)) {
            return $quiet(ctx, xl, xh);
        }
        if ($compare(xl, xh & Long.MAX_VALUE, 1, $POS_ZERO_MS64BITS) > 0) {
            return $special(ctx, false, $NaN_HIGH);
        }

        BigInteger a = $fixed(xl, xh).abs();
        if (!cosine && a.compareTo($TINY) < 0) {
            return $canonical(ctx, xl, xh);
        }
        BigInteger b = $SQUARE.subtract(a.multiply(a)).sqrt();
        BigInteger angle = b.signum() == 0 ? $HALF_PI : $atan($ratio(a, b));
        if (xh < 0) {
            angle = angle.negate();
        }
        return $rounded(ctx, cosine ? $HALF_PI.subtract(angle) : angle);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 atan()}
     */
    public static long $atan(long xl, long xh, Ctx ctx) {
        if ($nan(xh)) {
            return $quiet(ctx, xl, xh);
        }
        BigInteger angle;
        if ($infinite(xh)) {
            angle = $HALF_PI;
        } else {
            BigInteger a = $fixed(xl, xh).abs();
            if (a.compareTo($TINY) < 0) {
                return $canonical(ctx, xl, xh);
            }
            angle = $atan(a);
        }
        return $rounded(ctx, xh < 0 ? angle.negate() : angle);
    }

    /**
     * The Ecstasy receiver is the x coordinate, and its argument is y.
     */
    public static long $atan2(long xl, long xh, Ctx ctx, long yl, long yh) {
        if ($nan(xh) || $nan(yh)) {
            return $propagate(ctx, xl, xh, yl, yh);
        }
        BigInteger angle;
        if ($infinite(xh) && $infinite(yh)) {
            angle = $HALF_PI.shiftRight(1);
        } else if ($isZero(yl, yh) || $infinite(xh)) {
            if (xh >= 0) {
                return $special(ctx, yh < 0, $POS_ZERO_MS64BITS);
            }
            angle = BigInteger.ZERO;
        } else if ($isZero(xl, xh) || $infinite(yh)) {
            angle = $HALF_PI;
        } else {
            // scale the ratio, since either coordinate on its own could be subnormal
            int exp = $getExponent(yh) - $getExponent(xh);
            if (exp >= $PRECISION + 38) {
                angle = $HALF_PI;
            } else {
                BigInteger t = $ratio($getSignificand(yl, yh), $getSignificand(xl, xh));
                BigInteger r = exp <= -$PRECISION - 38 ? BigInteger.ZERO
                        : exp >= 0 ? t.multiply($pow10(exp)) : t.divide($pow10(-exp));
                if (xh >= 0 && r.compareTo($TINY_RATIO) < 0) {
                    // at a rounding midpoint atan(r) lies strictly below the positive ratio
                    return $finish(ctx, yh < 0, t.subtract(ONE), exp - $SCALE);
                }
                angle = $atan(r);
            }
        }
        if (xh < 0) {
            angle = $FIXED_PI.subtract(angle);
        }
        return $rounded(ctx, yh < 0 ? angle.negate() : angle);
    }

    /**
     * Reduce a nonnegative argument to [−1/3, 1/2] using reciprocal and π/4 identities.
     */
    private static BigInteger $atan(BigInteger x) {
        boolean reciprocal = x.compareTo($UNIT) > 0;
        if (reciprocal) {
            x = $ratio($UNIT, x);
        }
        boolean shift = x.compareTo($UNIT.shiftRight(1)) > 0;
        if (shift) {
            x = $ratio(x.subtract($UNIT), x.add($UNIT));
        }
        BigInteger result = $oddSeries(x, true);
        if (shift) {
            result = $HALF_PI.shiftRight(1).add(result);
        }
        return reciprocal ? $HALF_PI.subtract(result) : result;
    }

    /**
     * Native implementation of:
     *     {@code Dec128 deg2rad()}
     */
    public static long $deg2rad(long xl, long xh, Ctx ctx) {
        return $convertAngle(xl, xh, ctx, $TO_RADIANS);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 rad2deg()}
     */
    public static long $rad2deg(long xl, long xh, Ctx ctx) {
        return $convertAngle(xl, xh, ctx, $TO_DEGREES);
    }

    private static long $convertAngle(long xl, long xh, Ctx ctx, BigInteger scale) {
        if ($nan(xh)) {
            return $quiet(ctx, xl, xh);
        }
        if ($isZero(xl, xh) || $infinite(xh)) {
            return $canonical(ctx, xl, xh);
        }
        return $finish(ctx, xh < 0, $getSignificand(xl, xh).multiply(scale),
                $getExponent(xh) - $SCALE);
    }

    // ----- hyperbolic functions -----------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec128 sinh()}
     */
    public static long $sinh(long xl, long xh, Ctx ctx) {
        return $hyperbolic(xl, xh, ctx, false);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 cosh()}
     */
    public static long $cosh(long xl, long xh, Ctx ctx) {
        return $hyperbolic(xl, xh, ctx, true);
    }

    private static long $hyperbolic(long xl, long xh, Ctx ctx, boolean cosine) {
        if ($nan(xh)) {
            return $quiet(ctx, xl, xh);
        }
        if ($infinite(xh)) {
            return $special(ctx, !cosine && xh < 0, $POS_INFINITY_HIGH);
        }
        if ($isZero(xl, xh)) {
            return cosine ? $pack(ctx, false, 0, 1, 0) : $canonical(ctx, xl, xh);
        }
        BigInteger a = $fixed(xl, xh).abs();
        if (a.compareTo($LARGE) > 0) {
            // the relative contribution from exp(-a) is less than exp(-180)
            return $exponential(ctx, a, !cosine && xh < 0, true);
        }
        if (!cosine && a.compareTo($TINY) < 0) {
            return $canonical(ctx, xl, xh);
        }
        BigInteger exp = $expReduced(a);
        BigInteger inv = $SQUARE.divide(exp);
        BigInteger result = (cosine ? exp.add(inv) : exp.subtract(inv)).shiftRight(1);
        return $finish(ctx, !cosine && xh < 0, result, -$SCALE);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 tanh()}
     */
    public static long $tanh(long xl, long xh, Ctx ctx) {
        if ($nan(xh)) {
            return $quiet(ctx, xl, xh);
        }
        if ($finite(xh)) {
            BigInteger a = $fixed(xl, xh).abs();
            if (a.compareTo($TINY) < 0) {
                return $canonical(ctx, xl, xh);
            }
            if (a.compareTo($LARGE) <= 0) {
                BigInteger exp = $expReduced(a.shiftLeft(1));
                BigInteger result = $ratio(exp.subtract($UNIT), exp.add($UNIT));
                return $finish(ctx, xh < 0, result, -$SCALE);
            }
        }
        return $pack(ctx, xh < 0, 0, 1, 0);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 asinh()}
     */
    public static long $asinh(long xl, long xh, Ctx ctx) {
        if (!$finite(xh)) {
            return $nan(xh) ? $quiet(ctx, xl, xh) : $canonical(ctx, xl, xh);
        }
        return $inverseHyperbolic(xl, xh, ctx, false);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 acosh()}
     */
    public static long $acosh(long xl, long xh, Ctx ctx) {
        if ($nan(xh)) {
            return $quiet(ctx, xl, xh);
        }
        if ($infinite(xh)) {
            return $special(ctx, false, xh < 0 ? $NaN_HIGH : $POS_INFINITY_HIGH);
        }
        int cmp = $compare(xl, xh, 1, $POS_ZERO_MS64BITS);
        if (cmp <= 0) {
            return $special(ctx, false, cmp == 0 ? $POS_ZERO_MS64BITS : $NaN_HIGH);
        }
        return $inverseHyperbolic(xl, xh, ctx, true);
    }

    private static long $inverseHyperbolic(long xl, long xh, Ctx ctx, boolean cosine) {
        int exp = $getExponent(xh);
        BigInteger result;
        if (exp >= 40 && !$isZero(xl, xh)) {
            // for |x| ≥ 10^40 both magnitudes differ from ln(2|x|) by less than 10^-80
            result = $log($getSignificand(xl, xh).shiftLeft(1), exp);
        } else {
            BigInteger a = $fixed(xl, xh).abs();
            if (!cosine && a.compareTo($TINY) < 0) {
                return $canonical(ctx, xl, xh);
            }
            BigInteger square = a.multiply(a);
            BigInteger root = (cosine ? square.subtract($SQUARE) : square.add($SQUARE)).sqrt();
            result = $log(a.add(root), -$SCALE);
        }
        return $finish(ctx, xh < 0, result, -$SCALE);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 atanh()}
     */
    public static long $atanh(long xl, long xh, Ctx ctx) {
        if ($nan(xh)) {
            return $quiet(ctx, xl, xh);
        }
        int cmp = $compare(xl, xh & Long.MAX_VALUE, 1, $POS_ZERO_MS64BITS);
        if (cmp > 0) {
            return $special(ctx, false, $NaN_HIGH);
        }
        if (cmp == 0) {
            return $special(ctx, xh < 0, $POS_INFINITY_HIGH);
        }
        BigInteger a = $fixed(xl, xh).abs();
        if (a.compareTo($TINY) < 0) {
            return $canonical(ctx, xl, xh);
        }
        BigInteger ln = $log($UNIT.add(a), 0).subtract($log($UNIT.subtract(a), 0));
        return $finish(ctx, xh < 0, ln.shiftRight(1), -$SCALE);
    }

    @Override
    public int $getByteLength() {
        return $BYTE_LENGTH;
    }

    @Override
    public int $getByte(int i) {
        return $getByte(i, $lowBits, $highBits);
    }

    @Override
    protected int $leftmost7Bits() {
        return (int) ($highBits >>> 57);
    }

    @Override
    public boolean $isZero() {
        return $isZero($lowBits, $highBits);
    }

    public BigInteger $getSignificand() {
        return $getSignificand($lowBits, $highBits);
    }

    public int $getExponent() {
        return $getExponent($highBits);
    }

    // ----- BigDecimal interop --------------------------------------------------------------------

    @Override
    public BigDecimal $toBigDecimal() {
        BigDecimal dec = $dec;
        if (dec == null && $finite($highBits)) {
            $dec = dec = $toBigDecimal($lowBits, $highBits);
        }
        return dec;
    }

    public static BigDecimal $toBigDecimal(long lo, long hi) {
        if (!$finite(hi)) {
            throw new IllegalArgumentException("Not a finite value");
        }
        long upper = $upper(lo, hi);
        long lower = $low(lo);
        int scale = -$getExponent(hi);
        if (upper == 0) {
            return BigDecimal.valueOf(hi < 0 ? -lower : lower, scale);
        }
        BigInteger c = $coefficient(upper, lower);
        return new BigDecimal(hi < 0 ? c.negate() : c, scale);
    }

    public static long $toLongBits(Ctx ctx, BigDecimal dec) {
        dec = dec.round(MathContext.DECIMAL128);
        int q = -dec.scale();
        if (q < $MIN_EXPONENT || q > $MAX_EXPONENT) {
            if (q > $MAX_EXPONENT && q <= $EMAX && q + dec.precision() <= $EMAX + 1) {
                return $finish(ctx, dec.signum() < 0, dec.unscaledValue().abs(), q);
            }
            throw new OutOfBounds(ctx).$init(ctx, "Dec128 exponent out of range: " + q);
        }
        if (dec.precision() <= 18) {
            long c = dec.scaleByPowerOfTen(dec.scale()).longValueExact();
            return $pack(ctx, c < 0, 0, Math.abs(c), q);
        }
        return $pack(ctx, dec.signum() < 0, dec.unscaledValue().abs(), q);
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int hashCode() {
        return ((int) ($highBits >>> 32)) ^ (int) $highBits ^ ((int) ($lowBits >>> 32)) ^ (int) $lowBits;
    }

    @Override
    public boolean equals(java.lang.Object obj) {
        return obj instanceof Dec128 that &&
                this.$highBits == that.$highBits && this.$lowBits == that.$lowBits;
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * Test the passed high 64 bits of a 128-bit decimal to ensure that they are finite; if they are
     * not, throw an exception.
     *
     * @param nHBits  the high 64 bits of a 128-bit IEEE-754-2008 decimal value
     *
     * @return the high 64 bits of a finite 128-bit IEEE-754-2008 decimal value
     *
     * @throws NumberFormatException if the decimal is either a NaN or an Infinity value
     */
    private static long $ensureFiniteHighBits(long nHBits) {
        if ((nHBits & $G0_G3_MASK) == $G0_G3_MASK) {
            throw new NumberFormatException("Not a finite value");
        }
        return nHBits;
    }
}
