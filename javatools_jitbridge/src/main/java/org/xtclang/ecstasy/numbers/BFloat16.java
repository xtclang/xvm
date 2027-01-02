package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.type.Number;

/**
 * Native BFloat16 wrapper.
 */
public class BFloat16 extends BinaryFPNumber {
    /**
     * Construct an Ecstasy BFloat16 object.
     *
     * @param value  the raw BFloat16 bits
     */
    private BFloat16(int value) {
        $value = (short) value;
    }

    public final short $value;

    public static BFloat16 $box(int value) {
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
    public static String toString$p(int thi$, Ctx ctx) {
        return String.of(ctx, Float.toString($bf16ToFloat(thi$)));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(int thi$, Ctx ctx) {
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
    public static AppenderᐸCharᐳ appendTo$p(int thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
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

    // ----- conversion ----------------------------------------------------------------------------

    @Override
    public float toFloat32$p(Ctx ctx) {
        return toFloat32$p($value, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float toFloat32$p(int thi$, Ctx ctx) {
        return $bf16ToFloat(thi$);
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return toFloat64$p($value, ctx);
    }

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double toFloat64$p(int thi$, Ctx ctx) {
        return $bf16ToFloat(thi$);
    }
    /**
     * Convert a 16-bit "brain float" value to a "full precision" 32-bit float.
     *
     * @param bf16  the 16-bit "brain float" floating point value sign-extended to a Java int
     *
     * @return a 32-bit Java float
     */
    public static float $bf16ToFloat(int bf16) {
        return Number.convB16bftoB32(bf16);
    }

    /**
     * Convert a "full precision" 32-bit Java float to a 16-bit "brain float" floating point value.
     *
     * @param fp32  a 32-bit float
     *
     * @return a 16-bit "brain float" floating point value sign-extended to a Java int
     */
    public static int $floatToBf16(float fp32) {
        return Number.convB32toB16bf(fp32);
    }
}
