package org.xtclang.ecstasy.numbers;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import org.xtclang.ecstasy.OutOfBounds;
import org.xtclang.ecstasy.nException;

import org.xtclang.ecstasy.numbers.FPNumber.Rounding;

import org.xvm.javajit.Ctx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

class Float8MathTest {
    private final Ctx ctx = new Ctx(null, null);

    /**
     * Build the representable values from their significands and exponents. Binary search
     * the exact midpoints to round a result, independently of the runtime's bit conversions.
     */
    private enum Format {
        E4(3, 7, 0x7E),
        E5(2, 15, 0x7B);

        final double[] values = new double[256];
        final double[] midpoints;

        Format(int fractionBits, int bias, int maxFinite) {
            int unit = 1 << fractionBits;
            for (int i = 0; i < 128; i++) {
                int field = i / unit;
                int coeff = i % unit + (field == 0 ? 0 : unit);
                double x = i <= maxFinite
                        ? Math.scalb((double) coeff, Math.max(1, field) - bias - fractionBits)
                        : i == 0x7C ? Double.POSITIVE_INFINITY : Double.NaN;
                values[i] = x;
                values[i | 0x80] = Math.copySign(x, -1.0);
            }

            // E4 saturates at 448. E5 overflows at the midpoint between 57344 and 65536.
            midpoints = new double[maxFinite == 0x7E ? maxFinite : maxFinite + 1];
            for (int i = 0; i < maxFinite; i++) {
                midpoints[i] = (values[i] + values[i + 1]) / 2;
            }
            if (midpoints.length > maxFinite) {
                midpoints[maxFinite] = 61_440;
            }
        }

        int nearest(double value) {
            int index = Arrays.binarySearch(midpoints, Math.abs(value));
            int code = Double.isNaN(value) ? 0x7F : index < 0 ? ~index : index + (index & 1);
            return (byte) (Double.doubleToRawLongBits(value) < 0 ? code | 0x80 : code);
        }

        double neighbor(double x, boolean up) {
            double result = Double.NaN;
            for (double candidate : values) {
                if ((up ? candidate > x : candidate < x) &&
                        (Double.isNaN(result) || (up ? candidate < result : candidate > result))) {
                    result = candidate;
                }
            }
            if (result == 0) {
                return Math.copySign(0.0, x);
            }
            return Double.isNaN(result) ? x : result;
        }

        double modulo(double x, double y) {
            if (!Double.isFinite(x) || !Double.isFinite(y) || y == 0) {
                return Double.NaN;
            }
            double r = x - Math.floor(x / y) * y;
            if (r == 0) {
                return Math.copySign(0.0, y);
            }
            // the divisor is excluded even when it would be the nearest representable value
            return nearest(r) == nearest(y) ? neighbor(y, y < 0) : r;
        }

        int fromDouble(double x) {
            return this == E4 ? Float8e4.$fromDouble(x) : Float8e5.$fromDouble(x);
        }

        int fromFloat(float x) {
            return this == E4 ? Float8e4.$toBits(x) : Float8e5.$toBits(x);
        }

        void check(String op, int x, double expected, int actual) {
            check(op, x, 0, expected, actual);
        }

        void check(String op, int x, long y, double expected, int actual) {
            if (actual != (byte) actual || (Double.isNaN(expected)
                    ? !Double.isNaN(values[actual & 255])
                    : nearest(expected) != actual)) {
                fail("%s %s on 0x%02X (argument %d) expected %s, got 0x%02X (%s)"
                        .formatted(this, op, x, y, expected, actual, values[actual & 255]));
            }
        }
    }

