package org.xtclang.ecstasy.numbers;

import java.math.BigInteger;
import java.math.RoundingMode;

import java.util.Random;

import org.junit.jupiter.api.Test;

import org.xvm.type.Decimal64;
import org.xvm.type.Number;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.xtclang.ecstasy.numbers.Dec64.$NEG_INFINITY;
import static org.xtclang.ecstasy.numbers.Dec64.$NaN;
import static org.xtclang.ecstasy.numbers.Dec64.$ONE;
import static org.xtclang.ecstasy.numbers.Dec64.$POS_INFINITY;
import static org.xtclang.ecstasy.numbers.Dec64.$ZERO;
import static org.xtclang.ecstasy.numbers.Dec64.$add;
import static org.xtclang.ecstasy.numbers.Dec64.$div;
import static org.xtclang.ecstasy.numbers.Dec64.$mul;
import static org.xtclang.ecstasy.numbers.Dec64.$neg;
import static org.xtclang.ecstasy.numbers.Dec64.$parse;
import static org.xtclang.ecstasy.numbers.Dec64.$sub;

class Decimal64MathTest {
    @Test
    void interchange() {
        assertEquals(0x31C0_0000_0000_0000L, $ZERO);
        assertEquals(0x31C0_0000_0000_0001L, $ONE);
        assertEquals(0x77FB_86F2_6FC0_FFFFL, $parse("9.999999999999999E384"));
        assertEquals(1, $parse("1E-398"));
        for (int q = -398; q <= 369; ++q) {
            long c = 9_876_543_210_898_987L;
            long x = Dec64.$of(true, c, q);
            assertEquals(q, Dec64.$exponent(x));
            assertEquals(c, Dec64.$significand(x));
            assertTrue(Dec64.$negative(x));
            assertEquals(x, $parse(Dec64.$toString(x)));
            assertEquals(0, Dec64.$signum(Dec64.$of(true, 0, q)));
        }
    }

    @Test
    void finiteArithmetic() {
        assertEquals($parse("0.30"), $add($parse("0.10"), $parse("0.2")));
        assertEquals($parse("1E-15"), $sub($ONE, $parse("0.999999999999999")));
        assertEquals($parse("1.000000000000000"), $sub($ONE, $parse("5E-17")));
        assertEquals($parse("0.9999999999999999"), $sub($ONE, $parse("5.000000000000001E-17")));
        assertEquals($parse("0.3333333333333333"), $div($ONE, $parse("3")));
        assertEquals($parse("0.125"), $div($ONE, $parse("8")));
        assertEquals($parse("0.1235955045056179"),
                $div($parse("1234567890123456"), $parse("9988776655443322")));
        assertEquals($parse("1.414213562373095"), Dec64.$sqrt($parse("2")));
        assertEquals($parse("1E-199"), Dec64.$sqrt($parse("1E-398")));
        assertEquals($parse("-1.259921049894873"), Dec64.$cbrt($parse("-2")));
        // 1E384 is encoded as 10^15 * 10^369, so the exact root uses exponent 123
        assertEquals($parse("1.00000E128"), Dec64.$cbrt($parse("1E384")));
        assertTrue(Dec64.$compare($parse("9007199254740993"), $parse("9007199254740992")) > 0);
        assertEquals(Dec64.$hashCode($ONE), Dec64.$hashCode($parse("1.000")));
    }

    @Test
    void wideProductAndCancellation() {
        long max = $parse("9999999999999999");
        assertEquals($parse("9.999999999999998E31"), $mul(max, max));
        assertEquals($parse("1.233182292042509E31"),
                $mul($parse("1234567890123456"), $parse("9988776655443322")));
        assertEquals(1, $mul($parse("9.999999999999999E-190"), $parse("5.000000000000001E-210")));

        // rounding the product before subtracting one would lose the entire result
        long a = $parse("1.000000000000001");
        long b = $parse("0.999999999999999");
        assertEquals($parse("-1E-30"), Dec64.$fma(a, b, $neg($ONE)));
        long largest = $parse("9.999999999999999E384");
        assertEquals(largest, Dec64.$fma(largest, $parse("2"), $neg(largest)));

        Random random = new Random(754);
        for (int i = 0; i < 10_000; ++i) {
            long left  = random.nextLong(10_000_000_000_000_000L);
            long right = random.nextLong(10_000_000_000_000_000L);
            BigInteger exact = BigInteger.valueOf(left).multiply(BigInteger.valueOf(right));
            assertEquals($parse(exact.toString()),
                    $mul(Dec64.$fromLong(left), Dec64.$fromLong(right)));
        }
    }

    @Test
    void exponentLimits() {
        long smallest = $parse("1E-398");
        long largest  = $parse("9.999999999999999E384");
        assertTrue(Dec64.$isSubnormal(smallest));
        assertTrue(Dec64.$isNormal($parse("1E-383")));
        assertEquals($POS_INFINITY, $add(largest, $parse("5E368")));
        assertEquals(0, $div(smallest, $parse("2")));
        assertEquals(2, $div(3, $parse("2")));
        assertEquals($neg(0), $mul($neg(smallest), $parse("0.5")));
        assertEquals(0, Dec64.$scaleByPow($ONE, Long.MIN_VALUE));
        assertEquals($POS_INFINITY, Dec64.$scaleByPow($ONE, Long.MAX_VALUE));
        assertEquals(largest, Dec64.$nextDown($POS_INFINITY));
        assertEquals($NEG_INFINITY, Dec64.$nextDown($neg(largest)));
        assertEquals($neg(0), Dec64.$nextUp($neg(smallest)));
        assertEquals(smallest, Dec64.$nextUp($neg($ZERO)));
        assertEquals($parse("0.9999999999999999"), Dec64.$nextDown($ONE));
        assertEquals($parse("1.000000000000001"), Dec64.$nextUp($ONE));
    }

