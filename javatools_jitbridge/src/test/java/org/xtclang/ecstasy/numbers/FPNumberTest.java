package org.xtclang.ecstasy.numbers;

import org.junit.jupiter.api.Test;

import org.xtclang.ecstasy.OutOfBounds;
import org.xtclang.ecstasy.nException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FPNumberTest {
    @Test
    void nonfiniteConversionsRaiseEcstasyOutOfBounds() {
        FPNumber[] values = {
            Float8e4.$box(0xFF), Float8e5.$box(0x7D), Float8e5.$box(0xFC),
            Float16.$box(Float.floatToFloat16(Float.NaN)),
            BFloat16.$box(BFloat16.$floatToBf16(Float.NEGATIVE_INFINITY)),
            Float32.$box(Float.POSITIVE_INFINITY), Float64.$box(Double.NaN),
            Dec32.$box(Dec32.$NaN), Dec64.$box(Dec64.$NEG_INFINITY),
            Dec128.$box(0, Dec128.$NEG_INFINITY_HIGH)
        };
        for (FPNumber value : values) {
            outOfBounds(() -> value.toInt64$FP$p(null, false, false, null));
            outOfBounds(() -> value.toUInt8$FP$p(null, true, false, null));
            outOfBounds(() -> value.toNibble$FP$p(null, false, false, null));
            outOfBounds(() -> value.toIntN$FP(null, null));
            outOfBounds(() -> value.toUIntN$FP(null, null));
        }

        outOfBounds(() -> Float8e4.$toUInt8(0xFF, null, true, false, null));
        outOfBounds(() -> Float8e5.$toUInt8(0xFC, null, true, false, null));
        outOfBounds(() -> Dec32.toInt64$FP$p(Dec32.$NaN, null, false, false, null));
        outOfBounds(() -> Dec64.toUInt8$FP$p(Dec64.$NEG_INFINITY, null, true, false, null));
        outOfBounds(() -> Dec128.toInt64$FP$p(0, Dec128.$NEG_INFINITY_HIGH, null, false, false, null));
    }

    @Test
    void boxedIntegerBoundsMatchPrimitiveConversions() {
        FPNumber n = Dec32.$box(Dec32.$parse("128"));
        assertEquals(128, n.toUInt8$FP$p(null, true, false, null));
        assertEquals(-128, n.toInt8$FP$p(null, false, false, null));
        assertEquals(-128, n.toInt8$FP$p(null, true, true, null));
        outOfBounds(() -> n.toInt8$FP$p(null, true, false, null));

        FPNumber minimum = Dec64.$box(Dec64.$parse("-128"));
        assertEquals(-128, minimum.toInt8$FP$p(null, true, false, null));
        outOfBounds(() -> minimum.toUInt8$FP$p(null, false, false, null));

        // The unsigned check precedes truncation for values between -1 and 0.
        FPNumber fraction = Float8e4.$box(Float8e4.$toBits(-0.5f));
        assertEquals(0, fraction.toInt8$FP$p(null, true, false, null));
        outOfBounds(() -> fraction.toUInt8$FP$p(null, false, false, null));
        outOfBounds(() -> Float8e4.$toUInt8(Float8e4.$toBits(-0.5f), null, false, false, null));
    }

    private static void outOfBounds(Runnable conversion) {
        nException thrown = assertThrows(nException.class, conversion::run);
        assertInstanceOf(OutOfBounds.class, thrown.exception);
    }
}
