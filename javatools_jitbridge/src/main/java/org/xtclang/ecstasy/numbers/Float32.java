package org.xtclang.ecstasy.numbers;

import java.math.BigDecimal;
import java.math.MathContext;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

/**
 * Native Float32 wrapper.
 */
public class Float32 extends BinaryFPNumber {
    /**
     * Construct an Ecstasy Float32 object.
     *
     * @param value  the 32-bit float value
     */
    private Float32(float value) {
        $value = value;
    }

    public final float $value;

    public static Float32 $box(float value) {
        return new Float32(value);
    }

    @Override
    public String toString(Ctx ctx) {
        return String.of(ctx, Float.toString($value));
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(float thi$, Ctx ctx) {
        return String.of(ctx, Float.toString(thi$));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(float thi$, Ctx ctx) {
        return Float.toString(thi$).length();
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public static AppenderᐸCharᐳ appendTo$p(float thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        for (char c : Float.toString(thi$).toCharArray()) {
            appender = appender.add$p(ctx, c);
        }
        return appender;
    }

    @Override
    public BigDecimal $toBigDecimal() {
        return new BigDecimal(Float.toString($value), MathContext.DECIMAL32);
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

    // ----- conversion ----------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Int8 toInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt8$FP$p(float thi$, Ctx ctx,
                                  boolean checkBounds, boolean dfltCheckBounds,
                                  Rounding direction) {
        return $box(thi$).toInt8$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt16$FP$p(float thi$, Ctx ctx,
                                   boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return $box(thi$).toInt16$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt32$FP$p(float thi$, Ctx ctx,
                                   boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return $box(thi$).toInt32$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt64$FP$p(float thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return $box(thi$).toInt64$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt128$FP$p(float thi$, Ctx ctx,
                                     boolean checkBounds, boolean dfltCheckBounds,
                                     Rounding direction) {
        return $box(thi$).toInt128$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toNibble$FP$p(float thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return $box(thi$).toNibble$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt8$FP$p(float thi$, Ctx ctx,
                                   boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return $box(thi$).toUInt8$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt16$FP$p(float thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return $box(thi$).toUInt16$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt32$FP$p(float thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return $box(thi$).toUInt32$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt64$FP$p(float thi$, Ctx ctx,
                                     boolean checkBounds, boolean dfltCheckBounds,
                                     Rounding direction) {
        return $box(thi$).toUInt64$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt128$FP$p(float thi$, Ctx ctx,
                                      boolean checkBounds, boolean dfltCheckBounds,
                                      Rounding direction) {
        return $box(thi$).toUInt128$FP$p(ctx, checkBounds, dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    public static IntN toIntN$FP$p(float thi$, Ctx ctx, Rounding direction) {
        return $box(thi$).toIntN$FP(ctx, direction);
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    public static UIntN toUIntN$FP$p(float thi$, Ctx ctx, Rounding direction) {
        return $box(thi$).toUIntN$FP(ctx, direction);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    public static int toDec32$p(float thi$, Ctx ctx) {
        if (Float.isFinite(thi$)) {
            return Dec32.$toIntBits(ctx, $box(thi$).$toBigDecimal());
        }
        return Float.isInfinite(thi$)
                ? Float.floatToRawIntBits(thi$) < 0 ? Dec32.$NEG_INFINITY : Dec32.$POS_INFINITY
                : Dec32.$NaN;
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public static long toDec64$p(float thi$, Ctx ctx) {
        if (Float.isFinite(thi$)) {
            return Dec64.$toLongBits(ctx, $box(thi$).$toBigDecimal());
        }
        return Float.isInfinite(thi$)
                ? Float.floatToRawIntBits(thi$) < 0 ? Dec64.$NEG_INFINITY : Dec64.$POS_INFINITY
                : Dec64.$NaN;
    }

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     */
    public static long toDec128$p(float thi$, Ctx ctx) {
        if (Float.isFinite(thi$)) {
            return Dec128.$toLongBits(ctx, $box(thi$).$toBigDecimal());
        }
        ctx.i0 = Float.isInfinite(thi$)
                ? Float.floatToRawIntBits(thi$) < 0
                        ? Dec128.$NEG_INFINITY_HIGH
                        : Dec128.$POS_INFINITY_HIGH
                : Dec128.$NaN_HIGH;
        return 0L;
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float toFloat32$p(float thi$, Ctx ctx) {
        return thi$;
    }

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double toFloat64$p(float thi$, Ctx ctx) {
        return Float.isFinite(thi$)
                ? $box(thi$).$toBigDecimal().doubleValue()
                : thi$;
    }
}