    @Test
    void signedZeroAndNonCanonicalOperands() {
        assertEquals($NEG_INFINITY, $div($ONE, $neg($ZERO)));
        assertEquals($neg($ZERO), $mul($ZERO, $neg($ONE)));
        assertEquals($NaN, $mul($POS_INFINITY, $ZERO));
        assertEquals($NaN, $sub($NEG_INFINITY, $NEG_INFINITY));
        assertEquals($NEG_INFINITY, $add($ONE, $NEG_INFINITY | 17));
        assertTrue(Dec64.$isNaN($add(0xFC00_0000_0000_00A3L, 0x7C00_0000_0000_0256L)));

        long redundant = 0x6C73_86F2_6FC1_0000L;
        assertFalse(Dec64.$isCanonical(redundant));
        assertEquals($ZERO, Decimal64.canonical(redundant));
        assertEquals($parse("999"), Number.convDPDtoD64(0x2238_0000_0000_03FFL));
        long nan = 0xFFFC_0000_0000_03FFL;
        assertTrue(Dec64.$isNaN($mul(nan, $ONE)));
        assertEquals(0xFC00_0000_0000_03FFL, Decimal64.canonical(nan));
        assertEquals(0x7FFC_0000_0000_03FFL, Dec64.$copySign(nan, $ZERO));
        assertEquals(0xFC00_03FF, Dec32.$canonical(0xFFF0_03FF));
        assertTrue(Dec32.$isNaN(Dec32.$add(0xFFF0_03FF, Dec32.$ONE)));
        assertTrue(Dec64.$isNaN(Dec64.$fma($ZERO, $POS_INFINITY, nan)));
        assertEquals($ONE, Dec64.$pow($ONE, nan));
    }

    @Test
    void quotientModuloAndRemainder() {
        long seven = $parse("-7.5");
        long two = $parse("2");
        assertEquals($parse("-3"), Dec64.$quotient(seven, two));
        assertEquals($parse("-1.5"), Dec64.$remainder(seven, two));
        assertEquals($parse("0.5"), Dec64.$mod(seven, two));
        assertEquals($parse("0.5"), Dec64.$ieeeRemainder(seven, two));
        assertEquals($parse("1"), Dec64.$remainder($parse("1E384"), $parse("3")));
        assertEquals($parse("1"), Dec64.$ieeeRemainder($parse("1E384"), $parse("7")));
        assertEquals(Dec64.$nextDown($ONE), Dec64.$mod($neg(1), $ONE));
    }

    @Test
    void quantizeAndIntegralConversions() {
        assertEquals($parse("1.20"),
                Dec64.$quantize($parse("1.2"), $parse("0.00"), RoundingMode.HALF_EVEN));
        assertEquals($parse("-1.24"),
                Dec64.$quantize($parse("-1.235"), $parse("0.00"), RoundingMode.HALF_EVEN));
        assertEquals($NaN, Dec64.$quantize($ONE, 1, RoundingMode.DOWN));
        assertEquals($parse("-9.223372036854776E18"), Dec64.$fromLong(Long.MIN_VALUE));
        assertEquals(0, Dec64.$toLong($parse("1E100")));
        long unsigned = Long.parseUnsignedLong("18446744073709550000");
        long value = Number.convUNtoD64(new long[] {unsigned});
        assertEquals(unsigned,
                Dec64.$toInteger(value, 64, false, true, RoundingMode.DOWN));
        assertEquals(unsigned, Number.convD64toUN(value, null)[0]);
        assertThrows(ArithmeticException.class, () ->
                Dec64.$toInteger(value, 64, true, true, RoundingMode.DOWN));
        assertThrows(ArithmeticException.class, () ->
                Dec64.$toInteger($parse("2E19"), 64, false, true, RoundingMode.DOWN));
    }

    @Test
    void conversionBetweenDecimalFormats() {
        for (String value : new String[] {"0", "-0.000", "123.4500", "1E-101", "9.999999E96",
                "Infinity", "-Infinity", "-NaN"}) {
            int x = Dec32.$parse(value);
            assertEquals(x, Dec64.$toDec32(Dec32.$toDec64(x)));
        }
        assertEquals(Dec32.$parse("1.234566"), Dec64.$toDec32($parse("1.2345665")));
        assertEquals(Dec32.$parse("1.234567"),
                Dec64.$toDec32($parse("1.234566500000001")));
        int nan = 0xFC0E_3F54;
        assertEquals(nan, Dec64.$toDec32(Dec32.$toDec64(nan)));
        assertEquals(0xFC08_1B0F, Dec64.$toDec32(0xFC00_0000_0A39_5BCFL));
        assertEquals(Dec32.$NEG_INFINITY, Dec64.$toDec32($parse("-1E97")));
        assertEquals(Dec32.$neg(0), Dec64.$toDec32($parse("-1E-398")));
    }
}
