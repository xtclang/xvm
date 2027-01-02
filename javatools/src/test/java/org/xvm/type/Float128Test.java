package org.xvm.type;

import java.math.RoundingMode;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Float128Test {
    private static final long ONE = 0x3FFF_0000_0000_0000L;

    @Test
    void arithmeticWithoutJit() {
        Decimal128.Result out = new Decimal128.Result();
        long three = Number.convI64toB128(3, out);
        long third = Float128.div(out, 0, ONE, three, out.getHigh());
        assertEquals(0x3FFD_5555_5555_5555L, out.getHigh());
        assertEquals(0x5555_5555_5555_5555L, third);

        long next = Float128.nextUp(0, ONE, out);
        long ulp  = Float128.sub(out, next, out.getHigh(), 0, ONE);
        assertEquals(0, ulp);
        assertEquals(ONE - (112L << 48), out.getHigh());
    }

    @Test
    void roundOnce() {
        Decimal128.Result out = new Decimal128.Result();
        // The first value is exactly halfway between one and its successor.
        String tie = "0x1.0000_0000_0000_0000_0000_0000_0000_8";
        assertEquals(0, DecimalN.parse(tie + "p0").toFloat128(out));
        assertEquals(ONE, out.getHigh());
        assertEquals(1, DecimalN.parse(tie + "0000_0000_0000_0001p0").toFloat128(out));
        assertEquals(ONE, out.getHigh());
        assertEquals(0, DecimalN.parse("-0.0").toFloat128(out));
        assertEquals(Long.MIN_VALUE, out.getHigh());
    }

    @Test
    void checkedConversions() {
        Decimal128.Result out = new Decimal128.Result();
        long lo = Number.convB64toB128(10.5, out);
        long hi = out.getHigh();
        assertEquals(10, Number.convB128toI8(lo, hi, true, RoundingMode.HALF_EVEN));
        assertEquals(11, Number.convB128toI8(lo, hi, true, RoundingMode.HALF_UP));
        assertThrows(ArithmeticException.class, () -> Number.convB128toI8(0, ONE + (7L << 48),
                true, RoundingMode.DOWN));
    }
}
