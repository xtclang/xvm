package org.xtclang.ecstasy.numbers;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import java.math.RoundingMode;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import org.xvm.javajit.Ctx;

import org.xvm.type.Number;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NumericConversionTest {
    private static final Set<String> UNSUPPORTED = Set.of("BN", "DN");

    private final Ctx ctx = new Ctx(null, null);

    @Test
    void pairCoverage() throws ReflectiveOperationException {
        String[] codes = {"U1", "U4", "I8", "U8", "I16", "U16", "I32", "U32", "I64", "U64",
                "I128", "U128", "IN", "UN", "B8e4", "B8e5", "B16", "B16bf", "B32", "B64",
                "B128", "BN", "D32", "D64", "D128", "DN"};
        Set<String> methods = new HashSet<>();
        for (Method method : Number.class.getDeclaredMethods()) {
            if (method.getName().startsWith("conv")) {
                assertTrue(Modifier.isStatic(method.getModifiers()));
                assertTrue(Modifier.isPublic(method.getModifiers()));
                assertTrue(methods.add(method.getName()), method.getName());
                if (!method.getName().contains("DPD")) {
                    checkOne(method);
                }
            }
        }
        for (String from : codes) {
            for (String to : codes) {
                if (!from.equals(to)) {
                    String method = "conv" + from + "to" + to;
                    assertTrue(methods.remove(method), method);
                }
            }
        }
        for (String decimal : new String[] {"D32", "D64", "D128", "DN"}) {
            assertTrue(methods.remove("conv" + decimal + "toDPD"));
            assertTrue(methods.remove("convDPDto" + decimal));
        }
        assertTrue(methods.isEmpty());
    }

    /**
     * The value one is representable in every pair, including Bit. Exercise every
     * primitive signature, its optional arguments and both words of wide results.
     */
    private void checkOne(Method method) throws ReflectiveOperationException {
        String name = method.getName();
        int split = name.indexOf("to");
        String from = name.substring(4, split);
        String to = name.substring(split + 2);

        boolean stub = UNSUPPORTED.contains(from) || UNSUPPORTED.contains(to);
        Object[] args = new Object[method.getParameterCount()];
        args[0] = one(from);
        int i = 1;
        if (from.endsWith("128")) {
            args[i++] = from.equals("B128") || from.equals("D128") ? ctx.i0 : 0L;
        }
        if (to.endsWith("128")) {
            args[i++] = stub ? null : ctx;
        }
        if (i < args.length && method.getParameterTypes()[i] == boolean.class) {
            args[i] = true;
        }
        if (stub) {
            InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                    () -> method.invoke(null, args), name);
            Throwable cause = assertInstanceOf(UnsupportedOperationException.class,
                    thrown.getCause(), name);
            assertEquals(name, cause.getMessage());
            return;
        }

        ctx.i0 = Long.MIN_VALUE;
        Object actual = method.invoke(null, args);
        long hi = ctx.i0;
        Object expected = one(to);
        if (expected instanceof long[] words) {
            assertArrayEquals(words, org.xvm.type.IntN.trim((long[]) actual), name);
        } else {
            assertEquals(expected, actual, name);
        }
        if (to.endsWith("128")) {
            assertEquals(to.equals("B128") || to.equals("D128") ? ctx.i0 : 0, hi, name);
        }
    }

    private Object one(String type) {
        return switch (type) {
            case "B8e4"  -> 0x38;
            case "B8e5"  -> 0x3C;
            case "B16"   -> 0x3C00;
            case "B16bf" -> 0x3F80;
            case "B32"   -> 1.0f;
            case "B64"   -> 1.0;
            case "B128"  -> Float128.one$p(ctx);
            case "BN"    -> new long[] {Double.doubleToRawLongBits(1.0)};
            case "DN"    -> new long[] {Dec64.$ONE};
            case "D32"   -> Dec32.$ONE;
            case "D64"   -> Dec64.$ONE;
            case "D128"  -> Dec128.$parse("1", ctx);
            case "IN", "UN" -> new long[] {1};
            case "I64", "U64", "I128", "U128" -> 1L;
            default -> 1;
        };
    }

    @Test
    void checkedAndUnchecked() {
        assertEquals(65535, Number.convI8toU16(-1, false));
        assertThrows(ArithmeticException.class, () -> Number.convI8toU16(-1, true));
        assertThrows(ArithmeticException.class, () -> Number.convU64toI64(Long.MIN_VALUE, true));
        assertEquals(-1, Number.convU128toI8(-1, -1, false));
        assertThrows(ArithmeticException.class, () -> Number.convU128toI8(-1, -1, true));
        assertThrows(ArithmeticException.class, () -> Number.convI128toU128(-1, -1, null, true));
        assertEquals(-1, Number.convU64toI128(-1, ctx));
        assertEquals(0, ctx.i0);
        assertEquals(-1, Number.convI8toI128(-1, ctx));
        assertEquals(-1, ctx.i0);
    }

    @Test
    void highWordAndSign() {
        long[] u = {-1, -1};
        long[] i = Number.convU128toIN(-1, -1);
        assertArrayEquals(new long[] {-1, -1, 0}, i);
        assertEquals(-1, Number.convINtoU128(i, ctx, true));
        assertEquals(-1, ctx.i0);
        assertThrows(ArithmeticException.class, () -> Number.convINtoI128(i, null, true));
        assertThrows(ArithmeticException.class, () -> Number.convUNtoI128(u, null, true));
        assertArrayEquals(new long[] {Long.MIN_VALUE, 0},
                Number.convU64toIN(Long.MIN_VALUE));
        assertEquals("340282366920938463463374607431768211455", UIntN.$box(u).toString());
        assertEquals("-1", IntN.$box(u).toString());
        assertEquals("340282366920938463463374607431768211455", IntN.$box(i).toString());
    }

    @Test
    void beyond128Bits() {
        long[] words = Number.convB64toIN(-0x1p200, null);
        assertArrayEquals(new long[] {0, 0, 0, -256}, words);
        assertEquals(-0x1p200, Number.convINtoB64(words));
        assertThrows(ArithmeticException.class, () -> Number.convINtoI128(words, null, true));
        long lo = Dec128.$parse("1E+1000", ctx);
        long hi = ctx.i0;
        long[] power = Number.convD128toIN(lo, hi, null);
        assertEquals("1" + "0".repeat(1000), IntN.$box(power).toString());
        long back = Number.convINtoD128(power, ctx);
        assertEquals(0, Dec128.$compare(lo, hi, back, ctx.i0));
        assertEquals(Double.POSITIVE_INFINITY, Number.convINtoB64(power));
    }

    @Test
    void narrowWithoutDoubleRounding() {
        long halfway = (1L << 62) + (1L << 54);
        int lower = (127 + 62) << 7;
        assertEquals(lower, Number.convI64toB16bf(halfway));
        assertEquals(lower + 1, Number.convI64toB16bf(halfway + 1));
        assertEquals((short) (0x8000 | lower + 1), Number.convI64toB16bf(-halfway - 1));
        assertEquals(lower + (64 << 7) + 1, Number.convU128toB16bf(1, halfway));
        assertEquals(0x7F80, Number.convU128toB16bf(-1, -1));
        assertEquals(0x3C01, Number.convB64toB16(Math.nextUp(1.0 + 0x1p-11)));
    }

    @Test
    void quadIntegerPrecision() {
        // 2^112 + 1 requires every bit of binary128 precision
        long hi = 0x406F_0000_0000_0000L;
        assertEquals(1, Number.convI128toB128(1, 1L << 48, ctx));
        assertEquals(hi, ctx.i0);
        assertEquals(1, Float128.$box(1, hi).toInt128$FP$p(ctx, true, false, null));
        assertEquals(1L << 48, ctx.i0);
        assertEquals(1, Number.convB128toI64(1, hi, false, null));
        assertThrows(ArithmeticException.class, () -> Number.convB128toI64(1, hi, true, null));

        // UInt128.MaxValue rounds up to 2^128
        assertEquals(0, Number.convU128toB128(-1, -1, ctx));
        assertEquals(0x407F_0000_0000_0000L, ctx.i0);
        assertThrows(ArithmeticException.class, () ->
                Number.convB128toU128(0, 0x407F_0000_0000_0000L, null, true, null));
        assertEquals(0, Number.convI128toB128(0, Long.MIN_VALUE, ctx));
        assertEquals(0xC07E_0000_0000_0000L, ctx.i0);
        assertEquals(0, Number.convB128toI128(0, ctx.i0, ctx, true, null));
        assertEquals(Long.MIN_VALUE, ctx.i0);
    }

    @Test
    void quadIntegerRounding() {
        long half = 0x3FFE_0000_0000_0000L;
        assertEquals(0, Number.convB128toI32(0, half, true, RoundingMode.HALF_EVEN));
        assertEquals(1, Number.convB128toI32(1, half, true, RoundingMode.HALF_EVEN));
        assertEquals(1, Number.convB128toI32(0, half, true, RoundingMode.HALF_UP));
        assertEquals(-1, Number.convB128toI32(1, Long.MIN_VALUE, true,
                RoundingMode.FLOOR));
        assertEquals(1, Number.convB128toI32(1, 0, true, RoundingMode.CEILING));
        assertThrows(ArithmeticException.class, () ->
                Number.convB128toU64(0, Long.MIN_VALUE, false, null));

        // the value just below 2^63 rounds to a positive IntN with a second word
        assertArrayEquals(new long[] {Long.MIN_VALUE, 0},
                Number.convB128toIN(-1, 0x403D_FFFF_FFFF_FFFFL,
                        RoundingMode.HALF_EVEN));
        long[] words = {0, 0, 0, -256};
        assertEquals(0, Number.convINtoB128(words, ctx));
        assertEquals(0xC0C7_0000_0000_0000L, ctx.i0);
        assertArrayEquals(words, Number.convB128toIN(0, ctx.i0, null));
    }

    @Test
    void quadBinaryRounding() {
        long one = 0x3FFF_0000_0000_0000L;
        long half = 1L << 59;
        assertEquals(1.0, Number.convB128toB64(half, one));
        assertEquals(Math.nextUp(1.0), Number.convB128toB64(half + 1, one));
        assertEquals(Math.nextUp(1.0f), Number.convB128toB32(1, one | (1L << 24)));
        assertEquals(0x3C01, Number.convB128toB16(1, one | (1L << 37)));
        assertEquals(0x3F81, Number.convB128toB16bf(1, one | (1L << 40)));
        assertEquals(0x39, Number.convB128toB8e4(1, one | (1L << 44)));
        assertEquals(0x3D, Number.convB128toB8e5(1, one | (1L << 45)));

        long tiny = (16383L - 1075) << 48;
        assertEquals(0.0, Number.convB128toB64(0, tiny));
        assertEquals(Double.MIN_VALUE, Number.convB128toB64(1, tiny));
        assertEquals(0, Number.convB64toB128(Double.MIN_VALUE, ctx));
        assertEquals(tiny + (1L << 48), ctx.i0);
        assertEquals(0x7E, Number.convB128toB8e4(-1, 0x7FFE_FFFF_FFFF_FFFFL));
    }

    @Test
    void quadDecimalRange() {
        long tenth = Dec128.$pack(ctx, false, 0, 1, -1);
        assertEquals(0x9999_9999_9999_999AL, Number.convD128toB128(tenth, ctx.i0, ctx));
        assertEquals(0x3FFB_9999_9999_9999L, ctx.i0);

        // 2^-16494 rounded to 34 decimal digits
        long lo = Number.convB128toD128(1, 0, ctx);
        assertEquals(-4999, Dec128.$getExponent(ctx.i0));
        assertEquals(6_475_175_119_438_025L, Dec128.$upper(lo, ctx.i0));
        assertEquals(110_924_438_958_227_647L, Dec128.$low(lo, ctx.i0));
        assertEquals(1, Number.convD128toB128(lo, ctx.i0, ctx));
        assertEquals(0, ctx.i0);

        lo = Dec128.$pack(ctx, true, 0, 1, 5000);
        assertEquals(0, Number.convD128toB128(lo, ctx.i0, ctx));
        assertEquals(0xFFFF_0000_0000_0000L, ctx.i0);
        assertEquals(-0.0, Number.convB128toB64(0, Long.MIN_VALUE));
        assertEquals(Dec32.$neg(Dec32.$ZERO), Number.convB128toD32(0, Long.MIN_VALUE));
        assertTrue(Dec64.$isNaN(Number.convB128toD64(1, 0x7FFF_0000_0000_0000L)));
    }

    @Test
    void wordArithmetic() {
        IntN a = IntN.$box(new long[] {-1, -1, 0});
        IntN b = IntN.$box(new long[] {3, 1});
        IntN product = a.mul(ctx, b);
        assertEquals(a.toString(), product.div(ctx, b).toString());
        assertEquals("0", product.remainder(ctx, a).toString());
        assertEquals("-17", product.neg(ctx).sub(ctx, IntN.$box(17)).remainder(ctx, b).toString());
        assertEquals("340282366920938463463374607431768211456", a.nextValue(ctx).toString());
        assertEquals("-340282366920938463463374607431768211456",
                a.neg(ctx).prevValue(ctx).toString());
        assertEquals("18446744073709551616", UIntN.$box(-1).nextValue(ctx).toString());
    }
}
