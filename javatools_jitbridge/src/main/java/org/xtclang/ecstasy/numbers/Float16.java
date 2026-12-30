package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

/**
 * Native Float16 wrapper.
 */
public class Float16 extends BinaryFPNumber {
    /**
     * Construct an Ecstasy Float16 object.
     *
     * @param value  the raw Float16 bits
     */
    private Float16(short value) {
        $value = value;
    }

    public final short $value;

    public static Float16 $box(short value) {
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
    public static String toString$p(short thi$, Ctx ctx) {
        return String.of(ctx, Float.toString(Float.float16ToFloat(thi$)));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(short thi$, Ctx ctx) {
        return Float.toString(Float.float16ToFloat(thi$)).length();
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
        for (char c : Float.toString(Float.float16ToFloat(thi$)).toCharArray()) {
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

    @Override
    public BigDecimal $toBigDecimal() {
        return new BigDecimal(Float.float16ToFloat($value));
    }

    // ----- conversion ----------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float toFloat32$p(short thi$, Ctx ctx) {
        return Float.float16ToFloat(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double toFloat64$p(short thi$, Ctx ctx) {
        return Float.float16ToFloat(thi$);
    }
}
