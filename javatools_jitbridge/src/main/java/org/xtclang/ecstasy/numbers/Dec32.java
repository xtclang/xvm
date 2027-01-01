package org.xtclang.ecstasy.numbers;

import java.math.RoundingMode;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

import org.xvm.type.Decimal32;

import org.xvm.type.Number;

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
     * The decimal value for Not-A-Number (NaN).
     */
    public static final int $NaN = $G0_G4_NAN;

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

    @Override
    public java.lang.String toString() {
        return Decimal32.format($bits);
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(int thi$, Ctx ctx) {
        return String.of(ctx, Decimal32.format(thi$));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(int thi$, Ctx ctx) {
        return thi$ < 0 && $isZero(thi$)
                ? Decimal32.format(thi$).length() : $stringLength(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public static AppenderᐸCharᐳ appendTo$p(
            int thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        java.lang.String text = Decimal32.format(thi$);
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
        return $integer(thi$, ctx, 64, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt toUInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toUInt(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 64, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Byte toByte(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toByte(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 8, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int8 toInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt8$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 8, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt16$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 16, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt32$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 32, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt64$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 64, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt128$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 128, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toNibble$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 4, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt8$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 8, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt16$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 16, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt32$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return (int) $integer(thi$, ctx, 32, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt64$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 64, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt128$FP$p(
            int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(thi$, ctx, 128, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    public static IntN toIntN$FP$p(int thi$, Ctx ctx, Rounding direction) {
        return IntN.$box($words(thi$, ctx, true, direction));
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    public static UIntN toUIntN$FP$p(int thi$, Ctx ctx, Rounding direction) {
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
        return Number.convD32toD64(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public static long toDec64$p(int thi$, Ctx ctx) {
        return Number.convD32toD64(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     */
    public static long toDec128$p(int thi$, Ctx ctx) {
        return Number.convD32toD128(thi$, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Float16 toFloat16()}
     */
    public static int $toFloat16(int thi$, Ctx ctx) {
        return Number.convD32toB16(thi$);
    }

    /**
     * Native implementation of:
     *     {@code BFloat16 toBFloat16()}
     */
    public static int $toBFloat16(int thi$, Ctx ctx) {
        return Number.convD32toB16bf(thi$);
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
        return Decimal32.compare(x, y);
    }

    /**
     * The internal equals method for two Dec32 values called by the equals methods generated
     * in {@link org.xvm.javajit.builders.CommonBuilder#assembleConstEquals}
     * and also in {@link TypeConstant#buildCompare}
     *
     * @return {@code true} if the two Dec32 values are equal, {@code false} otherwise.
     */
    public static boolean $equals(int value1, int value2) {
        return Decimal32.equals(value1, value2);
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
    @Override
    public int $getExponent() {
        return $exponent($ensureFiniteBits($bits));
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

    public static final boolean $SIGNED = Decimal32.SIGNED;
    public static final int $BIT_LENGTH             = Decimal32.BIT_LENGTH;
    public static final int $BYTE_LENGTH            = Decimal32.BYTE_LENGTH;
    public static final int $RADIX                  = Decimal32.RADIX;
    public static final int $PRECISION              = Decimal32.PRECISION;
    public static final int $EMAX                   = Decimal32.EMAX;
    public static final int $EMIN                   = Decimal32.EMIN;
    public static final int $BIAS                   = Decimal32.BIAS;
    public static final int $SIGNIFICAND_BIT_LENGTH = Decimal32.SIGNIFICAND_BIT_LENGTH;
    public static final int $EXPONENT_BIT_LENGTH    = Decimal32.EXPONENT_BIT_LENGTH;
    static final int $TRAILING_MASK = Decimal32.TRAILING_MASK;
    public static final int $ZERO = Decimal32.ZERO_BITS;
    public static final int $ONE  = Decimal32.ONE_BITS;
    public static final int $PI   = Decimal32.PI;
    public static final int $E    = Decimal32.E;

    static int $combination(int x) {
        return Decimal32.combination(x);
    }

    /**
     * Native implementation of:
     *     {@code Boolean negative.get()}
     */
    public static boolean $negative(int x) {
        return Decimal32.negative(x);
    }

    public static boolean $isFinite(int x) {
        return Decimal32.isFinite(x);
    }

    public static boolean $isInfinite(int x) {
        return Decimal32.isInfinite(x);
    }

    public static boolean $isNaN(int x) {
        return Decimal32.isNaN(x);
    }

    public static boolean $isZero(int x) {
        return Decimal32.isZero(x);
    }

    public static boolean $isCanonical(int x) {
        return Decimal32.isCanonical(x);
    }

    public static boolean $isNormal(int x) {
        return Decimal32.isNormal(x);
    }

    public static boolean $isSubnormal(int x) {
        return Decimal32.isSubnormal(x);
    }

    public static int $signum(int x) {
        return Decimal32.signum(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 abs()}
     */
    public static int $abs(int x) {
        return Decimal32.abs(x);
    }

    public static int $copySign(int x, int y) {
        return Decimal32.copySign(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 neg()}
     */
    public static int $neg(int x) {
        return Decimal32.neg(x);
    }

    static int $canonical(int x) {
        return Decimal32.canonical(x);
    }

    public static int $exponent(int x) {
        return Decimal32.exponent(x);
    }

    public static int $significand(int x) {
        return Decimal32.significand(x);
    }

    static int $encode(long coefficient) {
        return Decimal32.encode(coefficient);
    }

    static int $digits(long n) {
        return Decimal32.digits(n);
    }

    static int $finish(boolean negative, long c, int q, boolean sticky) {
        return Decimal32.finish(negative, c, q, sticky);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 scaleByPow(Int n)}
     */
    public static int $scaleByPow(int x, long n) {
        return Decimal32.scaleByPow(x, n);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 floor()}
     */
    public static int $floor(int x) {
        return Decimal32.floor(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 ceil()}
     */
    public static int $ceil(int x) {
        return Decimal32.ceil(x);
    }

    public static int $round(int x) {
        return Decimal32.round(x);
    }

    public static int $round(int x, RoundingMode mode) {
        return Decimal32.round(x, mode);
    }

    public static int $quantize(int x, int y, RoundingMode mode) {
        return Decimal32.quantize(x, y, mode);
    }

    private static long $roundDigits(boolean negative, long c, int drop, RoundingMode mode) {
        return Decimal32.roundDigits(negative, c, drop, mode);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 add(Dec32 n)}
     */
    public static int $add(int x, int y) {
        return Decimal32.add(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 sub(Dec32 n)}
     */
    public static int $sub(int x, int y) {
        return Decimal32.sub(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 mul(Dec32 n)}
     */
    public static int $mul(int x, int y) {
        return Decimal32.mul(x, y);
    }

    public static int $fma(int x, int y, int z) {
        return Decimal32.fma(x, y, z);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 div(Dec32 n)}
     */
    public static int $div(int x, int y) {
        return Decimal32.div(x, y);
    }

    public static int $quotient(int x, int y) {
        return Decimal32.quotient(x, y);
    }

    public static int $remainder(int x, int y) {
        return Decimal32.remainder(x, y);
    }

    public static int $ieeeRemainder(int x, int y) {
        return Decimal32.ieeeRemainder(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 mod(Dec32 n)}
     */
    public static int $mod(int x, int y) {
        return Decimal32.mod(x, y);
    }

    public static boolean $isEqual(int x, int y) {
        return Decimal32.isEqual(x, y);
    }

    public static int $hashCode(int x) {
        return Decimal32.hashCode(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 nextUp()}
     */
    public static int $nextUp(int x) {
        return Decimal32.nextUp(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 nextDown()}
     */
    public static int $nextDown(int x) {
        return Decimal32.nextDown(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 sqrt()}
     */
    public static int $sqrt(int x) {
        return Decimal32.sqrt(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 cbrt()}
     */
    public static int $cbrt(int x) {
        return Decimal32.cbrt(x);
    }

    public static int $of(boolean negative, long significand, int exponent) {
        return Decimal32.of(negative, significand, exponent);
    }
    public static int $fromLong(long value) {
        return Number.convI64toD32(value);
    }

    public static int $fromUnsignedLong(long value) {
        return Number.convU64toD32(value);
    }

    public static long $toLong(int x) {
        return $toInteger(x, 64, true, false, RoundingMode.DOWN);
    }

    /**
     * Convert to an integer of 1 to 64 bits. Unchecked conversions discard the high bits.
     * Signed results are sign extended, unsigned results use the low bits of the returned long.
     */
    public static long $toInteger(
            int x, int width, boolean signed, boolean checked, RoundingMode direction) {
        int  q = $exponent(x);
        long c = $significand(x);
        if (q < 0) {
            c = $roundDigits(x < 0, c, -q, direction);
            q = 0;
        }
        return Number.integralDecimal(c, q, x < 0, width, signed, checked);
    }

    public static int $parse(java.lang.String text) {
        return Decimal32.parse(text);
    }

    public static int $stringLength(int x) {
        return Decimal32.stringLength(x);
    }

    public static java.lang.String $toString(int x) {
        return Decimal32.toString(x);
    }
    // ----- binary conversions --------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double $toDouble(int x) {
        return Number.convD32toB64(x);
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float $toFloat(int x) {
        return Number.convD32toB32(x);
    }

    public static int $toFloat16(int x) {
        return (Number.convD32toB16(x) & 0xFFFF);
    }

    public static int $toBFloat16(int x) {
        return (Number.convD32toB16bf(x) & 0xFFFF);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 toFloat8e5()}
     */
    public static int $toFloat8e5(int x) {
        return Number.convD32toB8e5(x);
    }

    /**
     * Native implementation of:
     *     {@code Float8e4 toFloat8e4()}
     */
    public static int $toFloat8e4(int x) {
        return Number.convD32toB8e4(x);
    }

    public static int $fromDouble(double value) {
        return Number.convB64toD32(value);
    }

    public static int $fromFloat(float value) {
        return Number.convB32toD32(value);
    }

    public static int $fromFloat16(int bits) {
        return Number.convB16toD32(bits);
    }

    public static int $fromBFloat16(int bits) {
        return Number.convB16bftoD32(bits);
    }

    public static int $fromFloat8e5(int bits) {
        return Number.convB8e5toD32(bits);
    }

    public static int $fromFloat8e4(int bits) {
        return Number.convB8e4toD32(bits);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 exp()}
     */
    public static int $exp(int x) {
        return Decimal32.exp(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 log()}
     */
    public static int $log(int x) {
        return Decimal32.log(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 log2()}
     */
    public static int $log2(int x) {
        return Decimal32.log2(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 log10()}
     */
    public static int $log10(int x) {
        return Decimal32.log10(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 pow(Dec32 n)}
     */
    public static int $pow(int x, int y) {
        return Decimal32.pow(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 sin()}
     */
    public static int $sin(int x) {
        return Decimal32.sin(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 cos()}
     */
    public static int $cos(int x) {
        return Decimal32.cos(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 tan()}
     */
    public static int $tan(int x) {
        return Decimal32.tan(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 asin()}
     */
    public static int $asin(int x) {
        return Decimal32.asin(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 acos()}
     */
    public static int $acos(int x) {
        return Decimal32.acos(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 atan()}
     */
    public static int $atan(int x) {
        return Decimal32.atan(x);
    }

    public static int $atan2(int x, int y) {
        return Decimal32.atan2(x, y);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 deg2rad()}
     */
    public static int $deg2rad(int x) {
        return Decimal32.deg2rad(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 rad2deg()}
     */
    public static int $rad2deg(int x) {
        return Decimal32.rad2deg(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 sinh()}
     */
    public static int $sinh(int x) {
        return Decimal32.sinh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 cosh()}
     */
    public static int $cosh(int x) {
        return Decimal32.cosh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 tanh()}
     */
    public static int $tanh(int x) {
        return Decimal32.tanh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 asinh()}
     */
    public static int $asinh(int x) {
        return Decimal32.asinh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 acosh()}
     */
    public static int $acosh(int x) {
        return Decimal32.acosh(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 atanh()}
     */
    public static int $atanh(int x) {
        return Decimal32.atanh(x);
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

    private static long $integer(int n, Ctx ctx, int width, boolean signed,
                                 boolean check, Rounding direction) {
        try {
            return Number.decimalInteger(n, ctx, width, signed, check, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }

    private static long[] $words(int n, Ctx ctx, boolean signed, Rounding direction) {
        try {
            return Number.decimalWords(n, signed, $mode(direction));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }
}
