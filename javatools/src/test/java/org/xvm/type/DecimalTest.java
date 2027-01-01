package org.xvm.type;

import java.math.BigInteger;
import java.math.RoundingMode;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecimalTest {
    @Test
    void fixedArithmetic() {
        for (Decimal zero : new Decimal[] {Decimal32.NEG_ZERO, Decimal64.NEG_ZERO,
                                           Decimal128.NEG_ZERO}) {
            assertEquals(zero, zero.add(zero));
            assertTrue(zero.multiply(zero.infinity(false)).isNaN());
            assertTrue(zero.divide(zero).isNaN());
            assertTrue(zero.neg().isZero());
            assertFalse(zero.neg().isSigned());
        }
    }

    @Test
    void mixedWidths() {
        // Rounding the right operand before subtracting would lose the result.
        Decimal64 other = (Decimal64) DecimalN.parse("1.0000001").toFixed(64);
        assertEquals(0, Decimal32.POS_ONE.subtract(other)
                .compareForObjectOrder(DecimalN.parse("-1e-7")));
        assertEquals(32, Decimal32.POS_ONE.add(Decimal64.POS_ONE).getBitLength());
        assertEquals(64, Decimal64.POS_ONE.multiply(Decimal128.POS_ONE).getBitLength());
        assertEquals(128, Decimal128.POS_ONE.divide(Decimal32.POS_ONE).getBitLength());
    }

    @Test
    void interchangeWidths() {
        assertEquals(32, DecimalN.parse("1e96").getBitLength());
        assertEquals(64, DecimalN.parse("1e97").getBitLength());
        assertEquals(128, DecimalN.parse("1e400").getBitLength());
        assertEquals(256, DecimalN.parse("1e6200").getBitLength());
        for (int width = 32; width <= 2048; width *= 2) {
            String digits = "9".repeat(9 * width / 32 - 2);
            DecimalN n = DecimalN.parse("-" + digits + "e-1");
            assertEquals(width, n.getBitLength());
            assertEquals(-1, n.getExponent());
            assertEquals(digits, n.getSignificand().toString());
            assertEquals(n, new DecimalN(n.toByteArray()));
        }
        assertThrows(IllegalArgumentException.class, () -> new DecimalN(new byte[24]));
        assertArrayEquals(Decimal32.NEG_ZERO.toByteArray(), DecimalN.parse("-0").toByteArray());
    }

    @Test
    void exactAndRepeatingQuotients() {
        DecimalN one = DecimalN.parse("1");
        DecimalN halfPower = one.divide(DecimalN.parse("1267650600228229401496703205376"));
        assertEquals(256, halfPower.getBitLength());
        assertEquals(DecimalN.parse(
                "7888609052210118054117285652827862296732064351090230047702789306640625e-100"),
                halfPower);
        assertEquals(DecimalN.parse("0.3333333333333333"), one.divide(DecimalN.parse("3")));
        assertEquals(DecimalN.parse("0.6666666666666667"),
                DecimalN.parse("2").divide(DecimalN.parse("3")));
    }

    @Test
    void cancellationAtDivisionPrecision() {
        // 3 * 2^24: only the first numerator cancels the factor of three.
        DecimalN divisor = DecimalN.parse("50331648");
        assertEquals(DecimalN.parse("5.9604644775390625e-8"), DecimalN.parse("3").divide(divisor));
        assertEquals(DecimalN.parse("1.986821492513021e-8"), DecimalN.parse("1").divide(divisor));
        assertEquals(DecimalN.parse("-3.973642985026042e-8"), DecimalN.parse("-2").divide(divisor));

        // The quotient terminates beyond 16 digits even when the divisor contains only fives.
        DecimalN n = DecimalN.parse("9876543210987654");
        assertEquals(DecimalN.parse("4.1425224696018361122816"),
                n.divide(DecimalN.parse("2384185791015625")));
        assertEquals(DecimalN.parse("1.0512282934558868408203125e7"),
                DecimalN.parse("1234567890123456").divide(DecimalN.parse("117440512")));
    }

    @Test
    void adjacentValues() {
        for (int width = 256; width <= 2048; width *= 2) {
            DecimalN n = DecimalN.parse("1e6200", width);
            int p = 9 * width / 32 - 2;
            assertEquals(DecimalN.parse("9".repeat(p) + "e" + (6200 - p)), n.nextDown());
            assertEquals(DecimalN.parse("1" + "0".repeat(p - 2) + "1e" + (6201 - p)), n.nextUp());
            assertEquals(0, n.neg().compareForObjectOrder(n.neg().nextUp().nextDown()));
            DecimalN zero = DecimalN.parse("0", width);
            assertTrue(zero.nextDown().nextUp().isSigned());
            assertTrue(zero.nextUp().nextDown().isZero());
        }
    }

    @Test
    void binaryConversions() {
        for (double value : new double[] {0.0, -0.0, Double.MIN_VALUE, Double.MIN_NORMAL,
                -6.172021965022022E-49, Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NaN}) {
            assertEquals(value, DecimalN.fromDouble(value).toDouble());
        }
        // Halfway between 1 and its successor, and just beyond that midpoint.
        assertEquals(0x38, DecimalN.parse("1.0625").binaryBits(3, 7));
        assertEquals(0x39, DecimalN.parse("1.062500000000001").binaryBits(3, 7));
        assertEquals(0x7E, DecimalN.parse("1e6").binaryBits(3, 7));
        assertEquals(0x3D, DecimalN.parse("1.125000000000001").binaryBits(2, 15));
        assertEquals(0x3F81, DecimalN.parse("1.003906250000001").binaryBits(7, 127));
        assertEquals(0x3C01, DecimalN.parse("1.000488281250001").binaryBits(10, 15));
        assertEquals(0x8000, DecimalN.parse("-0").binaryBits(10, 15));
        assertEquals(1.0f, DecimalN.parse("1.000000059604644775390625").toFloat());
        assertEquals(Math.nextUp(1.0f),
                DecimalN.parse("1.000000059604644775390625001").toFloat());
    }

    @Test
    void ecstasyText() {
        for (String text : new String[] {"NaN", "-NaN", "Infinity", "-Infinity", "-0", "1.2300"}) {
            for (Decimal value : decimals(text)) {
                assertEquals(text, value.toString());
            }
        }
        for (Decimal value : decimals("+NaN")) {
            assertEquals("NaN", value.toString());
        }
        for (Decimal value : new Decimal[] {new Decimal32(0x7C00_0042),
                new Decimal64(0x7C00_0000_0000_0042L), new Decimal128(Decimal128.NaN_HIGH, 0x42)}) {
            assertEquals("NaN", value.toString());
            assertEquals("-NaN", value.neg().toString());
            assertEquals("-NaN", DecimalN.of(value.neg()).toString());
        }
        for (Decimal value : decimals("-0.00")) {
            assertEquals("-0", value.toString());
        }
    }

    @Test
    void nanText() {
        Decimal128.Result out = new Decimal128.Result();
        for (String text : new String[] {"NaN", "+NaN", "-NaN"}) {
            boolean negative = text.startsWith("-");
            assertEquals(negative ? Decimal32.NaN.neg() : Decimal32.NaN,
                    new Decimal32(Decimal32.parse(text)));
            assertEquals(negative ? Decimal64.NaN.neg() : Decimal64.NaN,
                    new Decimal64(Decimal64.parse(text)));
            assertEquals(negative ? Decimal128.NaN.neg() : Decimal128.NaN,
                    out.value(Decimal128.parse(text, out)));
            String invalid = text + "1";
            assertThrows(NumberFormatException.class, () -> Decimal32.parse(invalid));
            assertThrows(NumberFormatException.class, () -> Decimal64.parse(invalid));
            assertThrows(NumberFormatException.class, () -> Decimal128.parse(invalid, out));
            assertThrows(NumberFormatException.class, () -> DecimalN.parse(invalid));
        }
    }

    @Test
    void integerConversions() {
        for (String text : new String[] {"NaN", "-NaN", "Infinity", "-Infinity"}) {
            for (Decimal value : decimals(text)) {
                assertNull(value.toBigInteger());
                assertNull(value.toPackedInteger());
            }
        }
        for (Decimal value : decimals("-10.5")) {
            checkInteger(value, BigInteger.valueOf(-10));
            checkInteger(value.round(RoundingMode.HALF_EVEN), BigInteger.valueOf(-10));
            checkInteger(value.round(RoundingMode.HALF_UP), BigInteger.valueOf(-11));
        }
        for (String text : new String[] {"-0.0", "0.99", "-1e-100"}) {
            for (Decimal value : decimals(text)) {
                checkInteger(value, BigInteger.ZERO);
            }
        }
        for (Decimal value : decimals("-123e30")) {
            checkInteger(value, BigInteger.valueOf(-123).multiply(BigInteger.TEN.pow(30)));
        }
        BigInteger wide = BigInteger.TEN.pow(40).add(BigInteger.ONE);
        checkInteger(DecimalN.parse(wide + ".99"), wide);
        checkInteger(DecimalN.parse("-1e-65536"), BigInteger.ZERO);
    }

    private static void checkInteger(Decimal value, BigInteger expected) {
        assertEquals(expected, value.toBigInteger());
        assertEquals(expected, value.toPackedInteger().getBigInteger());
    }

    private static Decimal[] decimals(String text) {
        DecimalN n = DecimalN.parse(text);
        return new Decimal[] {n.toFixed(32), n.toFixed(64), n.toFixed(128), n};
    }

    @Test
    void roundOnce() {
        for (int width : new int[] {32, 64, 128}) {
            Decimal a = DecimalN.parse("-10.1").toFixed(width);
            Decimal b = DecimalN.parse("-10.5").toFixed(width);
            assertEquals("-10", a.round(RoundingMode.HALF_UP).toString());
            assertEquals("-11", b.round(RoundingMode.HALF_UP).toString());
            assertEquals("-10", b.round(RoundingMode.HALF_EVEN).toString());
            assertThrows(ArithmeticException.class, () -> b.round(RoundingMode.UNNECESSARY));
        }
    }
}
