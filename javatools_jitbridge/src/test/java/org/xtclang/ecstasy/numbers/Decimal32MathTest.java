package org.xtclang.ecstasy.numbers;

import java.math.RoundingMode;

import org.junit.jupiter.api.Test;

import org.xvm.type.Number;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.xtclang.ecstasy.numbers.Dec32.$NEG_INFINITY;
import static org.xtclang.ecstasy.numbers.Dec32.$NaN;
import static org.xtclang.ecstasy.numbers.Dec32.$ONE;
import static org.xtclang.ecstasy.numbers.Dec32.$POS_INFINITY;
import static org.xtclang.ecstasy.numbers.Dec32.$ZERO;
import static org.xtclang.ecstasy.numbers.Dec32.$add;
import static org.xtclang.ecstasy.numbers.Dec32.$cbrt;
import static org.xtclang.ecstasy.numbers.Dec32.$div;
import static org.xtclang.ecstasy.numbers.Dec32.$fma;
import static org.xtclang.ecstasy.numbers.Dec32.$mul;
import static org.xtclang.ecstasy.numbers.Dec32.$neg;
import static org.xtclang.ecstasy.numbers.Dec32.$parse;
import static org.xtclang.ecstasy.numbers.Dec32.$sub;

class Decimal32MathTest {
    @Test
    void interchange() {
        assertEquals(0x3280_0000, $ZERO);
        assertEquals(0x3280_0001, $ONE);
        assertEquals(0x7800_0000, $POS_INFINITY);
        assertEquals(0xFC00_0000, $neg($NaN));
        assertEquals(0x77F8_967F, $parse("9.999999E96"));
        assertEquals(1, $parse("1E-101"));
        assertEquals(0x8000_0000, $parse("-0E-101"));
        assertEquals(0xB180_007B, $parse("-1.23"));

        // all 1024 declets decode, including the 24 redundant forms of 888 through 999
        for (int i = 0; i < 1024; ++i) {
            int raw = Number.convDPDtoD32(0x2250_0000 | i);
            int canonical = (i & 0x6E) == 0x6E ? i & 255 : i;
            assertEquals(0x2250_0000 | canonical, Number.convD32toDPD(raw));
            assertEquals(raw, Dec32.$fromLong(Dec32.$significand(raw)));
        }
        for (int q = -101; q <= 90; ++q) {
            for (int leading = 0; leading <= 9; ++leading) {
                int c = leading * 1_000_000 + 890_129;
                int x = Dec32.$of(true, c, q);
                assertEquals(q, Dec32.$exponent(x));
                assertEquals(c, Dec32.$significand(x));
                assertTrue(Dec32.$negative(x));
                assertEquals(x, $parse(Dec32.$toString(x)));
            }
        }
    }

    @Test
    void textAndHash() {
        for (String text : new String[] {"1", "-0", "-0.000", "0.000001", "1E-7", "1.0E+3",
                "-1.20300", "9.999999E+96", "-1E-101", "-NaN", "NaN", "-Infinity"}) {
            int bits = $parse(text);
            assertEquals(text, Dec32.$toString(bits));
            assertEquals(text.length(), Dec32.$stringLength(bits));
            assertEquals(Dec32.$hashCode(bits),
                    Dec64.$hashCode(Dec32.$toDec64(bits)));
        }
        // Other JIT decimals hash the signed coefficient stripped of trailing zeros and scale.
        assertEquals(-123 * 31 + 2, Dec32.$hashCode($parse("-1.230")));
    }

    @Test
    void roundingAndCohorts() {
        assertEquals($parse("0.3"), $add($parse("0.1"), $parse("0.2")));
        assertEquals($parse("1.200"), $add($parse("1.2"), $parse("0.000")));
        assertEquals($parse("0.000001"), $sub($ONE, $parse("0.999999")));
        assertEquals($parse("1.000000"), $sub($ONE, $parse("5E-8")));
        assertEquals($parse("0.9999999"), $sub($ONE, $parse("5.000001E-8")));
        assertEquals($parse("9.999999"), $add($parse("9.999999"), $parse("1E-101")));
        assertEquals($parse("2.4000"), $mul($parse("1.20"), $parse("2.00")));
        assertEquals($parse("9.999998E13"), $mul($parse("9999999"), $parse("9999999")));
        assertEquals($parse("0.6666667"), $div($parse("2"), $parse("3")));
        assertEquals($parse("2.00"), $div($parse("4.00"), $parse("2")));
        assertEquals($parse("0.125"), $div($ONE, $parse("8")));
        assertEquals($parse("1.234566"), $parse("1.2345665"));
        assertEquals($parse("1.234567"), $parse("1.2345665000000001"));
        assertEquals($parse("1.234568"), $parse("1.2345675"));
        assertEquals($parse("1.000000E+1"), $parse("9.9999995"));
        assertEquals($parse("1.414214"), Dec32.$sqrt($parse("2")));
        assertEquals($parse("2.0"), Dec32.$sqrt($parse("4.00")));
        assertEquals($parse("-0.02"), Dec32.$cbrt($parse("-8E-6")));
        assertEquals($parse("-1.259921"), Dec32.$cbrt($parse("-2")));
    }

