package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;
import java.math.BigInteger;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

/**
 * Native Float8e5 (E5M2) wrapper and operations on the raw FP8 encoding.
 * Registers, arrays and boxed values carry the encoding in a Java {@code byte}.
 */
public class Float8e5 extends BinaryFPNumber {
    public final byte $value;

    // Cache immutable interop values on demand. Racing initializations are equivalent.
    private volatile BigDecimal $decimal;
    private volatile BigInteger $truncated;
    private volatile String $text;

    private Float8e5(byte value) {
        $value = value;
    }

    // Every encoding has a unique box, including signed zeros and all NaN payloads.
    private static final Float8e5[] $CACHE = new Float8e5[256];
    private static final float[] $VALUES = new float[256];
    private static final java.lang.String[] $TEXT = new java.lang.String[256];
    private static final short[] $ORDER = new short[256];
    private static final byte[] $FLOOR = new byte[256];
    private static final byte[] $CEIL = new byte[256];
    private static final byte[] $AWAY = new byte[256];
    private static final byte[] $EVEN = new byte[256];

    // Each elementary function costs only 256 bytes of results.
    private static final byte[] $SQRT = new byte[256];
    private static final byte[] $CBRT = new byte[256];
    private static final byte[] $EXP = new byte[256];
    private static final byte[] $LOG = new byte[256];
    private static final byte[] $LOG2 = new byte[256];
    private static final byte[] $LOG10 = new byte[256];
    private static final byte[] $SIN = new byte[256];
    private static final byte[] $COS = new byte[256];
    private static final byte[] $TAN = new byte[256];
    private static final byte[] $ASIN = new byte[256];
    private static final byte[] $ACOS = new byte[256];
    private static final byte[] $ATAN = new byte[256];
    private static final byte[] $SINH = new byte[256];
    private static final byte[] $COSH = new byte[256];
    private static final byte[] $TANH = new byte[256];
    private static final byte[] $ASINH = new byte[256];
    private static final byte[] $ACOSH = new byte[256];
    private static final byte[] $ATANH = new byte[256];
    private static final byte[] $DEG2RAD = new byte[256];
    private static final byte[] $RAD2DEG = new byte[256];

    // Addition includes both signs to distinguish cancellation from -0 + -0. The other
    // operations need only the two magnitudes. Each entry is a complete, rounded result.
    private static final byte[] $SUM = new byte[256 * 256];
    private static final byte[] $PRODUCT = new byte[128 * 128];
    private static final byte[] $QUOTIENT = new byte[128 * 128];
    private static final byte[] $REMAINDER = new byte[128 * 128];
    private static final byte[] $MODULO = new byte[128 * 128];

    static {
        for (int i = 0; i < 256; ++i) {
            int   mag = i & 0x7F;
            int   exp = mag >>> 2;
            int   sig = mag & 0x03;
            float abs = mag > 0x7C ? Float.NaN
                    : mag == 0x7C ? Float.POSITIVE_INFINITY
                    : exp == 0 ? sig * 0x1.0p-16f
                    : Float.intBitsToFloat(((exp + 112) << 23) | (sig << 21));
            float x   = Float.intBitsToFloat(Float.floatToRawIntBits(abs) | ((i & 0x80) << 24));

            $CACHE[i]  = new Float8e5((byte) i);
            $VALUES[i] = x;
            $TEXT[i]   = Float.toString(x);
            // Float.compare orders -0 below +0 and all NaNs above positive numbers.
            $ORDER[i] = (short) (Float.isNaN(x) ? 128 : i < 128 ? mag : ~mag);
            $FLOOR[i] = $toBits((float) Math.floor(x));
            $CEIL[i]  = $toBits((float) Math.ceil(x));
            $AWAY[i]  = $toBits(Math.copySign((float) Math.floor(abs + 0.5), x));
            $EVEN[i]  = $toBits((float) Math.rint(x));

            double v = x;
            double a = abs;
            // For powers of two the exact exponent can be a rounding midpoint.
            int    n    = Math.getExponent(v);
            double log2 = Double.isFinite(v) && v == Math.scalb(1.0, n)
                    ? n : Math.log(v) / Math.log(2);
            $SQRT[i]    = $fromDouble(Math.sqrt(v));
            $CBRT[i]    = $fromDouble(Math.cbrt(v));
            $EXP[i]     = $fromDouble(Math.exp(v));
            $LOG[i]     = $fromDouble(Math.log(v));
            $LOG2[i]    = $fromDouble(log2);
            $LOG10[i]   = $fromDouble(Math.log10(v));
            $SIN[i]     = $fromDouble(Math.sin(v));
            $COS[i]     = $fromDouble(Math.cos(v));
            $TAN[i]     = $fromDouble(Math.tan(v));
            $ASIN[i]    = $fromDouble(Math.asin(v));
            $ACOS[i]    = $fromDouble(Math.acos(v));
            $ATAN[i]    = $fromDouble(Math.atan(v));
            $SINH[i]    = $fromDouble(Math.sinh(v));
            $COSH[i]    = $fromDouble(Math.cosh(v));
            $TANH[i]    = $fromDouble(Math.tanh(v));
            $ASINH[i]   = $fromDouble(Math.copySign(Math.log(a + Math.sqrt(a * a + 1)), v));
            $ACOSH[i]   = $fromDouble(v < 1 ? Double.NaN : Math.log(v + Math.sqrt(v * v - 1)));
            $ATANH[i]   = $fromDouble(Math.copySign(0.5 * Math.log1p(2 * a / (1 - a)), v));
            $DEG2RAD[i] = $fromDouble(Math.toRadians(v));
            $RAD2DEG[i] = $fromDouble(Math.toDegrees(v));
        }

        $initArithmetic();
    }

