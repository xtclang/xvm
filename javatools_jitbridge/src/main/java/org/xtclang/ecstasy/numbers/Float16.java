package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.type.Number;

/**
 * Native Float16 wrapper.
 */
public class Float16 extends BinaryFPNumber {
    /**
     * Construct an Ecstasy Float16 object.
     *
     * @param value  the raw Float16 bits
     */
    private Float16(int value) {
        $value = (short) value;
    }

    public final short $value;

    public static Float16 $box(int value) {
        return new Float16(value);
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
        return String.of(ctx, Float.toString(Number.convB16toB32(thi$)));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(int thi$, Ctx ctx) {
        return Float.toString(Number.convB16toB32(thi$)).length();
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
        for (char c : Float.toString(Number.convB16toB32(thi$)).toCharArray()) {
            appender = appender.add$p(ctx, c);
        }
        return appender;
    }

    @Override
    public boolean $isInfinite() {
        return ($value & 0x7FFF) == 0x7C00;
    }

    @Override
    public boolean $isNaN() {
        return ($value & 0x7FFF) > 0x7C00;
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
        return Number.convB16toB32(thi$);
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
        return Number.convB16toB32(thi$);
    }
}