    @Test
    void fusedMultiplyAdd() {
        // cancellation exposes the low digits of the full product, even after overflow
        assertEquals($parse("-1E-12"), $fma($parse("1.000001"), $parse("0.999999"), $neg($ONE)));
        int nine = $parse("9.999999");
        assertEquals($parse("1E-12"), $fma(nine, nine, $parse("-99.99998")));
        assertEquals($parse("1E90"), $fma($parse("1E96"), $parse("1E1"), $parse("-9.999999E96")));

        // a distant addend decides which side of a midpoint to round to
        int tiny = $parse("1E-101");
        assertEquals($parse("1.358011"), $fma($parse("1.234555"), $parse("1.1"), tiny));
        assertEquals($parse("1.358021"), $fma($parse("1.234565"), $parse("1.1"), $neg(tiny)));
        assertEquals($parse("2E-101"), $fma(tiny, $parse("0.5"), tiny));
        assertEquals($parse("-0E-101"), $fma(tiny, $parse("0.5"), $neg(tiny)));

        assertEquals($parse("1.000000"), $fma($parse("0E-101"), $parse("0E-101"), $ONE));
        assertEquals($parse("-0.000"), $fma($neg($ZERO), $parse("0.000"), $parse("-0.00")));
        assertEquals($parse("9.999998E13"),
                $fma($parse("9999999"), $parse("9999999"), $parse("0E90")));
    }

    @Test
    void cubeRootRounding() {
        assertEquals($parse("5.0"), $cbrt($parse("125.000")));
        assertEquals($parse("-0.00"), $cbrt($parse("-0.00000")));
        assertEquals($parse("100"), $cbrt($parse("1000000")));
        assertEquals($parse("4.641589"), $cbrt($parse("1E2")));
        assertEquals($parse("-2.154435E-34"), $cbrt($parse("-1E-101")));
        assertEquals($parse("2.154435E32"), $cbrt($parse("9.999999E96")));

        // a carry into the next decade changes the exponent of the rounded root
        assertEquals($parse("9.999999"), $cbrt($parse("999.9998")));
        assertEquals($parse("10.00000"), $cbrt($parse("999.9999")));
    }

    @Test
    void exponentLimits() {
        int smallest = $parse("1E-101");
        int largest = $parse("9.999999E96");
        assertTrue(Dec32.$isSubnormal(smallest));
        assertTrue(Dec32.$isNormal($parse("1E-95")));
        assertEquals($parse("1000000E90"), $parse("1E96"));
        assertEquals($POS_INFINITY, $add(largest, $parse("5E89")));
        assertEquals($NEG_INFINITY, $mul($neg(largest), $parse("2")));
        assertEquals(0, $div(smallest, $parse("2")));
        assertEquals($neg(0), $mul($neg(smallest), $parse("0.5")));
        assertEquals(2, $mul(smallest, $parse("2.5")));
        assertEquals(3, $mul(smallest, $parse("2.500001")));
        assertEquals(0, Dec32.$scaleByPow($ONE, Long.MIN_VALUE));
        assertEquals($POS_INFINITY, Dec32.$scaleByPow($ONE, Long.MAX_VALUE));
        assertEquals(smallest, Dec32.$nextUp($neg($ZERO)));
        assertEquals($neg(0), Dec32.$nextUp($neg(smallest)));
        assertEquals($neg(smallest), Dec32.$nextDown($ZERO));
        assertEquals($parse("0.9999999"), Dec32.$nextDown($ONE));
        assertEquals($parse("1.000001"), Dec32.$nextUp($ONE));
        assertEquals(largest, Dec32.$nextDown($POS_INFINITY));
        assertEquals($NEG_INFINITY, Dec32.$nextDown($neg(largest)));
    }

