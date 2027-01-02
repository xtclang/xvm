package org.xvm.type;

import java.math.RoundingMode;

import java.util.Arrays;

import org.xvm.type.Decimal128.HighWord;

/**
 * Conversions between the primitive representations of Ecstasy numbers.
 *
 * <p/>Small integers and binary encodings travel in int registers. Multi-word values
 * are low word first; a 128-bit result returns the low word and writes the high word
 * to {@link HighWord}. Unbounded integers use little-endian long arrays, two's complement
 * for signed values and unsigned magnitude for unsigned values.
 *
 * <p/>Fixed-width integer targets take a bounds-check flag only when the value may not fit.
 * Floating-point sources also accept a rounding direction; null means truncate toward zero.
 */
public final class Number {
    private Number() {}

    // TODO: Implement the FloatN and DecN conversions

    // Decode each FP8 format once, without initializing the native arithmetic tables.
    private static class Float8 {
        private static final float[] E4 = new float[256];
        private static final float[] E5 = new float[256];

        static {
            for (int i = 0; i < 256; ++i) {
                int mag  = i & 0x7F;
                int sign = (i & 0x80) << 24;
                float e4 = mag == 0x7F ? Float.NaN
                        : mag < 8 ? mag * 0x1.0p-9f
                        : Float.intBitsToFloat((120 << 23) + (mag << 20));
                float e5 = mag > 0x7C ? Float.NaN
                        : mag == 0x7C ? Float.POSITIVE_INFINITY
                        : mag < 4 ? mag * 0x1.0p-16f
                        : Float.intBitsToFloat((112 << 23) + (mag << 21));
                E4[i] = Float.intBitsToFloat(Float.floatToRawIntBits(e4) | sign);
                E5[i] = Float.intBitsToFloat(Float.floatToRawIntBits(e5) | sign);
            }
        }
    }

    public static double roundBinary(double x, RoundingMode direction) {
        if (direction == null || direction == RoundingMode.HALF_UP) {
            double magnitude = Math.abs(x);
            double n = Math.floor(magnitude);
            return Math.copySign(magnitude - n >= 0.5 ? n + 1 : n, x);
        }
        if (direction == RoundingMode.HALF_EVEN) {
            return Math.rint(x);
        }
        if (direction == RoundingMode.DOWN) {
            return x < 0 ? Math.ceil(x) : Math.floor(x);
        }
        return direction == RoundingMode.CEILING ? Math.ceil(x) : Math.floor(x);
    }

    private static ArithmeticException invalidInteger(String value, boolean signed, int width) {
        String type = width == 4 ? "Nibble" : (signed ? "Int" : "UInt") + (width == 0 ? "N" : width);
        return new ArithmeticException("FPNumber value " + value
                + " is not a valid " + type + " value");
    }

    // ----- Bit -----------------------------------------------------------------------------------

    public static int convU1toU4(int n) {
        return n & 1;
    }

    public static int convU1toI8(int n) {
        return n & 1;
    }

    public static int convU1toU8(int n) {
        return n & 1;
    }

    public static int convU1toI16(int n) {
        return n & 1;
    }

    public static int convU1toU16(int n) {
        return n & 1;
    }

    public static int convU1toI32(int n) {
        return n & 1;
    }

    public static int convU1toU32(int n) {
        return n & 1;
    }

    public static long convU1toI64(int n) {
        return n & 1;
    }

    public static long convU1toU64(int n) {
        return n & 1;
    }

    public static long convU1toI128(int n, HighWord out) {
        return convU64toI128(n & 1, out);
    }

    public static long convU1toU128(int n, HighWord out) {
        return convU64toU128(n & 1, out);
    }

    public static long[] convU1toIN(int n) {
        return new long[] {(n & 1)};
    }

    public static long[] convU1toUN(int n) {
        return new long[] {(n & 1)};
    }

    public static int convU1toB8e4(int n) {
        return convB32toB8e4(convU1toB32(n));
    }

    public static int convU1toB8e5(int n) {
        return convB32toB8e5(convU1toB32(n));
    }

    public static int convU1toB16(int n) {
        return convB32toB16(convU1toB32(n));
    }

    public static int convU1toB16bf(int n) {
        return convB32toB16bf(convU1toB32(n));
    }

    public static float convU1toB32(int n) {
        return n & 1;
    }

    public static double convU1toB64(int n) {
        return n & 1;
    }

    public static long convU1toB128(int n, HighWord out) {
        return convI64toB128(convU1toI64(n), out);
    }

    public static long[] convU1toBN(int n) {
        throw new UnsupportedOperationException("convU1toBN");
    }

    public static int convU1toD32(int n) {
        return convI64toD32(n & 1);
    }

    public static long convU1toD64(int n) {
        return convI64toD64(n & 1);
    }

    public static long convU1toD128(int n, HighWord out) {
        return convI64toD128(n & 1, out);
    }

    public static long[] convU1toDN(int n) {
        throw new UnsupportedOperationException("convU1toDN");
    }

    // ----- Nibble --------------------------------------------------------------------------------

    public static int convU4toU1(int n, boolean check) {
        return (int) integer(n & 15, null, 1, false, check);
    }

    public static int convU4toI8(int n) {
        return n & 15;
    }

    public static int convU4toU8(int n) {
        return n & 15;
    }

    public static int convU4toI16(int n) {
        return n & 15;
    }

    public static int convU4toU16(int n) {
        return n & 15;
    }

    public static int convU4toI32(int n) {
        return n & 15;
    }

    public static int convU4toU32(int n) {
        return n & 15;
    }

    public static long convU4toI64(int n) {
        return n & 15;
    }

    public static long convU4toU64(int n) {
        return n & 15;
    }

    public static long convU4toI128(int n, HighWord out) {
        return convU64toI128(n & 15, out);
    }

    public static long convU4toU128(int n, HighWord out) {
        return convU64toU128(n & 15, out);
    }

    public static long[] convU4toIN(int n) {
        return new long[] {(n & 15)};
    }

    public static long[] convU4toUN(int n) {
        return new long[] {(n & 15)};
    }

    public static int convU4toB8e4(int n) {
        return convB32toB8e4(convU4toB32(n));
    }

    public static int convU4toB8e5(int n) {
        return convB32toB8e5(convU4toB32(n));
    }

    public static int convU4toB16(int n) {
        return convB32toB16(convU4toB32(n));
    }

    public static int convU4toB16bf(int n) {
        return convB32toB16bf(convU4toB32(n));
    }

    public static float convU4toB32(int n) {
        return n & 15;
    }

    public static double convU4toB64(int n) {
        return n & 15;
    }

    public static long convU4toB128(int n, HighWord out) {
        return convI64toB128(convU4toI64(n), out);
    }

    public static long[] convU4toBN(int n) {
        throw new UnsupportedOperationException("convU4toBN");
    }

    public static int convU4toD32(int n) {
        return convI64toD32(n & 15);
    }

    public static long convU4toD64(int n) {
        return convI64toD64(n & 15);
    }

    public static long convU4toD128(int n, HighWord out) {
        return convI64toD128(n & 15, out);
    }

    public static long[] convU4toDN(int n) {
        throw new UnsupportedOperationException("convU4toDN");
    }

    // ----- Int8 ----------------------------------------------------------------------------------

    public static int convI8toU1(int n, boolean check) {
        return (int) integer((byte) n, null, 1, false, check);
    }

    public static int convI8toU4(int n, boolean check) {
        return (int) integer((byte) n, null, 4, false, check);
    }

    public static int convI8toU8(int n, boolean check) {
        return (int) integer((byte) n, null, 8, false, check);
    }

    public static int convI8toI16(int n) {
        return (byte) n;
    }

    public static int convI8toU16(int n, boolean check) {
        return (int) integer((byte) n, null, 16, false, check);
    }

    public static int convI8toI32(int n) {
        return (byte) n;
    }

    public static int convI8toU32(int n, boolean check) {
        return (int) integer((byte) n, null, 32, false, check);
    }

    public static long convI8toI64(int n) {
        return (byte) n;
    }

    public static long convI8toU64(int n, boolean check) {
        return integer((byte) n, null, 64, false, check);
    }

    public static long convI8toI128(int n, HighWord out) {
        return convI64toI128((byte) n, out);
    }

    public static long convI8toU128(int n, HighWord out, boolean check) {
        return integer((byte) n, out, 128, false, check);
    }

    public static long[] convI8toIN(int n) {
        return new long[] {(byte) n};
    }

    public static long[] convI8toUN(int n) {
        return unsigned(new long[] {(byte) n});
    }

    public static int convI8toB8e4(int n) {
        return convB32toB8e4(convI8toB32(n));
    }

    public static int convI8toB8e5(int n) {
        return convB32toB8e5(convI8toB32(n));
    }

    public static int convI8toB16(int n) {
        return convB32toB16(convI8toB32(n));
    }

    public static int convI8toB16bf(int n) {
        return convB32toB16bf(convI8toB32(n));
    }

    public static float convI8toB32(int n) {
        return (byte) n;
    }

    public static double convI8toB64(int n) {
        return (byte) n;
    }

    public static long convI8toB128(int n, HighWord out) {
        return convI64toB128(convI8toI64(n), out);
    }

    public static long[] convI8toBN(int n) {
        throw new UnsupportedOperationException("convI8toBN");
    }

    public static int convI8toD32(int n) {
        return convI64toD32((byte) n);
    }

    public static long convI8toD64(int n) {
        return convI64toD64((byte) n);
    }

    public static long convI8toD128(int n, HighWord out) {
        return convI64toD128((byte) n, out);
    }

    public static long[] convI8toDN(int n) {
        throw new UnsupportedOperationException("convI8toDN");
    }

    // ----- UInt8 ---------------------------------------------------------------------------------

    public static int convU8toU1(int n, boolean check) {
        return (int) integer(n & 255, null, 1, false, check);
    }

    public static int convU8toU4(int n, boolean check) {
        return (int) integer(n & 255, null, 4, false, check);
    }

    public static int convU8toI8(int n, boolean check) {
        return (int) integer(n & 255, null, 8, true, check);
    }

    public static int convU8toI16(int n) {
        return n & 255;
    }

    public static int convU8toU16(int n) {
        return n & 255;
    }

    public static int convU8toI32(int n) {
        return n & 255;
    }

    public static int convU8toU32(int n) {
        return n & 255;
    }

    public static long convU8toI64(int n) {
        return n & 255;
    }

    public static long convU8toU64(int n) {
        return n & 255;
    }

    public static long convU8toI128(int n, HighWord out) {
        return convU64toI128(n & 255, out);
    }

    public static long convU8toU128(int n, HighWord out) {
        return convU64toU128(n & 255, out);
    }

    public static long[] convU8toIN(int n) {
        return new long[] {(n & 255)};
    }

    public static long[] convU8toUN(int n) {
        return new long[] {(n & 255)};
    }

    public static int convU8toB8e4(int n) {
        return convB32toB8e4(convU8toB32(n));
    }

    public static int convU8toB8e5(int n) {
        return convB32toB8e5(convU8toB32(n));
    }

    public static int convU8toB16(int n) {
        return convB32toB16(convU8toB32(n));
    }

    public static int convU8toB16bf(int n) {
        return convB32toB16bf(convU8toB32(n));
    }

    public static float convU8toB32(int n) {
        return n & 255;
    }

    public static double convU8toB64(int n) {
        return n & 255;
    }

    public static long convU8toB128(int n, HighWord out) {
        return convI64toB128(convU8toI64(n), out);
    }

    public static long[] convU8toBN(int n) {
        throw new UnsupportedOperationException("convU8toBN");
    }

    public static int convU8toD32(int n) {
        return convI64toD32(n & 255);
    }

    public static long convU8toD64(int n) {
        return convI64toD64(n & 255);
    }

    public static long convU8toD128(int n, HighWord out) {
        return convI64toD128(n & 255, out);
    }

    public static long[] convU8toDN(int n) {
        throw new UnsupportedOperationException("convU8toDN");
    }

    // ----- Int16 ---------------------------------------------------------------------------------

    public static int convI16toU1(int n, boolean check) {
        return (int) integer((short) n, (long) (short) n >> 63, (short) n < 0,
                null, 1, false, check);
    }

    public static int convI16toU4(int n, boolean check) {
        return (int) integer((short) n, (long) (short) n >> 63, (short) n < 0,
                null, 4, false, check);
    }

    public static int convI16toI8(int n, boolean check) {
        return (int) integer((short) n, null, 8, true, check);
    }

    public static int convI16toU8(int n, boolean check) {
        return (int) integer((short) n, (long) (short) n >> 63, (short) n < 0,
                null, 8, false, check);
    }

    public static int convI16toU16(int n, boolean check) {
        return (int) integer((short) n, (long) (short) n >> 63, (short) n < 0,
                null, 16, false, check);
    }

    public static int convI16toI32(int n) {
        return (short) n;
    }

    public static int convI16toU32(int n, boolean check) {
        return (int) integer((short) n, (long) (short) n >> 63, (short) n < 0,
                null, 32, false, check);
    }

    public static long convI16toI64(int n) {
        return (short) n;
    }

    public static long convI16toU64(int n, boolean check) {
        return integer((short) n, null, 64, false, check);
    }

    public static long convI16toI128(int n, HighWord out) {
        return convI64toI128((short) n, out);
    }

    public static long convI16toU128(int n, HighWord out, boolean check) {
        return integer((short) n, out, 128, false, check);
    }

    public static long[] convI16toIN(int n) {
        return new long[] {(short) n};
    }

    public static long[] convI16toUN(int n) {
        return unsigned(new long[] {(short) n});
    }

    public static int convI16toB8e4(int n) {
        return convB32toB8e4(convI16toB32(n));
    }

    public static int convI16toB8e5(int n) {
        return convB32toB8e5(convI16toB32(n));
    }

    public static int convI16toB16(int n) {
        return convB32toB16(convI16toB32(n));
    }

    public static int convI16toB16bf(int n) {
        return convB32toB16bf(convI16toB32(n));
    }

    public static float convI16toB32(int n) {
        return (short) n;
    }

    public static double convI16toB64(int n) {
        return (short) n;
    }

    public static long convI16toB128(int n, HighWord out) {
        return convI64toB128(convI16toI64(n), out);
    }

    public static long[] convI16toBN(int n) {
        throw new UnsupportedOperationException("convI16toBN");
    }

    public static int convI16toD32(int n) {
        return convI64toD32((short) n);
    }

    public static long convI16toD64(int n) {
        return convI64toD64((short) n);
    }

    public static long convI16toD128(int n, HighWord out) {
        return convI64toD128((short) n, out);
    }

    public static long[] convI16toDN(int n) {
        throw new UnsupportedOperationException("convI16toDN");
    }

    // ----- UInt16 --------------------------------------------------------------------------------

    public static int convU16toU1(int n, boolean check) {
        return (int) integer(n & 65535, null, 1, false, check);
    }

    public static int convU16toU4(int n, boolean check) {
        return (int) integer(n & 65535, null, 4, false, check);
    }

    public static int convU16toI8(int n, boolean check) {
        return (int) integer(n & 65535, null, 8, true, check);
    }

    public static int convU16toU8(int n, boolean check) {
        return (int) integer(n & 65535, null, 8, false, check);
    }

    public static int convU16toI16(int n, boolean check) {
        return (int) integer(n & 65535, null, 16, true, check);
    }

    public static int convU16toI32(int n) {
        return n & 65535;
    }

    public static int convU16toU32(int n) {
        return n & 65535;
    }

    public static long convU16toI64(int n) {
        return n & 65535;
    }

    public static long convU16toU64(int n) {
        return n & 65535;
    }

    public static long convU16toI128(int n, HighWord out) {
        return convU64toI128(n & 65535, out);
    }

    public static long convU16toU128(int n, HighWord out) {
        return convU64toU128(n & 65535, out);
    }

    public static long[] convU16toIN(int n) {
        return new long[] {(n & 65535)};
    }

    public static long[] convU16toUN(int n) {
        return new long[] {(n & 65535)};
    }

    public static int convU16toB8e4(int n) {
        return convB32toB8e4(convU16toB32(n));
    }