    private static void $initArithmetic() {
        // Keep these references in locals. Repeated getstatic instructions while this
        // class is still initializing are particularly expensive on HotSpot.
        float[] values = $VALUES;
        byte[] sum = $SUM;
        byte[] product = $PRODUCT;
        byte[] quotient = $QUOTIENT;
        byte[] remainder = $REMAINDER;
        byte[] modulo = $MODULO;

        // Binary32 has ample precision for one FP8 operation. In particular the distance
        // from a non-tie quotient to a rounding boundary exceeds a binary32 ulp.
        for (int i = 0; i < 256; ++i) {
            for (int j = 0; j < 256; ++j) {
                sum[(i << 8) | j] = $toBits(values[i] + values[j]);
            }
        }
        for (int i = 0; i < 128; ++i) {
            float x = values[i];
            for (int j = 0; j < 128; ++j) {
                int   k = (i << 7) | j;
                float y = values[j];
                float r = x % y;
                product[k]   = $toBits(x * y);
                quotient[k]  = $toBits(x / y);
                remainder[k] = $toBits(r);

                // Opposite signs require the complement for floored modulo. Even if that
                // rounds to the divisor, the divisor is excluded from the result interval.
                byte mod = $toBits(r == 0 ? 0 : y - r);
                modulo[k] = j < 0x7C && mod == j ? (byte) (j - 1) : mod;
            }
        }
    }

    public static Float8e5 $box(byte x) {
        return $CACHE[x & 0xFF];
    }

    public static float $toFloat(byte x) {
        return $VALUES[x & 0xFF];
    }

    /**
     * Round once to E5M2. For normals add half an ulp minus one plus the retained low
     * bit, so an exact halfway case rounds to even. For subnormals add a power of two
     * whose ulp is the smallest FP8 step. The floating-point addition does the rounding.
     */
    public static byte $toBits(float value) {
        int bits = Float.floatToRawIntBits(value);
        int sign = (bits >>> 24) & 0x80;
        int mag  = bits & Integer.MAX_VALUE;
        if (mag >= 0x4770_0000) {
            // The midpoint between 57344 and 65536 rounds to infinity.
            return (byte) (sign | (mag > 0x7F80_0000 ? 0x7F : 0x7C));
        }
        if (mag < 0x3880_0000) {
            float bias = 0x1.0p7f;
            int sub = Float.floatToRawIntBits(Math.abs(value) + bias)
                    - Float.floatToRawIntBits(bias);
            return (byte) (sign | sub);
        }
        int rounded = (mag + 0xF_FFFF + ((mag >>> 21) & 1)) >>> 21;
        return (byte) (sign | (rounded - (112 << 2)));
    }

