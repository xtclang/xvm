package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Random;

import org.junit.jupiter.api.Test;

import org.xtclang.ecstasy.numbers.FPNumber.Rounding;

import org.xvm.javajit.Ctx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FPConvertibleTest {
    private final Ctx ctx = new Ctx(null, null);

    @Test
    void binaryValuesKeepPrecisionAndSign() {
        check(Float32.$box(16_777_216), new BigDecimal(16_777_216));
        check(Float32.$box(Math.nextUp(1.0f)), new BigDecimal(Math.nextUp(1.0f)));
        check(Float64.$box(Math.nextUp(1.0)), new BigDecimal(Math.nextUp(1.0)));
        check(Float64.$box(Double.MIN_VALUE), new BigDecimal(Double.MIN_VALUE));
        check(Float64.$box(Double.MAX_VALUE), new BigDecimal(Double.MAX_VALUE));
        check(Float64.$box(1.0000015), new BigDecimal(1.0000015));
        check(Float16.$box(1), new BigDecimal(Float.float16ToFloat((short) 1)));
        check(BFloat16.$box(1), new BigDecimal(Float.intBitsToFloat(1 << 16)));

        for (FPConvertible zero : new FPConvertible[] {Float16.$box(0x8000), BFloat16.$box(0x8000),
                Float32.$box(-0.0f), Float64.$box(-0.0)}) {
            assertEquals(-0.0f, zero.toFloat32$p(ctx));
            assertEquals(-0.0, zero.toFloat64$p(ctx));
            assertEquals(Dec32.$neg(Dec32.$ZERO), zero.toDec32$p(ctx));
            assertEquals(Dec64.$neg(Dec64.$ZERO), zero.toDec64$p(ctx));
            assertEquals(0, zero.toDec128$p(ctx));
            assertEquals(Dec128.$NEG_ZERO_MS64BITS, ctx.i0);
        }
        assertTrue(Float.isNaN(Float32.$box(Float.NaN).toFloat32$p(ctx)));
        assertEquals(Double.NEGATIVE_INFINITY,
                Float64.$box(Double.NEGATIVE_INFINITY).toFloat64$p(ctx));
    }

    @Test
    void binaryExponentsRoundOnceAtEachDecimalWidth() {
        Random random = new Random(754);
        for (int field = 0; field < 2047; ++field) {
            long bits = (long) field << 52 | random.nextLong() & ((1L << 52) - 1);
            double d = Double.longBitsToDouble(bits);
            check(Float64.$box(d), new BigDecimal(d));
        }
    }

    @Test
    void integerConversionsRoundOnlyOnce() {
        check(UInt32.$box(-1), new BigDecimal("4294967295"));
        check(UInt64.$box(-1), new BigDecimal("18446744073709551615"));
        check(Int64.$box(Long.MIN_VALUE), BigDecimal.valueOf(Long.MIN_VALUE));
        BigInteger modulus = BigInteger.ONE.shiftLeft(128);
        check(Int128.$box(0, Long.MIN_VALUE), new BigDecimal(modulus.shiftRight(1).negate()));
        check(UInt128.$box(-1, -1), new BigDecimal(modulus.subtract(BigInteger.ONE)));

        // one bit beyond a Float32 midpoint; going through double loses the deciding bit
        long high = 1L << 32 | 1L << 8;
        check(Int128.$box(1, high), new BigDecimal(Int128.$toBigInteger(1, high)));

        Random random = new Random(754);
        for (int i = 0; i < 256; ++i) {
            long lo = random.nextLong();
            long hi = random.nextLong();
            BigInteger value = Int128.$toBigInteger(lo, hi);
            check(Int128.$box(lo, hi), new BigDecimal(value));
            check(UInt128.$box(lo, hi), new BigDecimal(value.mod(modulus)));
        }
    }

    @Test
    void primitiveAndBoxedConversionsAgree() {
        for (float f : new float[] {-0.0f, 0.1f, 1000.456f, Float.MIN_VALUE, Float.MAX_VALUE,
                Float.NEGATIVE_INFINITY, Float.NaN}) {
            FPConvertible box = Float32.$box(f);
            assertEquals(box.toDec32$p(ctx), Float32.toDec32$p(f, ctx));
            assertEquals(box.toDec64$p(ctx), Float32.toDec64$p(f, ctx));
            long lo = box.toDec128$p(ctx);
            long hi = ctx.i0;
            assertEquals(lo, Float32.toDec128$p(f, ctx));
            assertEquals(hi, ctx.i0);
        }

        for (double d : new double[] {-0.0, 0.1, 1000.456, Double.MIN_VALUE, Double.MAX_VALUE,
                Double.POSITIVE_INFINITY, Double.NaN}) {
            FPConvertible box = Float64.$box(d);
            assertEquals(box.toDec32$p(ctx), Float64.toDec32$p(d, ctx));
            assertEquals(box.toDec64$p(ctx), Float64.toDec64$p(d, ctx));
            long lo = box.toDec128$p(ctx);
            long hi = ctx.i0;
            assertEquals(lo, Float64.toDec128$p(d, ctx));
            assertEquals(hi, ctx.i0);
        }
    }

    @Test
    void decimal128OnEitherSideOfBinaryMidpoints() {
        Random random = new Random(754);
        for (int field = 0; field < 2047; ++field) {
            long bits = (long) field << 52 | random.nextLong() & ((1L << 52) - 1);
            double d = Double.longBitsToDouble(bits);
            BigDecimal halfUlp = new BigDecimal(Math.ulp(d)).divide(BigDecimal.TWO);
            BigDecimal midpoint = new BigDecimal(d).add(halfUlp);
            BigDecimal rounded = midpoint.round(MathContext.DECIMAL128);
            checkBinary(rounded);
            checkBinary(rounded.add(rounded.ulp()));
            checkBinary(rounded.subtract(rounded.ulp()));
        }
        checkBinary(new BigDecimal("1.797693134862315807937289714053034E308"));
        checkBinary(new BigDecimal("1.797693134862315807937289714053035E308"));
        checkBinary(new BigDecimal("2.470328229206232720882843964341106E-324"));
        checkBinary(new BigDecimal("2.470328229206232720882843964341107E-324"));
    }

    private void checkBinary(BigDecimal value) {
        long lo = Dec128.$parse(value.toString(), ctx);
        long hi = ctx.i0;
        assertEquals(value.doubleValue(), Dec128.$toDouble(lo, hi));
        assertEquals(value.floatValue(), Dec128.$toFloat(lo, hi));
    }

    @Test
    void fixedWidthIntegersRetainLowBitsAndRoundOnlyOnce() {
        for (double d : new double[] {0x1p63, -0x1p63, Math.nextDown(0x1p64), -0x1p127,
                0x1p128, -0x1.123456789ap160, Double.MAX_VALUE}) {
            BigInteger exact = new BigDecimal(d).toBigIntegerExact();
            long lo = Float64.toInt128$FP$p(d, ctx, false, false, null);
            assertEquals(exact.longValue(), lo);
            assertEquals(exact.shiftRight(64).longValue(), ctx.i0);
            assertEquals(exact.longValue(), Float64.$box(d).toInt64$FP$p(ctx, false, false, null));
        }

        for (String s : new String[] {"1E19", "1E38", "-1E38", "3E38", "-7E85", "1E128",
                "1234567890123456789012345678901234E4", "999999999999999999.5"}) {
            DecimalFPNumber[] values = {Dec32.$box(Dec32.$parse(s)), Dec64.$box(Dec64.$parse(s)),
                    Dec128.$box(Dec128.$parse(s, ctx), ctx.i0)};
            for (DecimalFPNumber value : values) {
                if (value.$isInfinite()) {
                    continue;
                }
                MathContext precision = value instanceof Dec32 ? MathContext.DECIMAL32
                        : value instanceof Dec64 ? MathContext.DECIMAL64 : MathContext.DECIMAL128;
                BigInteger exact = new BigDecimal(s, precision)
                        .setScale(0, RoundingMode.HALF_UP).toBigIntegerExact();
                long lo = value.toInt128$FP$p(ctx, false, false, Rounding.TiesToAway.$INSTANCE);
                assertEquals(exact.longValue(), lo);
                assertEquals(exact.shiftRight(64).longValue(), ctx.i0);
                if (exact.signum() >= 0 && exact.bitLength() <= 128) {
                    lo = value.toUInt128$FP$p(ctx, true, false, Rounding.TiesToAway.$INSTANCE);
                    assertEquals(exact.longValue(), lo);
                    assertEquals(exact.shiftRight(64).longValue(), ctx.i0);
                }
            }
        }
    }

    @Test
    void mixedDecimalWidthsCompareWithoutNarrowing() {
        Dec32 a = Dec32.$box(Dec32.$parse("1.00"));
        Dec64 b = Dec64.$box(Dec64.$parse("1.000000000000001"));
        Dec128 c = Dec128.$box(Dec128.$parse("1.000000000000001000000000000000001", ctx), ctx.i0);
        assertTrue(a.$compareForObjectOrder(b) < 0);
        assertTrue(c.$compareForObjectOrder(b) > 0);
        assertTrue(b.$compareForObjectOrder(c) < 0);
        Dec128 one = Dec128.$box(Dec128.$parse("1", ctx), ctx.i0);
        assertEquals(0, a.$compareForObjectOrder(one));
        assertFalse(a.$isSameValue(one));
        assertTrue(a.$isSameValue(Dec128.$box(Dec128.$parse("1.00", ctx), ctx.i0)));
        assertFalse(Dec32.$box(Dec32.$parse("-0")).$isSameValue(Dec64.$box(Dec64.$ZERO)));
        assertEquals(0, Dec32.$box(Dec32.$NEG_INFINITY)
                .$compareForObjectOrder(Dec128.$box(0, Dec128.$NEG_INFINITY_HIGH)));
    }

    private void check(FPConvertible value, BigDecimal exact) {
        assertEquals(exact.floatValue(), value.toFloat32$p(ctx));
        assertEquals(exact.doubleValue(), value.toFloat64$p(ctx));
        String text = exact.toString();
        assertEquals(Dec32.$parse(text), value.toDec32$p(ctx));
        assertEquals(Dec64.$parse(text), value.toDec64$p(ctx));
        long lo = Dec128.$parse(text, ctx);
        long hi = ctx.i0;
        assertEquals(lo, value.toDec128$p(ctx));
        assertEquals(hi, ctx.i0);
    }
}
