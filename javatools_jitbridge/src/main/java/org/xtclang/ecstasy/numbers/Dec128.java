package org.xtclang.ecstasy.numbers;

import java.math.BigInteger;
import java.math.RoundingMode;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.type.Decimal128;

import org.xvm.type.Number;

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
    public static final long $POS_ZERO_MS64BITS = Decimal128.POS_ZERO_MS64BITS;
    /**
     * The most significant 64-bits of a decimal value for negative zero.
     */
    public static final long $NEG_ZERO_MS64BITS = Decimal128.POS_ZERO_MS64BITS | Long.MIN_VALUE;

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
     * The high 64 bits of the 128-bit decimal value for positive infinity.
     */
    public static final long $POS_INFINITY_HIGH = $G0_G4_INF;

    /**
     * The high 64 bits of the 128-bit decimal value for negative infinity.
     */
    public static final long $NEG_INFINITY_HIGH = $SIGN_BIT | $G0_G4_INF;

    /**
     * The decimal value for Not-A-Number (NaN).
     */
    public static final long $NaN_HIGH = $G0_G4_NAN;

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

    @Override
    public java.lang.String toString() {
        return Decimal128.format($lowBits, $highBits);
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(long lo, long hi, Ctx ctx) {
        return String.of(ctx, Decimal128.format(lo, hi));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(long lo, long hi, Ctx ctx) {
        return hi < 0 && $isZero(lo, hi)
                ? Decimal128.format(lo, hi).length() : $stringLength(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public static AppenderᐸCharᐳ appendTo$p(
            long lo, long hi, Ctx ctx, AppenderᐸCharᐳ appender) {
        java.lang.String text = Decimal128.format(lo, hi);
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

    public static final boolean $SIGNED = Decimal128.SIGNED;
    public static final int $BIT_LENGTH             = Decimal128.BIT_LENGTH;
    public static final int $BYTE_LENGTH            = Decimal128.BYTE_LENGTH;
    public static final int $RADIX                  = Decimal128.RADIX;
    public static final int $PRECISION              = Decimal128.PRECISION;
    public static final int $EMAX                   = Decimal128.EMAX;
    public static final int $EMIN                   = Decimal128.EMIN;
    public static final int $BIAS                   = Decimal128.BIAS;
    public static final int $SIGNIFICAND_BIT_LENGTH = Decimal128.SIGNIFICAND_BIT_LENGTH;
    public static final int $EXPONENT_BIT_LENGTH    = Decimal128.EXPONENT_BIT_LENGTH;
    public static final int $MIN_EXPONENT           = Decimal128.MIN_EXPONENT;
    public static final int $MAX_EXPONENT           = Decimal128.MAX_EXPONENT;

    static int $digits(long n) {
        return Decimal128.digits(n);
    }

    /**
     * Native implementation of:
     *     {@code Boolean finite.get()}
     */
    public static boolean $finite(long hi) {
        return Decimal128.finite(hi);
    }

    public static boolean $infinite(long hi) {
        return Decimal128.infinite(hi);
    }

    public static boolean $nan(long hi) {
        return Decimal128.nan(hi);
    }

    public static boolean $isZero(long lo, long hi) {
        return Decimal128.isZero(lo, hi);
    }

    public static boolean $isCanonical(long lo, long hi) {
        return Decimal128.isCanonical(lo, hi);
    }

    public static int $signum(long lo, long hi) {
        return Decimal128.signum(lo, hi);
    }

    public static boolean $isSubnormal(long lo, long hi) {
        return Decimal128.isSubnormal(lo, hi);
    }

    public static boolean $isNormal(long lo, long hi) {
        return Decimal128.isNormal(lo, hi);
    }

    public static int $getExponent(long hi) {
        return Decimal128.getExponent(hi);
    }

    static long $upper(long lo, long hi) {
        return Decimal128.upper(lo, hi);
    }

    static long $low(long lo, long hi) {
        return Decimal128.low(lo, hi);
    }

    static long $encode(long c) {
        return Decimal128.encode(c);
    }

    static long $pack(Ctx ctx, boolean negative, long upper, long lower, int q) {
        return Decimal128.pack(ctx, negative, upper, lower, q);
    }

    static long $special(Ctx ctx, boolean negative, long header) {
        return Decimal128.special(ctx, negative, header);
    }

    public static long $canonical(Ctx ctx, long lo, long hi) {
        return Decimal128.canonical(ctx, lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 neg()}
     */
    public static long $neg(Ctx ctx, long lo, long hi) {
        return Decimal128.neg(ctx, lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 abs()}
     */
    public static long $abs(Ctx ctx, long lo, long hi) {
        return Decimal128.abs(ctx, lo, hi);
    }

    public static long $copySign(Ctx ctx, long lo, long hi, long signHigh) {
        return Decimal128.copySign(ctx, lo, hi, signHigh);
    }

    public static BigInteger $getSignificand(long lo, long hi) {
        return Decimal128.getSignificand(lo, hi);
    }

    static long $reduce(Ctx ctx, boolean negative, long upper, long lower, int q,
                        boolean sticky) {
        return Decimal128.reduce(ctx, negative, upper, lower, q, sticky);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 add(Dec128 n)}
     */
    public static long $add(Ctx ctx, long xl, long xh, long yl, long yh) {
        return Decimal128.add(ctx, xl, xh, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 sub(Dec128 n)}
     */
    public static long $sub(Ctx ctx, long xl, long xh, long yl, long yh) {
        return Decimal128.sub(ctx, xl, xh, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 mul(Dec128 n)}
     */
    public static long $mul(Ctx ctx, long xl, long xh, long yl, long yh) {
        return Decimal128.mul(ctx, xl, xh, yl, yh);
    }

    public static long $fma(long xl, long xh, Ctx ctx, long yl, long yh, long zl, long zh) {
        return Decimal128.fma(xl, xh, ctx, yl, yh, zl, zh);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 div(Dec128 n)}
     */
    public static long $div(Ctx ctx, long xl, long xh, long yl, long yh) {
        return Decimal128.div(ctx, xl, xh, yl, yh);
    }

    public static long $quotient(long xl, long xh, Ctx ctx, long yl, long yh) {
        return Decimal128.quotient(xl, xh, ctx, yl, yh);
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
        return Decimal128.remainder(xl, xh, ctx, yl, yh);
    }

    public static long $ieeeRemainder(long xl, long xh, Ctx ctx, long yl, long yh) {
        return Decimal128.ieeeRemainder(xl, xh, ctx, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 mod(Dec128 n)}
     */
    public static long $mod(Ctx ctx, long xl, long xh, long yl, long yh) {
        return Decimal128.mod(ctx, xl, xh, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 floor()}
     */
    public static long $floor(long lo, long hi, Ctx ctx) {
        return Decimal128.floor(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 ceil()}
     */
    public static long $ceil(long lo, long hi, Ctx ctx) {
        return Decimal128.ceil(lo, hi, ctx);
    }

    static boolean $roundUp(Rounding direction, boolean negative, long quotient,
                                   long remainder, long divisor) {
        return Decimal128.roundUp(
                $mode(direction, RoundingMode.HALF_UP), negative, quotient, remainder, divisor);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 round(Rounding direction = TiesToAway)}
     */
    public static long $round(long lo, long hi, Ctx ctx, Rounding direction) {
        return Decimal128.round(lo, hi, ctx, $mode(direction, RoundingMode.HALF_UP));
    }

    public static long $quantize(long xl, long xh, Ctx ctx, long yl, long yh, Rounding direction) {
        return Decimal128.quantize(xl, xh, ctx, yl, yh, $mode(direction, RoundingMode.HALF_UP));
    }

    /**
     * Native implementation of:
     *     {@code Dec128 scaleByPow(Int n)}
     */
    public static long $scaleByPow(long lo, long hi, Ctx ctx, long n) {
        return Decimal128.scaleByPow(lo, hi, ctx, n);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 nextUp()}
     */
    public static long $nextUp(long lo, long hi, Ctx ctx) {
        return Decimal128.nextUp(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 nextDown()}
     */
    public static long $nextDown(long lo, long hi, Ctx ctx) {
        return Decimal128.nextDown(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 sqrt()}
     */
    public static long $sqrt(long lo, long hi, Ctx ctx) {
        return Decimal128.sqrt(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 cbrt()}
     */
    public static long $cbrt(long lo, long hi, Ctx ctx) {
        return Decimal128.cbrt(lo, hi, ctx);
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends Number>
     *             Ordered compare(CompileType value1, CompileType value2)}
     */
    public static int $compare(long xl, long xh, long yl, long yh) {
        return Decimal128.compare(xl, xh, yl, yh);
    }

    static int $compareMagnitude(long ah, long al, int aq, long bh, long bl, int bq) {
        return Decimal128.compareMagnitude(ah, al, aq, bh, bl, bq);
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends Number>
     *             Boolean equals(CompileType value1, CompileType value2)}
     */
    public static boolean $equals(long xl, long xh, long yl, long yh) {
        return Decimal128.equals(xl, xh, yl, yh);
    }

    public static boolean $isEqual(long xl, long xh, long yl, long yh) {
        return Decimal128.isEqual(xl, xh, yl, yh);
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
        return Decimal128.hashCode(lo, hi);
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
        long lower = $low(lo, hi);
        long low = upper * 1_000_000_000_000_000_000L + lower;
        return Int128.$box(low, $binaryHigh(upper, lower, low));
    }

    static long $binaryHigh(long upper, long lower, long low) {
        return Decimal128.binaryHigh(upper, lower, low);
    }

    /**
     * Native implementation of:
     *     {@code (Boolean negative, Int128 significand, Int exponent) split()}
     */
    public static boolean $split(long lo, long hi, Ctx ctx) {
        long upper = $upper(lo, hi);
        long lower = $low(lo, hi);
        ctx.i0 = upper * 1_000_000_000_000_000_000L + lower;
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
        return $integer(lo, hi, ctx, 64, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt toUInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toUInt(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return $integer(lo, hi, ctx, 64, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Byte toByte(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toByte(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(lo, hi, ctx, 8, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int8 toInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt8$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(lo, hi, ctx, 8, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt16$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(lo, hi, ctx, 16, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt32$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(lo, hi, ctx, 32, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt64$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return $integer(lo, hi, ctx, 64, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt128$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return $integer(lo, hi, ctx, 128, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toNibble$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(lo, hi, ctx, 4, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt8$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(lo, hi, ctx, 8, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt16$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(lo, hi, ctx, 16, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt32$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(lo, hi, ctx, 32, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt64$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return $integer(lo, hi, ctx, 64, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt128$FP$p(long lo, long hi, Ctx ctx, boolean checkBounds,
            boolean dfltCheckBounds, Rounding direction) {
        return $integer(lo, hi, ctx, 128, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    public static IntN toIntN$FP$p(long lo, long hi, Ctx ctx, Rounding direction) {
        return IntN.$box($words(lo, hi, ctx, true, direction));
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    public static UIntN toUIntN$FP$p(long lo, long hi, Ctx ctx, Rounding direction) {
        return UIntN.$box($words(lo, hi, ctx, false, direction));
    }

    public static long $of(Ctx ctx, boolean negative, BigInteger significand, int exponent) {
        return Decimal128.of(ctx, negative, significand, exponent);
    }
    public static long $fromLong(Ctx ctx, long value) {
        return Number.convI64toD128(value, ctx);
    }

    public static long $fromUnsignedLong(Ctx ctx, long value) {
        return Number.convU64toD128(value, ctx);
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

    public static long $toLong(long lo, long hi) {
        if (!$finite(hi)) {
            throw new ArithmeticException("Non-finite decimal");
        }
        return Number.convD128toI64(lo, hi, false, null);
    }

    // ----- decimal conversions -------------------------------------------------------------------

    public static int $toDec32(long lo, long hi) {
        return Number.convD128toD32(lo, hi);
    }

    public static long $toDec64(long lo, long hi) {
        return Number.convD128toD64(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    public static int toDec32$p(long lo, long hi, Ctx ctx) {
        return Number.convD128toD32(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public static long toDec64$p(long lo, long hi, Ctx ctx) {
        return Number.convD128toD64(lo, hi);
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
    public static int $toFloat16(long lo, long hi, Ctx ctx) {
        return Number.convD128toB16(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code BFloat16 toBFloat16()}
     */
    public static int $toBFloat16(long lo, long hi, Ctx ctx) {
        return Number.convD128toB16bf(lo, hi);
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
        return Number.convD128toB64(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float $toFloat(long lo, long hi) {
        return Number.convD128toB32(lo, hi);
    }

    public static int $toFloat16(long lo, long hi) {
        return (Number.convD128toB16(lo, hi) & 0xFFFF);
    }

    public static int $toBFloat16(long lo, long hi) {
        return (Number.convD128toB16bf(lo, hi) & 0xFFFF);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 toFloat8e5()}
     */
    public static int $toFloat8e5(long lo, long hi) {
        return Number.convD128toB8e5(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Float8e4 toFloat8e4()}
     */
    public static int $toFloat8e4(long lo, long hi) {
        return Number.convD128toB8e4(lo, hi);
    }

    public static long $fromDouble(Ctx ctx, double value) {
        return Number.convB64toD128(value, ctx);
    }

    public static long $fromFloat(Ctx ctx, float value) {
        return Number.convB32toD128(value, ctx);
    }

    public static long $fromFloat16(Ctx ctx, int bits) {
        return Number.convB16toD128(bits, ctx);
    }

    public static long $fromBFloat16(Ctx ctx, int bits) {
        return Number.convB16bftoD128(bits, ctx);
    }

    public static long $fromFloat8e5(Ctx ctx, int bits) {
        return Number.convB8e5toD128(bits, ctx);
    }

    public static long $fromFloat8e4(Ctx ctx, int bits) {
        return Number.convB8e4toD128(bits, ctx);
    }

    public static long $parse(java.lang.String text, Ctx ctx) {
        return Decimal128.parse(text, ctx);
    }

    public static int $stringLength(long lo, long hi) {
        return Decimal128.stringLength(lo, hi);
    }

    public static java.lang.String $toString(long lo, long hi) {
        return Decimal128.toString(lo, hi);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 exp()}
     */
    public static long $exp(long xl, long xh, Ctx ctx) {
        return Decimal128.exp(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 log()}
     */
    public static long $log(long xl, long xh, Ctx ctx) {
        return Decimal128.log(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 log2()}
     */
    public static long $log2(long xl, long xh, Ctx ctx) {
        return Decimal128.log2(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 log10()}
     */
    public static long $log10(long xl, long xh, Ctx ctx) {
        return Decimal128.log10(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 pow(Dec128 n)}
     */
    public static long $pow(long xl, long xh, Ctx ctx, long yl, long yh) {
        return Decimal128.pow(xl, xh, ctx, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 sin()}
     */
    public static long $sin(long xl, long xh, Ctx ctx) {
        return Decimal128.sin(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 cos()}
     */
    public static long $cos(long xl, long xh, Ctx ctx) {
        return Decimal128.cos(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 tan()}
     */
    public static long $tan(long xl, long xh, Ctx ctx) {
        return Decimal128.tan(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 asin()}
     */
    public static long $asin(long xl, long xh, Ctx ctx) {
        return Decimal128.asin(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 acos()}
     */
    public static long $acos(long xl, long xh, Ctx ctx) {
        return Decimal128.acos(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 atan()}
     */
    public static long $atan(long xl, long xh, Ctx ctx) {
        return Decimal128.atan(xl, xh, ctx);
    }

    public static long $atan2(long xl, long xh, Ctx ctx, long yl, long yh) {
        return Decimal128.atan2(xl, xh, ctx, yl, yh);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 deg2rad()}
     */
    public static long $deg2rad(long xl, long xh, Ctx ctx) {
        return Decimal128.deg2rad(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 rad2deg()}
     */
    public static long $rad2deg(long xl, long xh, Ctx ctx) {
        return Decimal128.rad2deg(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 sinh()}
     */
    public static long $sinh(long xl, long xh, Ctx ctx) {
        return Decimal128.sinh(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 cosh()}
     */
    public static long $cosh(long xl, long xh, Ctx ctx) {
        return Decimal128.cosh(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 tanh()}
     */
    public static long $tanh(long xl, long xh, Ctx ctx) {
        return Decimal128.tanh(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 asinh()}
     */
    public static long $asinh(long xl, long xh, Ctx ctx) {
        return Decimal128.asinh(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 acosh()}
     */
    public static long $acosh(long xl, long xh, Ctx ctx) {
        return Decimal128.acosh(xl, xh, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 atanh()}
     */
    public static long $atanh(long xl, long xh, Ctx ctx) {
        return Decimal128.atanh(xl, xh, ctx);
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

    @Override
    public int $getExponent() {
        return $getExponent($highBits);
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

    private static long $integer(long lo, long hi, Ctx ctx, int width, boolean signed,
                                 boolean check, Rounding direction) {
        try {
            return Number.decimalInteger(lo, hi, ctx, width, signed, check, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }

    private static long[] $words(long lo, long hi, Ctx ctx, boolean signed, Rounding direction) {
        try {
            return Number.decimalWords(lo, hi, signed, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }
}
