package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

import java.util.Random;

import org.junit.jupiter.api.Test;

import org.xtclang.ecstasy.numbers.FPNumber.Rounding;

import org.xvm.javajit.Ctx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Decimal128MathTest {
    private record Bits(long lo, long hi) {}

    private final Ctx ctx = new Ctx(null, null);

    private Bits result(long low) {
        Bits bits = new Bits(low, ctx.i0);
        // make a missing high-word write visible on the next call
        ctx.i0 = 0xABCD_0123_4567_89EFL;
        return bits;
    }

    private Bits parse(String text) {
        return result(Dec128.$parse(text, ctx));
    }

    private void assertResult(String expected, long low) {
        Bits actual = result(low);
        assertEquals(parse(expected), actual, expected);
    }

    @Test
    void unsignedLongConversion() {
        for (long value : new long[] {0, 1, 999_999_999_999_999_999L, 1_000_000_000_000_000_000L,
                Long.MAX_VALUE, Long.MIN_VALUE, -1}) {
            assertResult(Long.toUnsignedString(value), Dec128.$fromUnsignedLong(ctx, value));
        }
    }

    @Test
    void canonicalEncodingsAndSign() {
        Bits zero = parse("0");
        Bits x = parse("888");
        assertTrue(Dec128.$isCanonical(x.lo, x.hi));
        assertFalse(Dec128.$isCanonical(x.lo | 0x300, x.hi));
        assertEquals(x, result(Dec128.$canonical(ctx, x.lo | 0x300, x.hi)));
        assertFalse(Dec128.$isCanonical(1, Dec128.$POS_INFINITY_HIGH));
        assertFalse(Dec128.$isCanonical(0, Dec128.$NaN_HIGH | 1L << 50));
        assertEquals(0, Dec128.$signum(zero.lo, zero.hi));
        assertEquals(1, Dec128.$signum(x.lo, x.hi));
        assertResult("-888", Dec128.$copySign(ctx, x.lo, x.hi, Dec128.$NEG_ZERO_MS64BITS));
        assertResult("-888", Dec128.$of(ctx, true, BigInteger.valueOf(888), 0));
    }

    @Test
    void interchange() {
        assertEquals(new Bits(0, 0x2208_0000_0000_0000L), parse("0"));
        assertEquals(new Bits(1, 0x2208_0000_0000_0000L), parse("1"));
        // the declet for 123 spans bits 60 through 69
        assertEquals(new Bits(0x3000_0000_0000_0000L, 0x2208_0000_0000_000AL),
                parse("123000000000000000000"));
        assertEquals(new Bits(1, 0), parse("1E-6176"));
        assertEquals(new Bits(0xF3FC_FF3F_CFF3_FCFFL, 0x77FF_CFF3_FCFF_3FCFL),
                parse("9.999999999999999999999999999999999E6144"));

        for (int q : new int[] {-6176, -6143, -1, 0, 1, 6111}) {
            Bits x = parse("-9876543210987654321098765432109876E" + q);
            String rendered = Dec128.$toString(x.lo, x.hi);
            assertEquals(rendered.length(), Dec128.$stringLength(x.lo, x.hi));
            assertEquals(x, parse(rendered));
        }
    }

    @Test
    void bytesAreMostSignificantFirstAcrossWords() {
        Dec128 value = Dec128.$box(0xF8F9_FAFB_FCFD_FEFFL, 0xF0F1_F2F3_F4F5_F6F7L);
        for (int i = 0; i < 16; ++i) {
            assertEquals(0xF0 + i, value.$getByte(i));
        }
        assertThrows(IllegalArgumentException.class, () -> value.$getByte(-1));
        assertThrows(IllegalArgumentException.class, () -> value.$getByte(16));
    }

    @Test
    void decimalHeadersAcrossWidths() {
        // vary the sign, combination field and signaling bit with all trailing digits zero
        for (int header = 0; header < 128; ++header) {
            int     bits32 = header << 25;
            long    bits64 = (long) header << 57;
            int     g      = (header >>> 1) & 31;
            boolean zero   = g == 0 || g == 8 || g == 16;
            assertEquals(zero, Dec32.$isZero(bits32));
            assertEquals(zero, Dec64.$isZero(bits64));
            assertEquals(zero, Dec128.$isZero(0, bits64));
            assertEquals(g < 30, Dec64.finite$get$p(bits64, ctx));
            assertEquals(g == 30, Dec64.infinity$get$p(bits64, ctx));
            assertEquals(g == 31, Dec64.NaN$get$p(bits64, ctx));

            for (DecimalFPNumber value : new DecimalFPNumber[] {
                    Dec32.$box(bits32), Dec64.$box(bits64), Dec128.$box(0, bits64)}) {
                assertEquals(zero, value.$isZero());
                assertEquals(g < 30, value.$isFinite());
                assertEquals(g == 30, value.$isInfinite());
                assertEquals(g == 31, value.$isNaN());
                assertEquals(g == 31 && (header & 1) != 0, value.$isSignalingNaN());
                assertEquals(g == 31 && (header & 1) == 0, value.$isQuietNaN());
            }
        }
        assertFalse(Dec128.$isZero(1, Dec128.$POS_ZERO_MS64BITS));
        assertFalse(Dec128.$isZero(0, Dec128.$NEG_ZERO_MS64BITS | 1));
    }

    @Test
    void splitAndCompare() {
        Bits x = parse("-98.76543210987654321098765432109876");
        BigInteger coefficient = new BigInteger("9876543210987654321098765432109876");
        assertTrue(Dec128.$split(x.lo, x.hi, ctx));
        assertEquals(coefficient.longValue(), ctx.i0);
        assertEquals(coefficient.shiftRight(64).longValue(), ctx.i1);
        assertEquals(-32, ctx.i2);

        Bits y = parse("-98.76543210987654321098765432109875");
        assertTrue(Dec128.$compare(x.lo, x.hi, y.lo, y.hi) < 0);
        assertFalse(Dec128.$equals(x.lo, x.hi, y.lo, y.hi));
        Bits a = parse("1");
        Bits b = parse("1.000000000000000000000000000000000");
        assertTrue(Dec128.$equals(a.lo, a.hi, b.lo, b.hi));
    }

    @Test
    void finiteArithmetic() {
        Bits one   = parse("1");
        Bits three = parse("3");
        Bits a     = parse("0.10");
        Bits b     = parse("0.2");
        assertResult("0.30", Dec128.$add(ctx, a.lo, a.hi, b.lo, b.hi));
        assertResult("0.3333333333333333333333333333333333",
                Dec128.$div(ctx, one.lo, one.hi, three.lo, three.hi));

        Bits half = parse("5E-35");
        Bits over = parse("5.000000000000000000000000000000001E-35");
        assertResult("1.000000000000000000000000000000000",
                Dec128.$sub(ctx, one.lo, one.hi, half.lo, half.hi));
        assertResult("0.9999999999999999999999999999999999",
                Dec128.$sub(ctx, one.lo, one.hi, over.lo, over.hi));
    }

    @Test
    void wideProductAndCancellation() {
        Bits a = parse("1.000000000000000000000000000000001");
        Bits b = parse("0.999999999999999999999999999999999");
        Bits c = parse("-1");
        // intermediate rounding of the 66-digit product would lose the result
        assertResult("-1E-66", Dec128.$fma(a.lo, a.hi, ctx, b.lo, b.hi, c.lo, c.hi));

        Random random = new Random(754);
        for (int i = 0; i < 512; ++i) {
            BigInteger left  = new BigInteger(112, random);
            BigInteger right = new BigInteger(112, random);
            Bits x = parse(left.toString());
            Bits y = parse(right.toString());
            assertResult(left.multiply(right).toString(), Dec128.$mul(ctx, x.lo, x.hi, y.lo, y.hi));
        }
    }

    @Test
    void quotientModuloAndRemainder() {
        Bits x = parse("-1234567890123456789012345678901234");
        Bits y = parse("3");
        assertResult("2", Dec128.$mod(ctx, x.lo, x.hi, y.lo, y.hi));
        assertResult("-1", Dec128.$remainder(x.lo, x.hi, ctx, y.lo, y.hi));
        Bits quotient  = result(Dec128.$divrem(x.lo, x.hi, ctx, y.lo, y.hi));
        Bits remainder = new Bits(ctx.i1, ctx.i2);
        assertEquals(parse("-411522630041152263004115226300411"), quotient);
        assertEquals(parse("-1"), remainder);

        Bits large = parse("1E33");
        quotient  = result(Dec128.$divrem(x.lo, x.hi, ctx, large.lo, large.hi));
        remainder = new Bits(ctx.i1, ctx.i2);
        assertEquals(parse("-1"), quotient);
        assertEquals(parse("-234567890123456789012345678901234"), remainder);
    }

    @Test
    void exponentLimits() {
        Bits one      = parse("1");
        Bits two      = parse("2");
        Bits smallest = parse("1E-6176");
        Bits largest  = parse("9.999999999999999999999999999999999E6144");
        Bits infinity = parse("Infinity");
        assertEquals(infinity, result(Dec128.$mul(ctx, largest.lo, largest.hi, two.lo, two.hi)));
        assertEquals(largest, result(Dec128.$nextDown(infinity.lo, infinity.hi, ctx)));
        assertResult("0E-6176", Dec128.$div(ctx, smallest.lo, smallest.hi, two.lo, two.hi));
        assertResult("2E-6176", Dec128.$div(ctx, 3, 0, two.lo, two.hi));
        assertResult("1E-3088", Dec128.$sqrt(smallest.lo, smallest.hi, ctx));
        assertResult("0E-6176", Dec128.$scaleByPow(one.lo, one.hi, ctx, Long.MIN_VALUE));
        assertEquals(infinity, result(Dec128.$scaleByPow(one.lo, one.hi, ctx, Long.MAX_VALUE)));
        assertResult("1.000000000000000000000000000000001", Dec128.$nextUp(one.lo, one.hi, ctx));
        assertResult("0.9999999999999999999999999999999999",
                Dec128.$nextDown(one.lo, one.hi, ctx));
    }

    @Test
    void signedZeroAndNonFiniteValues() {
        Bits zero = parse("0");
        Bits neg  = result(Dec128.$neg(ctx, zero.lo, zero.hi));
        Bits one  = parse("1");
        Bits inf  = parse("Infinity");
        Bits nan  = parse("-sNaN987654321098765432109876543210987");
        assertEquals(parse("-0"), neg);
        assertTrue(Dec128.$equals(zero.lo, zero.hi, neg.lo, neg.hi));
        assertResult("-Infinity", Dec128.$div(ctx, one.lo, one.hi, neg.lo, neg.hi));
        assertResult("NaN", Dec128.$div(ctx, zero.lo, zero.hi, zero.lo, zero.hi));
        assertResult("NaN", Dec128.$mul(ctx, zero.lo, zero.hi, inf.lo, inf.hi));
        assertResult("-NaN987654321098765432109876543210987",
                Dec128.$add(ctx, nan.lo, nan.hi, one.lo, one.hi));
    }

    @Test
    void functions() {
        Bits one = parse("1");
        Bits two = parse("2");
        assertResult("1.414213562373095048801688724209698", Dec128.$sqrt(two.lo, two.hi, ctx));
        assertResult("1.259921049894873164767210607278228", Dec128.$cbrt(two.lo, two.hi, ctx));
        assertResult("2.718281828459045235360287471352662", Dec128.$exp(one.lo, one.hi, ctx));
        assertResult("0.6931471805599453094172321214581766", Dec128.$log(two.lo, two.hi, ctx));
        assertResult("0.8414709848078965066525023216302990", Dec128.$sin(one.lo, one.hi, ctx));
    }

    @Test
    void decimalRoundingDefaultsAcrossWidths() {
        for (String text : new String[] {"2.1", "2.5", "-2.1", "-2.5"}) {
            int  d32     = Dec32.$parse(text);
            long d64     = Dec64.$parse(text);
            Bits d128    = parse(text);
            int  sign    = text.startsWith("-") ? -1 : 1;
            int  nearest = sign * (text.endsWith("5") ? 3 : 2);
            assertEquals(Dec32.$fromLong(nearest), Dec32.$round(d32, ctx, null));
            assertEquals(Dec64.$fromLong(nearest), Dec64.$round(d64, ctx, null));
            assertResult(Integer.toString(nearest), Dec128.$round(d128.lo, d128.hi, ctx, null));

            for (DecimalFPNumber value : new DecimalFPNumber[] {
                    Dec32.$box(d32), Dec64.$box(d64), Dec128.$box(d128.lo, d128.hi)}) {
                assertEquals(BigInteger.valueOf(2 * sign), value.$toBigInteger(null));
                assertEquals(BigInteger.valueOf(2 * sign),
                        value.$toBigInteger(Rounding.TiesToEven.$INSTANCE));
                assertEquals(BigInteger.valueOf(nearest),
                        value.$toBigInteger(Rounding.TiesToAway.$INSTANCE));
            }
        }
    }

    @Test
    void roundingAndIntegerConversions() {
        Rounding even = Rounding.TiesToEven.$INSTANCE;
        Rounding away = Rounding.TiesToAway.$INSTANCE;
        Bits tie = parse("-18446744073709551658.5");
        assertResult("-18446744073709551658", Dec128.$round(tie.lo, tie.hi, ctx, even));
        assertResult("-18446744073709551659", Dec128.$round(tie.lo, tie.hi, ctx, away));
        assertEquals(-43, Dec128.toInt128$FP$p(tie.lo, tie.hi, ctx, true, false, away));
        assertEquals(-2, ctx.i0);
        Bits unsigned = parse("18446744073709551658.1");
        assertEquals(42, Dec128.toUInt128$FP$p(unsigned.lo, unsigned.hi, ctx, true, false, away));
        assertEquals(1, ctx.i0);
        Bits max = parse("18446744073709551615");
        assertEquals(-1, Dec128.toUInt64$FP$p(max.lo, max.hi, ctx, true, false, even));
    }

    @Test
    void binaryConversions() {
        Bits zero = parse("-0");
        assertEquals(-0.0f, Dec128.$toFloat(zero.lo, zero.hi));
        assertEquals(-0.0, Dec128.$toDouble(zero.lo, zero.hi));
        // each input exceeds a binary midpoint by one unit in the last decimal place
        Bits a = parse("16777217.00000000000000000000000001");
        Bits b = parse("9007199254740993.000000000000000001");
        assertEquals(16_777_218f, Dec128.$toFloat(a.lo, a.hi));
        assertEquals(9_007_199_254_740_994d, Dec128.$toDouble(b.lo, b.hi));
    }

    @Test
    void alignedRemainders() {
        Random random = new Random(128);
        for (int i = 0; i < 1000; ++i) {
            BigInteger a = new BigInteger(112, random);
            BigInteger b = new BigInteger(1 + i % 111, random).add(BigInteger.ONE);
            BigInteger[] qr = a.divideAndRemainder(b);
            Bits x = parse(a.toString());
            Bits y = parse(b.toString());
            assertResult(qr[1].toString(), Dec128.$remainder(x.lo, x.hi, ctx, y.lo, y.hi));
            int cmp = qr[1].shiftLeft(1).compareTo(b);
            BigInteger nearest = cmp > 0 || cmp == 0 && qr[0].testBit(0)
                    ? qr[1].subtract(b) : qr[1];
            assertResult(nearest.toString(), Dec128.$ieeeRemainder(x.lo, x.hi, ctx, y.lo, y.hi));
            assertResult(a.negate().mod(b).toString(),
                    Dec128.$mod(ctx, x.lo, x.hi ^ Long.MIN_VALUE, y.lo, y.hi));
        }
    }

    @Test
    void divisionWithNarrowAndWideDivisors() {
        Random random = new Random(754);
        for (int i = 0; i < 2500; ++i) {
            BigDecimal a = new BigDecimal(new BigInteger(112, random), random.nextInt(-8, 9));
            BigInteger divisor = new BigInteger(i % 2 == 0 ? 59 : 112, random).setBit(0);
            BigDecimal b = new BigDecimal(divisor, random.nextInt(-8, 9));
            Bits x = parse(a.toString());
            Bits y = parse(b.toString());
            assertResult(a.divide(b, MathContext.DECIMAL128).toString(),
                    Dec128.$div(ctx, x.lo, x.hi, y.lo, y.hi));
            assertEquals(a.stripTrailingZeros().hashCode(), Dec128.$hashCode(x.lo, x.hi));
        }
    }

    @Test
    void maximumAdjustedExponents() {
        assertEquals(Dec32.$parse("1E96"), Dec32.$toIntBits(ctx, new BigDecimal("1E96")));
        assertEquals(Dec64.$parse("-1E384"), Dec64.$toLongBits(ctx, new BigDecimal("-1E384")));
        assertResult("1E6144", Dec128.$toLongBits(ctx, new BigDecimal("1E6144")));
    }

    @Test
    void decimalConversions() {
        Bits a = parse("1.234566500000000000000000000000001");
        Bits b = parse("1.234567890123456500000000000000001");
        assertEquals(Dec32.$parse("1.234567"), Dec128.toDec32$p(a.lo, a.hi, ctx));
        assertEquals(Dec64.$parse("1.234567890123457"), Dec128.toDec64$p(b.lo, b.hi, ctx));
        for (String text : new String[] {"-0.00", "1E-398", "9.999999999999999E384", "-NaN42"}) {
            long bits = Dec64.$parse(text);
            Bits wide = result(Dec64.toDec128$p(bits, ctx));
            assertEquals(bits, Dec128.toDec64$p(wide.lo, wide.hi, ctx));
        }
    }
}