    @Test
    void allEncodings() {
        for (Format f : Format.values()) {
            boolean e4 = f == Format.E4;
            for (int i = 0; i < 256; i++) {
                int x = (byte) i;
                double a = f.values[i];
                String label = "%s 0x%02X".formatted(f, i);

                if (e4) {
                    assertSame(Float8e4.$box(x), Float8e4.$box(x), label);
                    assertEquals(x, Float8e4.$box(x).$value, label);
                    assertEquals(x, Float8e4.$toFloat8e4(x), label);
                    assertEquals(Format.E5.nearest(a), Float8e4.$toFloat8e5(x), label);
                } else {
                    assertSame(Float8e5.$box(x), Float8e5.$box(x), label);
                    assertEquals(x, Float8e5.$box(x).$value, label);
                    assertEquals(x, Float8e5.$toFloat8e5(x), label);
                    assertEquals(Format.E4.nearest(a), Float8e5.$toFloat8e4(x), label);
                }
                assertEquals(Double.isFinite(a), e4 ? Float8e4.$finite(x) : Float8e5.$finite(x),
                        label);
                assertEquals(Double.isInfinite(a),
                        e4 ? Float8e4.$infinity(x) : Float8e5.$infinity(x), label);
                assertEquals(Double.isNaN(a), e4 ? Float8e4.$NaN(x) : Float8e5.$NaN(x), label);

                float actual = e4 ? Float8e4.$toFloat(x) : Float8e5.$toFloat(x);
                assertEquals(Float.floatToRawIntBits((float) a), Float.floatToRawIntBits(actual),
                        label);
                int canonical = Double.isNaN(a) ? (x | 0x7F) : x;
                assertEquals(canonical, f.fromFloat((float) a), label);
                assertEquals(canonical, f.fromDouble(a), label);

                // sign operations preserve all payload bits, including noncanonical NaNs
                assertEquals((byte) (x ^ 0x80), e4 ? Float8e4.$neg(x) : Float8e5.$neg(x), label);
                assertEquals((x & 0x7F), e4 ? Float8e4.$abs(x) : Float8e5.$abs(x), label);
                f.check("nextUp", x, f.neighbor(a, true),
                        e4 ? Float8e4.$nextUp(x) : Float8e5.$nextUp(x));
                f.check("nextDown", x, f.neighbor(a, false),
                        e4 ? Float8e4.$nextDown(x) : Float8e5.$nextDown(x));
            }
        }
    }

    @Test
    void conversionMidpointsAndAdjacentValues() {
        for (Format f : Format.values()) {
            for (int sign : new int[] {0, Byte.MIN_VALUE}) {
                int s = sign == 0 ? 1 : -1;
                for (int i = 0; i < f.midpoints.length; i++) {
                    double d = f.midpoints[i];
                    float v = (float) d;
                    String label = f + " midpoint " + s * d;
                    int low  = (sign | i);
                    int high = (sign | (i + 1));
                    int tie  = (i & 1) == 0 ? low : high;
                    assertEquals(low, f.fromFloat(s * Math.nextDown(v)), label);
                    assertEquals(tie, f.fromFloat(s * v), label);
                    assertEquals(high, f.fromFloat(s * Math.nextUp(v)), label);
                    assertEquals(low, f.fromDouble(s * Math.nextDown(d)), label);
                    assertEquals(tie, f.fromDouble(s * d), label);
                    assertEquals(high, f.fromDouble(s * Math.nextUp(d)), label);
                }

                int overflow = (sign | (f == Format.E4 ? 0x7E : 0x7C));
                if (f == Format.E4) {
                    // 480 would occupy the NaN code, so both sides of 464 saturate
                    assertEquals(overflow, f.fromFloat(s * Math.nextDown(464.0f)));
                    assertEquals(overflow, f.fromFloat(s * Math.nextUp(464.0f)));
                    assertEquals(overflow, f.fromDouble(s * Math.nextDown(464.0)));
                    assertEquals(overflow, f.fromDouble(s * Math.nextUp(464.0)));
                    assertEquals(overflow, f.fromDouble(s * 480.0));
                }
                assertEquals(overflow, f.fromFloat(s * Float.MAX_VALUE));
                assertEquals(overflow, f.fromDouble(s * Double.MAX_VALUE));
                assertEquals(overflow, f.fromFloat(s * Float.POSITIVE_INFINITY));
                assertEquals(overflow, f.fromDouble(s * Double.POSITIVE_INFINITY));
                assertEquals(sign, f.fromFloat(s * Float.MIN_VALUE));
                assertEquals(sign, f.fromDouble(s * Double.MIN_VALUE));
            }
        }
    }

