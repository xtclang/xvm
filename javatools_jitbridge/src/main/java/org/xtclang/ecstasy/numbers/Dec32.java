package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.OutOfBounds;
import org.xtclang.ecstasy.nException;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

import org.xvm.util.Hash;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.TEN;
import static java.math.BigInteger.valueOf;

/**
 * Native Dec32 wrapper and IEEE 754 decimal32 operations.
 */
public class Dec32 extends DecimalFPNumber {
    /**
     * The sign bit for a 32-bit IEEE 754 decimal.
     */
    private static final int $SIGN_BIT = 0x80000000;

    /**
     * The amount to shift the G3 bit of a 32-bit IEEE 754 decimal.
     */
    private static final int $G3_SHIFT = 27;

    /**
     * The bit mask for the G0-G3 bits of a 32-bit IEEE 754 decimal.
     */
    private static final int $G0_G3_MASK = 0b1111 << $G3_SHIFT;

    /**
     * The amount to shift the G4 bit of a 32-bit IEEE 754 decimal.
     */
    private static final int $G4_SHIFT = 26;

    /**
     * The value for the G0-G4 bits of a 32-bit IEEE 754 decimal that indicate that the decimal
     * value is infinite.
     */
    private static final int $G0_G4_INF = 0b11110 << $G4_SHIFT;

    /**
     * The amount to shift the G5 bit of a 32-bit IEEE 754 decimal.
     */
    private static final int $G5_SHIFT = 25;

    /**
     * The value of the G5 bit that indicates that a 32-bit IEEE 754 decimal is a signaling NaN if
     * the decimal is a NaN.
     */
    private static final int $G5_SIGNAL = 1 << $G5_SHIFT;

    /**
     * The decimal value for positive infinity.
     */
    public static final int $POS_INFINITY = $G0_G4_INF;

    /**
     * The decimal value for negative infinity.
     */
    public static final int $NEG_INFINITY = $SIGN_BIT | $G0_G4_INF;

    /**
     * The value for the G0-G4 bits of a 32-bit IEEE 754 decimal that indicate that the decimal
     * value is "Not a Number" (NaN).
     */
    private static final int $G0_G4_NAN = 0b11111 << $G4_SHIFT;

    /**
     * The decimal value for a "quiet" Not-A-Number (NaN).
     */
    public static final int $NaN = $G0_G4_NAN;

    /**
     * The decimal value for a signaling Not-A-Number (NaN).
     */
    public static final int $SNaN = $G0_G4_NAN | $G5_SIGNAL;

    /**
     * The value of this IEEE-754-2008 32-bit decimal contained in an {@code int}.
     */
    public final int $bits;

    /**
     * Construct a decimal value from a Java <code>int</code> whose format is that of an IEEE-754-2008
     * 32-bit decimal.
     *
     * @param bits  a 32-bit Java <code>int</code> containing the bits of an IEEE-754-2008 decimal
     */
    public Dec32(int bits) {
        $bits = bits;
    }

    public static Dec32 $box(int value) {
        return new Dec32(value);
    }

    // Ecstasy prints negative zero without a scale and NaNs without a sign or payload.
    private static java.lang.String $format(int bits) {
        if ($isNaN(bits)) {
            return $isSignalingNaN(bits) ? "sNaN" : "NaN";
        }
        return bits < 0 && $isZero(bits) ? "-0" : $toString(bits);
    }