    /**
     * Narrow binary64 directly. Going via float can turn a near tie into an exact tie.
     */
    public static byte $fromDouble(double value) {
        long bits = Double.doubleToRawLongBits(value);
        int  sign = (int) (bits >>> 56) & 0x80;
        double abs = Math.abs(value);
        if (!(abs < 61_440)) {
            return (byte) (sign | (Double.isNaN(value) ? 0x7F : 0x7C));
        }
        if (abs < 0x1.0p-14) {
            double bias = 0x1.0p36;
            long sub = Double.doubleToRawLongBits(abs + bias) - Double.doubleToRawLongBits(bias);
            return (byte) (sign | sub);
        }
        long mag = bits & Long.MAX_VALUE;
        int rounded = (int) ((mag + 0x1_FFFF_FFFF_FFFFL + ((mag >>> 50) & 1)) >>> 50);
        return (byte) (sign | (rounded - (1008 << 2)));
    }

    // ----- classification and order --------------------------------------------------------------

    public static boolean $finite(byte x) {
        return (x & 0x7F) < 0x7C;
    }

    public static boolean $infinity(byte x) {
        return (x & 0x7F) == 0x7C;
    }

    public static boolean $NaN(byte x) {
        return (x & 0x7F) > 0x7C;
    }

    public static int $compare(byte x, byte y) {
        return $ORDER[x & 0xFF] - $ORDER[y & 0xFF];
    }

    public static boolean $equals(byte x, byte y) {
        return $compare(x, y) == 0;
    }

    public static int $signum(byte x) {
        return (x & 0x7F) == 0 ? 0 : x < 0 ? -1 : 1;
    }

    public static boolean $split(byte x, Ctx ctx) {
        ctx.i0 = x & 0x03;
        ctx.i1 = (x & 0x7F) >>> 2;
        return x < 0;
    }

    // ----- arithmetic ----------------------------------------------------------------------------

    public static byte $abs(byte x) {
        return (byte) (x & 0x7F);
    }

    public static byte $neg(byte x) {
        return (byte) (x ^ 0x80);
    }

    public static byte $add(byte x, byte y) {
        return $SUM[((x & 0xFF) << 8) | (y & 0xFF)];
    }

    public static byte $sub(byte x, byte y) {
        return $add(x, $neg(y));
    }

    private static int $index(byte x, byte y) {
        return ((x & 0x7F) << 7) | (y & 0x7F);
    }

    public static byte $mul(byte x, byte y) {
        return (byte) ($PRODUCT[$index(x, y)] | ((x ^ y) & 0x80));
    }

    public static byte $div(byte x, byte y) {
        return (byte) ($QUOTIENT[$index(x, y)] | ((x ^ y) & 0x80));
    }

    public static byte $remainder(byte x, byte y) {
        return (byte) ($REMAINDER[$index(x, y)] | (x & 0x80));
    }

    public static byte $mod(byte x, byte y) {
        if ($infinity(y)) {
            return 0x7F;
        }
        int k = $index(x, y);
        return (byte) (((x ^ y) < 0 ? $MODULO[k] : $REMAINDER[k]) | (y & 0x80));
    }

    public static byte $divrem(byte x, Ctx ctx, byte y) {
        // Truncate the unrounded quotient. Rounding it to FP8 first can change its integer part.
        double q = (double) $toFloat(x) / $toFloat(y);
        ctx.i0 = $remainder(x, y);
        return $fromDouble(Math.copySign(Math.floor(Math.abs(q)), q));
    }

    public static byte $fma(byte x, byte y, byte z) {
        // A tiny addend can break a tie even when it would disappear in binary32.
        return $fromDouble(Math.fma((double) $toFloat(x), $toFloat(y), $toFloat(z)));
    }

    public static byte $scaleByPow(byte x, long n) {
        // Beyond this range every nonzero finite input has already overflowed or underflowed.
        return $toBits(Math.scalb($toFloat(x), (int) Math.clamp(n, -64L, 64L)));
    }

    public static byte $nextUp(byte x) {
        if ($NaN(x) || x == 0x7C) {
            return x;
        }
        return (byte) (x == Byte.MIN_VALUE ? 1 : x < 0 ? x - 1 : x + 1);
    }

    public static byte $nextDown(byte x) {
        return $neg($nextUp($neg(x)));
    }

    public static byte $floor(byte x) {
        return $FLOOR[x & 0xFF];
    }

    public static byte $ceil(byte x) {
        return $CEIL[x & 0xFF];
    }

