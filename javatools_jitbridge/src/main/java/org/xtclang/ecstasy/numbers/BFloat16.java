package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

/**
 * Native BFloat16 wrapper.
 */
public class BFloat16 extends BinaryFPNumber {
    /**
     * Construct an Ecstasy BFloat16 object.
     *
     * @param value  the 32-bit float value
     */
    private BFloat16(float value) {
        // TODO this class should use short, not float
        $value = $narrow(value);
    }

    public final float $value;

    public static BFloat16 $box(float value) {
        return new BFloat16(value);
    }

    public static float $narrow(float value) {
        return BFloat16.$bf16ToFloat(BFloat16.$floatToBf16(value));
    }

    @Override
    public String toString(Ctx ctx) {
        return String.of(ctx, Float.toString($value));
    }

    public static String toString$p(float thi$, Ctx ctx) {
        return String.of(ctx, Float.toString(thi$));
    }

    public static long estimateStringLength$p(float thi$, Ctx ctx) {
        return Float.toString(thi$).length();
    }

    public AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        return appendTo$p($value, ctx, appender);
    }

    public static AppenderᐸCharᐳ appendTo$p(float thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        for (char c : Float.toString(thi$).toCharArray()) {
            appender = appender.add$p(ctx, c);
        }
        return appender;
    }

    @Override
    public BigDecimal $toBigDecimal() {
        return new BigDecimal($value);
    }

    // ----- conversion ----------------------------------------------------------------------------

    /**
     * Convert a 16-bit "brain float" value to a "full precision" 32-bit float.
     *
     * @param bf16  the 16-bit "brain float" floating point value stored in a 16-bit Java short
     *
     * @return a 32-bit Java float
     */
    public static float $bf16ToFloat(short bf16) {
        return Float.intBitsToFloat(((int) bf16) << 16);
    }

    /**
     * Convert a "full precision" 32-bit Java float to a 16-bit "brain float" floating point value.
     *
     * @param fp32  a 32-bit float
     *
     * @return a 16-bit "brain float" floating point value stored in a 16-bit Java short
     */
    public static short $floatToBf16(float fp32) {
        // note: floatToRawIntBits() rather than floatToIntBits(), because the latter collapses
        // every NaN onto the canonical positive 0x7FC00000 and would thus lose the sign
        final int nBits = Float.floatToRawIntBits(fp32);
        if ((nBits & 0xFFFF) == 0) {
            return (short) (nBits >>> 16);
        }

        if (Float.isNaN(fp32)) {
            // truncating a NaN could leave an all-1s exponent with an empty significand, which is
            // an infinity; keep the quiet bit so that it stays a NaN
            return (short) (nBits >>> 16 | 0x0040);
        }

        // a BFloat16 is the top half of a float, so encoding is a truncation, and rounding it to
        // nearest with ties to even is a matter of adding half an LSB plus the LSB itself before
        // truncating. Overflow carries into the exponent and on into an infinity, as it should.
        //
        // NOTE: this used to multiply the value by 1.001957f, described as a "magic number [that]
        // rounds the result instead of truncating it". Scaling is not rounding: it happens to
        // leave exactly representable values alone, so round trips looked clean, but it moved
        // 12.5% of the values that actually need rounding to the wrong neighbor.
        return (short) (nBits + 0x7FFF + (nBits >>> 16 & 0x1) >>> 16);
    }

    public static float toFloat32$p(float thi$, Ctx ctx) {
        return thi$;
    }

    public static double toFloat64$p(float thi$, Ctx ctx) {
        return thi$;
    }
}
