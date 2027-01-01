package org.xtclang.ecstasy.numbers;

import java.math.RoundingMode;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

import org.xvm.type.Decimal64;

import org.xvm.type.Number;

/**
 * Native Dec64 wrapper and IEEE 754 decimal64 operations.
 */
public class Dec64 extends DecimalFPNumber {
    /**
     * The sign bit for a 64-bit IEEE 754 decimal.
     */
    private static final long $SIGN_BIT = 1L << 63;

    /**
     * The amount to shift the G3 bit of a 64-bit IEEE 754 decimal.
     */
    private static final int $G3_SHIFT = 59;

    /**
     * The bit mask for the G0-G3 bits of a 64-bit IEEE 754 decimal.
     */
    private static final long $G0_G3_MASK = 0b1111L << $G3_SHIFT;

    /**
     * The amount to shift the G4 bit of a 64-bit IEEE 754 decimal.
     */
    private static final int $G4_SHIFT = 58;

    /**
     * The value for the G0-G4 bits of a 64-bit IEEE 754 decimal that indicate that the decimal
     * value is infinite.
     */
    private static final long $G0_G4_INF = 0b11110L << $G4_SHIFT;

    /**
     * The decimal value for positive infinity.
     */
    public static final long $POS_INFINITY = $G0_G4_INF;

    /**
     * The decimal value for negative infinity.
     */
    public static final long $NEG_INFINITY = $SIGN_BIT | $G0_G4_INF;

    /**
     * The value for the G0-G4 bits of a 64-bit IEEE 754 decimal that indicate that the decimal
     * value is "Not a Number" (NaN).
     */
    private static final long $G0_G4_NAN = 0b11111L << $G4_SHIFT;

    /**
     * The decimal value for Not-A-Number (NaN).
     */
    public static final long $NaN = $G0_G4_NAN;

    /**
     * The value of this IEEE-754-2008 64-bit decimal contained in a {@code long}.
     */
    public final long $bits;

    /**
     * Construct a decimal value from a Java {@code long} whose format is that of an IEEE-754-2008
     * 64-bit decimal.
     *
     * @param nBits  a 64-bit Java {@code long} containing the bits of an IEEE-754-2008 decimal
     */
    public Dec64(long nBits) {
        $bits = nBits;
    }

    // ----- JIT methods ---------------------------------------------------------------------------

    public static Dec64 $box(long value) {
        return new Dec64(value);
    }