    public static byte $round(byte x, Ctx ctx, Rounding direction) {
        if (direction == null || direction instanceof Rounding.TiesToAway) {
            return $AWAY[x & 0xFF];
        }
        if (direction instanceof Rounding.TiesToEven) {
            return $EVEN[x & 0xFF];
        }
        if (direction instanceof Rounding.TowardZero) {
            return x < 0 ? $ceil(x) : $floor(x);
        }
        return direction instanceof Rounding.TowardPositive ? $ceil(x) : $floor(x);
    }

    // ----- elementary functions ------------------------------------------------------------------

    public static byte $pow(byte x, byte y) {
        if ((x & 0x7F) == 0x7D || (y & 0x7F) == 0x7D) {
            return 0x7F; // quiet signaling NaNs before applying the identities below
        }
        if (x == 0x3C || x == (byte) 0xBC && $infinity(y)) {
            return 0x3C; // pow(1, y) and pow(-1, ±infinity)
        }
        return $fromDouble(Math.pow($toFloat(x), $toFloat(y)));
    }

    public static byte $atan2(byte x, byte y) {
        return $fromDouble(Math.atan2($toFloat(y), $toFloat(x)));
    }

    public static byte $sqrt(byte x) {
        return $SQRT[x & 0xFF];
    }

    public static byte $cbrt(byte x) {
        return $CBRT[x & 0xFF];
    }

    public static byte $exp(byte x) {
        return $EXP[x & 0xFF];
    }

    public static byte $log(byte x) {
        return $LOG[x & 0xFF];
    }

    public static byte $log2(byte x) {
        return $LOG2[x & 0xFF];
    }

    public static byte $log10(byte x) {
        return $LOG10[x & 0xFF];
    }

    public static byte $sin(byte x) {
        return $SIN[x & 0xFF];
    }

    public static byte $cos(byte x) {
        return $COS[x & 0xFF];
    }

    public static byte $tan(byte x) {
        return $TAN[x & 0xFF];
    }

    public static byte $asin(byte x) {
        return $ASIN[x & 0xFF];
    }

    public static byte $acos(byte x) {
        return $ACOS[x & 0xFF];
    }

    public static byte $atan(byte x) {
        return $ATAN[x & 0xFF];
    }

    public static byte $sinh(byte x) {
        return $SINH[x & 0xFF];
    }

    public static byte $cosh(byte x) {
        return $COSH[x & 0xFF];
    }

    public static byte $tanh(byte x) {
        return $TANH[x & 0xFF];
    }

    public static byte $asinh(byte x) {
        return $ASINH[x & 0xFF];
    }

    public static byte $acosh(byte x) {
        return $ACOSH[x & 0xFF];
    }

    public static byte $atanh(byte x) {
        return $ATANH[x & 0xFF];
    }

    public static byte $deg2rad(byte x) {
        return $DEG2RAD[x & 0xFF];
    }

    public static byte $rad2deg(byte x) {
        return $RAD2DEG[x & 0xFF];
    }

    // ----- conversions ---------------------------------------------------------------------------

    public static byte $toFloat8e5(byte x) {
        return x;
    }

    public static byte $toFloat8e4(byte x) {
        return Float8e4.$toBits($toFloat(x));
    }

    public static int $toDec32(byte x) {
        return Dec32.$fromFloat8e5(x);
    }

    public static long $toDec64(byte x) {
        return Dec64.$fromFloat8e5(x);
    }

    public static long $toDec128(byte x, Ctx ctx) {
        return Dec128.$fromFloat8e5(ctx, x);
    }

    // Even the largest finite FP8 value fits in an int. Integer conversions default to
    // truncation, unlike round(), and reject negative inputs for every unsigned target.
    private static int $integer(byte x, Ctx ctx, int width, boolean signed, boolean checked,
                                Rounding direction) {
        int value = (int) $toFloat(direction == null ? x : $round(x, ctx, direction));
        if (!$finite(x) || !signed && x < 0 ||
                checked && width <= 16 && (signed
                        ? value < -(1 << (width - 1)) || value >= 1 << (width - 1)
                        : value >= 1 << width)) {
            throw $invalidInteger(ctx, $TEXT[x & 0xFF], signed, width);
        }
        return value;
    }

