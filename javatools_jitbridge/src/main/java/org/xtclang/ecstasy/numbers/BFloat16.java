package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.constants.BFloat16Constant;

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
        $value = $narrow(value);
    }

    public final float $value;

    public static BFloat16 $box(float value) {
        return new BFloat16(value);
    }

    public static float $narrow(float value) {
        return BFloat16Constant.toFloat(BFloat16Constant.toHalf(value));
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
    public boolean $isInfinite() {
        return Float.isInfinite($value);
    }

    @Override
    public boolean $isNaN() {
        return Float.isNaN($value);
    }

    @Override
    public boolean $isSigned() {
        return Float.floatToRawIntBits($value) < 0;
    }

    @Override
    public BigDecimal $toBigDecimal() {
        return new BigDecimal($value);
    }

    // ----- conversion ----------------------------------------------------------------------------

    public static float toFloat32$p(float thi$, Ctx ctx) {
        return thi$;
    }

    public static double toFloat64$p(float thi$, Ctx ctx) {
        return thi$;
    }
}