    @Override
    public java.lang.String toString() {
        return Decimal64.format($bits);
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(long thi$, Ctx ctx) {
        return String.of(ctx, Decimal64.format(thi$));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(long thi$, Ctx ctx) {
        return thi$ < 0 && $isZero(thi$)
                ? Decimal64.format(thi$).length() : $stringLength(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public static AppenderᐸCharᐳ appendTo$p(
            long thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        java.lang.String text = Decimal64.format(thi$);
        for (int i = 0, n = text.length(); i < n; ++i) {
            appender = appender.add$p(ctx, text.charAt(i));
        }
        return appender;
    }

    /**
     * Native implementation of:
     *     {@code Boolean infinity.get()}
     */
    public static boolean infinity$get$p(long thi$, Ctx ctx) {
        return $isInfinite(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Boolean finite.get()}
     */
    public static boolean finite$get$p(long thi$, Ctx ctx) {
        return $isFinite(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Boolean NaN.get()}
     */
    public static boolean NaN$get$p(long thi$, Ctx ctx) {
        return $isNaN(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Int toInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toInt(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 64, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt toUInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toUInt(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 64, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Byte toByte(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toByte(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 8, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int8 toInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt8$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 8, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt16$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 16, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt32$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 32, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt64$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 64, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt128$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 128, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toNibble$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 4, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt8$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 8, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt16$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 16, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt32$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 32, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt64$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 64, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt128$FP$p(
            long thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 128, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    public static IntN toIntN$FP$p(long thi$, Ctx ctx, Rounding direction) {
        return IntN.$box($words(thi$, ctx, true, direction));
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    public static UIntN toUIntN$FP$p(long thi$, Ctx ctx, Rounding direction) {
        return UIntN.$box($words(thi$, ctx, false, direction));
    }

    @Override
    protected long $toInteger(Ctx ctx, int width, boolean signed, boolean checked,
                              Rounding direction) {
        return $integer($bits, ctx, width, signed, checked, direction);
    }

    @Override
    public long[] $toWords(Ctx ctx, boolean signed, Rounding direction) {
        return $words($bits, ctx, signed, direction);
    }

    // ----- FPNumber ------------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Int precision.get()}
     */
    public static long $precision(long thi$, Ctx ctx) {
        return $PRECISION;
    }

    /**
     * Native implementation of:
     *     {@code Int significandBitLength.get()}
     */
    public static long $significandBitLength(long thi$, Ctx ctx) {
        return $SIGNIFICAND_BIT_LENGTH;
    }

    /**
     * Native implementation of:
     *     {@code IntNumber exponent.get()}
     */
    public static IntNumber $exponent(long thi$, Ctx ctx) {
        return Int64.$box($exponent(thi$));
    }

    /**
     * Native implementation of:
     *     {@code IntNumber significand.get()}
     */
    public static IntNumber $significand(long thi$, Ctx ctx) {
        return Int64.$box($significand(thi$));
    }

    /**
     * Native implementation of:
     *     {@code (Boolean negative, Int significand, Int exponent) split()}
     */
    public static boolean $split(long thi$, Ctx ctx) {
        ctx.i0 = $significand(thi$);
        ctx.i1 = $exponent(thi$);
        return thi$ < 0;
    }

    /**
     * Native implementation of:
     *     {@code Dec64 round(Rounding direction = TiesToAway)}
     */
    public static long $round(long thi$, Ctx ctx, Rounding direction) {
        return $round(thi$, $mode(direction, RoundingMode.HALF_UP));
    }

    /**
     * Native implementation of:
     *     {@code (Number quotient, Number remainder) divrem(Number n)}
     */
    public static long $divrem(long thi$, Ctx ctx, long divisor) {
        ctx.i0 = $remainder(thi$, divisor);
        return $quotient(thi$, divisor);
    }

    // ----- conversion ----------------------------------------------------------------------------

    public static int $toDec32(long x) {
        return Number.convD64toD32(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    public static int toDec32$p(long thi$, Ctx ctx) {
        return Number.convD64toD32(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public static long toDec64$p(long thi$, Ctx ctx) {
        return thi$;
    }

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     */
    public static long toDec128$p(long thi$, Ctx ctx) {
        return Number.convD64toD128(thi$, ctx);
    }

    static long $dec128High(long bits) {
        return Decimal64.dec128High(bits);
    }

    static long $dec128Low(long bits) {
        return Decimal64.dec128Low(bits);
    }

    /**
     * Native implementation of:
     *     {@code Float16 toFloat16()}
     */
    public static int $toFloat16(long thi$, Ctx ctx) {
        return Number.convD64toB16(thi$);
    }

    /**
     * Native implementation of:
     *     {@code BFloat16 toBFloat16()}
     */
    public static int $toBFloat16(long thi$, Ctx ctx) {
        return Number.convD64toB16bf(thi$);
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
        return $toDec32($bits);
    }

    @Override
    public long toDec64$p(Ctx ctx) {
        return $bits;
    }

    @Override
    public long toDec128$p(Ctx ctx) {
        return toDec128$p($bits, ctx);
    }

    // ----- internal JIT support ------------------------------------------------------------------

    /**
     * The internal compare method for two Dec64 values called by the compare methods generated
     * in {@link org.xvm.javajit.builders.CommonBuilder#assembleConstCompare}
     * and also in {@link TypeConstant#buildCompare}
     *
     * @param x  the bits of the first value
     * @param y  the bits of the second value
     *
     * @return a negative integer if the first Dec64 is lower than the second, zero if both Dec64
     *         values are equal, or a positive integer if the first Dec64 is greater than the
     *         second.
     */
    public static int $compare(long x, long y) {
        return Decimal64.compare(x, y);
    }

    /**
     * The internal equals method for two Dec64 values called by the equals methods generated
     * in {@link org.xvm.javajit.builders.CommonBuilder#assembleConstEquals}
     * and also in {@link TypeConstant#buildCompare}
     *
     * @return {@code true} if the two Dec64 values are equal, {@code false} otherwise.
     */
    public static boolean $equals(long value1, long value2) {
        return Decimal64.equals(value1, value2);
    }

    // ----- helper methods ------------------------------------------------------------------------

    @Override
    public int $compareForObjectOrder(DecimalFPNumber that) {
        return that instanceof Dec64 dec ? $compare($bits, dec.$bits)
                                         : super.$compareForObjectOrder(that);
    }

    @Override
    public int $numericHashCode() {
        return $hashCode($bits);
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
        return (int) ($bits >>> 57);
    }

    @Override
    public boolean $isZero() {
        return $isZero($bits);
    }

    /**
     * @return the significand of the decimal as a long
     */
    public long $getSignificand() {
        return $significand($ensureFiniteBits($bits));
    }

    /**
     * @return the exponent of the decimal as an int
     */
    @Override
    public int $getExponent() {
        return $exponent($ensureFiniteBits($bits));
    }

    /**
     * Test the passed bits to ensure that they are finite; if they are not, throw an exception.
     *
     * @param nBits  the 64-bit IEEE-754-2008 decimal value
     *
     * @return a finite 64-bit IEEE-754-2008 decimal value
     *
     * @throws NumberFormatException if the decimal is either a NaN or an Infinity value
     */
    public static long $ensureFiniteBits(long nBits) {
        if ((nBits & $G0_G3_MASK) == $G0_G3_MASK) {
            throw new NumberFormatException("Not a finite value");
        }
        return nBits;
    }

    public static final boolean $SIGNED = Decimal64.SIGNED;
    public static final int $BIT_LENGTH             = Decimal64.BIT_LENGTH;
    public static final int $BYTE_LENGTH            = Decimal64.BYTE_LENGTH;
    public static final int $RADIX                  = Decimal64.RADIX;
    public static final int $PRECISION              = Decimal64.PRECISION;
    public static final int $EMAX                   = Decimal64.EMAX;
    public static final int $EMIN                   = Decimal64.EMIN;
    public static final int $BIAS                   = Decimal64.BIAS;
    public static final int $SIGNIFICAND_BIT_LENGTH = Decimal64.SIGNIFICAND_BIT_LENGTH;
    public static final int $EXPONENT_BIT_LENGTH    = Decimal64.EXPONENT_BIT_LENGTH;
    static final long $TRAILING_MASK = Decimal64.TRAILING_MASK;
    public static final long $ZERO = Decimal64.ZERO_BITS;
    public static final long $ONE  = Decimal64.ONE_BITS;
    public static final long $PI   = Decimal64.PI;
    public static final long $E    = Decimal64.E;

    private static int $combination(long x) {
        return Decimal64.combination(x);
    }

    /**
     * Native implementation of:
     *     {@code Boolean negative.get()}
     */
    public static boolean $negative(long x) {
        return Decimal64.negative(x);
    }

    public static boolean $isFinite(long x) {
        return Decimal64.isFinite(x);
    }

    public static boolean $isInfinite(long x) {
        return Decimal64.isInfinite(x);
    }

    public static boolean $isNaN(long x) {
        return Decimal64.isNaN(x);
    }

    public static boolean $isZero(long x) {
        return Decimal64.isZero(x);
    }

    public static boolean $isCanonical(long x) {
        return Decimal64.isCanonical(x);
    }

    public static boolean $isNormal(long x) {
        return Decimal64.isNormal(x);
    }

    public static boolean $isSubnormal(long x) {
        return Decimal64.isSubnormal(x);
    }

    public static int $signum(long x) {
        return Decimal64.signum(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 abs()}
     */
    public static long $abs(long x) {
        return Decimal64.abs(x);
    }

    public static long $copySign(long x, long y) {
        return Decimal64.copySign(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 neg()}
     */
    public static long $neg(long x) {
        return Decimal64.neg(x);
    }

    private static long $canonical(long x) {
        return Decimal64.canonical(x);
    }

    public static int $exponent(long x) {
        return Decimal64.exponent(x);
    }

    public static long $significand(long x) {
        return Decimal64.significand(x);
    }

    static long $encode(long coefficient) {
        return Decimal64.encode(coefficient);
    }

    static int $digits(long n) {
        return Decimal64.digits(n);
    }

    static long $finish(boolean negative, long c, int q, boolean sticky) {
        return Decimal64.finish(negative, c, q, sticky);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 scaleByPow(Int n)}
     */
    public static long $scaleByPow(long x, long n) {
        return Decimal64.scaleByPow(x, n);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 floor()}
     */
    public static long $floor(long x) {
        return Decimal64.floor(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 ceil()}
     */
    public static long $ceil(long x) {
        return Decimal64.ceil(x);
    }

    public static long $round(long x) {
        return Decimal64.round(x);
    }

    public static long $round(long x, RoundingMode mode) {
        return Decimal64.round(x, mode);
    }

    public static long $quantize(long x, long y, RoundingMode mode) {
        return Decimal64.quantize(x, y, mode);
    }

    private static long $roundDigits(boolean negative, long c, int drop, RoundingMode mode) {
        return Decimal64.roundDigits(negative, c, drop, mode);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 add(Dec64 n)}
     */
    public static long $add(long x, long y) {
        return Decimal64.add(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 sub(Dec64 n)}
     */
    public static long $sub(long x, long y) {
        return Decimal64.sub(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 mul(Dec64 n)}
     */
    public static long $mul(long x, long y) {
        return Decimal64.mul(x, y);
    }

    public static long $fma(long x, long y, long z) {
        return Decimal64.fma(x, y, z);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 div(Dec64 n)}
     */
    public static long $div(long x, long y) {
        return Decimal64.div(x, y);
    }

    public static long $quotient(long x, long y) {
        return Decimal64.quotient(x, y);
    }

    public static long $remainder(long x, long y) {
        return Decimal64.remainder(x, y);
    }

    public static long $ieeeRemainder(long x, long y) {
        return Decimal64.ieeeRemainder(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 mod(Dec64 n)}
     */
    public static long $mod(long x, long y) {
        return Decimal64.mod(x, y);
    }

    public static boolean $isEqual(long x, long y) {
        return Decimal64.isEqual(x, y);
    }

    public static int $hashCode(long x) {
        return Decimal64.hashCode(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 nextUp()}
     */
    public static long $nextUp(long x) {
        return Decimal64.nextUp(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 nextDown()}
     */
    public static long $nextDown(long x) {
        return Decimal64.nextDown(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 sqrt()}
     */
    public static long $sqrt(long x) {
        return Decimal64.sqrt(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 cbrt()}
     */
    public static long $cbrt(long x) {
        return Decimal64.cbrt(x);
    }

    public static long $of(boolean negative, long significand, int exponent) {
        return Decimal64.of(negative, significand, exponent);
    }
    public static long $fromLong(long value) {
        return Number.convI64toD64(value);
    }

    public static long $fromUnsignedLong(long value) {
        return Number.convU64toD64(value);
    }

    public static long $toLong(long x) {
        return $toInteger(x, 64, true, false, RoundingMode.DOWN);
    }

    /**
     * Convert to an integer of 1 to 64 bits. Unchecked conversions discard the high bits.
     * Signed results are sign extended, unsigned results use the low bits of the returned long.
     */
    public static long $toInteger(
            long x, int width, boolean signed, boolean checked, RoundingMode direction) {
        int  q = $exponent(x);
        long c = $significand(x);
        if (q < 0) {
            c = $roundDigits(x < 0, c, -q, direction);
            q = 0;
        }
        return Number.integralDecimal(c, q, x < 0, width, signed, checked);
    }

    public static long $parse(java.lang.String text) {
        return Decimal64.parse(text);
    }

    private static int $stringLength(long x) {
        return Decimal64.stringLength(x);
    }

    public static java.lang.String $toString(long x) {
        return Decimal64.toString(x);
    }
    // ----- binary conversions --------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double $toDouble(long x) {
        return Number.convD64toB64(x);
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float $toFloat(long x) {
        return Number.convD64toB32(x);
    }

    public static int $toFloat16(long x) {
        return (Number.convD64toB16(x) & 0xFFFF);
    }

    public static int $toBFloat16(long x) {
        return (Number.convD64toB16bf(x) & 0xFFFF);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 toFloat8e5()}
     */
    public static int $toFloat8e5(long x) {
        return Number.convD64toB8e5(x);
    }

    /**
     * Native implementation of:
     *     {@code Float8e4 toFloat8e4()}
     */
    public static int $toFloat8e4(long x) {
        return Number.convD64toB8e4(x);
    }

    public static long $fromDouble(double value) {
        return Number.convB64toD64(value);
    }

    public static long $fromFloat(float value) {
        return Number.convB32toD64(value);
    }

    public static long $fromFloat16(int bits) {
        return Number.convB16toD64(bits);
    }

    public static long $fromBFloat16(int bits) {
        return Number.convB16bftoD64(bits);
    }

    public static long $fromFloat8e5(int bits) {
        return Number.convB8e5toD64(bits);
    }

    public static long $fromFloat8e4(int bits) {
        return Number.convB8e4toD64(bits);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 exp()}
     */
    public static long $exp(long x) {
        return Decimal64.exp(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 log()}
     */
    public static long $log(long x) {
        return Decimal64.log(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 log2()}
     */
    public static long $log2(long x) {
        return Decimal64.log2(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 log10()}
     */
    public static long $log10(long x) {
        return Decimal64.log10(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 pow(Dec64 n)}
     */
    public static long $pow(long x, long y) {
        return Decimal64.pow(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 sin()}
     */
    public static long $sin(long x) {
        return Decimal64.sin(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 cos()}
     */
    public static long $cos(long x) {
        return Decimal64.cos(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 tan()}
     */
    public static long $tan(long x) {
        return Decimal64.tan(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 asin()}
     */
    public static long $asin(long x) {
        return Decimal64.asin(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 acos()}
     */
    public static long $acos(long x) {
        return Decimal64.acos(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 atan()}
     */
    public static long $atan(long x) {
        return Decimal64.atan(x);
    }

    public static long $atan2(long x, long y) {
        return Decimal64.atan2(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 deg2rad()}
     */
    public static long $deg2rad(long x) {
        return Decimal64.deg2rad(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 rad2deg()}
     */
    public static long $rad2deg(long x) {
        return Decimal64.rad2deg(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 sinh()}
     */
    public static long $sinh(long x) {
        return Decimal64.sinh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 cosh()}
     */
    public static long $cosh(long x) {
        return Decimal64.cosh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 tanh()}
     */
    public static long $tanh(long x) {
        return Decimal64.tanh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 asinh()}
     */
    public static long $asinh(long x) {
        return Decimal64.asinh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 acosh()}
     */
    public static long $acosh(long x) {
        return Decimal64.acosh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 atanh()}
     */
    public static long $atanh(long x) {
        return Decimal64.atanh(x);
    }
    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int hashCode() {
        return Long.hashCode($bits);
    }

    @Override
    public boolean equals(java.lang.Object obj) {
        return obj instanceof Dec64 that && this.$bits == that.$bits;
    }

    private static long $integer(long n, Ctx ctx, int width, boolean signed,
                                 boolean check, Rounding direction) {
        try {
            return Number.decimalInteger(n, ctx, width, signed, check, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }

    private static long[] $words(long n, Ctx ctx, boolean signed, Rounding direction) {
        try {
            return Number.decimalWords(n, signed, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }
}