    @Test
    void boxedValuesAndDecimalRoundTrips() {
        for (Format f : Format.values()) {
            boolean e4 = f == Format.E4;
            for (int i = 0; i < 256; ++i) {
                int x = (byte) i;
                double value = f.values[i];
                FPNumber box = e4 ? Float8e4.$box(x) : Float8e5.$box(x);
                assertEquals((x & 0x80) != 0, box.$isSigned());
                assertEquals(Double.isNaN(value), box.$isNaN());
                assertEquals(Double.isInfinite(value), box.$isInfinite());
                assertEquals((float) value, e4 ? Float8e4.toFloat32$p(x, ctx)
                                               : Float8e5.toFloat32$p(x, ctx));
                assertEquals(value, e4 ? Float8e4.toFloat64$p(x, ctx)
                                       : Float8e5.toFloat64$p(x, ctx));
                String text = Float.toString((float) value);
                assertEquals(text, box.toString(null).toString());
                assertSame(box.toString(ctx), e4 ? Float8e4.toString$p(x, null)
                                                : Float8e5.toString$p(x, null));
                assertEquals(text.length(), e4 ? Float8e4.estimateStringLength$p(x, null)
                                               : Float8e5.estimateStringLength$p(x, null));
                if (Double.isFinite(value)) {
                    assertEquals(value, box.toFloat64$p(ctx));
                    assertArrayEquals(new long[] {(long) value}, box.$toWords(ctx, true, null));
                }

                int d32 = box.toDec32$p(ctx);
                long d64 = box.toDec64$p(ctx);
                long lo = box.toDec128$p(ctx);
                long hi = ctx.i0;
                int expected = Double.isNaN(value) ? (x | 0x7F) : x;
                assertEquals(expected, e4 ? Dec32.$toFloat8e4(d32) : Dec32.$toFloat8e5(d32));
                assertEquals(expected, e4 ? Dec64.$toFloat8e4(d64) : Dec64.$toFloat8e5(d64));
                assertEquals(expected, e4 ? Dec128.$toFloat8e4(lo, hi)
                                          : Dec128.$toFloat8e5(lo, hi));
            }
        }
    }

    @Test
    void unaryArithmeticAndRounding() {
        for (Format f : Format.values()) {
            boolean e4 = f == Format.E4;
            for (int i = 0; i < 256; i++) {
                int x = (byte) i;
                double a = f.values[i];
                f.check("sqrt", x, Math.sqrt(a), e4 ? Float8e4.$sqrt(x) : Float8e5.$sqrt(x));
                f.check("ceil", x, Math.ceil(a), e4 ? Float8e4.$ceil(x) : Float8e5.$ceil(x));
                f.check("floor", x, Math.floor(a), e4 ? Float8e4.$floor(x) : Float8e5.$floor(x));

                double away = Math.copySign(Math.floor(Math.abs(a) + 0.5), a);
                checkRound(f, x, null, away);
                checkRound(f, x, Rounding.TiesToAway.$INSTANCE, away);
                checkRound(f, x, Rounding.TiesToEven.$INSTANCE, Math.rint(a));
                checkRound(f, x, Rounding.TowardPositive.$INSTANCE, Math.ceil(a));
                checkRound(f, x, Rounding.TowardNegative.$INSTANCE, Math.floor(a));
                checkRound(f, x, Rounding.TowardZero.$INSTANCE,
                        Math.copySign(Math.floor(Math.abs(a)), a));

                // a shift of 34 already underflows or overflows every finite nonzero input
                for (int n = -34; n <= 34; n++) {
                    long shift = n == -34 ? Long.MIN_VALUE : n == 34 ? Long.MAX_VALUE : n;
                    f.check("scaleByPow", x, shift, Math.scalb(a, n),
                            e4 ? Float8e4.$scaleByPow(x, shift) : Float8e5.$scaleByPow(x, shift));
                }
            }
        }
    }

    private void checkRound(Format f, int x, Rounding mode, double expected) {
        String name = mode == null ? "default" : mode.getClass().getSimpleName();
        f.check(name, x, expected, f == Format.E4 ? Float8e4.$round(x, null, mode)
                                                 : Float8e5.$round(x, null, mode));
        // integer conversion defaults to truncation, even though round() defaults to ties away
        double a = f.values[x & 255];
        FPNumber box = f == Format.E4 ? Float8e4.$box(x) : Float8e5.$box(x);
        if (Double.isFinite(a)) {
            int integer = (int) (mode == null ? a : expected);
            assertArrayEquals(new long[] {integer}, box.$toWords(ctx, true, mode), name);
            IntN wide = f == Format.E4 ? Float8e4.$toIntN(x, ctx, mode)
                                      : Float8e5.$toIntN(x, ctx, mode);
            assertEquals(integer, wide.toInt32$p(ctx, true, false), name);
            assertEquals(integer, f == Format.E4
                    ? Float8e4.$toInt32(x, ctx, true, false, mode)
                    : Float8e5.$toInt32(x, ctx, true, false, mode), name);
        } else {
            assertThrows(nException.class, () -> box.$toWords(null, true, mode), name);
        }
    }

