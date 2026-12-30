package org.xtclang.ecstasy.numbers;

import java.util.Random;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecimalBinaryTest {
    @Test
    void unsignedLongRoundsOnce() {
        // The last digit distinguishes an exact tie from a value just above it.
        long tie32 = Long.parseUnsignedLong("10000005000000000000");
        long tie64 = Long.parseUnsignedLong("10000000000000005000");
        for (long value : new long[] {0, 1, Long.MAX_VALUE, Long.MIN_VALUE, -1,
                tie32 - 1, tie32, tie32 + 1, tie64 - 1, tie64, tie64 + 1}) {
            String text = Long.toUnsignedString(value);
            assertEquals(Dec32.$parse(text), Dec32.$fromUnsignedLong(value), text);
            assertEquals(Dec64.$parse(text), Dec64.$fromUnsignedLong(value), text);
        }
        assertEquals(Dec32.$parse("-9223372036854775808"), Dec32.$fromLong(Long.MIN_VALUE));
        assertEquals(Dec64.$parse("-9223372036854775808"), Dec64.$fromLong(Long.MIN_VALUE));
    }

    @Test
    void decimalToBinaryAgreesWithJdkParsing() {
        Random random = new Random(754);
        for (int q = -398; q <= 369; ++q) {
            String text = random.nextLong(1, 10_000_000_000_000_000L) + "E" + q;
            long   x    = Dec64.$parse(text);
            assertEquals(Double.parseDouble(text), Dec64.$toDouble(x), text);
            assertEquals(Float.parseFloat(text), Dec64.$toFloat(x), text);
        }
        for (int q = -101; q <= 90; ++q) {
            String text = "-" + random.nextInt(1, 10_000_000) + "E" + q;
            int    x    = Dec32.$parse(text);
            assertEquals(Double.parseDouble(text), Dec32.$toDouble(x), text);
            assertEquals(Float.parseFloat(text), Dec32.$toFloat(x), text);
        }
    }

    @Test
    void decimal64RoundsOnBothSidesOfFloatMidpoints() {
        // These coefficients need more than 24 bits, so exercise the scaled double path.
        for (long midpoint : new long[] {16_777_217, 16_777_219, 9_007_199_791_611_904L}) {
            for (long offset = -1; offset <= 1; ++offset) {
                String text = Long.toString(midpoint + offset);
                assertEquals(Float.parseFloat(text), Dec64.$toFloat(Dec64.$parse(text)), text);
            }
        }
    }

    @Test
    void binaryToDecimalRoundsTheExactValue() {
        assertEquals(Dec64.$parse("0.1000000014901161"), Dec64.$fromFloat(0.1f));
        assertEquals(Dec64.$parse("4.940656458412465E-324"),
                Dec64.$fromDouble(Double.MIN_VALUE));
        assertEquals(Dec64.$parse("-1.797693134862316E+308"),
                Dec64.$fromDouble(-Double.MAX_VALUE));
        assertEquals(Dec32.$parse("1.401298E-45"), Dec32.$fromFloat(Float.MIN_VALUE));
        assertEquals(Dec32.$parse("1234566E1"), Dec32.$fromDouble(12_345_665));
        assertEquals(Dec32.$parse("1234568E1"), Dec32.$fromDouble(12_345_675));
        assertEquals(-0.0, Dec32.$toDouble(Dec32.$fromDouble(-Double.MIN_VALUE)));
        assertEquals(Double.POSITIVE_INFINITY,
                Dec32.$toDouble(Dec32.$fromDouble(Double.MAX_VALUE)));
    }

    @Test
    void decimal32PreservesTheQuantumOfBinaryConversions() {
        assertEquals(Dec32.$parse("0.03125"), Dec32.$fromDouble(0.03125));
        assertEquals(Dec32.$parse("-0.1000000"), Dec32.$fromDouble(-0.1));
        assertEquals(Dec32.$parse("0.1000000"), Dec32.$fromFloat(0.1f));
        assertEquals(Dec32.$parse("1.000000E-37"), Dec32.$fromFloat(1e-37f));
        assertEquals(Dec32.$parse("3.402823E38"), Dec32.$fromFloat(Float.MAX_VALUE));
        assertEquals(Dec32.$parse("1.000000E40"), Dec32.$fromDouble(1e40));
        assertEquals(Dec32.$parse("-0E-101"), Dec32.$fromDouble(-Double.MIN_VALUE));
        assertEquals(Dec32.$NEG_INFINITY, Dec32.$fromDouble(-Double.MAX_VALUE));
    }

    @Test
    void decimal32AvoidsDoubleRoundingNearDecimalMidpoints() {
        // the stored binary64 value lies just below the decimal midpoint, even though
        // multiplication by 10^6 in binary64 produces exactly 1000001.5
        assertEquals(Dec32.$parse("1.000001"), Dec32.$fromDouble(1.0000015));
        assertEquals(Dec32.$parse("1.000002"),
                Dec32.$fromDouble(Math.nextUp(1.0000015)));
        assertEquals(Dec32.$parse("9.999999"), Dec32.$fromDouble(9.9999995));
        assertEquals(Dec32.$parse("1E-101"), Dec32.$fromDouble(5e-102));
        assertEquals(Dec32.$parse("0E-101"),
                Dec32.$fromDouble(Math.nextDown(5e-102)));
        assertEquals(Dec32.$parse("9.999999E96"), Dec32.$fromDouble(9.9999995e96));
        assertEquals(Dec32.$POS_INFINITY,
                Dec32.$fromDouble(Math.nextUp(9.9999995e96)));
    }

    @Test
    void avoidsDoubleRoundingNearBinaryMidpoints() {
        // 1.000000536441803 rounds to an exact Float32 midpoint if converted through Float64
        assertEquals(0x3F80_0005, Float.floatToRawIntBits(
                Dec64.$toFloat(Dec64.$parse("1.000000536441803"))));
        assertEquals(0x3C01, Dec64.$toFloat16(Dec64.$parse("1.000488281250001")));
        assertEquals(0x3F81, Dec64.$toBFloat16(Dec64.$parse("1.003906250000001")));
        assertEquals(0x38, Dec32.$toFloat8e4(Dec32.$parse("1.0625")));
        assertEquals(0x39, Dec64.$toFloat8e4(Dec64.$parse("1.062500000000001")));
        assertEquals(0x3D, Dec64.$toFloat8e5(Dec64.$parse("1.125000000000001")));
    }

    @Test
    void decimal32SmallBinaryRounding() {
        // Use the exact decimal64 conversion as a reference for the entire fast-path range.
        Random random = new Random(75432);
        for (int q = -15; q <= 15; ++q) {
            for (int i = 0; i < 128; ++i) {
                int x = Dec32.$of(i % 2 == 0, random.nextInt(1, 10_000_000), q);
                long wide = Dec32.$toDec64(x);
                assertEquals(Dec64.$toFloat8e4(wide), Dec32.$toFloat8e4(x));
                assertEquals(Dec64.$toFloat8e5(wide), Dec32.$toFloat8e5(x));
                assertEquals(Dec64.$toFloat16(wide), Dec32.$toFloat16(x));
                assertEquals(Dec64.$toBFloat16(wide), Dec32.$toBFloat16(x));
            }
        }
    }

    @Test
    void specialValuesAndSaturation() {
        assertEquals(-0.0, Dec64.$toDouble(Dec64.$fromDouble(-0.0)));
        assertEquals(-0.0f, Dec32.$toFloat(Dec32.$fromFloat(-0.0f)));
        assertEquals(Float.NEGATIVE_INFINITY, Dec64.$toFloat(
                Dec64.$fromDouble(Double.NEGATIVE_INFINITY)));
        int nan = Dec32.$fromFloat(Float.intBitsToFloat(0xFFC00000));
        assertTrue(Double.isNaN(Dec32.$toDouble(nan)));
        assertTrue(Double.doubleToRawLongBits(Dec32.$toDouble(nan)) < 0);
        assertEquals((byte) 0xFE, Dec32.$toFloat8e4(Dec32.$fromDouble(
                Double.NEGATIVE_INFINITY)));
        assertEquals(0x7E, Dec64.$toFloat8e4(Dec64.$parse("1E384")));
        assertEquals(448.0, Dec32.$toDouble(Dec32.$fromFloat8e4(0x7E)));
        assertEquals(0x7C, Dec32.$toFloat8e5(Dec32.$parse("61440")));
        assertEquals(0x7C00, Dec64.$toFloat16(Dec64.$parse("65520")));
    }

    @Test
    void smallBinaryFormatsRoundTripExceptForNaNPayloads() {
        for (int i = 0; i <= 0xFF; ++i) {
            int bits = (byte) i;
            assertEquals(bits, Dec32.$toFloat8e4(Dec32.$fromFloat8e4(bits)));
            if ((bits & 0x7F) <= 0x7C) {
                assertEquals(bits, Dec64.$toFloat8e5(Dec64.$fromFloat8e5(bits)));
            }
        }
        for (int bits = 0; bits <= 0xFFFF; ++bits) {
            if ((bits & 0x7FFF) <= 0x7C00) {
                assertEquals(bits, Dec32.$toFloat16(Dec32.$fromFloat16(bits)));
            }
            if ((bits & 0x7FFF) <= 0x7F80) {
                assertEquals(bits, Dec64.$toBFloat16(Dec64.$fromBFloat16(bits)));
            }
        }
    }
}
