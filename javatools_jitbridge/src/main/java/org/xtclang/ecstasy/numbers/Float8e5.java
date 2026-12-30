package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;
import java.math.BigInteger;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

/**
 * Native Float8e5 (E5M2) wrapper and operations on the raw FP8 encoding.
 * Registers carry the unsigned encoding as an {@code int}; storage uses a {@code byte}.
 */
public class Float8e5 extends BinaryFPNumber {
    public final byte $value;

    // Cache immutable interop values on demand. Racing initializations are equivalent.
    private volatile BigDecimal $decimal;
    private volatile BigInteger $truncated;
    private volatile String $text;

    private Float8e5(int value) {
        $value = (byte) value;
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

            $CACHE[i]  = new Float8e5(i);
            $VALUES[i] = x;
            $TEXT[i]   = Float.toString(x);
            // Float.compare orders -0 below +0 and all NaNs above positive numbers.
            $ORDER[i] = (short) (Float.isNaN(x) ? 128 : i < 128 ? mag : ~mag);
            $FLOOR[i] = (byte) $toBits((float) Math.floor(x));
            $CEIL[i]  = (byte) $toBits((float) Math.ceil(x));
            $AWAY[i]  = (byte) $toBits(Math.copySign((float) Math.floor(abs + 0.5), x));
            $EVEN[i]  = (byte) $toBits((float) Math.rint(x));

            double v = x;
            double a = abs;
            // For powers of two the exact exponent can be a rounding midpoint.
            int    n    = Math.getExponent(v);
            double log2 = Double.isFinite(v) && v == Math.scalb(1.0, n)
                    ? n : Math.log(v) / Math.log(2);
            $SQRT[i]    = (byte) $fromDouble(Math.sqrt(v));
            $CBRT[i]    = (byte) $fromDouble(Math.cbrt(v));
            $EXP[i]     = (byte) $fromDouble(Math.exp(v));
            $LOG[i]     = (byte) $fromDouble(Math.log(v));
            $LOG2[i]    = (byte) $fromDouble(log2);
            $LOG10[i]   = (byte) $fromDouble(Math.log10(v));
            $SIN[i]     = (byte) $fromDouble(Math.sin(v));
            $COS[i]     = (byte) $fromDouble(Math.cos(v));
            $TAN[i]     = (byte) $fromDouble(Math.tan(v));
            $ASIN[i]    = (byte) $fromDouble(Math.asin(v));
            $ACOS[i]    = (byte) $fromDouble(Math.acos(v));
            $ATAN[i]    = (byte) $fromDouble(Math.atan(v));
            $SINH[i]    = (byte) $fromDouble(Math.sinh(v));
            $COSH[i]    = (byte) $fromDouble(Math.cosh(v));
            $TANH[i]    = (byte) $fromDouble(Math.tanh(v));
            $ASINH[i]   = (byte) $fromDouble(Math.copySign(Math.log(a + Math.sqrt(a * a + 1)), v));
            $ACOSH[i]   = (byte) $fromDouble(v < 1 ? Double.NaN : Math.log(v + Math.sqrt(v * v - 1)));
            $ATANH[i]   = (byte) $fromDouble(Math.copySign(0.5 * Math.log1p(2 * a / (1 - a)), v));
            $DEG2RAD[i] = (byte) $fromDouble(Math.toRadians(v));
            $RAD2DEG[i] = (byte) $fromDouble(Math.toDegrees(v));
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
                sum[(i << 8) | j] = (byte) $toBits(values[i] + values[j]);
            }
        }
        for (int i = 0; i < 128; ++i) {
            float x = values[i];
            for (int j = 0; j < 128; ++j) {
                int   k = (i << 7) | j;
                float y = values[j];
                float r = x % y;
                product[k]   = (byte) $toBits(x * y);
                quotient[k]  = (byte) $toBits(x / y);
                remainder[k] = (byte) $toBits(r);

                // Opposite signs require the complement for floored modulo. Even if that
                // rounds to the divisor, the divisor is excluded from the result interval.
                int mod = $toBits(r == 0 ? 0 : y - r);
                modulo[k] = (byte) (j < 0x7C && mod == j ? j - 1 : mod);
            }
        }
    }

    public static Float8e5 $box(int x) {
        return $CACHE[x & 0xFF];
    }

    /**
     * Native implementation of:
     *     {@code Float16 toFloat16()}
     */
    public static short $toFloat16(int x) {
        return Float.floatToFloat16($toFloat(x));
    }

    /**
     * Native implementation of:
     *     {@code BFloat16 toBFloat16()}
     */
    public static short $toBFloat16(int x) {
        return BFloat16.$floatToBf16($toFloat(x));
    }

    public static float $toFloat(int x) {
        return $VALUES[x & 0xFF];
    }

    /**
     * Round once to E5M2. For normals add half an ulp minus one plus the retained low
     * bit, so an exact halfway case rounds to even. For subnormals add a power of two
     * whose ulp is the smallest FP8 step. The floating-point addition does the rounding.
     */
    public static int $toBits(float value) {
        int bits = Float.floatToRawIntBits(value);
        int sign = (bits >>> 24) & 0x80;
        int mag  = bits & Integer.MAX_VALUE;
        if (mag >= 0x4770_0000) {
            // The midpoint between 57344 and 65536 rounds to infinity.
            return sign | (mag > 0x7F80_0000 ? 0x7F : 0x7C);
        }
        if (mag < 0x3880_0000) {
            float bias = 0x1.0p7f;
            int sub = Float.floatToRawIntBits(Math.abs(value) + bias)
                    - Float.floatToRawIntBits(bias);
            return sign | sub;
        }
        int rounded = (mag + 0xF_FFFF + ((mag >>> 21) & 1)) >>> 21;
        return sign | (rounded - (112 << 2));
    }

    /**
     * Narrow binary64 directly. Going via float can turn a near tie into an exact tie.
     */
    public static int $fromDouble(double value) {
        long bits = Double.doubleToRawLongBits(value);
        int  sign = (int) (bits >>> 56) & 0x80;
        double abs = Math.abs(value);
        if (!(abs < 61_440)) {
            return sign | (Double.isNaN(value) ? 0x7F : 0x7C);
        }
        if (abs < 0x1.0p-14) {
            double bias = 0x1.0p36;
            int sub = (int) (Double.doubleToRawLongBits(abs + bias)
                    - Double.doubleToRawLongBits(bias));
            return sign | sub;
        }
        long mag = bits & Long.MAX_VALUE;
        int rounded = (int) ((mag + 0x1_FFFF_FFFF_FFFFL + ((mag >>> 50) & 1)) >>> 50);
        return sign | (rounded - (1008 << 2));
    }

    // ----- classification and order --------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Boolean finite.get()}
     */
    public static boolean $finite(int x) {
        return (x & 0x7F) < 0x7C;
    }

    /**
     * Native implementation of:
     *     {@code Boolean infinity.get()}
     */
    public static boolean $infinity(int x) {
        return (x & 0x7F) == 0x7C;
    }

    /**
     * Native implementation of:
     *     {@code Boolean NaN.get()}
     */
    public static boolean $NaN(int x) {
        return (x & 0x7F) > 0x7C;
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends Number>
     *             Ordered compare(CompileType value1, CompileType value2)}
     */
    public static int $compare(int x, int y) {
        return $ORDER[x & 0xFF] - $ORDER[y & 0xFF];
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends Number>
     *             Boolean equals(CompileType value1, CompileType value2)}
     */
    public static boolean $equals(int x, int y) {
        return $compare(x, y) == 0;
    }

    public static int $signum(int x) {
        return (x & 0x7F) == 0 ? 0 : (x & 0x80) != 0 ? -1 : 1;
    }

    /**
     * Native implementation of:
     *     {@code (Boolean negative, Int significand, Int exponent) split()}
     */
    public static boolean $split(int x, Ctx ctx) {
        ctx.i0 = x & 0x03;
        ctx.i1 = (x & 0x7F) >>> 2;
        return (x & 0x80) != 0;
    }

    // ----- arithmetic ----------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float8e5 abs()}
     */
    public static int $abs(int x) {
        return x & 0x7F;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 neg()}
     */
    public static int $neg(int x) {
        return (x & 0xFF) ^ 0x80;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 add(Float8e5 n)}
     */
    public static int $add(int x, int y) {
        return $SUM[((x & 0xFF) << 8) | (y & 0xFF)] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 sub(Float8e5 n)}
     */
    public static int $sub(int x, int y) {
        return $add(x, $neg(y));
    }

    private static int $index(int x, int y) {
        return ((x & 0x7F) << 7) | (y & 0x7F);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 mul(Float8e5 n)}
     */
    public static int $mul(int x, int y) {
        return $PRODUCT[$index(x, y)] | ((x ^ y) & 0x80);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 div(Float8e5 n)}
     */
    public static int $div(int x, int y) {
        return $QUOTIENT[$index(x, y)] | ((x ^ y) & 0x80);
    }

    /**
     * Native implementation of:
     *     {@code Number remainder(Number n)}
     */
    public static int $remainder(int x, int y) {
        return $REMAINDER[$index(x, y)] | (x & 0x80);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 mod(Float8e5 n)}
     */
    public static int $mod(int x, int y) {
        if ($infinity(y)) {
            return 0x7F;
        }
        int k = $index(x, y);
        return (((x ^ y) & 0x80) != 0 ? $MODULO[k] : $REMAINDER[k]) | (y & 0x80);
    }

    /**
     * Native implementation of:
     *     {@code (Number quotient, Number remainder) divrem(Number n)}
     */
    public static int $divrem(int x, Ctx ctx, int y) {
        // Truncate the unrounded quotient. Rounding it to FP8 first can change its integer part.
        double q = (double) $toFloat(x) / $toFloat(y);
        ctx.i0 = $remainder(x, y);
        return $fromDouble(Math.copySign(Math.floor(Math.abs(q)), q));
    }

    public static int $fma(int x, int y, int z) {
        // A tiny addend can break a tie even when it would disappear in binary32.
        return $fromDouble(Math.fma((double) $toFloat(x), $toFloat(y), $toFloat(z)));
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 scaleByPow(Int n)}
     */
    public static int $scaleByPow(int x, long n) {
        // Beyond this range every nonzero finite input has already overflowed or underflowed.
        return $toBits(Math.scalb($toFloat(x), (int) Math.clamp(n, -64L, 64L)));
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 nextUp()}
     */
    public static int $nextUp(int x) {
        if ($NaN(x) || x == 0x7C) {
            return x;
        }
        return x == 0x80 ? 1 : (x & 0x80) != 0 ? x - 1 : x + 1;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 nextDown()}
     */
    public static int $nextDown(int x) {
        return $neg($nextUp($neg(x)));
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 floor()}
     */
    public static int $floor(int x) {
        return $FLOOR[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 ceil()}
     */
    public static int $ceil(int x) {
        return $CEIL[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 round(Rounding direction = TiesToAway)}
     */
    public static int $round(int x, Ctx ctx, Rounding direction) {
        if (direction == null || direction instanceof Rounding.TiesToAway) {
            return $AWAY[x & 0xFF] & 0xFF;
        }
        if (direction instanceof Rounding.TiesToEven) {
            return $EVEN[x & 0xFF] & 0xFF;
        }
        if (direction instanceof Rounding.TowardZero) {
            return (x & 0x80) != 0 ? $ceil(x) : $floor(x);
        }
        return direction instanceof Rounding.TowardPositive ? $ceil(x) : $floor(x);
    }

    // ----- elementary functions ------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float8e5 pow(Float8e5 n)}
     */
    public static int $pow(int x, int y) {
        if ((x & 0x7F) == 0x7D || (y & 0x7F) == 0x7D) {
            return 0x7F; // quiet signaling NaNs before applying the identities below
        }
        if (x == 0x3C || x == 0xBC && $infinity(y)) {
            return 0x3C; // pow(1, y) and pow(-1, ±infinity)
        }
        return $fromDouble(Math.pow($toFloat(x), $toFloat(y)));
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 atan2(Float8e5 y)}
     */
    public static int $atan2(int x, int y) {
        return $fromDouble(Math.atan2($toFloat(y), $toFloat(x)));
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 sqrt()}
     */
    public static int $sqrt(int x) {
        return $SQRT[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 cbrt()}
     */
    public static int $cbrt(int x) {
        return $CBRT[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 exp()}
     */
    public static int $exp(int x) {
        return $EXP[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 log()}
     */
    public static int $log(int x) {
        return $LOG[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 log2()}
     */
    public static int $log2(int x) {
        return $LOG2[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 log10()}
     */
    public static int $log10(int x) {
        return $LOG10[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 sin()}
     */
    public static int $sin(int x) {
        return $SIN[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 cos()}
     */
    public static int $cos(int x) {
        return $COS[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 tan()}
     */
    public static int $tan(int x) {
        return $TAN[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 asin()}
     */
    public static int $asin(int x) {
        return $ASIN[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 acos()}
     */
    public static int $acos(int x) {
        return $ACOS[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 atan()}
     */
    public static int $atan(int x) {
        return $ATAN[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 sinh()}
     */
    public static int $sinh(int x) {
        return $SINH[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 cosh()}
     */
    public static int $cosh(int x) {
        return $COSH[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 tanh()}
     */
    public static int $tanh(int x) {
        return $TANH[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 asinh()}
     */
    public static int $asinh(int x) {
        return $ASINH[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 acosh()}
     */
    public static int $acosh(int x) {
        return $ACOSH[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 atanh()}
     */
    public static int $atanh(int x) {
        return $ATANH[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 deg2rad()}
     */
    public static int $deg2rad(int x) {
        return $DEG2RAD[x & 0xFF] & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 rad2deg()}
     */
    public static int $rad2deg(int x) {
        return $RAD2DEG[x & 0xFF] & 0xFF;
    }

    // ----- conversions ---------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float8e5 toFloat8e5()}
     */
    public static int $toFloat8e5(int x) {
        return x & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code Float8e4 toFloat8e4()}
     */
    public static int $toFloat8e4(int x) {
        return Float8e4.$toBits($toFloat(x));
    }

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    public static int $toDec32(int x) {
        return Dec32.$fromFloat8e5(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public static long $toDec64(int x) {
        return Dec64.$fromFloat8e5(x);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     */
    public static long $toDec128(int x, Ctx ctx) {
        return Dec128.$fromFloat8e5(ctx, x);
    }

    // Even the largest finite FP8 value fits in an int. Integer conversions default to
    // truncation, unlike round(), and reject negative inputs for every unsigned target.
    private static int $integer(int x, Ctx ctx, int width, boolean signed, boolean checked,
                                Rounding direction) {
        int value = (int) $toFloat(direction == null ? x : $round(x, ctx, direction));
        if (!$finite(x) || !signed && (x & 0x80) != 0 ||
                checked && width <= 16 && (signed
                        ? value < -(1 << (width - 1)) || value >= 1 << (width - 1)
                        : value >= 1 << width)) {
            throw $invalidInteger(ctx, $TEXT[x & 0xFF], signed, width);
        }
        return value;
    }

    /**
     * Native implementation of:
     *     {@code Int8 toInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toInt8(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 8, true, checkBounds && !dfltCheckBounds, direction);
        return (byte) value;
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toInt16(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 16, true, checkBounds && !dfltCheckBounds, direction);
        return (short) value;
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toInt32(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(x, ctx, 32, true, false, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toInt64(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(x, ctx, 64, true, false, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toInt128(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 128, true, false, direction);
        ctx.i0 = value >> 31;
        return value;
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toNibble(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 4, false, checkBounds && !dfltCheckBounds, direction);
        return value & 0xF;
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toUInt8(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 8, false, checkBounds && !dfltCheckBounds, direction);
        return value & 0xFF;
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toUInt16(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 16, false, checkBounds && !dfltCheckBounds, direction);
        return value & 0xFFFF;
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toUInt32(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(x, ctx, 32, false, false, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toUInt64(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $integer(x, ctx, 64, false, false, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toUInt128(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        int value = $integer(x, ctx, 128, false, false, direction);
        ctx.i0 = 0;
        return value;
    }

    /**
     * Native implementation of:
     *     {@code Int toInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toInt(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toInt64(x, ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt toUInt(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long $toUInt(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toUInt64(x, ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Byte toByte(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int $toByte(
            int x, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        return $toUInt8(x, ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    public static IntN $toIntN(int x, Ctx ctx, Rounding direction) {
        return IntN.$box($integer(x, ctx, 0, true, false, direction));
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    public static UIntN $toUIntN(int x, Ctx ctx, Rounding direction) {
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

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float toFloat32$p(int thi$, Ctx ctx) {
        return $toFloat(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double toFloat64$p(int thi$, Ctx ctx) {
        return $toFloat(thi$);
    }

    @Override
    public String toString(Ctx ctx) {
        return toString$p($value, ctx);
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(int thi$, Ctx ctx) {
        Float8e5 box = $box(thi$);
        String text = box.$text;
        if (text == null) {
            // The cached string is independent of any one container.
            box.$text = text = String.of(null, $TEXT[thi$ & 0xFF]);
        }
        return text;
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(int thi$, Ctx ctx) {
        return $TEXT[thi$ & 0xFF].length();
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        return appendTo$p($value, ctx, appender);
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public static AppenderᐸCharᐳ appendTo$p(int thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        java.lang.String text = $TEXT[thi$ & 0xFF];
        for (int i = 0, n = text.length(); i < n; ++i) {
            appender = appender.add$p(ctx, text.charAt(i));
        }
        return appender;
    }
}