    public static int convU16toB8e5(int n) {
        return convB32toB8e5(convU16toB32(n));
    }

    public static int convU16toB16(int n) {
        return convB32toB16(convU16toB32(n));
    }

    public static int convU16toB16bf(int n) {
        return convB32toB16bf(convU16toB32(n));
    }

    public static float convU16toB32(int n) {
        return n & 65535;
    }

    public static double convU16toB64(int n) {
        return n & 65535;
    }

    public static long convU16toB128(int n, HighWord out) {
        return convI64toB128(convU16toI64(n), out);
    }

    public static long[] convU16toBN(int n) {
        throw new UnsupportedOperationException("convU16toBN");
    }

    public static int convU16toD32(int n) {
        return convI64toD32(n & 65535);
    }

    public static long convU16toD64(int n) {
        return convI64toD64(n & 65535);
    }

    public static long convU16toD128(int n, HighWord out) {
        return convI64toD128(n & 65535, out);
    }

    public static long[] convU16toDN(int n) {
        throw new UnsupportedOperationException("convU16toDN");
    }

    // ----- Int32 ---------------------------------------------------------------------------------

    public static int convI32toU1(int n, boolean check) {
        return (int) integer(n, null, 1, false, check);
    }

    public static int convI32toU4(int n, boolean check) {
        return (int) integer(n, null, 4, false, check);
    }

    public static int convI32toI8(int n, boolean check) {
        return (int) integer(n, null, 8, true, check);
    }

    public static int convI32toU8(int n, boolean check) {
        return (int) integer(n, null, 8, false, check);
    }

    public static int convI32toI16(int n, boolean check) {
        return (int) integer(n, null, 16, true, check);
    }

    public static int convI32toU16(int n, boolean check) {
        return (int) integer(n, null, 16, false, check);
    }

    public static int convI32toU32(int n, boolean check) {
        return (int) integer(n, null, 32, false, check);
    }

    public static long convI32toI64(int n) {
        return n;
    }

    public static long convI32toU64(int n, boolean check) {
        return integer(n, null, 64, false, check);
    }

    public static long convI32toI128(int n, HighWord out) {
        return convI64toI128(n, out);
    }

    public static long convI32toU128(int n, HighWord out, boolean check) {
        return integer(n, out, 128, false, check);
    }

    public static long[] convI32toIN(int n) {
        return new long[] {n};
    }

    public static long[] convI32toUN(int n) {
        return unsigned(new long[] {n});
    }

    public static int convI32toB8e4(int n) {
        return convB32toB8e4(convI32toB32(n));
    }

    public static int convI32toB8e5(int n) {
        return convB32toB8e5(convI32toB32(n));
    }

    public static int convI32toB16(int n) {
        return convB32toB16(convI32toB32(n));
    }

    public static int convI32toB16bf(int n) {
        return convB64toB16bf(n);
    }

    public static float convI32toB32(int n) {
        return n;
    }

    public static double convI32toB64(int n) {
        return n;
    }

    public static long convI32toB128(int n, HighWord out) {
        return convI64toB128(convI32toI64(n), out);
    }

    public static long[] convI32toBN(int n) {
        throw new UnsupportedOperationException("convI32toBN");
    }

    public static int convI32toD32(int n) {
        return convI64toD32(n);
    }

    public static long convI32toD64(int n) {
        return convI64toD64(n);
    }

    public static long convI32toD128(int n, HighWord out) {
        return convI64toD128(n, out);
    }

    public static long[] convI32toDN(int n) {
        throw new UnsupportedOperationException("convI32toDN");
    }

    // ----- UInt32 --------------------------------------------------------------------------------

    public static int convU32toU1(int n, boolean check) {
        return (int) integer(Integer.toUnsignedLong(n), null, 1, false, check);
    }

    public static int convU32toU4(int n, boolean check) {
        return (int) integer(Integer.toUnsignedLong(n), null, 4, false, check);
    }

    public static int convU32toI8(int n, boolean check) {
        return (int) integer(Integer.toUnsignedLong(n), null, 8, true, check);
    }

    public static int convU32toU8(int n, boolean check) {
        return (int) integer(Integer.toUnsignedLong(n), null, 8, false, check);
    }

    public static int convU32toI16(int n, boolean check) {
        return (int) integer(Integer.toUnsignedLong(n), null, 16, true, check);
    }

    public static int convU32toU16(int n, boolean check) {
        return (int) integer(Integer.toUnsignedLong(n), null, 16, false, check);
    }

    public static int convU32toI32(int n, boolean check) {
        return (int) integer(Integer.toUnsignedLong(n), null, 32, true, check);
    }

    public static long convU32toI64(int n) {
        return Integer.toUnsignedLong(n);
    }

    public static long convU32toU64(int n) {
        return Integer.toUnsignedLong(n);
    }

    public static long convU32toI128(int n, HighWord out) {
        return convU64toI128(Integer.toUnsignedLong(n), out);
    }

    public static long convU32toU128(int n, HighWord out) {
        return convU64toU128(Integer.toUnsignedLong(n), out);
    }

    public static long[] convU32toIN(int n) {
        return new long[] {Integer.toUnsignedLong(n)};
    }

    public static long[] convU32toUN(int n) {
        return new long[] {Integer.toUnsignedLong(n)};
    }

    public static int convU32toB8e4(int n) {
        return convB32toB8e4(convU32toB32(n));
    }

    public static int convU32toB8e5(int n) {
        return convB32toB8e5(convU32toB32(n));
    }

    public static int convU32toB16(int n) {
        return convB32toB16(convU32toB32(n));
    }

    public static int convU32toB16bf(int n) {
        return convB64toB16bf(Integer.toUnsignedLong(n));
    }

    public static float convU32toB32(int n) {
        return Integer.toUnsignedLong(n);
    }

    public static double convU32toB64(int n) {
        return Integer.toUnsignedLong(n);
    }

    public static long convU32toB128(int n, HighWord out) {
        return convI64toB128(convU32toI64(n), out);
    }

    public static long[] convU32toBN(int n) {
        throw new UnsupportedOperationException("convU32toBN");
    }

    public static int convU32toD32(int n) {
        return convI64toD32(Integer.toUnsignedLong(n));
    }

    public static long convU32toD64(int n) {
        return convI64toD64(Integer.toUnsignedLong(n));
    }

    public static long convU32toD128(int n, HighWord out) {
        return convI64toD128(Integer.toUnsignedLong(n), out);
    }

    public static long[] convU32toDN(int n) {
        throw new UnsupportedOperationException("convU32toDN");
    }

    // ----- Int64 ---------------------------------------------------------------------------------

    public static int convI64toU1(long n, boolean check) {
        return (int) integer(n, null, 1, false, check);
    }

    public static int convI64toU4(long n, boolean check) {
        return (int) integer(n, null, 4, false, check);
    }

    public static int convI64toI8(long n, boolean check) {
        return (int) integer(n, null, 8, true, check);
    }

    public static int convI64toU8(long n, boolean check) {
        return (int) integer(n, null, 8, false, check);
    }

    public static int convI64toI16(long n, boolean check) {
        return (int) integer(n, null, 16, true, check);
    }

    public static int convI64toU16(long n, boolean check) {
        return (int) integer(n, null, 16, false, check);
    }

    public static int convI64toI32(long n, boolean check) {
        return (int) integer(n, null, 32, true, check);
    }

    public static int convI64toU32(long n, boolean check) {
        return (int) integer(n, null, 32, false, check);
    }

    public static long convI64toU64(long n, boolean check) {
        return integer(n, null, 64, false, check);
    }

    public static long convI64toI128(long n, HighWord out) {
        out.setHigh(n >> 63);
        return n;
    }

    public static long convI64toU128(long n, HighWord out, boolean check) {
        return integer(n, out, 128, false, check);
    }

    public static long[] convI64toIN(long n) {
        return new long[] {n};
    }

    public static long[] convI64toUN(long n) {
        return unsigned(new long[] {n});
    }

    public static int convI64toB8e4(long n) {
        return convB32toB8e4(convI64toB32(n));
    }

    public static int convI64toB8e5(long n) {
        return convB32toB8e5(convI64toB32(n));
    }

    public static int convI64toB16(long n) {
        return convB32toB16(convI64toB32(n));
    }

    public static int convI64toB16bf(long n) {
        return integerToBFloat(n, n >> 63, n < 0);
    }

    public static float convI64toB32(long n) {
        return n;
    }

    public static double convI64toB64(long n) {
        return n;
    }

    public static long convI64toB128(long n, HighWord out) {
        return toQuad(out, n < 0, Math.abs(n), 0, 0);
    }

    public static long[] convI64toBN(long n) {
        throw new UnsupportedOperationException("convI64toBN");
    }

    public static int convI64toD32(long n) {
        return n == Long.MIN_VALUE
                ? Decimal32.neg(convU64toD32(n))
                : Decimal32.finish(n < 0, Math.abs(n), 0, false);
    }

    public static long convI64toD64(long n) {
        return n == Long.MIN_VALUE
                ? Decimal64.neg(convU64toD64(n))
                : Decimal64.finish(n < 0, Math.abs(n), 0, false);
    }

    public static long convI64toD128(long n, HighWord out) {
        // split before taking the magnitude so that Long.MIN_VALUE is representable
        return Decimal128.pack(out, n < 0, Math.abs(n / LIMB), Math.abs(n % LIMB), 0);
    }

    public static long[] convI64toDN(long n) {
        throw new UnsupportedOperationException("convI64toDN");
    }

    // ----- UInt64 --------------------------------------------------------------------------------

    public static int convU64toU1(long n, boolean check) {
        return (int) integer(n, 0, false, null, 1, false, check);
    }

    public static int convU64toU4(long n, boolean check) {
        return (int) integer(n, 0, false, null, 4, false, check);
    }

    public static int convU64toI8(long n, boolean check) {
        return (int) integer(n, 0, false, null, 8, true, check);
    }

    public static int convU64toU8(long n, boolean check) {
        return (int) integer(n, 0, false, null, 8, false, check);
    }

    public static int convU64toI16(long n, boolean check) {
        return (int) integer(n, 0, false, null, 16, true, check);
    }

    public static int convU64toU16(long n, boolean check) {
        return (int) integer(n, 0, false, null, 16, false, check);
    }

    public static int convU64toI32(long n, boolean check) {
        return (int) integer(n, 0, false, null, 32, true, check);
    }

    public static int convU64toU32(long n, boolean check) {
        return (int) integer(n, 0, false, null, 32, false, check);
    }

    public static long convU64toI64(long n, boolean check) {
        return integer(n, 0, false, null, 64, true, check);
    }

    public static long convU64toI128(long n, HighWord out) {
        out.setHigh(0);
        return n;
    }

    public static long convU64toU128(long n, HighWord out) {
        out.setHigh(0);
        return n;
    }

    public static long[] convU64toIN(long n) {
        return signed(new long[] {n});
    }

    public static long[] convU64toUN(long n) {
        return new long[] {n};
    }

    public static int convU64toB8e4(long n) {
        return convB32toB8e4(convU64toB32(n));
    }

    public static int convU64toB8e5(long n) {
        return convB32toB8e5(convU64toB32(n));
    }

    public static int convU64toB16(long n) {
        return convB32toB16(convU64toB32(n));
    }

    public static int convU64toB16bf(long n) {
        return integerToBFloat(n, 0, false);
    }

    public static float convU64toB32(long n) {
        return (float) integerToBinary(n, 0, false, true);
    }

    public static double convU64toB64(long n) {
        return integerToBinary(n, 0, false, false);
    }

    public static long convU64toB128(long n, HighWord out) {
        return toQuad(out, false, n, 0, 0);
    }

    public static long[] convU64toBN(long n) {
        throw new UnsupportedOperationException("convU64toBN");
    }

    public static int convU64toD32(long n) {
        if (n >= 0) {
            return Decimal32.finish(false, n, 0, false);
        }
        // dropping one digit leaves at least 18 digits, including a guard digit for rounding
        long leading = Long.divideUnsigned(n, 10);
        return Decimal32.finish(false, leading, 1, leading * 10 != n);
    }

    public static long convU64toD64(long n) {
        if (n >= 0) {
            return Decimal64.finish(false, n, 0, false);
        }
        // dropping one digit leaves at least 18 digits, including a guard digit for rounding
        long leading = Long.divideUnsigned(n, 10);
        return Decimal64.finish(false, leading, 1, leading * 10 != n);
    }

    public static long convU64toD128(long n, HighWord out) {
        long upper = Long.divideUnsigned(n, LIMB);
        return Decimal128.pack(out, false, upper, n - upper * LIMB, 0);
    }

    public static long[] convU64toDN(long n) {
        throw new UnsupportedOperationException("convU64toDN");
    }

    // ----- Int128 --------------------------------------------------------------------------------