    public static int $toInt8(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 8, true, checkBounds && !dfltCheckBounds, direction);
        return (byte) value;
    }

    public static int $toInt16(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 16, true, checkBounds && !dfltCheckBounds, direction);
        return (short) value;
    }

    public static int $toInt32(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(x, ctx, 32, true, false, direction);
    }

    public static long $toInt64(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(x, ctx, 64, true, false, direction);
    }

    public static long $toInt128(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 128, true, false, direction);
        ctx.i0 = value >> 31;
        return value;
    }

    public static int $toNibble(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 4, false, checkBounds && !dfltCheckBounds, direction);
        return value & 0xF;
    }

    public static int $toUInt8(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 8, false, checkBounds && !dfltCheckBounds, direction);
        return value & 0xFF;
    }

    public static int $toUInt16(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 16, false, checkBounds && !dfltCheckBounds, direction);
        return value & 0xFFFF;
    }

    public static int $toUInt32(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(x, ctx, 32, false, false, direction);
    }

    public static long $toUInt64(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(x, ctx, 64, false, false, direction);
    }

    public static long $toUInt128(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 128, false, false, direction);
        ctx.i0 = 0;
        return value;
    }

    public static long $toInt(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toInt64(x, ctx, checkBounds, dfltCheckBounds, direction);
    }

    public static long $toUInt(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toUInt64(x, ctx, checkBounds, dfltCheckBounds, direction);
    }

    public static int $toByte(
            byte x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toUInt8(x, ctx, checkBounds, dfltCheckBounds, direction);
    }

    public static IntN $toIntN(byte x, Ctx ctx, Rounding direction) {
        return IntN.$box($integer(x, ctx, 0, true, false, direction));
    }

    public static UIntN $toUIntN(byte x, Ctx ctx, Rounding direction) {
        return UIntN.$box($integer(x, ctx, 0, false, false, direction));
    }

    // ----- boxed and generated interfaces --------------------------------------------------------

    @Override
    public boolean $isSigned() {
        return $value < 0;
    }

    @Override
    public boolean $isNaN() {
        return $NaN($value);
    }

    @Override
    public boolean $isInfinite() {
        return $infinity($value);
    }

    @Override
    public BigInteger $toBigInteger(Rounding direction) {
        if (!$finite($value)) {
            throw new ArithmeticException("Non-finite Float8e5");
        }
        // Every integral result is itself representable in this format. Share the cached
        // integer of the rounded box for explicit directions, truncating by default.
        Float8e5 box = direction == null ? this : $box($round($value, null, direction));
        BigInteger value = box.$truncated;
        if (value == null) {
            box.$truncated = value = BigInteger.valueOf((int) $toFloat(box.$value));
        }
        return value;
    }

    @Override
    public BigDecimal $toBigDecimal() {
        BigDecimal value = $decimal;
        if (value == null && $finite($value)) {
            $decimal = value = new BigDecimal((double) $toFloat($value));
        }
        return value;
    }

    @Override
    public int toDec32$p(Ctx ctx) {
        return $toDec32($value);
    }

    @Override
    public long toDec64$p(Ctx ctx) {
        return $toDec64($value);
    }

    @Override
    public long toDec128$p(Ctx ctx) {
        return $toDec128($value, ctx);
    }

    @Override
    public float toFloat32$p(Ctx ctx) {
        return $toFloat($value);
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return $toFloat($value);
    }

    public static float toFloat32$p(byte thi$, Ctx ctx) {
        return $toFloat(thi$);
    }

    public static double toFloat64$p(byte thi$, Ctx ctx) {
        return $toFloat(thi$);
    }

    @Override
    public String toString(Ctx ctx) {
        return toString$p($value, ctx);
    }

    public static String toString$p(byte thi$, Ctx ctx) {
        Float8e5 box = $box(thi$);
        String text = box.$text;
        if (text == null) {
            // The cached string is independent of any one container.
            box.$text = text = String.of(null, $TEXT[thi$ & 0xFF]);
        }
        return text;
    }

    public static long estimateStringLength$p(byte thi$, Ctx ctx) {
        return $TEXT[thi$ & 0xFF].length();
    }

    public AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        return appendTo$p($value, ctx, appender);
    }

    public static AppenderᐸCharᐳ appendTo$p(byte thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        java.lang.String text = $TEXT[thi$ & 0xFF];
        for (int i = 0, n = text.length(); i < n; ++i) {
            appender = appender.add$p(ctx, text.charAt(i));
        }
        return appender;
    }
}