    @Test
    void specialValues() {
        int first  = 0xFC00_00A3;
        int second = 0x7C00_0256;
        assertEquals("-NaN", Dec32.$toString(first));
        assertEquals(4, Dec32.$stringLength(first));
        assertEquals(Dec32.$hashCode(first), Dec64.$hashCode(Dec32.$toDec64(first)));
        assertTrue(Dec32.$negative(first));
        assertFalse(Dec32.$negative(second));
        assertTrue(Dec32.$equals(first, second));
        assertEquals(0, Dec32.$compare(first, second));
        assertEquals(Dec32.$hashCode(first), Dec32.$hashCode(second));
        assertTrue(Dec32.$isNaN($add(first, second)));
        assertTrue(Dec32.$isNaN($sub($ONE, first)));
        assertEquals($NaN, $mul($POS_INFINITY, $ZERO));
        assertEquals($NaN, $div($ZERO, $ZERO));
        assertEquals($NaN, $div($NEG_INFINITY, $POS_INFINITY));
        assertEquals($NaN, $add($NEG_INFINITY, $POS_INFINITY));
        assertEquals($NEG_INFINITY, $div($ONE, $neg($ZERO)));
        assertEquals($neg(0), $div($ONE, $NEG_INFINITY));
        assertEquals($neg($ZERO), $add($neg($ZERO), $neg($ZERO)));
        assertEquals($ZERO, $sub($neg($ZERO), $neg($ZERO)));
        assertEquals($neg($ZERO), Dec32.$sqrt($neg($ZERO)));
        assertEquals($NaN, Dec32.$sqrt($neg($ONE)));
        assertThrows(ArithmeticException.class, () -> Dec32.$exponent($NaN));
        assertThrows(ArithmeticException.class, () -> Dec32.$significand($POS_INFINITY));
    }

    @Test
    void ecstasyOrdering() {
        assertTrue(Dec32.$compare($NaN, $NEG_INFINITY) < 0);
        assertTrue(Dec32.$compare($neg($ONE), $NEG_INFINITY) > 0);
        assertTrue(Dec32.$equals($neg($NaN), $NaN));
        assertFalse(Dec32.$isEqual($NaN, $NaN));
        assertTrue(Dec32.$equals($ONE, $parse("1.0000")));
        assertEquals(Dec32.$hashCode($ONE), Dec32.$hashCode($parse("1.0000")));
        for (int q = -101; q <= 90; ++q) {
            int zero = Dec32.$of(true, 0, q);
            assertTrue(Dec32.$negative(zero));
            assertEquals(0, Dec32.$signum(zero));
            assertTrue(Dec32.$equals($ZERO, zero));
            assertEquals(Dec32.$hashCode($ZERO), Dec32.$hashCode(zero));
        }
    }

    @Test
    void moduloAndRemainders() {
        int seven = $parse("7");
        int three = $parse("3");
        assertEquals($parse("-1"), Dec32.$remainder($neg(seven), three));
        assertEquals($parse("2"), Dec32.$mod($neg(seven), three));
        assertEquals($parse("-2"), Dec32.$mod(seven, $neg(three)));
        assertEquals($parse("-1"), Dec32.$mod($neg(seven), $neg(three)));
        assertEquals($parse("1"), Dec32.$remainder($parse("1E96"), three));
        assertEquals($parse("3.333333E95"), Dec32.$quotient($parse("1E96"), three));
        assertEquals($parse("5.000000E95"), Dec32.$quotient($parse("1E96"), $parse("2")));
        assertEquals($POS_INFINITY, Dec32.$quotient($parse("1E96"), $parse("1E-101")));
        assertEquals($parse("1"), Dec32.$ieeeRemainder($parse("5"), $parse("2")));
        assertEquals($parse("-1"), Dec32.$ieeeRemainder(seven, $parse("2")));
        assertEquals($NaN, Dec32.$mod($ONE, $ZERO));
        assertEquals($ONE, Dec32.$remainder($ONE, $POS_INFINITY));
    }

    @Test
    void unboundedIntegerConversions() {
        assertEquals(0, Number.convD32toIN($parse("-0E90"), null)[0]);
        assertEquals(-123_456_700_000_000_000L,
                Number.convD32toIN($parse("-1.234567E17"), null)[0]);
        long[] words = Number.convD32toIN($parse("1.234567E19"), null);
        assertEquals(Long.parseUnsignedLong("12345670000000000000"), words[0]);
        assertEquals(0, words[1]);
    }

    @Test
    void integralRoundingAndConversions() {
        int half = $parse("-2.5");
        assertEquals($parse("-3"), Dec32.$round(half));
        assertEquals($parse("-2"), Dec32.$round(half, RoundingMode.HALF_EVEN));
        assertEquals($parse("2"), Dec32.$round($parse("2.1")));
        assertEquals($parse("-3"), Dec32.$floor(half));
        assertEquals($parse("-2"), Dec32.$ceil(half));
        assertEquals($neg($ZERO), Dec32.$ceil($parse("-0.001")));
        assertEquals(-2, Dec32.$toLong(half));
        assertEquals(-128,
                Dec32.$toInteger($parse("128"), 8, true, false, RoundingMode.DOWN));
        assertEquals(255, Dec32.$toInteger($neg($ONE), 8, false, false, RoundingMode.DOWN));
        assertThrows(ArithmeticException.class, () ->
                Dec32.$toInteger($parse("128"), 8, true, true, RoundingMode.DOWN));
        assertThrows(ArithmeticException.class, () -> Dec32.$toLong($NaN));
        for (String invalid : new String[] {"", ".", "+", "e2", "1e-", "1.2.3", "NaNx", "xNaN"}) {
            assertThrows(NumberFormatException.class, () -> $parse(invalid));
        }
    }
}