    public static int convI128toU1(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, hi < 0, null, 1, false, check);
    }

    public static int convI128toU4(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, hi < 0, null, 4, false, check);
    }

    public static int convI128toI8(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, hi < 0, null, 8, true, check);
    }

    public static int convI128toU8(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, hi < 0, null, 8, false, check);
    }

    public static int convI128toI16(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, hi < 0, null, 16, true, check);
    }

    public static int convI128toU16(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, hi < 0, null, 16, false, check);
    }

    public static int convI128toI32(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, hi < 0, null, 32, true, check);
    }

    public static int convI128toU32(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, hi < 0, null, 32, false, check);
    }

    public static long convI128toI64(long lo, long hi, boolean check) {
        return integer(lo, hi, hi < 0, null, 64, true, check);
    }

    public static long convI128toU64(long lo, long hi, boolean check) {
        return integer(lo, hi, hi < 0, null, 64, false, check);
    }

    public static long convI128toU128(long lo, long hi, HighWord out, boolean check) {
        return integer(lo, hi, hi < 0, out, 128, false, check);
    }

    public static long[] convI128toIN(long lo, long hi) {
        return new long[] {lo, hi};
    }

    public static long[] convI128toUN(long lo, long hi) {
        return unsigned(new long[] {lo, hi});
    }

    public static int convI128toB8e4(long lo, long hi) {
        return convB32toB8e4(convI128toB32(lo, hi));
    }

    public static int convI128toB8e5(long lo, long hi) {
        return convB32toB8e5(convI128toB32(lo, hi));
    }

    public static int convI128toB16(long lo, long hi) {
        return convB32toB16(convI128toB32(lo, hi));
    }

    public static int convI128toB16bf(long lo, long hi) {
        return integerToBFloat(lo, hi, hi < 0);
    }

    public static float convI128toB32(long lo, long hi) {
        return (float) integerToBinary(lo, hi, hi < 0, true);
    }

    public static double convI128toB64(long lo, long hi) {
        return integerToBinary(lo, hi, hi < 0, false);
    }

    public static long convI128toB128(long lo, long hi, HighWord out) {
        boolean negative = hi < 0;
        if (negative) {
            hi = ~hi + (lo == 0 ? 1 : 0);
            lo = -lo;
        }
        return toQuad(out, negative, lo, hi, 0);
    }

    public static long[] convI128toBN(long lo, long hi) {
        throw new UnsupportedOperationException("convI128toBN");
    }

    public static int convI128toD32(long lo, long hi) {
        return (int) integerToDecimal(null, lo, hi, true, 32);
    }

    public static long convI128toD64(long lo, long hi) {
        return integerToDecimal(null, lo, hi, true, 64);
    }

    public static long convI128toD128(long lo, long hi, HighWord out) {
        return integerToDecimal(out, lo, hi, true, 128);
    }

    public static long[] convI128toDN(long lo, long hi) {
        throw new UnsupportedOperationException("convI128toDN");
    }

    // ----- UInt128 -------------------------------------------------------------------------------

    public static int convU128toU1(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, false, null, 1, false, check);
    }

    public static int convU128toU4(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, false, null, 4, false, check);
    }

    public static int convU128toI8(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, false, null, 8, true, check);
    }

    public static int convU128toU8(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, false, null, 8, false, check);
    }

    public static int convU128toI16(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, false, null, 16, true, check);
    }

    public static int convU128toU16(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, false, null, 16, false, check);
    }

    public static int convU128toI32(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, false, null, 32, true, check);
    }

    public static int convU128toU32(long lo, long hi, boolean check) {
        return (int) integer(lo, hi, false, null, 32, false, check);
    }

    public static long convU128toI64(long lo, long hi, boolean check) {
        return integer(lo, hi, false, null, 64, true, check);
    }

    public static long convU128toU64(long lo, long hi, boolean check) {
        return integer(lo, hi, false, null, 64, false, check);
    }

    public static long convU128toI128(long lo, long hi, HighWord out, boolean check) {
        return integer(lo, hi, false, out, 128, true, check);
    }

    public static long[] convU128toIN(long lo, long hi) {
        return signed(new long[] {lo, hi});
    }

    public static long[] convU128toUN(long lo, long hi) {
        return new long[] {lo, hi};
    }

    public static int convU128toB8e4(long lo, long hi) {
        return convB32toB8e4(convU128toB32(lo, hi));
    }

    public static int convU128toB8e5(long lo, long hi) {
        return convB32toB8e5(convU128toB32(lo, hi));
    }

    public static int convU128toB16(long lo, long hi) {
        return convB32toB16(convU128toB32(lo, hi));
    }

    public static int convU128toB16bf(long lo, long hi) {
        return integerToBFloat(lo, hi, false);
    }

    public static float convU128toB32(long lo, long hi) {
        return (float) integerToBinary(lo, hi, false, true);
    }

    public static double convU128toB64(long lo, long hi) {
        return integerToBinary(lo, hi, false, false);
    }

    public static long convU128toB128(long lo, long hi, HighWord out) {
        return toQuad(out, false, lo, hi, 0);
    }

    public static long[] convU128toBN(long lo, long hi) {
        throw new UnsupportedOperationException("convU128toBN");
    }

    public static int convU128toD32(long lo, long hi) {
        return (int) integerToDecimal(null, lo, hi, false, 32);
    }

    public static long convU128toD64(long lo, long hi) {
        return integerToDecimal(null, lo, hi, false, 64);
    }

    public static long convU128toD128(long lo, long hi, HighWord out) {
        return integerToDecimal(out, lo, hi, false, 128);
    }

    public static long[] convU128toDN(long lo, long hi) {
        throw new UnsupportedOperationException("convU128toDN");
    }

    // ----- IntN ----------------------------------------------------------------------------------

    public static int convINtoU1(long[] n, boolean check) {
        return (int) integer(n, true, null, 1, false, check);
    }

    public static int convINtoU4(long[] n, boolean check) {
        return (int) integer(n, true, null, 4, false, check);
    }

    public static int convINtoI8(long[] n, boolean check) {
        return (int) integer(n, true, null, 8, true, check);
    }

    public static int convINtoU8(long[] n, boolean check) {
        return (int) integer(n, true, null, 8, false, check);
    }

    public static int convINtoI16(long[] n, boolean check) {
        return (int) integer(n, true, null, 16, true, check);
    }

    public static int convINtoU16(long[] n, boolean check) {
        return (int) integer(n, true, null, 16, false, check);
    }

    public static int convINtoI32(long[] n, boolean check) {
        return (int) integer(n, true, null, 32, true, check);
    }

    public static int convINtoU32(long[] n, boolean check) {
        return (int) integer(n, true, null, 32, false, check);
    }

    public static long convINtoI64(long[] n, boolean check) {
        return integer(n, true, null, 64, true, check);
    }

    public static long convINtoU64(long[] n, boolean check) {
        return integer(n, true, null, 64, false, check);
    }

    public static long convINtoI128(long[] n, HighWord out, boolean check) {
        return integer(n, true, out, 128, true, check);
    }

    public static long convINtoU128(long[] n, HighWord out, boolean check) {
        return integer(n, true, out, 128, false, check);
    }

    public static long[] convINtoUN(long[] n) {
        return unsigned(n);
    }

    public static int convINtoB8e4(long[] n) {
        return convB32toB8e4(convINtoB32(n));
    }

    public static int convINtoB8e5(long[] n) {
        return convB32toB8e5(convINtoB32(n));
    }

    public static int convINtoB16(long[] n) {
        return convB32toB16(convINtoB32(n));
    }

    public static int convINtoB16bf(long[] n) {
        return wordsToBFloat(n, true);
    }

    public static float convINtoB32(long[] n) {
        return (float) wordsToBinary(n, true, true);
    }

    public static double convINtoB64(long[] n) {
        return wordsToBinary(n, true, false);
    }

    public static long convINtoB128(long[] n, HighWord out) {
        return wordsToQuad(out, IntN.abs(n), IntN.negative(n));
    }

    public static long[] convINtoBN(long[] n) {
        throw new UnsupportedOperationException("convINtoBN");
    }

    public static int convINtoD32(long[] n) {
        return (int) wordsToDecimal(n, true, null, 32);
    }

    public static long convINtoD64(long[] n) {
        return wordsToDecimal(n, true, null, 64);
    }

    public static long convINtoD128(long[] n, HighWord out) {
        return wordsToDecimal(n, true, out, 128);
    }

    public static long[] convINtoDN(long[] n) {
        throw new UnsupportedOperationException("convINtoDN");
    }

    // ----- UIntN ---------------------------------------------------------------------------------

    public static int convUNtoU1(long[] n, boolean check) {
        return (int) integer(n, false, null, 1, false, check);
    }

    public static int convUNtoU4(long[] n, boolean check) {
        return (int) integer(n, false, null, 4, false, check);
    }

    public static int convUNtoI8(long[] n, boolean check) {
        return (int) integer(n, false, null, 8, true, check);
    }

    public static int convUNtoU8(long[] n, boolean check) {
        return (int) integer(n, false, null, 8, false, check);
    }

    public static int convUNtoI16(long[] n, boolean check) {
        return (int) integer(n, false, null, 16, true, check);
    }

    public static int convUNtoU16(long[] n, boolean check) {
        return (int) integer(n, false, null, 16, false, check);
    }

    public static int convUNtoI32(long[] n, boolean check) {
        return (int) integer(n, false, null, 32, true, check);
    }

    public static int convUNtoU32(long[] n, boolean check) {
        return (int) integer(n, false, null, 32, false, check);
    }

    public static long convUNtoI64(long[] n, boolean check) {
        return integer(n, false, null, 64, true, check);
    }

    public static long convUNtoU64(long[] n, boolean check) {
        return integer(n, false, null, 64, false, check);
    }

    public static long convUNtoI128(long[] n, HighWord out, boolean check) {
        return integer(n, false, out, 128, true, check);
    }

    public static long convUNtoU128(long[] n, HighWord out, boolean check) {
        return integer(n, false, out, 128, false, check);
    }

    public static long[] convUNtoIN(long[] n) {
        return signed(n);
    }

    public static int convUNtoB8e4(long[] n) {
        return convB32toB8e4(convUNtoB32(n));
    }

    public static int convUNtoB8e5(long[] n) {
        return convB32toB8e5(convUNtoB32(n));
    }

    public static int convUNtoB16(long[] n) {
        return convB32toB16(convUNtoB32(n));
    }

    public static int convUNtoB16bf(long[] n) {
        return wordsToBFloat(n, false);
    }

    public static float convUNtoB32(long[] n) {
        return (float) wordsToBinary(n, false, true);
    }

    public static double convUNtoB64(long[] n) {
        return wordsToBinary(n, false, false);
    }

    public static long convUNtoB128(long[] n, HighWord out) {
        return wordsToQuad(out, signed(n), false);
    }

    public static long[] convUNtoBN(long[] n) {
        throw new UnsupportedOperationException("convUNtoBN");
    }

    public static int convUNtoD32(long[] n) {
        return (int) wordsToDecimal(n, false, null, 32);
    }

    public static long convUNtoD64(long[] n) {
        return wordsToDecimal(n, false, null, 64);
    }

    public static long convUNtoD128(long[] n, HighWord out) {
        return wordsToDecimal(n, false, out, 128);
    }

    public static long[] convUNtoDN(long[] n) {
        throw new UnsupportedOperationException("convUNtoDN");
    }

    // ----- Float8e4 ------------------------------------------------------------------------------

    public static int convB8e4toU1(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e4toB32(n), null, 1, false, check, direction);
    }

    public static int convB8e4toU4(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e4toB32(n), null, 4, false, check, direction);
    }

    public static int convB8e4toI8(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e4toB32(n), null, 8, true, check, direction);
    }

    public static int convB8e4toU8(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e4toB32(n), null, 8, false, check, direction);
    }

    public static int convB8e4toI16(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e4toB32(n), null, 16, true, check, direction);
    }

    public static int convB8e4toU16(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e4toB32(n), null, 16, false, check, direction);
    }

    public static int convB8e4toI32(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e4toB32(n), null, 32, true, check, direction);
    }

    public static int convB8e4toU32(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e4toB32(n), null, 32, false, check, direction);
    }

    public static long convB8e4toI64(int n, boolean check, RoundingMode direction) {
        return binaryInteger(convB8e4toB32(n), null, 64, true, check, direction);
    }

    public static long convB8e4toU64(int n, boolean check, RoundingMode direction) {
        return binaryInteger(convB8e4toB32(n), null, 64, false, check, direction);
    }

    public static long convB8e4toI128(int n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(convB8e4toB32(n), out, 128, true, check, direction);
    }

    public static long convB8e4toU128(int n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(convB8e4toB32(n), out, 128, false, check, direction);
    }

    public static long[] convB8e4toIN(int n, RoundingMode direction) {
        return binaryWords(convB8e4toB32(n), true, direction);
    }

    public static long[] convB8e4toUN(int n, RoundingMode direction) {
        return binaryWords(convB8e4toB32(n), false, direction);
    }

    public static int convB8e4toB8e5(int n) {
        return convB32toB8e5(convB8e4toB32(n));
    }

    public static int convB8e4toB16(int n) {
        return convB32toB16(convB8e4toB32(n));
    }

    public static int convB8e4toB16bf(int n) {
        return convB32toB16bf(convB8e4toB32(n));
    }

    public static float convB8e4toB32(int n) {
        return Float8.E4[n & 0xFF];
    }

    public static double convB8e4toB64(int n) {
        return convB8e4toB32(n);
    }

    public static long convB8e4toB128(int n, HighWord out) {
        return convB64toB128(convB8e4toB64(n), out);
    }

    public static long[] convB8e4toBN(int n) {
        throw new UnsupportedOperationException("convB8e4toBN");
    }

    public static int convB8e4toD32(int n) {
        return (int) toDecimal(null, 32, 4, 3, n);
    }

    public static long convB8e4toD64(int n) {
        return toDecimal(null, 64, 4, 3, n);
    }

    public static long convB8e4toD128(int n, HighWord out) {
        return toDecimal(out, 128, 4, 3, n);
    }

    public static long[] convB8e4toDN(int n) {
        throw new UnsupportedOperationException("convB8e4toDN");
    }

    // ----- Float8e5 ------------------------------------------------------------------------------

    public static int convB8e5toU1(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e5toB32(n), null, 1, false, check, direction);
    }

    public static int convB8e5toU4(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e5toB32(n), null, 4, false, check, direction);
    }

    public static int convB8e5toI8(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e5toB32(n), null, 8, true, check, direction);
    }

    public static int convB8e5toU8(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e5toB32(n), null, 8, false, check, direction);
    }

    public static int convB8e5toI16(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e5toB32(n), null, 16, true, check, direction);
    }

    public static int convB8e5toU16(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e5toB32(n), null, 16, false, check, direction);
    }

    public static int convB8e5toI32(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e5toB32(n), null, 32, true, check, direction);
    }

    public static int convB8e5toU32(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB8e5toB32(n), null, 32, false, check, direction);
    }

    public static long convB8e5toI64(int n, boolean check, RoundingMode direction) {
        return binaryInteger(convB8e5toB32(n), null, 64, true, check, direction);
    }

    public static long convB8e5toU64(int n, boolean check, RoundingMode direction) {
        return binaryInteger(convB8e5toB32(n), null, 64, false, check, direction);
    }

    public static long convB8e5toI128(int n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(convB8e5toB32(n), out, 128, true, check, direction);
    }

    public static long convB8e5toU128(int n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(convB8e5toB32(n), out, 128, false, check, direction);
    }

    public static long[] convB8e5toIN(int n, RoundingMode direction) {
        return binaryWords(convB8e5toB32(n), true, direction);
    }

    public static long[] convB8e5toUN(int n, RoundingMode direction) {
        return binaryWords(convB8e5toB32(n), false, direction);
    }

    public static int convB8e5toB8e4(int n) {
        return convB32toB8e4(convB8e5toB32(n));
    }

    public static int convB8e5toB16(int n) {
        return convB32toB16(convB8e5toB32(n));
    }

    public static int convB8e5toB16bf(int n) {
        return convB32toB16bf(convB8e5toB32(n));
    }

    public static float convB8e5toB32(int n) {
        return Float8.E5[n & 0xFF];
    }

    public static double convB8e5toB64(int n) {
        return convB8e5toB32(n);
    }

    public static long convB8e5toB128(int n, HighWord out) {
        return convB64toB128(convB8e5toB64(n), out);
    }

    public static long[] convB8e5toBN(int n) {
        throw new UnsupportedOperationException("convB8e5toBN");
    }

    public static int convB8e5toD32(int n) {
        return (int) toDecimal(null, 32, 5, 2, n);
    }

    public static long convB8e5toD64(int n) {
        return toDecimal(null, 64, 5, 2, n);
    }

    public static long convB8e5toD128(int n, HighWord out) {
        return toDecimal(out, 128, 5, 2, n);
    }

    public static long[] convB8e5toDN(int n) {
        throw new UnsupportedOperationException("convB8e5toDN");
    }

    // ----- Float16 -------------------------------------------------------------------------------

    public static int convB16toU1(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16toB32(n), null, 1, false, check, direction);
    }

    public static int convB16toU4(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16toB32(n), null, 4, false, check, direction);
    }

    public static int convB16toI8(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16toB32(n), null, 8, true, check, direction);
    }

    public static int convB16toU8(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16toB32(n), null, 8, false, check, direction);
    }

    public static int convB16toI16(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16toB32(n), null, 16, true, check, direction);
    }

    public static int convB16toU16(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16toB32(n), null, 16, false, check, direction);
    }

    public static int convB16toI32(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16toB32(n), null, 32, true, check, direction);
    }

    public static int convB16toU32(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16toB32(n), null, 32, false, check, direction);
    }

    public static long convB16toI64(int n, boolean check, RoundingMode direction) {
        return binaryInteger(convB16toB32(n), null, 64, true, check, direction);
    }

    public static long convB16toU64(int n, boolean check, RoundingMode direction) {
        return binaryInteger(convB16toB32(n), null, 64, false, check, direction);
    }

    public static long convB16toI128(int n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(convB16toB32(n), out, 128, true, check, direction);
    }

    public static long convB16toU128(int n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(convB16toB32(n), out, 128, false, check, direction);
    }

    public static long[] convB16toIN(int n, RoundingMode direction) {
        return binaryWords(convB16toB32(n), true, direction);
    }

    public static long[] convB16toUN(int n, RoundingMode direction) {
        return binaryWords(convB16toB32(n), false, direction);
    }

    public static int convB16toB8e4(int n) {
        return convB32toB8e4(convB16toB32(n));
    }

    public static int convB16toB8e5(int n) {
        return convB32toB8e5(convB16toB32(n));
    }

    public static int convB16toB16bf(int n) {
        return convB32toB16bf(convB16toB32(n));
    }

    public static float convB16toB32(int n) {
        return Float.float16ToFloat((short) n);
    }

    public static double convB16toB64(int n) {
        return convB16toB32(n);
    }

    public static long convB16toB128(int n, HighWord out) {
        return convB64toB128(convB16toB64(n), out);
    }

    public static long[] convB16toBN(int n) {
        throw new UnsupportedOperationException("convB16toBN");
    }

    public static int convB16toD32(int n) {
        return (int) toDecimal(null, 32, 5, 10, n);
    }

    public static long convB16toD64(int n) {
        return toDecimal(null, 64, 5, 10, n);
    }

    public static long convB16toD128(int n, HighWord out) {
        return toDecimal(out, 128, 5, 10, n);
    }

    public static long[] convB16toDN(int n) {
        throw new UnsupportedOperationException("convB16toDN");
    }

    // ----- BFloat16 ------------------------------------------------------------------------------

    public static int convB16bftoU1(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16bftoB32(n), null, 1, false, check, direction);
    }

    public static int convB16bftoU4(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16bftoB32(n), null, 4, false, check, direction);
    }

    public static int convB16bftoI8(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16bftoB32(n), null, 8, true, check, direction);
    }

    public static int convB16bftoU8(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16bftoB32(n), null, 8, false, check, direction);
    }

    public static int convB16bftoI16(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16bftoB32(n), null, 16, true, check, direction);
    }

    public static int convB16bftoU16(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16bftoB32(n), null, 16, false, check, direction);
    }

    public static int convB16bftoI32(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16bftoB32(n), null, 32, true, check, direction);
    }

    public static int convB16bftoU32(int n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(convB16bftoB32(n), null, 32, false, check, direction);
    }

    public static long convB16bftoI64(int n, boolean check, RoundingMode direction) {
        return binaryInteger(convB16bftoB32(n), null, 64, true, check, direction);
    }

    public static long convB16bftoU64(int n, boolean check, RoundingMode direction) {
        return binaryInteger(convB16bftoB32(n), null, 64, false, check, direction);
    }

    public static long convB16bftoI128(int n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(convB16bftoB32(n), out, 128, true, check, direction);
    }

    public static long convB16bftoU128(int n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(convB16bftoB32(n), out, 128, false, check, direction);
    }

    public static long[] convB16bftoIN(int n, RoundingMode direction) {
        return binaryWords(convB16bftoB32(n), true, direction);
    }

    public static long[] convB16bftoUN(int n, RoundingMode direction) {
        return binaryWords(convB16bftoB32(n), false, direction);
    }

    public static int convB16bftoB8e4(int n) {
        return convB32toB8e4(convB16bftoB32(n));
    }

    public static int convB16bftoB8e5(int n) {
        return convB32toB8e5(convB16bftoB32(n));
    }

    public static int convB16bftoB16(int n) {
        return convB32toB16(convB16bftoB32(n));
    }

    public static float convB16bftoB32(int n) {
        return Float.intBitsToFloat(n << 16);
    }

    public static double convB16bftoB64(int n) {
        return convB16bftoB32(n);
    }

    public static long convB16bftoB128(int n, HighWord out) {
        return convB64toB128(convB16bftoB64(n), out);
    }

    public static long[] convB16bftoBN(int n) {
        throw new UnsupportedOperationException("convB16bftoBN");
    }

    public static int convB16bftoD32(int n) {
        return (int) toDecimal(null, 32, 8, 7, n);
    }

    public static long convB16bftoD64(int n) {
        return toDecimal(null, 64, 8, 7, n);
    }

    public static long convB16bftoD128(int n, HighWord out) {
        return toDecimal(out, 128, 8, 7, n);
    }

    public static long[] convB16bftoDN(int n) {
        throw new UnsupportedOperationException("convB16bftoDN");
    }

    // ----- Float32 -------------------------------------------------------------------------------

    public static int convB32toU1(float n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 1, false, check, direction);
    }

    public static int convB32toU4(float n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 4, false, check, direction);
    }

    public static int convB32toI8(float n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 8, true, check, direction);
    }

    public static int convB32toU8(float n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 8, false, check, direction);
    }

    public static int convB32toI16(float n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 16, true, check, direction);
    }

    public static int convB32toU16(float n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 16, false, check, direction);
    }

    public static int convB32toI32(float n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 32, true, check, direction);
    }

    public static int convB32toU32(float n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 32, false, check, direction);
    }

    public static long convB32toI64(float n, boolean check, RoundingMode direction) {
        return binaryInteger(n, null, 64, true, check, direction);
    }

    public static long convB32toU64(float n, boolean check, RoundingMode direction) {
        return binaryInteger(n, null, 64, false, check, direction);
    }

    public static long convB32toI128(float n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(n, out, 128, true, check, direction);
    }

    public static long convB32toU128(float n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(n, out, 128, false, check, direction);
    }

    public static long[] convB32toIN(float n, RoundingMode direction) {
        return binaryWords(n, true, direction);
    }

    public static long[] convB32toUN(float n, RoundingMode direction) {
        return binaryWords(n, false, direction);
    }

    /**
     * Round once to E4M3FN. For normals add half an ulp minus one plus the retained low
     * bit, so an exact halfway case rounds to even. For subnormals add a power of two
     * whose ulp is the smallest FP8 step. The floating-point addition does the rounding.
     */
    public static int convB32toB8e4(float value) {
        int bits = Float.floatToRawIntBits(value);
        int sign = (bits >> 31) & Byte.MIN_VALUE;
        int mag  = bits & Integer.MAX_VALUE;
        if (mag >= 0x43E0_0000) {
            // E4M3FN saturates at 448, including for either infinity.
            return sign | (mag > 0x7F80_0000 ? 0x7F : 0x7E);
        }
        if (mag < 0x3C80_0000) {
            float bias = 0x1.0p14f;
            int sub = Float.floatToRawIntBits(Math.abs(value) + bias)
                    - Float.floatToRawIntBits(bias);
            return sign | sub;
        }
        int rounded = (mag + 0x7_FFFF + ((mag >>> 20) & 1)) >>> 20;
        return sign | (rounded - (120 << 3));
    }

    /**
     * Round once to E5M2. For normals add half an ulp minus one plus the retained low
     * bit, so an exact halfway case rounds to even. For subnormals add a power of two
     * whose ulp is the smallest FP8 step. The floating-point addition does the rounding.
     */
    public static int convB32toB8e5(float value) {
        int bits = Float.floatToRawIntBits(value);
        int sign = (bits >> 31) & Byte.MIN_VALUE;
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

    public static int convB32toB16(float n) {
        return Float.floatToFloat16(n);
    }

    public static int convB32toB16bf(float fp32) {
        // note: floatToRawIntBits() rather than floatToIntBits(), because the latter collapses
        // every NaN onto the canonical positive 0x7FC00000 and would thus lose the sign
        final int nBits = Float.floatToRawIntBits(fp32);
        if ((nBits & 0xFFFF) == 0) {
            return (short) (nBits >>> 16);
        }

        if (Float.isNaN(fp32)) {
            // truncating a NaN could leave an all-1s exponent with an empty significand, which is
            // an infinity; set the leading fraction bit so that it stays a NaN
            return (short) (nBits >>> 16 | 0x0040);
        }

        // a BFloat16 is the top half of a float, so encoding is a truncation, and rounding it to
        // nearest with ties to even is a matter of adding half an LSB plus the LSB itself before
        // truncating. Overflow carries into the exponent and on into an infinity, as it should.
        //
        // NOTE: this used to multiply the value by 1.001957f, described as a "magic number [that]
        // rounds the result instead of truncating it". Scaling is not rounding: it happens to
        // leave exactly representable values alone, so round trips looked clean, but it moved
        // 12.5% of the values that actually need rounding to the wrong neighbor.
        return (short) (nBits + 0x7FFF + (nBits >>> 16 & 0x1) >>> 16);
    }

    public static double convB32toB64(float n) {
        return n;
    }

    public static long convB32toB128(float n, HighWord out) {
        return convB64toB128(n, out);
    }

    public static long[] convB32toBN(float n) {
        throw new UnsupportedOperationException("convB32toBN");
    }

    public static int convB32toD32(float n) {
        return (int) toDecimal(null, 32, 8, 23, Float.floatToRawIntBits(n));
    }

    public static long convB32toD64(float n) {
        return toDecimal(null, 64, 8, 23, Float.floatToRawIntBits(n));
    }

    public static long convB32toD128(float n, HighWord out) {
        return toDecimal(out, 128, 8, 23, Float.floatToRawIntBits(n));
    }

    public static long[] convB32toDN(float n) {
        throw new UnsupportedOperationException("convB32toDN");
    }

    // ----- Float64 -------------------------------------------------------------------------------

    public static int convB64toU1(double n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 1, false, check, direction);
    }

    public static int convB64toU4(double n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 4, false, check, direction);
    }

    public static int convB64toI8(double n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 8, true, check, direction);
    }

    public static int convB64toU8(double n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 8, false, check, direction);
    }

    public static int convB64toI16(double n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 16, true, check, direction);
    }

    public static int convB64toU16(double n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 16, false, check, direction);
    }

    public static int convB64toI32(double n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 32, true, check, direction);
    }

    public static int convB64toU32(double n, boolean check, RoundingMode direction) {
        return (int) binaryInteger(n, null, 32, false, check, direction);
    }

    public static long convB64toI64(double n, boolean check, RoundingMode direction) {
        return binaryInteger(n, null, 64, true, check, direction);
    }

    public static long convB64toU64(double n, boolean check, RoundingMode direction) {
        return binaryInteger(n, null, 64, false, check, direction);
    }

    public static long convB64toI128(double n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(n, out, 128, true, check, direction);
    }

    public static long convB64toU128(double n, HighWord out, boolean check, RoundingMode direction) {
        return binaryInteger(n, out, 128, false, check, direction);
    }

    public static long[] convB64toIN(double n, RoundingMode direction) {
        return binaryWords(n, true, direction);
    }

    public static long[] convB64toUN(double n, RoundingMode direction) {
        return binaryWords(n, false, direction);
    }

    /**
     * Narrow binary64 directly. Going via float can turn a near tie into an exact tie.
     */
    public static int convB64toB8e4(double value) {
        long bits = Double.doubleToRawLongBits(value);
        int  sign = (int) (bits >> 63) & Byte.MIN_VALUE;
        double abs = Math.abs(value);
        if (!(abs < 448)) {
            return sign | (Double.isNaN(value) ? 0x7F : 0x7E);
        }
        if (abs < 0x1.0p-6) {
            double bias = 0x1.0p43;
            int sub = (int) (Double.doubleToRawLongBits(abs + bias)
                    - Double.doubleToRawLongBits(bias));
            return sign | sub;
        }
        long mag = bits & Long.MAX_VALUE;
        int rounded = (int) ((mag + 0xFFFF_FFFF_FFFFL + ((mag >>> 49) & 1)) >>> 49);
        return sign | (rounded - (1016 << 3));
    }

    /**
     * Narrow binary64 directly. Going via float can turn a near tie into an exact tie.
     */
    public static int convB64toB8e5(double value) {
        long bits = Double.doubleToRawLongBits(value);
        int  sign = (int) (bits >> 63) & Byte.MIN_VALUE;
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

    public static int convB64toB16(double n) {
        return convB32toB16(roundToOdd(n));
    }

    public static int convB64toB16bf(double n) {
        return convB32toB16bf(roundToOdd(n));
    }

    public static float convB64toB32(double n) {
        return (float) n;
    }

    public static long convB64toB128(double n, HighWord out) {
        long bits = Double.doubleToRawLongBits(n);
        int  exp  = (int) (bits >>> 52) & 0x7FF;
        long m    = bits & 0x000F_FFFF_FFFF_FFFFL;
        if (exp == 0 && m != 0) {
            // a binary64 subnormal is normal in binary128
            int shift = Long.numberOfLeadingZeros(m) - 11;
            m = (m << shift) ^ (1L << 52);
            exp = 1 - shift;
        } else if (exp == 0 || exp == 0x7FF) {
            out.setHigh((bits & Long.MIN_VALUE) | (exp == 0 ? 0 : QUAD_INFINITY) | (m >>> 4));
            return m << 60;
        }
        out.setHigh((bits & Long.MIN_VALUE) | ((long) (exp + QUAD_BIAS - 1023) << 48) | (m >>> 4));
        return m << 60;
    }

    public static long[] convB64toBN(double n) {
        throw new UnsupportedOperationException("convB64toBN");
    }

    public static int convB64toD32(double n) {
        return (int) toDecimal(null, 32, 11, 52, Double.doubleToRawLongBits(n));
    }

    public static long convB64toD64(double n) {
        return toDecimal(null, 64, 11, 52, Double.doubleToRawLongBits(n));
    }

    public static long convB64toD128(double n, HighWord out) {
        return toDecimal(out, 128, 11, 52, Double.doubleToRawLongBits(n));
    }

    public static long[] convB64toDN(double n) {
        throw new UnsupportedOperationException("convB64toDN");
    }

    // ----- Float128 ------------------------------------------------------------------------------

    public static int convB128toU1(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) binaryInteger(lo, hi, null, 1, false, check, direction);
    }

    public static int convB128toU4(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) binaryInteger(lo, hi, null, 4, false, check, direction);
    }

    public static int convB128toI8(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) binaryInteger(lo, hi, null, 8, true, check, direction);
    }

    public static int convB128toU8(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) binaryInteger(lo, hi, null, 8, false, check, direction);
    }

    public static int convB128toI16(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) binaryInteger(lo, hi, null, 16, true, check, direction);
    }

    public static int convB128toU16(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) binaryInteger(lo, hi, null, 16, false, check, direction);
    }

    public static int convB128toI32(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) binaryInteger(lo, hi, null, 32, true, check, direction);
    }

    public static int convB128toU32(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) binaryInteger(lo, hi, null, 32, false, check, direction);
    }

    public static long convB128toI64(long lo, long hi, boolean check, RoundingMode direction) {
        return binaryInteger(lo, hi, null, 64, true, check, direction);
    }

    public static long convB128toU64(long lo, long hi, boolean check, RoundingMode direction) {
        return binaryInteger(lo, hi, null, 64, false, check, direction);
    }

    public static long convB128toI128(long lo, long hi, HighWord out, boolean check,
            RoundingMode direction) {
        return binaryInteger(lo, hi, out, 128, true, check, direction);
    }

    public static long convB128toU128(long lo, long hi, HighWord out, boolean check,
            RoundingMode direction) {
        return binaryInteger(lo, hi, out, 128, false, check, direction);
    }

    public static long[] convB128toIN(long lo, long hi, RoundingMode direction) {
        return binaryWords(lo, hi, true, direction);
    }

    public static long[] convB128toUN(long lo, long hi, RoundingMode direction) {
        return binaryWords(lo, hi, false, direction);
    }

    public static int convB128toB8e4(long lo, long hi) {
        return (byte) narrowQuad(lo, hi, 4, 3);
    }

    public static int convB128toB8e5(long lo, long hi) {
        return (byte) narrowQuad(lo, hi, 5, 2);
    }

    public static int convB128toB16(long lo, long hi) {
        return (short) narrowQuad(lo, hi, 5, 10);
    }

    public static int convB128toB16bf(long lo, long hi) {
        return (short) narrowQuad(lo, hi, 8, 7);
    }

    public static float convB128toB32(long lo, long hi) {
        return Float.intBitsToFloat((int) narrowQuad(lo, hi, 8, 23));
    }

    public static double convB128toB64(long lo, long hi) {
        return Double.longBitsToDouble(narrowQuad(lo, hi, 11, 52));
    }

    public static long[] convB128toBN(long lo, long hi) {
        throw new UnsupportedOperationException("convB128toBN");
    }

    public static int convB128toD32(long lo, long hi) {
        return (int) quadToDecimal(lo, hi, null, 32);
    }

    public static long convB128toD64(long lo, long hi) {
        return quadToDecimal(lo, hi, null, 64);
    }

    public static long convB128toD128(long lo, long hi, HighWord out) {
        return quadToDecimal(lo, hi, out, 128);
    }

    public static long[] convB128toDN(long lo, long hi) {
        throw new UnsupportedOperationException("convB128toDN");
    }

    // ----- FloatN --------------------------------------------------------------------------------

    public static int convBNtoU1(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoU1");
    }

    public static int convBNtoU4(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoU4");
    }

    public static int convBNtoI8(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoI8");
    }

    public static int convBNtoU8(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoU8");
    }

    public static int convBNtoI16(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoI16");
    }

    public static int convBNtoU16(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoU16");
    }

    public static int convBNtoI32(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoI32");
    }

    public static int convBNtoU32(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoU32");
    }

    public static long convBNtoI64(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoI64");
    }

    public static long convBNtoU64(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoU64");
    }

    public static long convBNtoI128(long[] n, HighWord out, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoI128");
    }

    public static long convBNtoU128(long[] n, HighWord out, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoU128");
    }

    public static long[] convBNtoIN(long[] n, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoIN");
    }

    public static long[] convBNtoUN(long[] n, RoundingMode direction) {
        throw new UnsupportedOperationException("convBNtoUN");
    }

    public static int convBNtoB8e4(long[] n) {
        throw new UnsupportedOperationException("convBNtoB8e4");
    }

    public static int convBNtoB8e5(long[] n) {
        throw new UnsupportedOperationException("convBNtoB8e5");
    }

    public static int convBNtoB16(long[] n) {
        throw new UnsupportedOperationException("convBNtoB16");
    }

    public static int convBNtoB16bf(long[] n) {
        throw new UnsupportedOperationException("convBNtoB16bf");
    }

    public static float convBNtoB32(long[] n) {
        throw new UnsupportedOperationException("convBNtoB32");
    }

    public static double convBNtoB64(long[] n) {
        throw new UnsupportedOperationException("convBNtoB64");
    }

    public static long convBNtoB128(long[] n, HighWord out) {
        throw new UnsupportedOperationException("convBNtoB128");
    }

    public static int convBNtoD32(long[] n) {
        throw new UnsupportedOperationException("convBNtoD32");
    }

    public static long convBNtoD64(long[] n) {
        throw new UnsupportedOperationException("convBNtoD64");
    }

    public static long convBNtoD128(long[] n, HighWord out) {
        throw new UnsupportedOperationException("convBNtoD128");
    }

    public static long[] convBNtoDN(long[] n) {
        throw new UnsupportedOperationException("convBNtoDN");
    }

    // ----- Dec32 ---------------------------------------------------------------------------------

    public static int convD32toU1(int n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 1, false, check, direction);
    }

    public static int convD32toU4(int n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 4, false, check, direction);
    }

    public static int convD32toI8(int n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 8, true, check, direction);
    }

    public static int convD32toU8(int n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 8, false, check, direction);
    }

    public static int convD32toI16(int n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 16, true, check, direction);
    }

    public static int convD32toU16(int n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 16, false, check, direction);
    }

    public static int convD32toI32(int n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 32, true, check, direction);
    }

    public static int convD32toU32(int n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 32, false, check, direction);
    }

    public static long convD32toI64(int n, boolean check, RoundingMode direction) {
        return decimalInteger(n, null, 64, true, check, direction);
    }

    public static long convD32toU64(int n, boolean check, RoundingMode direction) {
        return decimalInteger(n, null, 64, false, check, direction);
    }

    public static long convD32toI128(int n, HighWord out, boolean check, RoundingMode direction) {
        return decimalInteger(n, out, 128, true, check, direction);
    }

    public static long convD32toU128(int n, HighWord out, boolean check, RoundingMode direction) {
        return decimalInteger(n, out, 128, false, check, direction);
    }

    public static long[] convD32toIN(int n, RoundingMode direction) {
        return decimalWords(n, true, direction);
    }

    public static long[] convD32toUN(int n, RoundingMode direction) {
        return decimalWords(n, false, direction);
    }

    public static int convD32toB8e4(int n) {
        return (byte) toBinary(4, 3, n);
    }

    public static int convD32toB8e5(int n) {
        return (byte) toBinary(5, 2, n);
    }

    public static int convD32toB16(int n) {
        return (short) toBinary(5, 10, n);
    }

    public static int convD32toB16bf(int n) {
        return (short) toBinary(8, 7, n);
    }

    public static float convD32toB32(int n) {
        return Float.intBitsToFloat((int) toBinary(8, 23, n));
    }

    public static double convD32toB64(int n) {
        return Double.longBitsToDouble(toBinary(11, 52, n));
    }

    public static long convD32toB128(int n, HighWord out) {
        boolean finite = Decimal32.isFinite(n);
        return decimalToQuad(out, n < 0, finite, Decimal32.isNaN(n),
                0, finite ? Decimal32.significand(n) : 0, finite ? Decimal32.exponent(n) : 0);
    }

    public static long[] convD32toBN(int n) {
        throw new UnsupportedOperationException("convD32toBN");
    }

    public static long convD32toD64(int n) {
        long sign = (long) n & Long.MIN_VALUE;
        if (!Decimal32.isFinite(n)) {
            return sign | (Decimal32.isNaN(n)
                    ? Decimal64.NaN_BITS | (Decimal32.canonical(n) & Decimal32.TRAILING_MASK)
                    : Decimal64.POS_INFINITY_BITS);
        }
        return Decimal64.pack(n < 0, Decimal32.significand(n), Decimal32.exponent(n));
    }

    public static long convD32toD128(int n, HighWord out) {
        return convD64toD128(convD32toD64(n), out);
    }

    public static long[] convD32toDN(int n) {
        throw new UnsupportedOperationException("convD32toDN");
    }

    // ----- Dec64 ---------------------------------------------------------------------------------

    public static int convD64toU1(long n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 1, false, check, direction);
    }

    public static int convD64toU4(long n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 4, false, check, direction);
    }

    public static int convD64toI8(long n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 8, true, check, direction);
    }

    public static int convD64toU8(long n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 8, false, check, direction);
    }

    public static int convD64toI16(long n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 16, true, check, direction);
    }

    public static int convD64toU16(long n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 16, false, check, direction);
    }

    public static int convD64toI32(long n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 32, true, check, direction);
    }

    public static int convD64toU32(long n, boolean check, RoundingMode direction) {
        return (int) decimalInteger(n, null, 32, false, check, direction);
    }

    public static long convD64toI64(long n, boolean check, RoundingMode direction) {
        return decimalInteger(n, null, 64, true, check, direction);
    }

    public static long convD64toU64(long n, boolean check, RoundingMode direction) {
        return decimalInteger(n, null, 64, false, check, direction);
    }

    public static long convD64toI128(long n, HighWord out, boolean check, RoundingMode direction) {
        return decimalInteger(n, out, 128, true, check, direction);
    }

    public static long convD64toU128(long n, HighWord out, boolean check, RoundingMode direction) {
        return decimalInteger(n, out, 128, false, check, direction);
    }

    public static long[] convD64toIN(long n, RoundingMode direction) {
        return decimalWords(n, true, direction);
    }

    public static long[] convD64toUN(long n, RoundingMode direction) {
        return decimalWords(n, false, direction);
    }

    public static int convD64toB8e4(long n) {
        return (byte) toBinary(4, 3, n);
    }

    public static int convD64toB8e5(long n) {
        return (byte) toBinary(5, 2, n);
    }

    public static int convD64toB16(long n) {
        return (short) toBinary(5, 10, n);
    }

    public static int convD64toB16bf(long n) {
        return (short) toBinary(8, 7, n);
    }

    public static float convD64toB32(long n) {
        return Float.intBitsToFloat((int) toBinary(8, 23, n));
    }

    public static double convD64toB64(long n) {
        return Double.longBitsToDouble(toBinary(11, 52, n));
    }

    public static long convD64toB128(long n, HighWord out) {
        boolean finite = Decimal64.isFinite(n);
        return decimalToQuad(out, n < 0, finite, Decimal64.isNaN(n),
                0, finite ? Decimal64.significand(n) : 0, finite ? Decimal64.exponent(n) : 0);
    }

    public static long[] convD64toBN(long n) {
        throw new UnsupportedOperationException("convD64toBN");
    }

    public static int convD64toD32(long n) {
        if (Decimal64.isFinite(n)) {
            return Decimal32.of(n < 0, Decimal64.significand(n), Decimal64.exponent(n));
        }
        int sign = (int) (n >>> 32) & Integer.MIN_VALUE;
        if (Decimal64.isNaN(n)) {
            long payload = Decimal64.canonical(n) & Decimal64.TRAILING_MASK;
            return sign | Decimal32.NaN_BITS | (int) (payload % 1_000_000);
        }
        return sign | Decimal32.POS_INFINITY_BITS;
    }

    public static long convD64toD128(long n, HighWord out) {
        out.setHigh(Decimal64.dec128High(n));
        return Decimal64.dec128Low(n);
    }

    public static long[] convD64toDN(long n) {
        throw new UnsupportedOperationException("convD64toDN");
    }

    // ----- Dec128 --------------------------------------------------------------------------------

    public static int convD128toU1(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) decimalInteger(lo, hi, null, 1, false, check, direction);
    }

    public static int convD128toU4(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) decimalInteger(lo, hi, null, 4, false, check, direction);
    }

    public static int convD128toI8(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) decimalInteger(lo, hi, null, 8, true, check, direction);
    }

    public static int convD128toU8(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) decimalInteger(lo, hi, null, 8, false, check, direction);
    }

    public static int convD128toI16(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) decimalInteger(lo, hi, null, 16, true, check, direction);
    }

    public static int convD128toU16(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) decimalInteger(lo, hi, null, 16, false, check, direction);
    }

    public static int convD128toI32(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) decimalInteger(lo, hi, null, 32, true, check, direction);
    }

    public static int convD128toU32(long lo, long hi, boolean check, RoundingMode direction) {
        return (int) decimalInteger(lo, hi, null, 32, false, check, direction);
    }

    public static long convD128toI64(long lo, long hi, boolean check, RoundingMode direction) {
        return decimalInteger(lo, hi, null, 64, true, check, direction);
    }

    public static long convD128toU64(long lo, long hi, boolean check, RoundingMode direction) {
        return decimalInteger(lo, hi, null, 64, false, check, direction);
    }

    public static long convD128toI128(long lo, long hi, HighWord out, boolean check,
            RoundingMode direction) {
        return decimalInteger(lo, hi, out, 128, true, check, direction);
    }

    public static long convD128toU128(long lo, long hi, HighWord out, boolean check,
            RoundingMode direction) {
        return decimalInteger(lo, hi, out, 128, false, check, direction);
    }

    public static long[] convD128toIN(long lo, long hi, RoundingMode direction) {
        return decimalWords(lo, hi, true, direction);
    }

    public static long[] convD128toUN(long lo, long hi, RoundingMode direction) {
        return decimalWords(lo, hi, false, direction);
    }

    public static int convD128toB8e4(long lo, long hi) {
        return (byte) toBinary(4, 3, lo, hi);
    }

    public static int convD128toB8e5(long lo, long hi) {
        return (byte) toBinary(5, 2, lo, hi);
    }

    public static int convD128toB16(long lo, long hi) {
        return (short) toBinary(5, 10, lo, hi);
    }

    public static int convD128toB16bf(long lo, long hi) {
        return (short) toBinary(8, 7, lo, hi);
    }

    public static float convD128toB32(long lo, long hi) {
        return Float.intBitsToFloat((int) toBinary(8, 23, lo, hi));
    }

    public static double convD128toB64(long lo, long hi) {
        return Double.longBitsToDouble(toBinary(11, 52, lo, hi));
    }

    public static long convD128toB128(long lo, long hi, HighWord out) {
        boolean finite = Decimal128.finite(hi);
        return decimalToQuad(out, hi < 0, finite, Decimal128.nan(hi),
                Decimal128.upper(lo, hi), Decimal128.low(lo, hi),
                finite ? Decimal128.getExponent(hi) : 0);
    }

    public static long[] convD128toBN(long lo, long hi) {
        throw new UnsupportedOperationException("convD128toBN");
    }

    public static int convD128toD32(long lo, long hi) {
        return (int) narrowDecimal(lo, hi, true);
    }

    public static long convD128toD64(long lo, long hi) {
        return narrowDecimal(lo, hi, false);
    }

    public static long[] convD128toDN(long lo, long hi) {
        throw new UnsupportedOperationException("convD128toDN");
    }

    // ----- DecN ----------------------------------------------------------------------------------

    public static int convDNtoU1(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoU1");
    }

    public static int convDNtoU4(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoU4");
    }

    public static int convDNtoI8(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoI8");
    }

    public static int convDNtoU8(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoU8");
    }

    public static int convDNtoI16(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoI16");
    }

    public static int convDNtoU16(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoU16");
    }

    public static int convDNtoI32(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoI32");
    }

    public static int convDNtoU32(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoU32");
    }

    public static long convDNtoI64(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoI64");
    }

    public static long convDNtoU64(long[] n, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoU64");
    }

    public static long convDNtoI128(long[] n, HighWord out, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoI128");
    }

    public static long convDNtoU128(long[] n, HighWord out, boolean check, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoU128");
    }

    public static long[] convDNtoIN(long[] n, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoIN");
    }

    public static long[] convDNtoUN(long[] n, RoundingMode direction) {
        throw new UnsupportedOperationException("convDNtoUN");
    }

    public static int convDNtoB8e4(long[] n) {
        throw new UnsupportedOperationException("convDNtoB8e4");
    }

    public static int convDNtoB8e5(long[] n) {
        throw new UnsupportedOperationException("convDNtoB8e5");
    }

    public static int convDNtoB16(long[] n) {
        throw new UnsupportedOperationException("convDNtoB16");
    }

    public static int convDNtoB16bf(long[] n) {
        throw new UnsupportedOperationException("convDNtoB16bf");
    }

    public static float convDNtoB32(long[] n) {
        throw new UnsupportedOperationException("convDNtoB32");
    }

    public static double convDNtoB64(long[] n) {
        throw new UnsupportedOperationException("convDNtoB64");
    }

    public static long convDNtoB128(long[] n, HighWord out) {
        throw new UnsupportedOperationException("convDNtoB128");
    }

    public static long[] convDNtoBN(long[] n) {
        throw new UnsupportedOperationException("convDNtoBN");
    }

    public static int convDNtoD32(long[] n) {
        throw new UnsupportedOperationException("convDNtoD32");
    }

    public static long convDNtoD64(long[] n) {
        throw new UnsupportedOperationException("convDNtoD64");
    }

    public static long convDNtoD128(long[] n, HighWord out) {
        throw new UnsupportedOperationException("convDNtoD128");
    }

    // ----- decimal interchange -------------------------------------------------------------------

    /**
     * Transcode raw Dec32 bits from binary integer decimal (BID) to densely packed decimal (DPD).
     * These interchange conversions preserve the sign, quantum and NaN payload, canonicalizing
     * redundant encodings and treating out-of-range BID coefficients and payloads as zero.
     */
    public static int convD32toDPD(int n) {
        if (Decimal32.isFinite(n)) {
            return Decimal32.packDPD(n < 0, Decimal32.significand(n), Decimal32.exponent(n));
        }

        int header = n & (Integer.MIN_VALUE | Decimal32.NaN_BITS);
        int payload = n & Decimal32.TRAILING_MASK;
        return Decimal32.isNaN(n) && payload < 1_000_000
                ? header | Decimal32.encode(payload) : header;
    }

    /**
     * Transcode raw Dec32 bits from DPD to BID.
     */
    public static int convDPDtoD32(int n) {
        if (Decimal32.isFinite(n)) {
            return Decimal32.pack(n < 0, Decimal32.dpdSignificand(n), Decimal32.dpdExponent(n));
        }

        int header = n & (Integer.MIN_VALUE | Decimal32.NaN_BITS);
        return Decimal32.isNaN(n) ? header | Decimal32.dpdSignificand(n & Decimal32.TRAILING_MASK)
                : header;
    }

    /**
     * Transcode raw Dec64 bits from BID to DPD, as in {@link #convD32toDPD}.
     */
    public static long convD64toDPD(long n) {
        if (Decimal64.isFinite(n)) {
            return Decimal64.packDPD(n < 0, Decimal64.significand(n), Decimal64.exponent(n));
        }

        long header = n & (Long.MIN_VALUE | Decimal64.NaN_BITS);
        long payload = n & Decimal64.TRAILING_MASK;
        return Decimal64.isNaN(n) && payload < 1_000_000_000_000_000L
                ? header | Decimal64.encode(payload) : header;
    }

    /**
     * Transcode raw Dec64 bits from DPD to BID.
     */
    public static long convDPDtoD64(long n) {
        if (Decimal64.isFinite(n)) {
            return Decimal64.pack(n < 0, Decimal64.dpdSignificand(n), Decimal64.dpdExponent(n));
        }

        long header = n & (Long.MIN_VALUE | Decimal64.NaN_BITS);
        return Decimal64.isNaN(n) ? header | Decimal64.dpdSignificand(n & Decimal64.TRAILING_MASK)
                : header;
    }

    /**
     * Transcode raw Dec128 bits from BID to DPD, as in {@link #convD32toDPD}.
     */
    public static long convD128toDPD(long lo, long hi, HighWord out) {
        if (Decimal128.finite(hi)) {
            return Decimal128.packDPD(out, hi < 0, Decimal128.upper(lo, hi), Decimal128.low(lo, hi),
                    Decimal128.getExponent(hi));
        }
        if (Decimal128.infinite(hi)) {
            return Decimal128.special(out, hi < 0, Decimal128.POS_INFINITY_HIGH);
        }

        lo = Decimal128.canonical(out, lo, hi);
        long payload = out.getHigh() & Decimal128.TRAILING_MASK;
        long bits = Decimal128.packDPD(out, hi < 0, Decimal128.upper(lo, payload),
                Decimal128.low(lo, payload), -Decimal128.BIAS);
        out.setHigh(out.getHigh() | Decimal128.NaN_HIGH);
        return bits;
    }

    /**
     * Transcode raw Dec128 bits from DPD to BID.
     */
    public static long convDPDtoD128(long lo, long hi, HighWord out) {
        if (Decimal128.finite(hi)) {
            return Decimal128.pack(out, hi < 0, Decimal128.dpdUpper(lo, hi), Decimal128.dpdLow(lo),
                    Decimal128.dpdExponent(hi));
        }
        if (Decimal128.infinite(hi)) {
            return Decimal128.special(out, hi < 0, Decimal128.POS_INFINITY_HIGH);
        }

        long payload = hi & Decimal128.TRAILING_MASK;
        long bits = Decimal128.pack(out, hi < 0, Decimal128.dpdUpper(lo, payload),
                Decimal128.dpdLow(lo), -Decimal128.BIAS);
        out.setHigh(out.getHigh() | Decimal128.NaN_HIGH);
        return bits;
    }

    /**
     * Transcode BID to DPD using whole words in DecimalN's most-significant-first order.
     * A single word is Dec64; use {@link #convD32toDPD} for a 32-bit value.
     */
    public static long[] convDNtoDPD(long[] n) {
        return DecimalN.transcode(n, true);
    }

    /**
     * Transcode DPD to BID using the same layout as {@link #convDNtoDPD}.
     */
    public static long[] convDPDtoDN(long[] n) {
        return DecimalN.transcode(n, false);
    }

    // ----- binary128 -----------------------------------------------------------------------------

    private static final int  QUAD_BIAS     = 16383;
    private static final long QUAD_IMPLICIT = 1L << 48;
    private static final long QUAD_INFINITY = 0x7FFF_0000_0000_0000L;

    public static int quadExponent(long hi) {
        return (int) (hi >>> 48) & 0x7FFF;
    }

    /**
     * A finite value's magnitude is its unsigned 113-bit significand times 2^scale.
     * Subnormals share the minimum normal scale but have no implicit leading bit.
     */
    public static int quadScale(long hi) {
        return Math.max(1, quadExponent(hi)) - QUAD_BIAS - 112;
    }

    public static long quadSignificand(long hi) {
        return (hi & (QUAD_IMPLICIT - 1)) | (quadExponent(hi) == 0 ? 0 : QUAD_IMPLICIT);
    }

    /**
     * Discard the low {@code drop} bits, returning the first discarded bit in the sign position.
     * Fold any nonzero bits below the returned word into its low bit (sticky).
     */
    static long binaryTail(long lo, long hi, int drop) {
        assert drop > 0;
        if (drop <= 64) {
            return lo << (64 - drop);
        }
        if (drop > 128) {
            return (lo | hi) == 0 ? 0 : 1;
        }
        return (hi << (128 - drop)) | (lo == 0 ? 0 : 1);
    }

    static long shiftedLow(long lo, long hi, int drop) {
        assert drop > 0;
        if (drop < 64) {
            return hi << (64 - drop) | lo >>> drop;
        }
        return drop < 128 ? hi >>> (drop - 64) : 0;
    }

    private static boolean roundEven(long n, long tail) {
        return tail < 0 && (tail != Long.MIN_VALUE || (n & 1) != 0);
    }

    /**
     * Round once, directly to the target precision, including subnormals. Adding the
     * explicit leading bit to the exponent handles carries at both ends of the range.
     */
    private static long narrowQuad(long lo, long hi, int exponentBits, int fractionBits) {
        int  bias     = (1 << (exponentBits - 1)) - 1;
        long sign     = 1L << (exponentBits + fractionBits);
        long overflow = exponentBits == 4 ? 0x7E : sign - (1L << fractionBits);
        long s        = hi < 0 ? sign : 0;
        int  exp      = quadExponent(hi) - QUAD_BIAS + bias;
        if (exp > 2 * bias + (exponentBits == 4 ? 1 : 0)) {
            return s | (Float128.nan(lo, hi) ? sign - 1 : overflow);
        }
        if (exp < -fractionBits) {
            return s;
        }

        int drop = 112 - fractionBits + Math.max(0, 1 - exp);
        hi = quadSignificand(hi);
        long m = shiftedLow(lo, hi, drop);
        if (roundEven(m, binaryTail(lo, hi, drop))) {
            ++m;
        }
        return s | Math.min(overflow, ((long) Math.max(0, exp - 1) << fractionBits) + m);
    }

    /**
     * Pack an unsigned two-word magnitude times 2^scale. A scaled quotient includes
     * guard and sticky bits, so it takes the same rounding path as a large integer.
     */
    public static long toQuad(HighWord out, boolean negative, long lo, long hi, int scale) {
        long sign = negative ? Long.MIN_VALUE : 0;
        if ((lo | hi) == 0) {
            out.setHigh(sign);
            return 0;
        }

        int bits = hi == 0 ? 64 - Long.numberOfLeadingZeros(lo)
                           : 128 - Long.numberOfLeadingZeros(hi);
        int exp = bits - 1 + scale + QUAD_BIAS;
        if (exp >= 0x7FFF) {
            out.setHigh(sign | QUAD_INFINITY);
            return 0;
        }
        if (exp < -112) {
            out.setHigh(sign);
            return 0;
        }

        int drop = bits - 113 + Math.max(0, 1 - exp);
        if (drop > 0) {
            long tail = binaryTail(lo, hi, drop);
            lo = shiftedLow(lo, hi, drop);
            hi = drop < 64 ? hi >>> drop : 0;
            if (roundEven(lo, tail) && ++lo == 0) {
                ++hi;
            }
        } else if (drop < 0) {
            hi = drop <= -64 ? lo << (-drop - 64) : hi << -drop | lo >>> (64 + drop);
            lo = drop <= -64 ? 0 : lo << -drop;
        }
        out.setHigh(sign | (((long) Math.max(0, exp - 1) << 48) + hi));
        return lo;
    }

    private static long wordsToQuad(HighWord out, long[] words, boolean negative) {
        return wordsToQuad(out, words, negative, 0);
    }

    static long wordsToQuad(HighWord out, long[] words, boolean negative, int scale) {
        int drop = Math.max(0, IntN.bits(words) - 128);
        long[] top = IntN.shift(words, -drop);
        long lo = top[0];
        if (drop > 0 && IntN.lowest(words) < drop) {
            lo |= 1;
        }
        return toQuad(out, negative, lo, top.length > 1 ? top[1] : 0, scale + drop);
    }

    private static boolean roundInteger(long n, long tail, boolean negative, RoundingMode direction) {
        if (tail == 0 || direction == null || direction == RoundingMode.DOWN) {
            return false;
        }
        if (direction == RoundingMode.CEILING) {
            return !negative;
        }
        if (direction == RoundingMode.FLOOR) {
            return negative;
        }
        return direction == RoundingMode.HALF_EVEN ? roundEven(n, tail) : tail < 0;
    }

    public static long binaryInteger(long lo, long hi, HighWord out, int width, boolean signed,
                              boolean checked, RoundingMode direction) {
        boolean negative = hi < 0;
        int exp = quadExponent(hi) - QUAD_BIAS;
        if (!Float128.finite(lo, hi) || !signed && negative || checked && exp >= width) {
            throw new ArithmeticException("Float128 out of integer range");
        }

        hi = quadSignificand(hi);
        int shift = exp - 112;
        if (shift < 0) {
            int drop = -shift;
            long tail = binaryTail(lo, hi, drop);
            lo = shiftedLow(lo, hi, drop);
            hi = drop < 64 ? hi >>> drop : 0;
            if (roundInteger(lo, tail, negative, direction) && ++lo == 0) {
                ++hi;
            }
        } else if (shift > 0) {
            hi = shift < 64 ? hi << shift | lo >>> (64 - shift)
                            : shift < 128 ? lo << (shift - 64) : 0;
            lo = shift < 64 ? lo << shift : 0;
        }
        negative &= (lo | hi) != 0;
        if (negative) {
            hi = ~hi + (lo == 0 ? 1 : 0);
            lo = -lo;
        }
        return integer(lo, hi, negative, out, width, signed, checked);
    }

    public static long[] binaryWords(long lo, long hi, boolean signed,
                                      RoundingMode direction) {
        int exp = quadExponent(hi) - QUAD_BIAS;
        // rounding just below 2^63 can require a leading zero word
        if (exp < 62) {
            return new long[] {binaryInteger(lo, hi, null, 64, signed, false, direction)};
        }
        if (!Float128.finite(lo, hi) || !signed && hi < 0) {
            throw new ArithmeticException("Float128 out of integer range");
        }
        long[] words = IntN.shift(new long[] {lo, quadSignificand(hi)}, exp - 112);
        if (exp < 112 && roundInteger(words[0], binaryTail(lo, hi, 112 - exp), hi < 0, direction)) {
            words = IntN.add(words, new long[] {1}, false);
        }
        return hi < 0 ? IntN.negate(words) : words;
    }

    /**
     * Convert (upper * 10^18 + lower) * 10^q. For a negative q, divide by 5^-q,
     * keeping at least 115 bits (113 plus guard and sticky) before rounding.
     */
    private static long decimalToQuad(HighWord out, boolean negative, boolean finite, boolean nan,
                                      long upper, long lower, int q) {
        long sign = negative ? Long.MIN_VALUE : 0;
        if (!finite) {
            out.setHigh(sign | QUAD_INFINITY | (nan ? QUAD_IMPLICIT >>> 1 : 0));
            return 0;
        }
        // 34 digits at q = -5000 fall below half the smallest binary128 subnormal
        if ((upper | lower) == 0 || q < -4999) {
            out.setHigh(sign);
            return 0;
        }
        if (q > 4932) {
            out.setHigh(sign | QUAD_INFINITY);
            return 0;
        }
        if (q > 0 && q < POW10.length && upper == 0) {
            long scale = POW10[q];
            return toQuad(out, negative, lower * scale, Math.multiplyHigh(lower, scale), 0);
        }
        if (q > 0) {
            return wordsToQuad(out, decimalWords(upper, lower, q, false, true, null), negative);
        }
        long lo = upper * LIMB + lower;
        long hi = Math.unsignedMultiplyHigh(upper, LIMB)
                + (Long.compareUnsigned(lo, lower) < 0 ? 1 : 0);
        if (q == 0) {
            return toQuad(out, negative, lo, hi, 0);
        }

        long[] m = {lo, hi};
        long[] divisor = -q < POW5.length ? new long[] {POW5[-q]} : IntN.pow(new long[] {5}, -q);
        return ratioToQuad(out, negative, m, divisor, q);
    }

    /**
     * Keep at least two extra bits, folding a nonzero division remainder into the low bit.
     */
    static long ratioToQuad(HighWord out, boolean negative, long[] m, long[] divisor, int scale) {
        int shift = 115 + IntN.bits(divisor) - IntN.bits(m);
        long[][] qr = IntN.divide(IntN.shift(m, Math.max(0, shift)),
                IntN.shift(divisor, Math.max(0, -shift)));
        long lo = qr[0][0] | (IntN.zero(qr[1]) ? 0 : 1);
        return toQuad(out, negative, lo, qr[0][1], scale - shift);
    }

    /**
     * Cancel factors of two before converting m * 2^-k to m * 5^k * 10^-k.
     * Pass the exact coefficient and its decimal exponent to the integer digit reducer.
     */
    private static long quadToDecimal(long lo, long hi, HighWord out, int bits) {
        int field = quadExponent(hi);
        boolean negative = hi < 0;
        if (field == 0x7FFF || ((hi & Long.MAX_VALUE) | lo) == 0) {
            return specialDecimal(out, bits, negative, field == 0, Float128.nan(lo, hi));
        }
        int exp = quadScale(hi);
        hi = quadSignificand(hi);
        if (exp < 0) {
            int zeros = lo == 0 ? 64 + Long.numberOfTrailingZeros(hi)
                                : Long.numberOfTrailingZeros(lo);
            int drop = Math.min(zeros, -exp);
            if (drop > 0) {
                lo = shiftedLow(lo, hi, drop);
                hi = drop < 64 ? hi >>> drop : 0;
                exp += drop;
            }
        }
        if (exp == 0) {
            return fromInteger(out, bits, negative, hi, lo);
        }
        if (hi == 0 && lo > 0 && exp >= -1074 && exp <= 971 && lo < (1L << 53)) {
            return fromBinary(out, bits, negative, lo, exp);
        }
        long[] m = {lo, hi};
        long[] work = exp < 0 ? IntN.multiply(m, IntN.pow(new long[] {5}, -exp))
                              : IntN.shift(m, exp);
        return decimalDigits(out, bits, negative, work, Math.min(0, exp));
    }

    /**
     * Avoid double rounding when narrowing a double through float to a smaller format.
     * An inexact intermediate must lie on the correct side of every target midpoint.
     */
    private static float roundToOdd(double n) {
        float f = (float) n;
        if (n == f || !Float.isFinite(f) || (Float.floatToRawIntBits(f) & 1) != 0) {
            return f;
        }
        return n < f ? Math.nextDown(f) : Math.nextUp(f);
    }

    private static long narrowDecimal(long lo, long hi, boolean small) {
        if (!Decimal128.finite(hi)) {
            if (small) {
                int sign = hi < 0 ? Integer.MIN_VALUE : 0;
                return sign | (Decimal128.nan(hi)
                        ? Decimal32.NaN_BITS | (int) (Decimal128.payloadLow(lo, hi) % 1_000_000)
                        : Decimal32.POS_INFINITY_BITS);
            }
            long sign = hi & Long.MIN_VALUE;
            return sign | (Decimal128.nan(hi)
                    ? Decimal64.NaN_BITS | Decimal128.payloadLow(lo, hi) % POW10[15]
                    : Decimal64.POS_INFINITY_BITS);
        }

        int  q     = Decimal128.getExponent(hi);
        long upper = Decimal128.upper(lo, hi);
        long c     = Decimal128.low(lo, hi);
        if (upper != 0) {
            // keep 18 digits so even decimal64 discards at least two; the low digit
            // carries the sticky bit without disturbing the rounding digit
            int  drop  = Decimal128.digits(upper);
            long scale = POW10[drop];
            long tail  = c % scale;
            c = upper * POW10[18 - drop] + c / scale;
            if (tail != 0) {
                c |= 1;
            }
            q += drop;
        }
        return small ? Decimal32.of(hi < 0, c, q) : Decimal64.of(hi < 0, c, q);
    }

    // ----- decimal to integer --------------------------------------------------------------------

    public static long decimalInteger(int n, HighWord out, int width, boolean signed,
                               boolean checked, RoundingMode direction) {
        if (!Decimal32.isFinite(n) || !signed && n < 0) {
            throw invalidInteger(Decimal32.toString(n), signed, width);
        }
        try {
            return decimalInteger(out, 0, Decimal32.significand(n), Decimal32.exponent(n),
                    n < 0, width, signed, checked, direction);
        } catch (ArithmeticException e) {
            throw invalidInteger(Decimal32.toString(n), signed, width);
        }
    }

    public static long[] decimalWords(int n, boolean signed, RoundingMode direction) {
        if (!Decimal32.isFinite(n) || !signed && n < 0) {
            throw invalidInteger(Decimal32.toString(n), signed, 0);
        }
        return decimalWords(0, Decimal32.significand(n), Decimal32.exponent(n),
                n < 0, signed, direction);
    }

    public static long decimalInteger(long n, HighWord out, int width, boolean signed,
                               boolean checked, RoundingMode direction) {
        if (!Decimal64.isFinite(n) || !signed && n < 0) {
            throw invalidInteger(Decimal64.toString(n), signed, width);
        }
        try {
            return decimalInteger(out, 0, Decimal64.significand(n), Decimal64.exponent(n),
                    n < 0, width, signed, checked, direction);
        } catch (ArithmeticException e) {
            throw invalidInteger(Decimal64.toString(n), signed, width);
        }
    }

    public static long[] decimalWords(long n, boolean signed, RoundingMode direction) {
        if (!Decimal64.isFinite(n) || !signed && n < 0) {
            throw invalidInteger(Decimal64.toString(n), signed, 0);
        }
        return decimalWords(0, Decimal64.significand(n), Decimal64.exponent(n),
                n < 0, signed, direction);
    }

    public static long decimalInteger(long lo, long hi, HighWord out, int width, boolean signed,
                               boolean checked, RoundingMode direction) {
        if (!Decimal128.finite(hi) || !signed && hi < 0) {
            throw invalidInteger(Decimal128.toString(lo, hi), signed, width);
        }
        try {
            return decimalInteger(out, Decimal128.upper(lo, hi), Decimal128.low(lo, hi),
                    Decimal128.getExponent(hi), hi < 0, width, signed, checked, direction);
        } catch (ArithmeticException e) {
            throw invalidInteger(Decimal128.toString(lo, hi), signed, width);
        }
    }

    public static long[] decimalWords(long lo, long hi, boolean signed, RoundingMode direction) {
        if (!Decimal128.finite(hi) || !signed && hi < 0) {
            throw invalidInteger(Decimal128.toString(lo, hi), signed, 0);
        }
        return decimalWords(Decimal128.upper(lo, hi), Decimal128.low(lo, hi),
                Decimal128.getExponent(hi), hi < 0, signed, direction);
    }

    private static long decimalInteger(HighWord out, long upper, long lower, int q, boolean negative,
                                       int width, boolean signed, boolean checked, RoundingMode direction) {
        if (q < 0) {
            lower = integerLow(upper, lower, -q, negative, direction);
            upper /= POW10[Math.min(-q, 18)];
            q = 0;
        }
        return scaledInteger(out, upper, lower, q, negative, width, signed, checked);
    }

    public static long integralDecimal(long c, int q, boolean negative, int width,
                                boolean signed, boolean checked) {
        if (width < 1 || width > 64) {
            throw new IllegalArgumentException("Invalid integer width " + width);
        }
        if (checked && !signed && negative && c != 0) {
            throw new ArithmeticException("Integer out of range");
        }
        return scaledInteger(null, 0, c, q, negative, width, signed, checked);
    }

    /**
     * Scale an integral decimal coefficient by 10^q, retaining the requested low bits.
     * The unscaled coefficient fits in 113 bits, so only scaling can overflow 128 bits.
     */
    private static long scaledInteger(HighWord out, long upper, long lower, int q, boolean negative,
                               int width, boolean signed, boolean checked) {
        assert q >= 0;
        if (upper == 0 && lower == 0 || !checked && q >= width) {
            if (width == 128) {
                out.setHigh(0);
            }
            return 0;
        }

        long lo = upper * LIMB + lower;
        long hi = width == 128 || checked ? Decimal128.binaryHigh(upper, lower, lo) : 0;
        while (q > 0) {
            long scale = POW10[Math.min(q, 18)];
            if (width == 128 || checked) {
                long carry = Math.unsignedMultiplyHigh(lo, scale);
                long high  = hi * scale + carry;
                if (checked && (Math.unsignedMultiplyHigh(hi, scale) != 0
                        || Long.compareUnsigned(high, carry) < 0)) {
                    throw new ArithmeticException("Integer out of range");
                }
                hi = high;
            }
            lo *= scale;
            q -= 18;
        }

        if (width == 128) {
            if (checked && signed && hi < 0 && !(negative && hi == Long.MIN_VALUE && lo == 0)) {
                throw new ArithmeticException("Integer out of range");
            }
            out.setHigh(negative ? ~hi + (lo == 0 ? 1 : 0) : hi);
            return negative ? -lo : lo;
        }
        if (checked) {
            long max = signed ? (1L << (width - 1)) - (negative ? 0 : 1) : -1L >>> (64 - width);
            if (hi != 0 || Long.compareUnsigned(lo, max) > 0) {
                throw new ArithmeticException("Integer out of range");
            }
        }
        long bits = (negative ? -lo : lo) << (64 - width);
        return signed ? bits >> (64 - width) : bits >>> (64 - width);
    }

    // ----- decimal and binary interchange --------------------------------------------------------

    private static final long[]     POW5  = new long[28];
    private static final double[]   BINARY_POW10 = new double[Decimal32.BIAS + 1];
    static {
        POW5[0] = 1;
        for (int i = 1; i < POW5.length; ++i) {
            POW5[i] = POW5[i - 1] * 5;
        }
        BINARY_POW10[0] = 1;
        for (int i = 1; i < BINARY_POW10.length; ++i) {
            BINARY_POW10[i] = BINARY_POW10[i - 1] * 10;
        }
    }

    private static long fromCoefficient(HighWord out, int width, boolean negative, long c, int q) {
        return switch (width) {
            case 32 -> Decimal32.finish(negative, c, q, false);
            case 64 -> Decimal64.finish(negative, c, q, false);
            default -> Decimal128.pack(out, negative, c / LIMB, c % LIMB, q);
        };
    }

    private static long specialDecimal(HighWord out, int width, boolean negative, boolean zero,
                                       boolean nan) {
        if (width == 32) {
            int x = zero ? Decimal32.ZERO_BITS : nan ? Decimal32.NaN_BITS : Decimal32.POS_INFINITY_BITS;
            return negative ? Decimal32.neg(x) : x;
        }
        if (width == 64) {
            long x = zero ? Decimal64.ZERO_BITS : nan ? Decimal64.NaN_BITS : Decimal64.POS_INFINITY_BITS;
            return negative ? Decimal64.neg(x) : x;
        }
        return zero ? Decimal128.pack(out, negative, 0, 0, 0)
                : Decimal128.special(out, negative,
                        nan ? Decimal128.NaN_HIGH : Decimal128.POS_INFINITY_HIGH);
    }

    private static long toDecimal(HighWord out, int width, int exponentBits, int fractionBits,
                                  long bits) {
        int bias = (1 << (exponentBits - 1)) - 1;
        long sign = 1L << (exponentBits + fractionBits);
        long implicit = 1L << fractionBits;
        long overflow = exponentBits == 4 ? 0x7E : sign - implicit;
        boolean negative = (bits & sign) != 0;
        long    mag      = bits & (sign - 1);
        if (mag == 0 || mag > overflow || mag == overflow && bias != 7) {
            return specialDecimal(out, width, negative, mag == 0, mag > overflow);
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
            return fromCoefficient(out, width, negative, m << e, 0);
        }
        if (e < 0 && -e < POW5.length && m <= Long.MAX_VALUE / POW5[-e]) {
            return fromCoefficient(out, width, negative, m * POW5[-e], e);
        }

        // every remaining exact coefficient has more than seven digits, so decimal32 can
        // use its full precision without adding trailing zeros to short exact results
        if (width == 32 && (fractionBits == 52 || fractionBits == 23)) {
            double x = fractionBits == 52
                    ? Double.longBitsToDouble(mag)
                    : Float.intBitsToFloat((int) mag);
            if (x < 1e-102) {
                return Decimal32.finish(negative, 0, -Decimal32.BIAS, false);
            }
            if (x >= 1e97) {
                return negative ? Decimal32.neg(Decimal32.POS_INFINITY_BITS) : Decimal32.POS_INFINITY_BITS;
            }

            // floor(log10(2^k)) is exactly (k * 1233 >> 12) for -339 <= k <= 322;
            // x may cross one more power of ten within that binary exponent
            int q = Math.max(-Decimal32.BIAS, (Math.getExponent(x) * 1233 >> 12) - 6);
            double scaled = q < 0 ? x * BINARY_POW10[-q] : x / BINARY_POW10[q];
            if (scaled >= 10_000_000) {
                scaled /= 10;
                ++q;
            }

            // at most 101 multiplications building BINARY_POW10 and two scaling operations, each
            // with relative error <= 2^-53, give absolute error < 2e-7 below 10^7;
            // fall back to exact arithmetic if a midpoint could change the rounding
            double rounded = Math.rint(scaled);
            if (Math.abs(scaled - rounded) < 0.5 - 1e-6) {
                return Decimal32.finish(negative, (long) rounded, q, false);
            }
        }

        return fromBinary(out, width, negative, m, e);
    }

    private static long toBinary(int exponentBits, int fractionBits, int n) {
        boolean finite = Decimal32.isFinite(n);
        return binaryBits(exponentBits, fractionBits, n < 0, finite, Decimal32.isNaN(n),
                0, finite ? Decimal32.significand(n) : 0, finite ? Decimal32.exponent(n) : 0);
    }

    private static long toBinary(int exponentBits, int fractionBits, long n) {
        boolean finite = Decimal64.isFinite(n);
        return binaryBits(exponentBits, fractionBits, n < 0, finite, Decimal64.isNaN(n),
                0, finite ? Decimal64.significand(n) : 0, finite ? Decimal64.exponent(n) : 0);
    }

    private static long toBinary(int exponentBits, int fractionBits, long lo, long hi) {
        boolean finite = Decimal128.finite(hi);
        return binaryBits(exponentBits, fractionBits, hi < 0, finite, Decimal128.nan(hi),
                Decimal128.upper(lo, hi), Decimal128.low(lo, hi),
                finite ? Decimal128.getExponent(hi) : 0);
    }

    private static long binaryBits(int exponentBits, int fractionBits, boolean negative,
                                   boolean finite, boolean nan, long upper, long lower, int q) {
        int  bias = (1 << (exponentBits - 1)) - 1;
        long sign = 1L << (exponentBits + fractionBits);
        // E4M3FN saturates at 448 and reserves only the last encoding for NaN
        long overflow = exponentBits == 4 ? 0x7E : sign - (1L << fractionBits);
        long s = negative ? sign : 0;
        if (!finite) {
            return s | (nan ? sign - 1 : overflow);
        }

        // even a full 34-digit coefficient cannot reach half the smallest double below
        // this range; avoid constructing large powers of five for extreme exponents
        if (upper == 0 && lower == 0 || q < -357) {
            return s;
        }
        if (q > 308) {
            return s | overflow;
        }

        if (upper == 0 && fractionBits == 23 && lower <= 1L << 24 && Math.abs(q) <= 10) {
            float scale = (float) BINARY_POW10[Math.abs(q)];
            return s | Float.floatToRawIntBits(q < 0 ? lower / scale : lower * scale);
        }
        if (upper == 0 && lower < 10_000_000 && fractionBits != 52 && Math.abs(q) <= 15) {
            return s | encodeSmallBinary(lower, q, bias, fractionBits, overflow);
        }
        if (fractionBits == 52 && upper == 0 && Math.abs(q) <= 22) {
            double scale = BINARY_POW10[Math.abs(q)];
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
            double scale = BINARY_POW10[Math.abs(q)];
            double c = (double) upper * LIMB + lower;
            double value = q < 0 ? c / scale : c * scale;
            long tail = Double.doubleToRawLongBits(value) & ((1L << 29) - 1);
            if (Math.abs(tail - (1L << 28)) > 8) {
                return s | Float.floatToRawIntBits((float) value);
            }
        }
        return s | toBinary(upper, lower, q, bias, fractionBits, overflow);
    }

    private static long encodeSmallBinary(long c, int q, int bias, int fractionBits, long overflow) {
        long n = q > 0 ? c * POW5[q] : c;
        long d = q < 0 ? POW5[-q] : 1;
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

    // ----- integer conversions -------------------------------------------------------------------

    private static long integer(long n, HighWord out, int width, boolean signed, boolean check) {
        return integer(n, n >> 63, n < 0, out, width, signed, check);
    }

    /**
     * A checked narrowing must reconstruct the original value by sign- or zero-extending
     * the result. Compare the sign too: signed and unsigned 128-bit values can have
     * identical words but different mathematical values.
     */
    private static long integer(long lo, long hi, boolean negative, HighWord out, int width,
                                boolean signed, boolean check) {
        if (width == 128) {
            if (check && negative != (signed && hi < 0)) {
                throw new ArithmeticException("Integer out of range");
            }
            out.setHigh(hi);
            return lo;
        }
        int  shift = 64 - width;
        long value = signed ? lo << shift >> shift : lo << shift >>> shift;
        if (check && (lo != value || hi != (negative ? -1L : 0L)
                || negative != (signed && value < 0))) {
            throw new ArithmeticException("Integer out of range");
        }
        return value;
    }

    public static long integer(long[] words, boolean sourceSigned, HighWord out, int width,
                                boolean signed, boolean check) {
        boolean negative = sourceSigned && words[words.length - 1] < 0;
        long    extend   = negative ? -1L : 0L;
        if (check) {
            for (int i = 2; i < words.length; ++i) {
                if (words[i] != extend) {
                    throw new ArithmeticException("Integer out of range");
                }
            }
        }
        return integer(words[0], words.length == 1 ? extend : words[1], negative,
                out, width, signed, check);
    }

    private static long[] unsigned(long[] words) {
        if (words[words.length - 1] < 0) {
            throw new ArithmeticException("Negative value for UIntN");
        }
        return words;
    }

    public static long[] signed(long[] words) {
        return words[words.length - 1] < 0 ? Arrays.copyOf(words, words.length + 1) : words;
    }

    public static long[] binaryWords(double n, boolean signed, RoundingMode direction) {
        if (!Double.isFinite(n) || !signed && Double.doubleToRawLongBits(n) < 0) {
            throw invalidInteger(Double.toString(n), signed, 0);
        }
        if (direction != null) {
            n = roundBinary(n, direction);
        }
        if (Math.abs(n) < 0x1p63) {
            return new long[] {(long) n};
        }
        int shift = Math.getExponent(n) - 52;
        long m = (long) Math.scalb(n, -shift);
        int word = shift >>> 6;
        long[] result = new long[(Math.getExponent(n) + (signed ? 65 : 64)) >>> 6];
        result[word] = m << shift;
        if (word + 1 < result.length) {
            result[word + 1] = (shift & 63) == 0 ? m >> 63 : m >> -shift;
        }
        return result;
    }

    /**
     * Convert a decimal coefficient in two base-10^18 limbs directly to little-endian
     * two's-complement words. Round fractional digits before expanding positive powers.
     */
    private static long[] decimalWords(long upper, long lower, int q, boolean negative,
                                       boolean signed, RoundingMode direction) {
        if (q < 0) {
            lower = integerLow(upper, lower, -q, negative, direction);
            upper /= POW10[Math.min(-q, 18)];
            q = 0;
        }
        if ((upper | lower) == 0) {
            return new long[] {0};
        }
        long lo = upper * LIMB + lower;
        long hi = Math.unsignedMultiplyHigh(upper, LIMB) +
                (Long.compareUnsigned(lo, lower) < 0 ? 1 : 0);
        int bits = (hi == 0 ? 64 - Long.numberOfLeadingZeros(lo)
                            : 128 - Long.numberOfLeadingZeros(hi)) + (signed ? 1 : 0);
        // 3322/1000 is an upper bound on log2(10)
        long[] words = new long[(bits + (3322 * q + 999) / 1000 + 63) >>> 6];
        words[0] = lo;
        int size = 1;
        if (hi != 0) {
            words[size++] = hi;
        }
        for (; q > 0; q -= 18) {
            long scale = POW10[Math.min(q, 18)];
            long carry = 0;
            for (int i = 0; i < size; ++i) {
                long word = words[i];
                long next = word * scale + carry;
                carry = Math.unsignedMultiplyHigh(word, scale)
                        + (Long.compareUnsigned(next, carry) < 0 ? 1 : 0);
                words[i] = next;
            }
            if (carry != 0) {
                words[size++] = carry;
            }
        }
        if (negative) {
            negate(words);
        }
        return words;
    }

    private static void negate(long[] words) {
        long carry = 1;
        for (int i = 0; i < words.length; ++i) {
            words[i] = ~words[i] + carry;
            if (words[i] != 0) {
                carry = 0;
            }
        }
    }

    private static final long LIMB = 1_000_000_000_000_000_000L;
    private static final long[] POW10 = new long[19];
    static {
        POW10[0] = 1;
        for (int i = 1; i < POW10.length; ++i) {
            POW10[i] = POW10[i - 1] * 10;
        }
    }

    /**
     * Remove fractional digits and return the rounded low limb. A carry into the next limb
     * is represented by a low limb equal to LIMB. The caller combines the limbs by addition.
     */
    static long integerLow(long upper, long lower, int drop, boolean negative,
            RoundingMode direction) {
        return Decimal128.integerLow(upper, lower, drop, negative,
                direction == null ? RoundingMode.DOWN : direction);
    }

    public static long binaryInteger(double n, HighWord out, int width, boolean signed, boolean checked,
                                     RoundingMode direction) {
        if (!Double.isFinite(n) || !signed && Double.doubleToRawLongBits(n) < 0) {
            throw invalidInteger(Double.toString(n), signed, width);
        }
        double value = direction == null ? n < 0 ? Math.ceil(n) : Math.floor(n)
                                         : roundBinary(n, direction);
        if (checked) {
            double limit = Math.scalb(1.0, signed ? width - 1 : width);
            if (value < -limit || value >= limit) {
                throw invalidInteger(Double.toString(n), signed, width);
            }
        }

        long lo;
        if (Math.abs(value) < 0x1p63) {
            lo = (long) value;
            if (width == 128) {
                out.setHigh(lo >> 63);
                return lo;
            }
        } else {
            // a Java cast saturates; Ecstasy retains the low bits of the exact integer
            int shift = Math.getExponent(value) - 52;
            long m = (long) Math.scalb(value, -shift);
            lo = shift >= 64 ? 0 : m << shift;
            if (width == 128) {
                out.setHigh(shift < 64 ? m >> (64 - shift) : shift < 128 ? m << (shift - 64) : 0);
                return lo;
            }
        }
        int drop = 64 - width;
        return signed ? lo << drop >> drop : lo << drop >>> drop;
    }

    /**
     * Convert an integer, low word first, to the requested decimal width.
     *
     * @param signed  true for a signed source, false for unsigned
     * @param bits    the decimal target width (32, 64 or 128)
     */
    public static long integerToDecimal(HighWord out, long lo, long hi, boolean signed, int bits) {
        if (hi == 0) {
            return switch (bits) {
                case 32 -> convU64toD32(lo);
                case 64 -> convU64toD64(lo);
                default -> convU64toD128(lo, out);
            };
        }
        boolean negative = signed && hi < 0;
        if (negative) {
            if (hi == -1 && lo < 0) {
                return switch (bits) {
                    case 32 -> convI64toD32(lo);
                    case 64 -> convI64toD64(lo);
                    default -> convI64toD128(lo, out);
                };
            }
            hi = ~hi + (lo == 0 ? 1 : 0);
            lo = -lo;
        }
        return fromInteger(out, bits, negative, hi, lo);
    }

    public static double integerToBinary(long lo, long hi, boolean negative, boolean single) {
        if (hi == 0 && lo >= 0 || negative && hi == -1 && lo < 0) {
            return single ? (float) lo : (double) lo;
        }
        if (negative) {
            hi = ~hi + (lo == 0 ? 1 : 0);
            lo = -lo;
        }

        // retain 62 bits, folding any discarded bits into the low bit so that the
        // primitive cast rounds once at the requested precision
        int shift = 66 - Long.numberOfLeadingZeros(hi);
        long head = shift >= 64 ? hi >>> (shift - 64) : hi << (64 - shift) | lo >>> shift;
        long tail = shift > 64 ? hi << (128 - shift) | lo : lo << (64 - shift);
        if (tail != 0) {
            head |= 1;
        }
        double value = Math.scalb(single ? (float) head : (double) head, shift);
        return negative ? -value : value;
    }

    /**
     * Divide a magnitude into base-10^9 groups using 32-bit partial dividends. Only
     * the leading five groups and a sticky bit are needed for decimal rounding.
     */
    private static long wordsToDecimal(long[] words, boolean signed, HighWord out, int bits) {
        int n = words.length;
        boolean negative = signed && words[n - 1] < 0;
        if (n <= 2) {
            return integerToDecimal(out, words[0], n == 2 ? words[1] : negative ? -1 : 0,
                    signed, bits);
        }
        // more than 20,480 significant bits exceed even the decimal128 exponent range
        while (n > 1 && words[n - 1] == (negative ? -1 : 0)) {
            --n;
        }
        if (n > 321) {
            return finish(out, bits, negative, 0, 0, 1, 6200, false);
        }
        long[] work = Arrays.copyOf(words, n + 1);
        if (negative) {
            work[n] = -1;
            negate(work);
        }
        return decimalDigits(out, bits, negative, work, 0);
    }

    public static long decimalDigits(HighWord out, int bits, boolean negative, long[] work, int exp) {
        int n = work.length - 1;
        long a = 0, b = 0, c = 0, d = 0, e = 0;
        boolean sticky = false;
        // the first five groups occupy the coefficient, not the exponent
        int q = -45;
        do {
            long rem = 0;
            for (int i = n; i >= 0; --i) {
                long x = work[i];
                long t = (rem << 32) + (x >>> 32);
                long h = t / BASE;
                t = (t % BASE << 32) + (x & 0xFFFF_FFFFL);
                work[i] = h << 32 | t / BASE;
                rem = t % BASE;
            }
            sticky |= e != 0;
            e = d;
            d = c;
            c = b;
            b = a;
            a = rem;
            q += 9;
            while (n >= 0 && work[n] == 0) {
                --n;
            }
        } while (n >= 0 || q < 0);
        return finish(out, bits, negative, a, b * BASE + c, d * BASE + e, exp + q, sticky);
    }

    private static int wordsToBFloat(long[] words, boolean signed) {
        int n = words.length;
        boolean negative = signed && words[n - 1] < 0;
        long extend = negative ? -1 : 0;
        for (int i = 2; i < n; ++i) {
            if (words[i] != extend) {
                return (short) (negative ? 0xFF80 : 0x7F80);
            }
        }
        return integerToBFloat(words[0], n > 1 ? words[1] : extend, negative);
    }

    /**
     * Keep eight significant bits plus the exact rounding information. Passing a large
     * integer through float or double could round it onto a bfloat16 midpoint.
     */
    private static int integerToBFloat(long lo, long hi, boolean negative) {
        if (negative) {
            hi = ~hi + (lo == 0 ? 1 : 0);
            lo = -lo;
        }
        if ((hi | lo) == 0) {
            return negative ? (short) 0xFF80 : 0;
        }
        int  shift = Long.numberOfLeadingZeros(hi == 0 ? lo : hi);
        int  exp   = (hi == 0 ? 63 : 127) - shift;
        long top   = hi == 0 ? lo << shift : hi << shift;
        if (hi != 0) {
            if (shift != 0) {
                top |= lo >>> -shift;
            }
            if ((lo << shift) != 0) {
                top |= 1;
            }
        }
        int sig = (int) (top >>> 56);
        long tail = top << 8;
        if (tail < 0 && (tail != Long.MIN_VALUE || (sig & 1) != 0)) {
            ++sig;
        }
        return (short) ((negative ? 0x8000 : 0) | ((exp + 126) << 7) + sig);
    }

    private static double wordsToBinary(long[] words, boolean signed, boolean single) {
        int n = words.length;
        boolean negative = signed && words[n - 1] < 0;
        if (n <= 2) {
            return integerToBinary(words[0], n == 2 ? words[1] : negative ? -1 : 0, negative, single);
        }
        if (negative) {
            words = words.clone();
            negate(words);
        }
        while (n > 1 && words[n - 1] == 0) {
            --n;
        }
        if (n > (single ? 2 : 16)) {
            return negative ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        long hi = n == 1 ? 0 : words[n - 1];
        long lo = words[Math.max(0, n - 2)];
        for (int i = 0; i < n - 2; ++i) {
            if (words[i] != 0) {
                lo |= 1;
                break;
            }
        }
        double x = integerToBinary(lo, hi, false, single);
        return Math.scalb(negative ? -x : x, 64 * Math.max(0, n - 2));
    }

    // ----- exact decimal coefficients ------------------------------------------------------------

    private static final long BASE = 1_000_000_000L;

    /**
     * Convert an unsigned magnitude from four 32-bit words to five groups of nine digits.
     */
    private static long fromInteger(HighWord out, int bits, boolean negative, long hi, long lo) {
        long a = 0, b = 0, c = 0, d = 0, e = 0;
        for (int shift = 96; shift >= 0; shift -= 32) {
            long word = shift >= 64 ? hi >>> (shift - 64) : lo >>> shift;
            long t = (e << 32) + (word & 0xFFFF_FFFFL);
            e = t % BASE;
            t = (d << 32) + t / BASE;
            d = t % BASE;
            t = (c << 32) + t / BASE;
            c = t % BASE;
            t = (b << 32) + t / BASE;
            b = t % BASE;
            a = t / BASE;
        }
        return finish(out, bits, negative, a, b * BASE + c, d * BASE + e, 0, false);
    }

    /**
     * Convert m * 2^exp, rounding only once at the destination precision.
     */
    private static long fromBinary(HighWord out, int bits, boolean negative, long m, int exp) {
        return binaryProduct(m, exp, out, bits, negative, 0, 0, 0);
    }

    /**
     * Convert a nonzero magnitude to a binary encoding. Use the hardware estimate to
     * locate the nearest rounding boundary, then compare against the exact midpoint.
     */
    private static long toBinary(long upper, long lower, int q, int bias, int fractionBits, long overflow) {
        if (q < -357) {
            return 0;
        }
        if (q > 308) {
            return overflow;
        }
        double c = upper * 1e18 + lower;
        double x = q < -308 ? c * Math.pow(10, q + 308) / 1e308 : c * Math.pow(10, q);
        int e = Math.max(1 - bias, Math.getExponent(x));
        if (e > (bias == 7 ? 8 : bias)) {
            if (fractionBits != 52) {
                return overflow;
            }
            // the estimate may have overflowed just below the last midpoint
            e = bias;
            x = Double.MAX_VALUE;
        }
        double scaled = Math.scalb(x, fractionBits - e);
        long base = (long) (e + bias - 1) << fractionBits;
        long k = Math.min(overflow - 1, base + (long) scaled);

        // for narrower formats the estimate has at least 29 spare bits; only a
        // midpoint within the rounding error of constructing and scaling x needs checking
        if (fractionBits < 52 && Math.abs(scaled - (long) scaled - 0.5) > 8 * Math.ulp(scaled)) {
            return Math.min(overflow, base + (long) Math.rint(scaled));
        }

        int step = 0;
        while (k >= 0 && k < overflow) {
            // the midpoint above k is (2m + 1) * 2^(exp - 1), even at a binade boundary
            long implicit = 1L << fractionBits;
            int field = (int) (k >>> fractionBits);
            long m = (k & (implicit - 1)) | (field == 0 ? 0 : implicit);
            int exp = Math.max(1, field) - bias - fractionBits;
            int cmp = (int) binaryProduct(2 * m + 1, exp - 1, null, 0, false, upper, lower, q);
            if (cmp == 0) {
                return k + (k & 1);
            }
            if (step != 0 && step != cmp) {
                return cmp < 0 ? k : k + 1;
            }
            step = cmp;
            k += step;
        }
        return k < 0 ? 0 : overflow;
    }

    /**
     * For a negative exponent, use m * 5^-exp * 10^exp. Retain at least 37 digits
     * and a sticky bit. A width of zero compares the supplied decimal with this
     * exact binary midpoint instead of rounding the product to a decimal format.
     */
    private static long binaryProduct(long m, int exp, HighWord out, int bits, boolean negative,
                                      long upper, long lower, int exponent) {
        // absorb up to two factors of five or six factors of two into the significand
        int[] power;
        if (exp < 0) {
            power = FIVES[-exp / 3];
            m *= switch (-exp % 3) {
                case 1 -> 5;
                case 2 -> 25;
                default -> 1;
            };
        } else {
            power = TWOS[exp / 7];
            m <<= exp % 7;
        }
        long hi = m / BASE;
        long lo = m % BASE;
        long a = 0, b = 0, c = 0, d = 0, e = 0;
        long carry = 0;
        long discarded = 0;
        int count = 0;
        while (count < power.length || carry != 0) {
            long digit = count < power.length ? power[count] : 0;
            long product = digit * lo + carry;
            carry = digit * hi + product / BASE;
            discarded |= e;
            e = d;
            d = c;
            c = b;
            b = a;
            a = product % BASE;
            ++count;
        }
        int q = Math.min(0, exp) + 9 * Math.max(0, count - 5);
        // align a short product at the low end
        while (count++ < 5) {
            e = d;
            d = c;
            c = b;
            b = a;
            a = 0;
        }
        hi = b * BASE + c;
        lo = d * BASE + e;
        if (bits == 0) {
            // 36 digits suffice to distinguish a midpoint from any 34-digit input;
            // discarded nonzero digits break an apparent tie in favor of the midpoint
            while (a != 0) {
                discarded |= lo % 10;
                lo = hi % 10 * 100_000_000_000_000_000L + lo / 10;
                hi = a % 10 * 100_000_000_000_000_000L + hi / 10;
                a /= 10;
                ++q;
            }
            int order = Decimal128.compareMagnitude(upper, lower, exponent, hi, lo, q);
            return order == 0 && discarded != 0 ? -1 : order;
        }
        return finish(out, bits, negative, a, hi, lo, q, discarded != 0);
    }

    /**
     * Keep 18 digits for decimal32/64 or 36 for decimal128, including guard digits.
     */
    private static long finish(HighWord out, int bits, boolean negative, long top, long hi, long lo,
                               int q, boolean sticky) {
        if (bits != 128 && top != 0) {
            sticky |= lo != 0;
            lo = hi;
            hi = top;
            top = 0;
            q += 18;
        }
        while (bits == 128 ? top != 0 : hi != 0) {
            sticky |= lo % 10 != 0;
            lo = hi % 10 * 100_000_000_000_000_000L + lo / 10;
            hi = top % 10 * 100_000_000_000_000_000L + hi / 10;
            top /= 10;
            ++q;
        }
        return switch (bits) {
            case 32 -> Decimal32.finish(negative, lo, q, sticky);
            case 64 -> Decimal64.finish(negative, lo, q, sticky);
            default -> Decimal128.reduce(out, negative, hi, lo, q, sticky);
        };
    }

    // little-endian base 10^9 digits, shared read-only across conversions; the bounds
    // are the minimum and maximum exponents of a binary64 integer significand
    private static final int[][] TWOS  = powers(128, 971 / 7);
    private static final int[][] FIVES = powers(125, 1074 / 3);

    private static int[][] powers(int radix, int max) {
        int[][] table = new int[max + 1][];
        table[0] = new int[] {1};
        for (int i = 1; i <= max; ++i) {
            int[] prev = table[i - 1];
            int n = prev.length;
            int[] next = new int[prev[n - 1] >= BASE / radix ? n + 1 : n];
            long carry = 0;
            for (int j = 0; j < n; ++j) {
                long product = (long) prev[j] * radix + carry;
                next[j] = (int) (product % BASE);
                carry = product / BASE;
            }
            if (carry != 0) {
                next[n] = (int) carry;
            }
            table[i] = next;
        }
        return table;
    }
}