    @Override
    public java.lang.String toString() {
        return $format($bits);
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(int thi$, Ctx ctx) {
        return String.of(ctx, $format(thi$));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(int thi$, Ctx ctx) {
        return $isNaN(thi$) || thi$ < 0 && $isZero(thi$)
                ? $format(thi$).length() : $stringLength(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public static AppenderᐸCharᐳ appendTo$p(
            int thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        java.lang.String text = $format(thi$);
        for (int i = 0, n = text.length(); i < n; ++i) {
            appender = appender.add$p(ctx, text.charAt(i));
        }
        return appender;
    }

    /**
     * Native implementation of:
     *     {@code Boolean infinity.get()}
     */
    public static boolean infinity$get$p(int thi$, Ctx ctx) {
        return $isInfinite(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Boolean finite.get()}
     */
    public static boolean finite$get$p(int thi$, Ctx ctx) {
        return $isFinite(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Boolean NaN.get()}
     */
    public static boolean NaN$get$p(int thi$, Ctx ctx) {
        return $isNaN(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Int toInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toInt(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return toInt64$FP$p(thi$, ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt toUInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toUInt(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return toUInt64$FP$p(thi$, ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Byte toByte(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toByte(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return toUInt8$FP$p(thi$, ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int8 toInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt8$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(thi$, ctx, 8, true, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt16$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(thi$, ctx, 16, true, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt32$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(thi$, ctx, 32, true, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt64$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toInteger(thi$, ctx, 64, true, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt128$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toInteger(thi$, ctx, 128, true, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toNibble$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(thi$, ctx, 4, false, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt8$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(thi$, ctx, 8, false, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt16$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(thi$, ctx, 16, false, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt32$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $toInteger(thi$, ctx, 32, false, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt64$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toInteger(thi$, ctx, 64, false, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt128$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toInteger(thi$, ctx, 128, false, checkBounds && !dfltCheckBounds,
                direction);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    public static IntN toIntN$FP$p(int thi$, Ctx ctx, Rounding direction) {
        return IntN.$box($integer(thi$, ctx, true, direction));
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    public static UIntN toUIntN$FP$p(int thi$, Ctx ctx, Rounding direction) {
        return UIntN.$box($integer(thi$, ctx, false, direction));
    }

    @Override
    public BigInteger $toBigInteger(Rounding direction) {
        return $toBigInteger($bits, $mode(direction, RoundingMode.DOWN));
    }

    private static BigInteger $integer(int bits, Ctx ctx, boolean signed, Rounding direction) {
        if (!$isFinite(bits) || !signed && bits < 0) {
            throw $invalidInteger(ctx, $format(bits), signed, 0);
        }
        return $toBigInteger(bits, $mode(direction, RoundingMode.DOWN));
    }

    private static long $toInteger(int bits, Ctx ctx, int width, boolean signed, boolean checked,
                                   Rounding direction) {
        // Ecstasy rejects negative inputs to unsigned conversions even when truncating.
        if (!$isFinite(bits) || !signed && bits < 0) {
            throw $invalidInteger(ctx, $format(bits), signed, width);
        }
        RoundingMode mode = $mode(direction, RoundingMode.DOWN);
        if (width == 128) {
            // Seven digits shifted at most eleven places always fit in a signed long.
            if ($exponent(bits) <= 11) {
                long value = $toInteger(bits, 64, true, false, mode);
                ctx.i0 = value >> 63;
                return value;
            }
            BigInteger value = $toBigInteger(bits, mode);
            if (checked && value.bitLength() > (signed ? 127 : 128)) {
                throw $invalidInteger(ctx, $format(bits), signed, width);
            }
            return Int128.$fromBigInteger(ctx, value);
        }
        try {
            return $toInteger(bits, width, signed, checked, mode);
        } catch (ArithmeticException e) {
            throw $invalidInteger(ctx, $format(bits), signed, width);
        }
    }

    // ----- FPNumber ------------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Int precision.get()}
     */
    public static long $precision(int thi$, Ctx ctx) {
        return $PRECISION;
    }

    /**
     * Native implementation of:
     *     {@code Int significandBitLength.get()}
     */
    public static long $significandBitLength(int thi$, Ctx ctx) {
        return $SIGNIFICAND_BIT_LENGTH;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber exponent.get()}
     */
    public static IntNumber $exponent(int thi$, Ctx ctx) {
        return Int64.$box($exponent(thi$));
    }

    /**
     * Native implementation of:
     *     {@code IntNumber significand.get()}
     */
    public static IntNumber $significand(int thi$, Ctx ctx) {
        return Int64.$box($significand(thi$));
    }

    /**
     * Native implementation of:
     *     {@code (Boolean negative, Int significand, Int exponent) split()}
     */
    public static boolean $split(int thi$, Ctx ctx) {
        ctx.i0 = $significand(thi$);
        ctx.i1 = $exponent(thi$);
        return thi$ < 0;
    }

    /**
     * Native implementation of:
     *     {@code Dec32 round(Rounding direction = TiesToAway)}
     */
    public static int $round(int thi$, Ctx ctx, Rounding direction) {
        return $round(thi$, $mode(direction, RoundingMode.HALF_UP));
    }

    /**
     * Native implementation of:
     *     {@code (Number quotient, Number remainder) divrem(Number n)}
     */
    public static int $divrem(int thi$, Ctx ctx, int divisor) {
        ctx.i0 = $remainder(thi$, divisor);
        return $quotient(thi$, divisor);
    }

    // ----- conversion ----------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    public static int toDec32$p(int thi$, Ctx ctx) {
        return thi$;
    }

    /**
     * Widen a decimal32 encoding without changing its quantum. The leading digit becomes
     * the low digit of another declet and the biased exponent is always in [297, 488].
     */
    public static long $toDec64(int x) {
        long sign = (long) x & Long.MIN_VALUE;
        if (!$isFinite(x)) {
            return sign | ($isNaN(x) ? 0x7C00_0000_0000_0000L | ($quiet(x) & $TRAILING_MASK)
                                     : 0x7800_0000_0000_0000L);
        }
        int g = $combination(x);
        int leading = g < 24 ? g & 7 : 8 + (g & 1);
        int biased = $exponent(x) + 398;
        return sign | (1L << 61) | ((long) (biased & 255) << 50)
                | (leading << 20) | ($canonical(x) & $TRAILING_MASK);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public static long toDec64$p(int thi$, Ctx ctx) {
        return $toDec64(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     */
    public static long toDec128$p(int thi$, Ctx ctx) {
        // All seven digits fit in the low three declets of either wider format.
        long wide = $toDec64(thi$);
        if ($isFinite(thi$)) {
            int biased = $exponent(thi$) + 6176;
            ctx.i0 = (wide & Long.MIN_VALUE) | ((long) (biased >>> 12) << 61)
                    | ((long) (biased & 0xFFF) << 46);
        } else {
            ctx.i0 = wide & 0xFC00_0000_0000_0000L;
        }
        return wide & 0x3FFF_FFFFL;
    }

    /**
     * Native implementation of:
     *     {@code Float16 toFloat16()}
     */
    public static short $toFloat16(int thi$, Ctx ctx) {
        return (short) $toFloat16(thi$);
    }

    /**
     * Native implementation of:
     *     {@code BFloat16 toBFloat16()}
     */
    public static short $toBFloat16(int thi$, Ctx ctx) {
        return (short) $toBFloat16(thi$);
    }

    @Override
    public float toFloat32$p(Ctx ctx) {
        return $toFloat($bits);
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return $toDouble($bits);
    }

    @Override
    public int toDec32$p(Ctx ctx) {
        return $bits;
    }

    @Override
    public long toDec64$p(Ctx ctx) {
        return toDec64$p($bits, ctx);
    }

    @Override
    public long toDec128$p(Ctx ctx) {
        return toDec128$p($bits, ctx);
    }

    // ----- internal JIT support ------------------------------------------------------------------

    /**
     * The internal compare method for two Dec32 values called by the compare methods generated
     * in {@link org.xvm.javajit.builders.CommonBuilder#assembleConstCompare}
     * and also in {@link TypeConstant#buildCompare}
     *
     * @param x  the bits of the first value
     * @param y  the bits of the second value
     *
     * @return a negative integer if the first Dec32 is lower than the second, zero if both Dec32
     *         values are equal, or a positive integer if the first Dec32 is greater than the
     *         second.
     */
    public static int $compare(int x, int y) {
        if (!$isFinite(x) || !$isFinite(y)) {
            return Integer.compare($rank(x), $rank(y));
        }
        int sign = $signum(x);
        if (sign == 0 || sign != $signum(y)) {
            return Integer.compare(sign, $signum(y));
        }
        long a = $significand(x);
        long b = $significand(y);
        int gap = $exponent(x) - $exponent(y);
        if (gap != 0) {
            int order = gap + $digits(a) - $digits(b);
            if (order != 0) {
                return sign * Integer.signum(order);
            }
            if (gap > 0) {
                a *= $POW10[gap];
            } else {
                b *= $POW10[-gap];
            }
        }
        return sign * Long.compare(a, b);
    }

    /**
     * The internal equals method for two Dec32 values called by the equals methods generated
     * in {@link org.xvm.javajit.builders.CommonBuilder#assembleConstEquals}
     * and also in {@link TypeConstant#buildCompare}
     *
     * @return {@code true} if the two Dec32 values are equal, {@code false} otherwise.
     */
    public static boolean $equals(int value1, int value2) {
        return value1 == value2 || $compare(value1, value2) == 0;
    }

    // ----- helper methods ------------------------------------------------------------------------

    @Override
    public int $compareForObjectOrder(DecimalFPNumber that) {
        return that instanceof Dec32 dec ? $compare($bits, dec.$bits)
                                         : super.$compareForObjectOrder(that);
    }

    @Override
    public int $numericHashCode() {
        return $hashCode($bits);
    }

    @Override
    public BigDecimal $toBigDecimal() {
        BigDecimal dec = $dec;
        if (dec == null && $isFinite()) {
            $dec = dec = $toBigDecimal($bits);
        }
        return dec;
    }

    @Override
    public int $getByteLength() {
        return $BYTE_LENGTH;
    }

    @Override
    public int $getByte(int i) {
        return $getByte(i, $bits);
    }

    @Override
    protected int $leftmost7Bits() {
        return $bits >>> 25;
    }

    @Override
    public boolean $isZero() {
        return $isZero($bits);
    }

    /**
     * @return the significand of the decimal as an int
     */
    public int $getSignificand() {
        return $significand($ensureFiniteBits($bits));
    }

    /**
     * @return the exponent of the decimal as an int
     */
    public int $getExponent() {
        return $exponent($ensureFiniteBits($bits));
    }

    /**
     * Convert the bits of an IEEE 754 decimal to a Java BigDecimal.
     *
     * @param nBits  a 32-bit value containing an IEEE 754 decimal
     *
     * @return a Java BigDecimal
     */
    public static BigDecimal $toBigDecimal(int nBits) {
        int c = $significand($ensureFiniteBits(nBits));
        return BigDecimal.valueOf(nBits < 0 ? -c : c, -$exponent(nBits));
    }

    /**
     * Test the passed bits to ensure that they are finite; if they are not, throw an exception.
     *
     * @param nBits  the 32-bit IEEE-754-2008 decimal value
     *
     * @return a finite 32-bit IEEE-754-2008 decimal value
     *
     * @throws NumberFormatException if the decimal is either a NaN or an Infinity value
     */
    public static int $ensureFiniteBits(int nBits) {
        if ((nBits & $G0_G3_MASK) == $G0_G3_MASK) {
            throw new NumberFormatException("Not a finite value");
        }
        return nBits;
    }

    /**
     * Convert a Java BigDecimal to an IEEE 754 32-bit decimal contained in a Java {@code int}.
     *
     * @param ctx  the current context
     * @param dec  a Java BigDecimal value
     *
     * @return a Java {@code int} that contains a 32-bit IEEE 754 decimal value
     *
     * @throws nException wrapping an {@link OutOfBounds} if the value is out of range
     */
    public static int $toIntBits(Ctx ctx, BigDecimal dec) {
        dec = dec.round(MathContext.DECIMAL32);
        int q = -dec.scale();
        if (q < $MIN_EXPONENT || q > $MAX_EXPONENT) {
            // At the top of the range, transfer exponent digits into the coefficient.
            if (q > $MAX_EXPONENT && q <= $EMAX && q + dec.precision() <= $EMAX + 1) {
                return $of(dec.signum() < 0, dec.unscaledValue().abs().longValueExact(), q);
            }
            throw new OutOfBounds(ctx).$init(ctx, "Dec32 exponent out of range: " + q);
        }
        // The rounded coefficient fits in seven digits, even when the value is enormous.
        int c = dec.scaleByPowerOfTen(dec.scale()).intValueExact();
        return $pack(c < 0, Math.abs(c), q);
    }

    // ----- IEEE 754 decimal32 constants and declet lookup tables ---------------------------------

    public static final boolean $SIGNED = true;

    public static final int $BIT_LENGTH             = 32;
    public static final int $BYTE_LENGTH            = 4;
    public static final int $RADIX                  = 10;
    public static final int $PRECISION              = 7;
    public static final int $EMAX                   = 96;
    public static final int $EMIN                   = 1 - $EMAX;
    public static final int $BIAS                   = 101;
    public static final int $SIGNIFICAND_BIT_LENGTH = 20;
    public static final int $EXPONENT_BIT_LENGTH    = 6;

    private static final int  $MIN_EXPONENT  = -$BIAS;
    private static final int  $MAX_EXPONENT  = $EMAX + 1 - $PRECISION;
    private static final int  $EXPONENT_MASK = (1 << $EXPONENT_BIT_LENGTH) - 1;
    private static final int $TRAILING_MASK = (1 << $SIGNIFICAND_BIT_LENGTH) - 1;
    private static final long $LIMIT         = 10_000_000;

    private static final short[] $ENCODE = new short[1000];
    private static final short[] $DECODE = new short[1024];
    private static final long[]  $POW10  = new long[19];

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
    }

    public static final int $ZERO = $pack(false, 0, 0);
    public static final int $ONE  = $pack(false, 1, 0);
    public static final int $PI   = $of(false, 3_141_593, 1 - $PRECISION);
    public static final int $E    = $of(false, 2_718_282, 1 - $PRECISION);

    // ----- IEEE 754 interchange format -----------------------------------------------------------

    private static int $combination(int x) {
        return (x >>> $G4_SHIFT) & 31;
    }

    /**
     * Native implementation of:
     *     {@code Boolean negative.get()}
     */
    public static boolean $negative(int x) {
        return x < 0;
    }

    public static boolean $isFinite(int x) {
        return (x & $POS_INFINITY) != $POS_INFINITY;
    }

    public static boolean $isInfinite(int x) {
        return (x & $NaN) == $POS_INFINITY;
    }

    public static boolean $isNaN(int x) {
        return (x & $NaN) == $NaN;
    }

    public static boolean $isSignalingNaN(int x) {
        return $isNaN(x) && (x & $G5_SIGNAL) != 0;
    }

    public static boolean $isZero(int x) {
        int g = $combination(x);
        return g < 24 && (g & 7) == 0 && (x & $TRAILING_MASK) == 0;
    }

    public static boolean $isCanonical(int x) {
        return x == $canonical(x);
    }

    public static boolean $isNormal(int x) {
        return $isFinite(x) && !$isZero(x) && !$isSubnormal(x);
    }

    public static boolean $isSubnormal(int x) {
        return $isFinite(x) && !$isZero(x)
                && $exponent(x) + $digits($significand(x)) < $MIN_EXPONENT + $PRECISION;
    }

    public static int $signum(int x) {
        return $isZero(x) ? 0 : $negative(x) ? -1 : 1;
    }

    /**
     * Native implementation of:
     *     {@code Dec32 abs()}
     */
    public static int $abs(int x) {
        return x & Integer.MAX_VALUE;
    }

    public static int $copySign(int x, int y) {
        return $negative(x) == $negative(y) ? x : $neg(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 neg()}
     */
    public static int $neg(int x) {
        return x ^ $SIGN_BIT;
    }

    /**
     * Canonicalize redundant DPD declets and unused bits without changing the quantum,
     * the sign, the signaling bit or the digits of a NaN payload.
     */
    private static int $canonical(int x) {
        if ($isInfinite(x)) {
            return (x & $SIGN_BIT) | $POS_INFINITY;
        }
        int header = $isNaN(x) ? x & ($SIGN_BIT | $NaN | $G5_SIGNAL) : x & ~$TRAILING_MASK;
        // The 24 redundant encodings of three high digits have unused top bits.
        int t = x & $TRAILING_MASK;
        if ((t & 0x6E) == 0x6E) {
            t &= ~0x300;
        }
        if ((t & (0x6E << 10)) == (0x6E << 10)) {
            t &= ~(0x300 << 10);
        }
        return header | t;
    }

    private static int $quiet(int x) {
        return (x & $SIGN_BIT) | $NaN | $encode($decode(0, x));
    }

    private static int $propagate(int x, int y) {
        // prefer the first signaling NaN, otherwise the first quiet NaN
        if ($isSignalingNaN(x) || !$isNaN(y)) {
            return $quiet(x);
        }
        return $quiet($isSignalingNaN(y) || !$isNaN(x) ? y : x);
    }

    public static int $exponent(int x) {
        int g = $combination(x);
        if (g >= 30) {
            throw new ArithmeticException("Non-finite decimal");
        }
        int high = g < 24 ? g >>> 3 : (g >>> 1) & 3;
        int low  = (x >>> $SIGNIFICAND_BIT_LENGTH) & $EXPONENT_MASK;
        return ((high << $EXPONENT_BIT_LENGTH) | low) + $MIN_EXPONENT;
    }

    public static int $significand(int x) {
        int g = $combination(x);
        if (g >= 30) {
            throw new ArithmeticException("Non-finite decimal");
        }
        return $decode(g < 24 ? g & 7 : 8 + (g & 1), x);
    }

    private static int $decode(int leading, int x) {
        return (leading * 1000 + $DECODE[(x >>> 10) & 1023]) * 1000 + $DECODE[x & 1023];
    }

    private static int $encode(long coefficient) {
        int c = (int) coefficient;
        return ($ENCODE[c / 1000 % 1000] << 10) | $ENCODE[c % 1000];
    }

    private static int $pack(boolean negative, long coefficient, int exponent) {
        assert coefficient >= 0 && coefficient < $LIMIT;
        assert exponent >= $MIN_EXPONENT && exponent <= $MAX_EXPONENT;

        int biased  = exponent - $MIN_EXPONENT;
        int high    = biased >>> $EXPONENT_BIT_LENGTH;
        int leading = (int) coefficient / 1_000_000;
        int g       = leading < 8 ? (high << 3) | leading : 24 | (high << 1) | (leading & 1);
        return (negative ? $SIGN_BIT : 0) | (g << $G4_SHIFT)
                | ((biased & $EXPONENT_MASK) << $SIGNIFICAND_BIT_LENGTH) | $encode(coefficient);
    }

    /**
     * Count decimal digits in a nonnegative long. The bit length gives an estimate within one
     * digit using 1233/4096 as a lower bound for log10(2).
     */
    private static int $digits(long n) {
        int estimate = (64 - Long.numberOfLeadingZeros(n)) * 1233 >>> 12;
        return n < $POW10[estimate] ? Math.max(1, estimate) : estimate + 1;
    }

    // ----- rounding and range --------------------------------------------------------------------

    private static int $finish(boolean negative, long c, int q) {
        return $finish(negative, c, q, false);
    }

    /**
     * Round once, even when precision and the minimum quantum exponent both constrain the
     * result. If sticky is set, the caller retained at least one guard digit in c and there
     * are further non-zero digits below it.
     */
    private static int $finish(boolean negative, long c, int q, boolean sticky) {
        assert c >= 0;
        if (c == 0) {
            return $pack(negative, 0, Math.clamp(q, $MIN_EXPONENT, $MAX_EXPONENT));
        }

        if (q < $MIN_EXPONENT - 19) {
            return $pack(negative, 0, $MIN_EXPONENT);
        }
        int drop = Math.max(c < $LIMIT ? 0 : $digits(c) - $PRECISION, $MIN_EXPONENT - q);
        if (drop > 0) {
            if (drop == 19) {
                c = c > 5_000_000_000_000_000_000L
                        || sticky && c == 5_000_000_000_000_000_000L ? 1 : 0;
            } else {
                long scale = $POW10[drop];
                long rem   = c % scale;
                c /= scale;
                if (rem > scale / 2 || rem == scale / 2 && (sticky || (c & 1) != 0)) {
                    ++c;
                }
            }
            q += drop;
            if (c == $LIMIT) {
                c /= 10;
                ++q;
            }
        }
        if (q > $MAX_EXPONENT) {
            // a short coefficient can absorb excess exponent without overflowing
            if (q - $MAX_EXPONENT > $PRECISION - $digits(c)) {
                return negative ? $neg($POS_INFINITY) : $POS_INFINITY;
            }
            c *= $POW10[q - $MAX_EXPONENT];
            q = $MAX_EXPONENT;
        }
        return $pack(negative, c, q);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 scaleByPow(Int n)}
     */
    public static int $scaleByPow(int x, long n) {
        if (!$isFinite(x)) {
            return $isNaN(x) ? $quiet(x) : $canonical(x);
        }
        // even the full distance from smallest to largest is less than 1000 powers of ten
        return $finish($negative(x), $significand(x), $exponent(x) + Math.clamp(n, -1000, 1000));
    }

    /**
     * Native implementation of:
     *     {@code Dec32 floor()}
     */
    public static int $floor(int x) {
        return $round(x, RoundingMode.FLOOR);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 ceil()}
     */
    public static int $ceil(int x) {
        return $round(x, RoundingMode.CEILING);
    }

    public static int $round(int x) {
        return $round(x, RoundingMode.HALF_UP);
    }

    public static int $round(int x, RoundingMode mode) {
        if (!$isFinite(x)) {
            return $isNaN(x) ? $quiet(x) : $canonical(x);
        }
        int q = $exponent(x);
        if (q >= 0) {
            return $canonical(x);
        }
        return $roundTo(x, 0, mode);
    }

    public static int $quantize(int x, int y, RoundingMode mode) {
        if ($isNaN(x) || $isNaN(y)) {
            return $propagate(x, y);
        }
        if (!$isFinite(x) || !$isFinite(y)) {
            return $isInfinite(x) && $isInfinite(y) ? $canonical(x) : $NaN;
        }
        return $roundTo(x, $exponent(y), mode);
    }

    private static int $roundTo(int x, int target, RoundingMode mode) {
        boolean negative = $negative(x);
        long    c        = $significand(x);
        int     shift    = $exponent(x) - target;
        if (c == 0) {
            return $pack(negative, 0, target);
        }
        if (shift >= 0) {
            return $digits(c) + shift > $PRECISION ? $NaN : $pack(negative, c * $POW10[shift], target);
        }

        return $pack(negative, $roundDigits(negative, c, -shift, mode), target);
    }

    private static long $roundDigits(boolean negative, long c, int drop, RoundingMode mode) {
        long scale = $POW10[Math.min(drop, $PRECISION + 1)];
        long rem   = c % scale;
        c /= scale;
        if (rem == 0 || mode == RoundingMode.DOWN) {
            return c;
        }
        // An enum switch would introduce a synthetic class invisible to the JIT loader.
        if (mode == RoundingMode.UNNECESSARY) {
            throw new ArithmeticException("Rounding required");
        }
        boolean increment = mode == RoundingMode.UP
                || mode == RoundingMode.FLOOR && negative
                || mode == RoundingMode.CEILING && !negative
                || mode == RoundingMode.HALF_UP && rem * 2 >= scale
                || mode == RoundingMode.HALF_DOWN && rem * 2 > scale
                || mode == RoundingMode.HALF_EVEN
                        && (rem * 2 > scale || rem * 2 == scale && (c & 1) != 0);
        return increment ? c + 1 : c;
    }

    // ----- arithmetic ----------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec32 add(Dec32 n)}
     */
    public static int $add(int x, int y) {
        if (!$isFinite(x) || !$isFinite(y)) {
            if ($isNaN(x) || $isNaN(y)) {
                return $propagate(x, y);
            }
            if ($isInfinite(x) && $isInfinite(y) && $negative(x) != $negative(y)) {
                return $NaN;
            }
            return $canonical($isInfinite(x) ? x : y);
        }

        return $addFinite($negative(x), $significand(x), $exponent(x),
                $negative(y), $significand(y), $exponent(y));
    }

    /**
     * Add two finite operands with up to 14 digits apiece. An unrounded decimal32 product
     * fits in 14 digits, but its exponent can be outside the destination range.
     */
    private static int $addFinite(
            boolean negX, long a, int qx, boolean negY, long b, int qy) {
        if (qx < qy) {
            boolean sign = negX;
            negX = negY;
            negY = sign;
            long c = a;
            a = b;
            b = c;
            int q = qx;
            qx = qy;
            qy = q;
        }

        if (a == 0) {
            return $finish(negY && (b != 0 || negX), b, qy);
        }

        // keep two extra digits so that borrowing across a power of ten still leaves a
        // guard digit; operands close enough to cancel are aligned exactly
        int     gap    = qx - qy;
        int     shift  = gap <= 2 ? gap : Math.min(gap, 18 - $digits(a));
        boolean sticky = false;
        boolean same   = negX == negY;
        a *= $POW10[shift];
        if (shift < gap) {
            long scale = $POW10[Math.min(gap - shift, 14)];
            sticky = b % scale != 0;
            b /= scale;
            if (!same && sticky) {
                ++b;
            }
        }
        long sum = same ? a + b : a - b;
        return $finish(sum != 0 && (negX ^ (sum < 0)), Math.abs(sum), qx - shift, sticky);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 sub(Dec32 n)}
     */
    public static int $sub(int x, int y) {
        return $isNaN(y) ? $propagate(x, y) : $add(x, $neg(y));
    }

    /**
     * Native implementation of:
     *     {@code Dec32 mul(Dec32 n)}
     */
    public static int $mul(int x, int y) {
        boolean negative = $negative(x) ^ $negative(y);
        if (!$isFinite(x) || !$isFinite(y)) {
            if ($isNaN(x) || $isNaN(y)) {
                return $propagate(x, y);
            }
            return $isZero(x) || $isZero(y) ? $NaN : negative ? $neg($POS_INFINITY) : $POS_INFINITY;
        }
        long a = $significand(x);
        long b = $significand(y);
        int  q = $exponent(x) + $exponent(y);
        return $finish(negative, a * b, q);
    }

    /**
     * Fused multiply-add. Align the unrounded product and the addend as integers, allowing
     * cancellation even if the product by itself would have overflowed.
     */
    public static int $fma(int x, int y, int z) {
        if ($isSignalingNaN(z) && !$isSignalingNaN(x) && !$isSignalingNaN(y)) {
            return $quiet(z);
        }
        if ($isNaN(x) || $isNaN(y)) {
            return $propagate(x, y);
        }
        if ($isNaN(z)) {
            // preserve the addend's payload even for 0 * infinity (IEEE 754-2008 §6.2.3)
            return $quiet(z);
        }
        if (!$isFinite(x) || !$isFinite(y)) {
            return $add($mul(x, y), z);
        }
        if ($isInfinite(z)) {
            return $canonical(z);
        }
        long a = $significand(x);
        long b = $significand(y);
        int  q = $exponent(x) + $exponent(y);
        boolean negative = $negative(x) ^ $negative(y);
        return $addFinite(negative, a * b, q, $negative(z), $significand(z), $exponent(z));
    }

    /**
     * Native implementation of:
     *     {@code Dec32 div(Dec32 n)}
     */
    public static int $div(int x, int y) {
        boolean negative = $negative(x) ^ $negative(y);
        if ($isNaN(x) || $isNaN(y)) {
            return $propagate(x, y);
        }
        if ($isInfinite(y)) {
            return $isInfinite(x) ? $NaN : $pack(negative, 0, $MIN_EXPONENT);
        }
        if ($isInfinite(x) || $isZero(y)) {
            return $isZero(x) ? $NaN : negative ? $neg($POS_INFINITY) : $POS_INFINITY;
        }

        long a         = $significand(x);
        long b         = $significand(y);
        int  preferred = $exponent(x) - $exponent(y);
        int  q         = preferred;
        long c         = a / b;
        long r         = a % b;

        // stop at the preferred exponent for exact integer quotients; otherwise generate
        // up to one guard digit, retaining any further remainder for halfway cases
        while (r != 0 && c < $LIMIT && q >= $MIN_EXPONENT) {
            int count = Math.min(18 - $digits(r), $PRECISION + 1 - (c == 0 ? 0 : $digits(c)));
            long scale = $POW10[count];
            r *= scale;
            c = c * scale + r / b;
            r %= b;
            q -= count;
            if (r == 0) {
                while (c % 10 == 0 && q < preferred) {
                    c /= 10;
                    ++q;
                }
            }
        }
        return $finish(negative, c, q, r != 0);
    }

    /**
     * Integral quotient for divrem. Truncate before rounding to the destination precision.
     */
    public static int $quotient(int x, int y) {
        if (!$isFinite(x) || !$isFinite(y) || $isZero(y)) {
            return $div(x, y);
        }
        boolean negative = $negative(x) ^ $negative(y);
        long a = $significand(x);
        long b = $significand(y);
        int  q = $exponent(x) - $exponent(y);
        if (q <= 0) {
            return $pack(negative, a / b / $POW10[Math.min(-q, $PRECISION)], 0);
        }
        if (a == 0 || q + $digits(a) <= 18) {
            return $finish(negative, a == 0 ? 0 : a * $POW10[q] / b, 0);
        }
        // Divide in groups of decimal digits until we have at least one guard digit.
        // Both the quotient and the scaled remainder stay below 10^18 at each step.
        long c = a / b;
        long r = a % b;
        while (q > 0 && c < $LIMIT) {
            int  step  = Math.min(q, 18 - $digits(Math.max(c, r)));
            long scale = $POW10[step];
            r *= scale;
            c = c * scale + r / b;
            r %= b;
            q -= step;
        }

        // Only omitted *integer* digits count as sticky for a truncated quotient.
        boolean sticky = r > (b - 1) / $POW10[Math.min(q, $PRECISION)];
        return $finish(negative, c, q, sticky);
    }

    /**
     * Ecstasy remainder uses a quotient truncated toward zero. IEEE remainder instead uses
     * the nearest integer quotient, resolving ties to even. Reducing modulo twice the divisor
     * retains that parity even if the full quotient would overflow.
     */
    private static int $remainder(int x, int y, boolean nearest) {
        if ($isNaN(x) || $isNaN(y)) {
            return $propagate(x, y);
        }
        if ($isInfinite(x) || $isZero(y)) {
            return $NaN;
        }
        if ($isInfinite(y)) {
            return $canonical(x);
        }

        long a   = $significand(x);
        long b   = $significand(y);
        int  q   = Math.min($exponent(x), $exponent(y));
        int  gap = $exponent(x) - $exponent(y);
        if (gap < 0) {
            if ($digits(b) - gap > $PRECISION + 1) {
                return $canonical(x);
            }
            b *= $POW10[-gap];
        }

        long modulus = nearest ? 2 * b : b;
        long r = a % modulus;
        while (gap > 0 && r != 0) {
            int shift = Math.min(gap, 18 - $digits(r));
            r = r * $POW10[shift] % modulus;
            gap -= shift;
        }
        boolean odd = r >= b;
        if (odd) {
            r -= b;
        }
        if (nearest && (r * 2 > b || r * 2 == b && odd)) {
            r -= b;
        }
        return $pack($negative(x) ^ (r < 0), Math.abs(r), q);
    }

    /**
     * Remainder with the sign of the dividend, using an integral quotient.
     */
    public static int $remainder(int x, int y) {
        return $remainder(x, y, false);
    }

    /**
     * IEEE remainder with the nearest integral quotient, ties to even.
     */
    public static int $ieeeRemainder(int x, int y) {
        return $remainder(x, y, true);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 mod(Dec32 n)}
     */
    public static int $mod(int x, int y) {
        if ($isInfinite(y) && !$isNaN(x)) {
            return $NaN;
        }
        // With a common exponent (including a dividend that only needs scaling up),
        // both the remainder and its complement fit in the divisor's coefficient.
        if ($isFinite(x) && $isFinite(y) && !$isZero(y)) {
            int q = $exponent(y);
            int gap = $exponent(x) - q;
            if (gap >= 0 && gap <= 18 - $PRECISION) {
                long b = $significand(y);
                long r = $significand(x) * $POW10[gap] % b;
                if (r != 0 && $negative(x) != $negative(y)) {
                    r = b - r;
                }
                return $pack($negative(y), r, q);
            }
        }
        int r = $remainder(x, y, false);
        if ($isNaN(r) || $negative(x) == $negative(y)) {
            return r;
        }
        if ($isZero(r)) {
            return $neg(r);
        }
        int m = $add(y, r);
        // Ecstasy's modulo interval excludes the divisor even if the sum rounds back to it
        return $compare(m, y) == 0 ? $next(y, $negative(y)) : m;
    }

    // ----- ordering ------------------------------------------------------------------------------

    private static int $rank(int x) {
        return $isNaN(x) ? -2 : $isFinite(x) ? 0 : $negative(x) ? -1 : 1;
    }

    public static boolean $isEqual(int x, int y) {
        return !$isNaN(x) && !$isNaN(y) && $equals(x, y);
    }

    public static int $hashCode(int x) {
        if (!$isFinite(x) || $isZero(x)) {
            return $rank(x);
        }
        long c = $significand(x);
        int  q = $exponent(x);
        while (c % 10 == 0) {
            c /= 10;
            ++q;
        }
        // Match the other JIT decimal widths (BigDecimal.stripTrailingZeros().hashCode()).
        int magnitude = (int) c;
        return Hash.of(-q, $negative(x) ? -magnitude : magnitude);
    }

    private static int $next(int x, boolean up) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        boolean negative = $negative(x);
        boolean increase = up != negative;
        if ($isInfinite(x)) {
            return increase ? $canonical(x) : $pack(negative, $LIMIT - 1, $MAX_EXPONENT);
        }
        long c = $significand(x);
        if (c == 0) {
            return $pack(!up, 1, $MIN_EXPONENT);
        }

        int q = $exponent(x);
        int shift = Math.min(q - $MIN_EXPONENT, $PRECISION - $digits(c));
        c *= $POW10[shift];
        q -= shift;
        if (increase) {
            return $finish(negative, c + 1, q);
        }
        if (c == $LIMIT / 10 && q > $MIN_EXPONENT) {
            return $pack(negative, $LIMIT - 1, q - 1);
        }
        return $pack(negative, c - 1, q);
    }

    // ----- roots ---------------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec32 nextUp()}
     */
    public static int $nextUp(int x) {
        return $next(x, true);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 nextDown()}
     */
    public static int $nextDown(int x) {
        return $next(x, false);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 sqrt()}
     */
    public static int $sqrt(int x) {
        return $root(x, 2);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 cbrt()}
     */
    public static int $cbrt(int x) {
        return $root(x, 3);
    }

    private static int $root(int x, int degree) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        if (degree == 2 && $negative(x) && !$isZero(x)) {
            return $NaN;
        }
        if ($isInfinite(x)) {
            return $canonical(x);
        }

        long c         = $significand(x);
        int  q         = $exponent(x);
        int  preferred = Math.floorDiv(q, degree);
        if (c == 0) {
            return $pack($negative(x), 0, preferred);
        }

        // scale the radicand so the integer root has exactly p significant digits
        int e = Math.floorDiv(q + $digits(c) - 1, degree) - $PRECISION + 1;
        int shift = q - degree * e;
        long r;
        boolean exact;
        if (degree == 2) {
            long n = c * $POW10[shift];
            r = (long) Math.sqrt(n);
            long rem = n - r * r;
            exact = rem == 0;
            if (rem > r) {
                ++r;
            }
        } else {
            // shift is 12..20; split off 10² so both factors fit, even for the midpoint
            long a = c * 100;
            long b = $POW10[shift - 2];
            r = (long) Math.cbrt((double) a * b);
            while ($compareCube(r, a, b) > 0) {
                --r;
            }
            while ($compareCube(r + 1, a, b) <= 0) {
                ++r;
            }
            exact = $compareCube(r, a, b) == 0;
            if (!exact && $compareCube(2 * r + 1, 8 * a, b) < 0) {
                ++r;
            }
        }
        if (exact) {
            while (e < preferred && r % 10 == 0) {
                r /= 10;
                ++e;
            }
        }
        return $finish($negative(x), r, e);
    }

    /**
     * Compare r³ with a * b for positive factors. The square fits in a signed long,
     * but the products can occupy up to 73 bits.
     */
    private static int $compareCube(long r, long a, long b) {
        long square = r * r;
        int high = Long.compare(Math.multiplyHigh(square, r), Math.multiplyHigh(a, b));
        return high != 0 ? high : Long.compareUnsigned(square * r, a * b);
    }

    // ----- integer conversions -------------------------------------------------------------------

    public static int $of(boolean negative, long significand, int exponent) {
        if (significand < 0) {
            throw new IllegalArgumentException("Negative significand");
        }
        return $finish(negative, significand, Math.clamp(exponent, -1000, 1000));
    }

    public static int $fromBigInteger(BigInteger value) {
        return $fromBigInteger(value, 0);
    }

    public static int $fromLong(long value) {
        return value == Long.MIN_VALUE
                ? $neg($fromUnsignedLong(value))
                : $finish(value < 0, Math.abs(value), 0);
    }

    public static int $fromUnsignedLong(long value) {
        if (value >= 0) {
            return $finish(false, value, 0);
        }

        // dropping one digit leaves at least 18 digits, including a guard digit for rounding
        long leading = Long.divideUnsigned(value, 10);
        return $finish(false, leading, 1, leading * 10 != value);
    }

    private static int $fromBigInteger(BigInteger value, int exponent) {
        BigInteger magnitude = value.abs();
        if (magnitude.bitLength() < 64) {
            return $finish(value.signum() < 0, magnitude.longValue(), exponent);
        }

        // retain at least one guard digit and the sticky bit from the remaining digits
        int drop = (int) ((magnitude.bitLength() - 1L) * 301_029_995 / 1_000_000_000) - $PRECISION;
        if ((long) exponent + drop >= $MAX_EXPONENT) {
            return value.signum() < 0 ? $neg($POS_INFINITY) : $POS_INFINITY;
        }
        BigInteger[] parts = magnitude.divideAndRemainder(BigInteger.TEN.pow(drop));
        return $finish(value.signum() < 0, parts[0].longValueExact(), exponent + drop,
                parts[1].signum() != 0);
    }

    public static long $toLong(int x) {
        return $toInteger(x, 64, true, false, RoundingMode.DOWN);
    }

    public static BigInteger $toBigInteger(int x, RoundingMode direction) {
        int q = $exponent(x);
        long c = $significand(x);
        if (c == 0) {
            return BigInteger.ZERO;
        }
        if (q < 0) {
            c = $roundDigits($negative(x), c, -q, direction);
        } else if (q > 0 && $digits(c) + q <= 18) {
            c *= $POW10[q];
            q = 0;
        }
        BigInteger integer = BigInteger.valueOf($negative(x) ? -c : c);
        return q > 0 ? integer.multiply(BigInteger.TEN.pow(q)) : integer;
    }

    /**
     * Convert to an integer of 1 to 64 bits. Unchecked conversions discard the high bits.
     * Signed results are sign extended, unsigned results use the low bits of the returned long.
     */
    public static long $toInteger(
            int x, int width, boolean signed, boolean checked, RoundingMode direction) {
        if (width < 1 || width > 64) {
            throw new IllegalArgumentException("Invalid integer width " + width);
        }
        int q = $exponent(x);
        long c = $significand(x);
        boolean negative = $negative(x);
        if (q < 0) {
            c = $roundDigits(negative, c, -q, direction);
            q = 0;
        }
        if (c == 0) {
            return 0;
        }
        if (checked) {
            long max = signed ? (1L << (width - 1)) - (negative ? 0 : 1) : -1L >>> (64 - width);
            if (!signed && negative || q > 19 || Long.compareUnsigned(c,
                    Long.divideUnsigned(max, q == 19 ? 10L * $POW10[18] : $POW10[q])) > 0) {
                throw new ArithmeticException("Integer out of range");
            }
        }
        if (q >= width) {
            return 0;
        }
        while (q > 18) {
            c *= $POW10[18];
            q -= 18;
        }
        c *= $POW10[q];
        long bits = (negative ? -c : c) << (64 - width);
        return signed ? bits >> (64 - width) : bits >>> (64 - width);
    }

    // ----- text interchange ----------------------------------------------------------------------

    public static int $parse(java.lang.String text) {
        boolean negative = text.startsWith("-");
        int i = negative || text.startsWith("+") ? 1 : 0;
        int end = text.length();
        if (i < end && Character.isLetter(text.charAt(i))) {
            java.lang.String special = text.substring(i);
            if (special.equalsIgnoreCase("Infinity") || special.equalsIgnoreCase("Inf")) {
                return negative ? $neg($POS_INFINITY) : $POS_INFINITY;
            }
            boolean signal = special.regionMatches(true, 0, "sNaN", 0, 4);
            if (signal || special.regionMatches(true, 0, "NaN", 0, 3)) {
                long payload = 0;
                for (i += signal ? 4 : 3; i < end; ++i) {
                    int digit = text.charAt(i) - '0';
                    payload = payload * 10 + digit;
                    if (digit < 0 || digit > 9 || payload >= $LIMIT / 10) {
                        throw new NumberFormatException(text);
                    }
                }
                return (negative ? $SIGN_BIT : 0) | $NaN | (signal ? $G5_SIGNAL : 0) | $encode(payload);
            }
            throw new NumberFormatException(text);
        }

        boolean point = false;
        boolean digits = false;
        boolean sticky = false;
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
                if (c < $LIMIT) {
                    c = c * 10 + ch - '0';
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
        return $finish(negative, c, Math.clamp(q, -1000, 1000), sticky);
    }

    public static int $stringLength(int x) {
        return $isFinite(x) ? $length($negative(x), $digits($significand(x)), $exponent(x))
                           : $toString(x).length();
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

    public static java.lang.String $toString(int x) {
        boolean negative = $negative(x);
        if ($isInfinite(x)) {
            return negative ? "-Infinity" : "Infinity";
        }
        if ($isNaN(x)) {
            long payload = $decode(0, x);
            return (negative ? "-" : "") + ($isSignalingNaN(x) ? "sNaN" : "NaN")
                    + (payload == 0 ? "" : payload);
        }
        int  q = $exponent(x);
        long c = $significand(x);
        if (q == 0) {
            return negative && c == 0 ? "-0" : Long.toString(negative ? -c : c);
        }

        int    n     = $digits(c);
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
        while (n > 0) {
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

    // ----- binary conversions --------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double $toDouble(int x) {
        return Double.longBitsToDouble($toBits(11, 52, x));
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float $toFloat(int x) {
        return Float.intBitsToFloat((int) $toBits(8, 23, x));
    }

    public static int $toFloat16(int x) {
        return (int) $toBits(5, 10, x);
    }

    public static int $toBFloat16(int x) {
        return (int) $toBits(8, 7, x);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 toFloat8e5()}
     */
    public static int $toFloat8e5(int x) {
        return (int) $toBits(5, 2, x);
    }

    /**
     * Native implementation of:
     *     {@code Float8e4 toFloat8e4()}
     */
    public static int $toFloat8e4(int x) {
        return (int) $toBits(4, 3, x);
    }

    public static int $fromDouble(double value) {
        return $fromBits(11, 52, Double.doubleToRawLongBits(value));
    }

    public static int $fromFloat(float value) {
        return $fromBits(8, 23, Float.floatToRawIntBits(value));
    }

    public static int $fromFloat16(int bits) {
        return $fromBits(5, 10, bits);
    }

    public static int $fromBFloat16(int bits) {
        return $fromBits(8, 7, bits);
    }

    public static int $fromFloat8e5(int bits) {
        return $fromBits(5, 2, bits);
    }

    public static int $fromFloat8e4(int bits) {
        return $fromBits(4, 3, bits);
    }

    private static long $toBits(int exponentBits, int fractionBits, int x) {
        int bias = (1 << (exponentBits - 1)) - 1;
        long sign = 1L << (exponentBits + fractionBits);
        // E4M3FN saturates at 448 and reserves only the last encoding for NaN
        long overflow = exponentBits == 4 ? 0x7E : sign - (1L << fractionBits);
        long s = $negative(x) ? sign : 0;
        if (!$isFinite(x)) {
            return s | ($isNaN(x) ? sign - 1 : overflow);
        }

        long c = $significand(x);
        if (c == 0) {
            return s;
        }
        int q = $exponent(x);

        // one hardware rounding suffices when both operands are exactly representable
        if (fractionBits == 52 && Math.abs(q) <= 22) {
            double scale = $BINARY_POW10[Math.abs(q)];
            return s | Double.doubleToRawLongBits(q < 0 ? c / scale : c * scale);
        }
        if (fractionBits == 23 && Math.abs(q) <= 10) {
            float scale = (float) $BINARY_POW10[Math.abs(q)];
            return s | Float.floatToRawIntBits(q < 0 ? c / scale : c * scale);
        }
        if (fractionBits != 52 && Math.abs(q) <= 15) {
            return s | $encodeSmallBinary(c, q, bias, fractionBits, overflow);
        }
        return s | $encodeBinary(c, q, bias, fractionBits, overflow);
    }

    /**
     * The decimal32 coefficient times 5^15 fits in 59 bits. For targets with at most
     * 24 significant bits the scaled numerator is also bounded by 2^24 * 5^15.
     * Compute the exact quotient so a conversion via float cannot round twice.
     */
    private static long $encodeSmallBinary(long c, int q, int bias, int fractionBits, long overflow) {
        long n = q > 0 ? c * $POW5[q] : c;
        long d = q < 0 ? $POW5[-q] : 1;
        int  e = Long.numberOfLeadingZeros(d) - Long.numberOfLeadingZeros(n);
        if (e < 0 ? (n << -e) < d : n < (d << e)) {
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
            n <<= shift;
        } else {
            d <<= -shift;
        }
        long m = n / d;
        long twice = 2 * (n % d);
        if (twice > d || twice == d && (m & 1) != 0) {
            ++m;
        }
        return Math.min(overflow, ((long) (e + bias - 1) << fractionBits) + m);
    }

    /**
     * Write c * 10^q as (n/d) * 2^q. Round the quotient in units of the last bit of the target
     * significand, clamping the exponent before rounding to handle subnormals.
     */
    private static long $encodeBinary(long c, int q, int bias, int fractionBits, long overflow) {
        BigInteger n = BigInteger.valueOf(c);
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

    private static int $fromBits(int exponentBits, int fractionBits, long bits) {
        int bias = (1 << (exponentBits - 1)) - 1;
        long sign = 1L << (exponentBits + fractionBits);
        long implicit = 1L << fractionBits;
        long overflow = exponentBits == 4 ? 0x7E : sign - implicit;
        boolean negative = (bits & sign) != 0;
        long    mag      = bits & (sign - 1);
        if (mag == 0 || mag > overflow || mag == overflow && bias != 7) {
            int x = mag == 0 ? $ZERO : mag == overflow ? $POS_INFINITY : $NaN;
            return negative ? $neg(x) : x;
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
            return $finish(negative, m << e, 0);
        }
        if (e < 0 && -e < $POW5.length && m <= Long.MAX_VALUE / $POW5[-e]) {
            return $finish(negative, m * $POW5[-e], e);
        }

        // every remaining exact coefficient has more than seven digits, so decimal32 can
        // use its full precision without adding trailing zeros to short exact results
        if (fractionBits == 52 || fractionBits == 23) {
            double x = fractionBits == 52
                    ? Double.longBitsToDouble(mag)
                    : Float.intBitsToFloat((int) mag);
            if (x < 1e-102) {
                return $finish(negative, 0, -$BIAS);
            }
            if (x >= 1e97) {
                return negative ? $neg($POS_INFINITY) : $POS_INFINITY;
            }

            // floor(log10(2^k)) is exactly (k * 1233 >> 12) for -339 <= k <= 322;
            // x may cross one more power of ten within that binary exponent
            int q = Math.max(-$BIAS, (Math.getExponent(x) * 1233 >> 12) - 6);
            double scaled = q < 0 ? x * $BINARY_POW10[-q] : x / $BINARY_POW10[q];
            if (scaled >= 10_000_000) {
                scaled /= 10;
                ++q;
            }

            // at most 101 multiplications building $BINARY_POW10 and two scaling operations, each
            // with relative error <= 2^-53, give absolute error < 2e-7 below 10^7;
            // fall back to exact arithmetic if a midpoint could change the rounding
            double rounded = Math.rint(scaled);
            if (Math.abs(scaled - rounded) < 0.5 - 1e-6) {
                return $finish(negative, (long) rounded, q);
            }
        }

        BigInteger c = BigInteger.valueOf(negative ? -m : m);
        return e < 0
                ? $fromBigInteger(c.multiply($FIVE.pow(-e)), e)
                : $fromBigInteger(c.shiftLeft(e), 0);
    }

    private static final BigInteger $FIVE  = BigInteger.valueOf(5);
    private static final long[]     $POW5  = new long[28];
    private static final double[]   $BINARY_POW10 = new double[$BIAS + 1];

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

    // ----- elementary functions ------------------------------------------------------------------

    // Use fixed-point integers with guard digits during range reduction and cancellation.
    // These series approximate the result, without a correct-rounding guarantee for every input.
    private static final int $SCALE = 50;
    private static final BigInteger $UNIT = TEN.pow($SCALE);
    private static final BigInteger $SQUARE = $UNIT.multiply($UNIT);
    private static final BigInteger $LN2 = new BigInteger(
            "69314718055994530941723212145817656807550013436026");
    private static final BigInteger $LN10 = new BigInteger(
            "230258509299404568401799145468436420760110148862877");

    // 150 fractional digits of 2π preserve the phase after removing up to 97 integer digits
    private static final BigInteger $WIDE_PERIOD = new BigInteger(
            "628318530717958647692528676655900576839433879875021164194988918461563281257" +
            "2417997256069650684234135964296173026564613294187689219101164463450718816256");
    private static final BigInteger $WIDEN = TEN.pow(150 - $SCALE);
    private static final BigInteger $FIXED_PI = $WIDE_PERIOD.divide($WIDEN).shiftRight(1);
    private static final BigInteger $HALF_PI = $FIXED_PI.shiftRight(1);
    private static final BigInteger $TO_RADIANS = $FIXED_PI.divide(valueOf(180));
    private static final BigInteger $TO_DEGREES = $ratio($UNIT.multiply(valueOf(180)), $FIXED_PI);

    // below this magnitude, terms of order x³ are negligible at decimal32 precision
    private static final BigInteger $TINY = TEN.pow($SCALE - 12);
    private static final BigInteger $TINY_RATIO = TEN.pow($SCALE - 18);
    private static final BigInteger $LARGE = $UNIT.multiply(valueOf(30));
    private static final BigInteger $EXP_LIMIT = $UNIT.multiply(valueOf(1000));

    private static BigInteger $fixed(int x) {
        int exp = $exponent(x) + $SCALE;
        if (exp <= -$PRECISION) {
            return BigInteger.ZERO;
        }
        long sig = $significand(x);
        BigInteger coeff = valueOf($negative(x) ? -sig : sig);
        return exp >= 0 ? coeff.multiply(TEN.pow(exp)) : coeff.divide(TEN.pow(-exp));
    }

    private static BigInteger $product(BigInteger a, BigInteger b) {
        return a.multiply(b).divide($UNIT);
    }

    private static BigInteger $ratio(BigInteger a, BigInteger b) {
        return a.multiply($UNIT).divide(b);
    }

    private static int $rounded(BigInteger a) {
        return a.signum() == 0 ? $ZERO : $fromBigInteger(a, -$SCALE);
    }

    // ----- exponentials and logarithms ----------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec32 exp()}
     */
    public static int $exp(int x) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        if ($isInfinite(x)) {
            return $negative(x) ? $ZERO : $POS_INFINITY;
        }
        return $isZero(x) ? $ONE : $exponential($fixed(x), false);
    }

    /**
     * Return exp(x), optionally divided by two before rounding, for the large-argument cases of
     * sinh and cosh. Keep the power of ten separate to retain the full subnormal range.
     */
    private static int $exponential(BigInteger x, boolean halve) {
        if (x.abs().compareTo($EXP_LIMIT) > 0) {
            return x.signum() < 0 ? $finish(false, 0, -1000) : $POS_INFINITY;
        }
        BigInteger[] parts = x.divideAndRemainder($LN10);
        BigInteger result = $expReduced(parts[1]);
        return $fromBigInteger(halve ? result.shiftRight(1) : result, parts[0].intValue() - $SCALE);
    }

    /**
     * Compute exp(x / 64) by Taylor series, then square six times. Callers ensure |x| ≤ 60.
     */
    private static BigInteger $expReduced(BigInteger x) {
        BigInteger r = x.shiftRight(6);
        BigInteger sum = $UNIT;
        BigInteger term = $UNIT;
        for (int i = 1; term.signum() != 0; i++) {
            term = $product(term, r).divide(valueOf(i));
            sum = sum.add(term);
        }
        for (int i = 0; i < 6; i++) {
            sum = $product(sum, sum);
        }
        return sum;
    }

    /**
     * Native implementation of:
     *     {@code Dec32 log()}
     */
    public static int $log(int x) {
        return $logarithm(x, $UNIT);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 log2()}
     */
    public static int $log2(int x) {
        return $logarithm(x, $LN2);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 log10()}
     */
    public static int $log10(int x) {
        return $logarithm(x, $LN10);
    }

    private static int $logarithm(int x, BigInteger baseLog) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        if ($isZero(x)) {
            return $neg($POS_INFINITY);
        }
        if ($negative(x) || $isInfinite(x)) {
            return $negative(x) ? $NaN : $POS_INFINITY;
        }

        // recognize exact integer results, including all the cohorts of one
        long coeff = $significand(x);
        int exp = $exponent(x);
        while (coeff % 10 == 0) {
            coeff /= 10;
            exp++;
        }
        if (coeff == 1 && (exp == 0 || baseLog.equals($LN10))) {
            return $finish(exp < 0, Math.abs(exp), 0);
        }
        if (baseLog.equals($LN2) && exp <= 0) {
            long n = coeff;
            int powers = exp;
            while (powers < 0 && n % 5 == 0) {
                n /= 5;
                powers++;
            }
            if (powers == 0 && Long.bitCount(n) == 1) {
                int result = Long.numberOfTrailingZeros(n) + exp;
                return $finish(result < 0, Math.abs(result), 0);
            }
        }

        BigInteger ln = $log(valueOf(coeff), exp);
        return $rounded(baseLog.equals($UNIT) ? ln : $ratio(ln, baseLog));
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
     *     {@code Dec32 pow(Dec32 n)}
     */
    public static int $pow(int x, int y) {
        if ($isSignalingNaN(x) || $isSignalingNaN(y)) {
            return $propagate(x, y);
        }
        if ($isZero(y) || $isNaN(y) && $compare(x, $ONE) == 0) {
            return $ONE;
        }
        if ($isNaN(x) || $isNaN(y)) {
            return $propagate(x, y);
        }
        if ($isInfinite(y)) {
            int cmp = $compare($abs(x), $ONE);
            return cmp == 0 ? $ONE : (cmp < 0) == $negative(y) ? $POS_INFINITY : $ZERO;
        }

        // find integral exponents and parity without losing the low bit of large odd integers
        long n = $significand(y);
        int exp = $exponent(y);
        while (exp < 0 && n % 10 == 0) {
            n /= 10;
            exp++;
        }
        boolean negative = $negative(x) && exp == 0 && (n & 1) != 0;
        if ($isZero(x) || $isInfinite(x)) {
            int result = $isZero(x) == $negative(y) ? $POS_INFINITY : $ZERO;
            return negative ? $neg(result) : result;
        }
        if ($negative(x) && exp < 0) {
            return $NaN;
        }
        if (exp == -1 && n == 5 && !$negative(y)) {
            return $sqrt(x);
        }
        if (exp == 1 && n <= 6) {
            n *= 10;
            exp--;
        }
        if (exp == 0 && n <= 64) {
            if (n == 1) {
                return $negative(y) ? $div($ONE, x) : $canonical(x);
            }
            if (n == 2 && !$negative(y)) {
                return $mul(x, x);
            }
            int result = $integerPower(x, $negative(y) ? (int) -n : (int) n);
            return negative ? $neg(result) : result;
        }
        if ($compare($abs(x), $ONE) == 0) {
            return negative ? $neg($ONE) : $ONE;
        }

        BigInteger ln = $log(valueOf($significand(x)), $exponent(x));
        int result = $exponential($product(ln, $fixed(y)), false);
        return negative ? $neg(result) : result;
    }

    /**
     * Compute small integer powers exactly, including halfway cases. For negative exponents,
     * preserve at least two guard digits and fold any nonzero division remainder into the last.
     */
    private static int $integerPower(int x, int n) {
        int  exp       = $exponent(x) * n;
        long base      = $significand(x);
        long limit     = Long.MAX_VALUE / base;
        long power     = base;
        int  remaining = Math.abs(n) - 1;
        while (remaining > 0 && power <= limit) {
            power *= base;
            --remaining;
        }
        if (remaining == 0) {
            if (n > 0) {
                return $finish(false, power, exp);
            }
            if (power <= 10_000_000_000L) {
                // at least nine digits, leaving two guard digits for decimal32
                long unit = 1_000_000_000_000_000_000L;
                long reciprocal = unit / power;
                exp -= 18;
                if (unit % power != 0) {
                    reciprocal |= 1;
                } else {
                    while (reciprocal % 10 == 0) {
                        reciprocal /= 10;
                        ++exp;
                    }
                }
                return $finish(false, reciprocal, exp);
            }
        }

        if (n == 3) {
            // The square fits in a long. Split off three digits before multiplying again
            // so a 19- to 21-digit cube retains at least 16 digits and a sticky remainder.
            long low  = power % 1000 * base;
            long high = power / 1000 * base + low / 1000;
            if (low % 1000 != 0) {
                high |= 1;
            }
            return $finish(false, high, exp + 3);
        }

        BigInteger coeff = remaining == 0 ? valueOf(power) : valueOf(base).pow(Math.abs(n));
        if (n < 0) {
            int digits = coeff.bitLength() / 3 + $PRECISION + 2;
            BigInteger[] parts = TEN.pow(digits).divideAndRemainder(coeff);
            coeff = parts[0];
            exp -= digits;
            if (parts[1].signum() != 0) {
                coeff = coeff.setBit(0);
            } else {
                while (coeff.mod(TEN).signum() == 0) {
                    coeff = coeff.divide(TEN);
                    exp++;
                }
            }
        }
        return $fromBigInteger(coeff, exp);
    }

    // ----- trigonometric functions ---------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec32 sin()}
     */
    public static int $sin(int x) {
        if (!$isFinite(x)) {
            return $isNaN(x) ? $quiet(x) : $NaN;
        }
        BigInteger angle = $fixed(x);
        return angle.abs().compareTo($TINY) < 0
                ? $canonical(x) : $rounded($sinCos($reduce(angle), false));
    }

    /**
     * Native implementation of:
     *     {@code Dec32 cos()}
     */
    public static int $cos(int x) {
        if (!$isFinite(x)) {
            return $isNaN(x) ? $quiet(x) : $NaN;
        }
        return $isZero(x) ? $ONE : $rounded($sinCos($reduce($fixed(x)), true));
    }

    /**
     * Native implementation of:
     *     {@code Dec32 tan()}
     */
    public static int $tan(int x) {
        if (!$isFinite(x)) {
            return $isNaN(x) ? $quiet(x) : $NaN;
        }
        BigInteger angle = $fixed(x);
        if (angle.abs().compareTo($TINY) < 0) {
            return $canonical(x);
        }
        angle = $reduce(angle);
        return $rounded($ratio($sinCos(angle, false), $sinCos(angle, true)));
    }

    private static BigInteger $reduce(BigInteger angle) {
        if (angle.abs().compareTo($FIXED_PI) > 0) {
            angle = angle.multiply($WIDEN).remainder($WIDE_PERIOD).divide($WIDEN);
            if (angle.abs().compareTo($FIXED_PI) > 0) {
                angle = angle.subtract($FIXED_PI.shiftLeft(1).multiply(valueOf(angle.signum())));
            }
        }
        return angle;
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
     *     {@code Dec32 asin()}
     */
    public static int $asin(int x) {
        return $inverse(x, false);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 acos()}
     */
    public static int $acos(int x) {
        return $inverse(x, true);
    }

    private static int $inverse(int x, boolean cosine) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        if ($compare($abs(x), $ONE) > 0) {
            return $NaN;
        }

        BigInteger a = $fixed(x).abs();
        if (!cosine && a.compareTo($TINY) < 0) {
            return $canonical(x);
        }
        BigInteger b = $SQUARE.subtract(a.multiply(a)).sqrt();
        BigInteger angle = b.signum() == 0 ? $HALF_PI : $atan($ratio(a, b));
        if ($negative(x)) {
            angle = angle.negate();
        }
        return $rounded(cosine ? $HALF_PI.subtract(angle) : angle);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 atan()}
     */
    public static int $atan(int x) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        BigInteger angle;
        if ($isInfinite(x)) {
            angle = $HALF_PI;
        } else {
            BigInteger a = $fixed(x).abs();
            if (a.compareTo($TINY) < 0) {
                return $canonical(x);
            }
            angle = $atan(a);
        }
        return $rounded($negative(x) ? angle.negate() : angle);
    }

    /**
     * The Ecstasy receiver is the x coordinate, and its argument is y.
     */
    public static int $atan2(int x, int y) {
        if ($isNaN(x) || $isNaN(y)) {
            return $propagate(x, y);
        }
        BigInteger angle;
        if ($isInfinite(x) && $isInfinite(y)) {
            angle = $HALF_PI.shiftRight(1);
        } else if ($isZero(y) || $isInfinite(x)) {
            angle = BigInteger.ZERO;
        } else if ($isZero(x) || $isInfinite(y)) {
            angle = $HALF_PI;
        } else {
            // scale the ratio, since either coordinate on its own could be subnormal
            int exp = $exponent(y) - $exponent(x);
            BigInteger t = $ratio(valueOf($significand(y)), valueOf($significand(x)));
            BigInteger r = exp >= 0 ? t.multiply(TEN.pow(exp)) : t.divide(TEN.pow(-exp));
            if (!$negative(x) && r.compareTo($TINY_RATIO) < 0) {
                // atan(r) is just below r at a rounding midpoint
                int result = $fromBigInteger(t.subtract(ONE), exp - $SCALE);
                return $negative(y) ? $neg(result) : result;
            }
            angle = $atan(r);
        }
        int result = $rounded($negative(x) ? $FIXED_PI.subtract(angle) : angle);
        return $negative(y) ? $neg(result) : result;
    }

    /**
     * Reduce a nonnegative argument to [−1/3, 1/2] by using reciprocal and π/4 identities.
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
     *     {@code Dec32 deg2rad()}
     */
    public static int $deg2rad(int x) {
        return $convertAngle(x, $TO_RADIANS, 174_532_925_199L, 13);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 rad2deg()}
     */
    public static int $rad2deg(int x) {
        return $convertAngle(x, $TO_DEGREES, 572_957_795_130L, 10);
    }

    /**
     * The lower bound is the conversion factor truncated to the specified number of decimal
     * places. Both endpoint products fit in a long for decimal32. Only a rounding boundary
     * between them requires the full fixed-point constant.
     */
    private static int $convertAngle(
            int x, BigInteger scale, long lower, int places) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        if ($isZero(x) || $isInfinite(x)) {
            return $canonical(x);
        }
        long    c        = $significand(x);
        int     q        = $exponent(x);
        boolean negative = $negative(x);
        int     lo       = $finish(negative, c * lower, q - places);
        int     hi       = $finish(negative, c * (lower + 1), q - places);
        if (lo == hi) {
            return lo;
        }
        BigInteger result = valueOf(c).multiply(scale);
        return $fromBigInteger(negative ? result.negate() : result, q - $SCALE);
    }

    // ----- hyperbolic functions -----------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Dec32 sinh()}
     */
    public static int $sinh(int x) {
        return $hyperbolic(x, false);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 cosh()}
     */
    public static int $cosh(int x) {
        return $hyperbolic(x, true);
    }

    private static int $hyperbolic(int x, boolean cosine) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        if ($isInfinite(x)) {
            return cosine ? $POS_INFINITY : $canonical(x);
        }
        if ($isZero(x)) {
            return cosine ? $ONE : $canonical(x);
        }
        BigInteger a = $fixed(x).abs();
        int result;
        if (a.compareTo($LARGE) > 0) {
            // the relative contribution from exp(-a) is less than exp(-60)
            result = $exponential(a, true);
        } else if (!cosine && a.compareTo($TINY) < 0) {
            return $canonical(x);
        } else {
            BigInteger exp = $expReduced(a);
            BigInteger inv = $SQUARE.divide(exp);
            result = $rounded((cosine ? exp.add(inv) : exp.subtract(inv)).shiftRight(1));
        }
        return !cosine && $negative(x) ? $neg(result) : result;
    }

    /**
     * Native implementation of:
     *     {@code Dec32 tanh()}
     */
    public static int $tanh(int x) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        int result = $ONE;
        if ($isFinite(x)) {
            BigInteger a = $fixed(x).abs();
            if (a.compareTo($TINY) < 0) {
                return $canonical(x);
            }
            if (a.compareTo($LARGE) <= 0) {
                BigInteger exp = $expReduced(a.shiftLeft(1));
                result = $rounded($ratio(exp.subtract($UNIT), exp.add($UNIT)));
            }
        }
        return $negative(x) ? $neg(result) : result;
    }

    /**
     * Native implementation of:
     *     {@code Dec32 asinh()}
     */
    public static int $asinh(int x) {
        if (!$isFinite(x)) {
            return $isNaN(x) ? $quiet(x) : $canonical(x);
        }
        BigInteger a = $fixed(x).abs();
        if (a.compareTo($TINY) < 0) {
            return $canonical(x);
        }
        int result = $rounded($log(a.add(a.multiply(a).add($SQUARE).sqrt()), -$SCALE));
        return $negative(x) ? $neg(result) : result;
    }

    /**
     * Native implementation of:
     *     {@code Dec32 acosh()}
     */
    public static int $acosh(int x) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        if ($isInfinite(x)) {
            return $negative(x) ? $NaN : $POS_INFINITY;
        }
        int cmp = $compare(x, $ONE);
        if (cmp <= 0) {
            return cmp == 0 ? $ZERO : $NaN;
        }
        BigInteger a = $fixed(x);
        return $rounded($log(a.add(a.multiply(a).subtract($SQUARE).sqrt()), -$SCALE));
    }

    /**
     * Native implementation of:
     *     {@code Dec32 atanh()}
     */
    public static int $atanh(int x) {
        if ($isNaN(x)) {
            return $quiet(x);
        }
        int cmp = $compare($abs(x), $ONE);
        if (cmp > 0) {
            return $NaN;
        }
        int result = $POS_INFINITY;
        if (cmp < 0) {
            BigInteger a = $fixed(x).abs();
            if (a.compareTo($TINY) < 0) {
                return $canonical(x);
            }
            BigInteger ln = $log($UNIT.add(a), 0).subtract($log($UNIT.subtract(a), 0));
            result = $rounded(ln.shiftRight(1));
        }
        return $negative(x) ? $neg(result) : result;
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int hashCode() {
        return $bits;
    }

    @Override
    public boolean equals(java.lang.Object obj) {
        return obj instanceof Dec32 that && this.$bits == that.$bits;
    }
}