    @Test
    void signedIntegerConversions() {
        for (Format f : Format.values()) {
            boolean e4 = f == Format.E4;
            for (int i = 0; i < 256; i++) {
                int x = (byte) i;
                if (!Double.isFinite(f.values[i])) {
                    assertInstanceOf(OutOfBounds.class, assertThrows(nException.class, () -> {
                        if (e4) {
                            Float8e4.$toInt64(x, null, false, false, null);
                        } else {
                            Float8e5.$toInt64(x, null, false, false, null);
                        }
                    }).exception);
                    continue;
                }
                int n = (int) f.values[i];
                assertEquals((byte) n, e4 ? Float8e4.$toInt8(x, ctx, false, false, null)
                                          : Float8e5.$toInt8(x, ctx, false, false, null));
                assertEquals((short) n, e4 ? Float8e4.$toInt16(x, ctx, false, false, null)
                                           : Float8e5.$toInt16(x, ctx, false, false, null));
                assertEquals(n, e4 ? Float8e4.$toInt64(x, ctx, true, false, null)
                                   : Float8e5.$toInt64(x, ctx, true, false, null));
                ctx.i0 = Long.MIN_VALUE;
                assertEquals(n, e4 ? Float8e4.$toInt128(x, ctx, true, false, null)
                                   : Float8e5.$toInt128(x, ctx, true, false, null));
                assertEquals(n < 0 ? -1 : 0, ctx.i0);
                IntN wide = e4 ? Float8e4.$toIntN(x, ctx, null) : Float8e5.$toIntN(x, ctx, null);
                assertEquals(n, wide.toInt64$p(ctx, true, false));
            }
        }
        assertEquals(-128, Float8e4.$toInt8((byte) 0xF0, ctx, true, false, null));
        assertEquals(-32768, Float8e5.$toInt16((byte) 0xF8, ctx, true, false, null));
        assertThrows(nException.class,
                () -> Float8e4.$toInt8(0x70, null, true, false, null));
        assertThrows(nException.class,
                () -> Float8e5.$toInt16(0x78, null, true, false, null));
    }

    @Test
    void elementaryFunctions() {
        for (Format f : Format.values()) {
            boolean e4 = f == Format.E4;
            for (int i = 0; i < 256; i++) {
                int x = (byte) i;
                double a = f.values[i];
                double log2 = StrictMath.log(a) / StrictMath.log(2);
                // odd powers of two can give exact E5 rounding midpoints
                int exp = Math.getExponent(a);
                if (Double.isFinite(a) && a == Math.scalb(1.0, exp)) {
                    log2 = exp;
                }
                double asinh = StrictMath.log(Math.abs(a) + StrictMath.hypot(a, 1));
                double acosh = StrictMath.log(a + StrictMath.sqrt((a - 1) * (a + 1)));
                double atanh = (StrictMath.log1p(a) - StrictMath.log1p(-a)) / 2;
                f.check("cbrt", x, StrictMath.cbrt(a), e4 ? Float8e4.$cbrt(x) : Float8e5.$cbrt(x));
                f.check("exp", x, StrictMath.exp(a), e4 ? Float8e4.$exp(x) : Float8e5.$exp(x));
                f.check("log", x, StrictMath.log(a), e4 ? Float8e4.$log(x) : Float8e5.$log(x));
                f.check("log2", x, log2, e4 ? Float8e4.$log2(x) : Float8e5.$log2(x));
                f.check("log10", x, StrictMath.log10(a),
                        e4 ? Float8e4.$log10(x) : Float8e5.$log10(x));
                f.check("sin", x, StrictMath.sin(a), e4 ? Float8e4.$sin(x) : Float8e5.$sin(x));
                f.check("cos", x, StrictMath.cos(a), e4 ? Float8e4.$cos(x) : Float8e5.$cos(x));
                f.check("tan", x, StrictMath.tan(a), e4 ? Float8e4.$tan(x) : Float8e5.$tan(x));
                f.check("asin", x, StrictMath.asin(a), e4 ? Float8e4.$asin(x) : Float8e5.$asin(x));
                f.check("acos", x, StrictMath.acos(a), e4 ? Float8e4.$acos(x) : Float8e5.$acos(x));
                f.check("atan", x, StrictMath.atan(a), e4 ? Float8e4.$atan(x) : Float8e5.$atan(x));
                f.check("sinh", x, StrictMath.sinh(a), e4 ? Float8e4.$sinh(x) : Float8e5.$sinh(x));
                f.check("cosh", x, StrictMath.cosh(a), e4 ? Float8e4.$cosh(x) : Float8e5.$cosh(x));
                f.check("tanh", x, StrictMath.tanh(a), e4 ? Float8e4.$tanh(x) : Float8e5.$tanh(x));
                f.check("asinh", x, Math.copySign(asinh, a),
                        e4 ? Float8e4.$asinh(x) : Float8e5.$asinh(x));
                f.check("acosh", x, acosh, e4 ? Float8e4.$acosh(x) : Float8e5.$acosh(x));
                f.check("atanh", x, atanh, e4 ? Float8e4.$atanh(x) : Float8e5.$atanh(x));
                f.check("deg2rad", x, a * Math.PI / 180,
                        e4 ? Float8e4.$deg2rad(x) : Float8e5.$deg2rad(x));
                f.check("rad2deg", x, a * 180 / Math.PI,
                        e4 ? Float8e4.$rad2deg(x) : Float8e5.$rad2deg(x));
            }
        }
    }

