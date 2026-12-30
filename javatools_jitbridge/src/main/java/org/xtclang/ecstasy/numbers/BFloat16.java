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
     * @param value  the raw BFloat16 bits
     */
    private BFloat16(short value) {
        $value = value;
    }

    public final short $value;

    public static BFloat16 $box(short value) {
        return new BFloat16(value);
    }

    @Override
    public String toString(Ctx ctx) {
        return toString$p($value, ctx);
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(short thi$, Ctx ctx) {
        return String.of(ctx, Float.toString($bf16ToFloat(thi$)));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(short thi$, Ctx ctx) {
        return Float.toString($bf16ToFloat(thi$)).length();
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        return appendTo$p($value, ctx, appender);
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public static AppenderᐸCharᐳ appendTo$p(short thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        for (char c : Float.toString($bf16ToFloat(thi$)).toCharArray()) {
            appender = appender.add$p(ctx, c);
        }
        return appender;
    }

    @Override
    public boolean $isInfinite() {
        return ($value & 0x7FFF) == 0x7F80;
    }

    @Override
    public boolean $isNaN() {
        return ($value & 0x7FFF) > 0x7F80;
    }

    @Override
    public boolean $isSigned() {
        return $value < 0;
    }

    @Override
    public BigDecimal $toBigDecimal() {
        return new BigDecimal($bf16ToFloat($value));
    }

    // ----- conversion ----------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float toFloat32$p(short thi$, Ctx ctx) {
        return $bf16ToFloat(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double toFloat64$p(short thi$, Ctx ctx) {
        return $bf16ToFloat(thi$);
    }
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
}
