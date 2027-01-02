package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.type.Number;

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
        return (int) $integer(thi$, ctx, 8, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt16$FP$p(float thi$, Ctx ctx,
                                   boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return (int) $integer(thi$, ctx, 16, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt32$FP$p(float thi$, Ctx ctx,
                                   boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return (int) $integer(thi$, ctx, 32, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt64$FP$p(float thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return $integer(thi$, ctx, 64, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt128$FP$p(float thi$, Ctx ctx,
                                     boolean checkBounds, boolean dfltCheckBounds,
                                     Rounding direction) {
        return $integer(thi$, ctx, 128, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toNibble$FP$p(float thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return (int) $integer(thi$, ctx, 4, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt8$FP$p(float thi$, Ctx ctx,
                                   boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return (int) $integer(thi$, ctx, 8, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt16$FP$p(float thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return (int) $integer(thi$, ctx, 16, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt32$FP$p(float thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return (int) $integer(thi$, ctx, 32, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt64$FP$p(float thi$, Ctx ctx,
                                     boolean checkBounds, boolean dfltCheckBounds,
                                     Rounding direction) {
        return $integer(thi$, ctx, 64, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt128$FP$p(float thi$, Ctx ctx,
                                      boolean checkBounds, boolean dfltCheckBounds,
                                      Rounding direction) {
        return $integer(thi$, ctx, 128, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    public static IntN toIntN$FP$p(float thi$, Ctx ctx, Rounding direction) {
        return IntN.$box($words(thi$, ctx, true, direction));
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    public static UIntN toUIntN$FP$p(float thi$, Ctx ctx, Rounding direction) {
        return UIntN.$box($words(thi$, ctx, false, direction));
    }

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    public static int toDec32$p(float thi$, Ctx ctx) {
        return Number.convB32toD32(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public static long toDec64$p(float thi$, Ctx ctx) {
        return Number.convB32toD64(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     */
    public static long toDec128$p(float thi$, Ctx ctx) {
        return Number.convB32toD128(thi$, ctx);
    }

    @Override
    public float toFloat32$p(Ctx ctx) {
        return $value;
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float toFloat32$p(float thi$, Ctx ctx) {
        return thi$;
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return $value;
    }

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double toFloat64$p(float thi$, Ctx ctx) {
        return Number.convB32toB64(thi$);
    }
}