    @Test
    void allOperandPairs() {
        for (Format f : Format.values()) {
            boolean e4 = f == Format.E4;
            for (int i = 0; i < 256; i++) {
                int x = (byte) i;
                double a = f.values[i];
                for (int j = 0; j < 256; j++) {
                    int y = (byte) j;
                    double b = f.values[j];

                    f.check("add", x, y, a + b, e4 ? Float8e4.$add(x, y) : Float8e5.$add(x, y));
                    f.check("sub", x, y, a - b, e4 ? Float8e4.$sub(x, y) : Float8e5.$sub(x, y));
                    f.check("mul", x, y, a * b, e4 ? Float8e4.$mul(x, y) : Float8e5.$mul(x, y));
                    f.check("div", x, y, a / b, e4 ? Float8e4.$div(x, y) : Float8e5.$div(x, y));
                    f.check("rem", x, y, a % b, e4 ? Float8e4.$remainder(x, y) : Float8e5.$remainder(x, y));
                    f.check("mod", x, y, f.modulo(a, b),
                            e4 ? Float8e4.$mod(x, y) : Float8e5.$mod(x, y));

                    ctx.i0 = Long.MIN_VALUE;
                    int quotient = e4 ? Float8e4.$divrem(x, ctx, y) : Float8e5.$divrem(x, ctx, y);
                    double q = a / b;
                    f.check("divrem quotient", x, y,
                            q < 0 ? Math.ceil(q) : Math.floor(q), quotient);
                    assertEquals((byte) ctx.i0, ctx.i0);
                    f.check("divrem remainder", x, y, a % b, (int) ctx.i0);

                    double power = a == 1 || a == -1 && Double.isInfinite(b)
                            ? 1 : StrictMath.pow(a, b);
                    f.check("pow", x, y, power, e4 ? Float8e4.$pow(x, y) : Float8e5.$pow(x, y));
                    f.check("atan2", x, y, StrictMath.atan2(b, a),
                            e4 ? Float8e4.$atan2(x, y) : Float8e5.$atan2(x, y));

                    // each pair of the three arguments occurs once; the exact finite product
                    // and sum span at most 48 bits, within binary64's precision
                    int z = (byte) (x + y);
                    f.check("fma", x, y, a * b + f.values[z & 255],
                            e4 ? Float8e4.$fma(x, y, z) : Float8e5.$fma(x, y, z));

                    int cmp = e4 ? Float8e4.$compare(x, y) : Float8e5.$compare(x, y);
                    if (Double.compare(a, b) != Integer.signum(cmp)) {
                        fail("%s compare(0x%02X, 0x%02X) returned %d".formatted(f, x, y, cmp));
                    }
                }
            }
        }
    }

    @Test
    void fusedMultiplyAddRoundsOnce() {
        // 1.125² - 1.25 is the smallest normal E4 value
        assertEquals(0x08, Float8e4.$fma(0x39, 0x39, (byte) 0xBA));

        // each product is exactly halfway; a float intermediate loses the tiny addend
        assertEquals(0x79, Float8e5.$fma(0x5A, 0x5A, 0x01));
        assertEquals(0x77, Float8e5.$fma(0x5A, 0x59, (byte) 0x81));

        // twice the largest finite value minus itself remains finite
        assertEquals(0x7E, Float8e4.$fma(0x7E, 0x40, (byte) 0xFE));
        assertEquals(0x7B, Float8e5.$fma(0x7B, 0x40, (byte) 0xFB));
    }
}
