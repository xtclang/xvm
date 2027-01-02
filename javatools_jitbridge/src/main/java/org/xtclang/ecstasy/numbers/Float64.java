package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.type.Number;

/**
 * Native Float64 wrapper.
 */
public class Float64 extends BinaryFPNumber {
    /**
     * Construct an Ecstasy Float64 object.
     *
     * @param value  the 64-bit double value
     */
    private Float64(double value) {
        $value = value;
    }

    public final double $value;

    public static Float64 $box(double value) {
        return new Float64(value);
    }

    @Override
    public String toString(Ctx ctx) {
        return String.of(ctx, Double.toString($value));
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(double thi$, Ctx ctx) {
        return String.of(ctx, Double.toString(thi$));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(double thi$, Ctx ctx) {
        return Double.toString(thi$).length();
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public static AppenderᐸCharᐳ appendTo$p(double thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        for (char c : Double.toString(thi$).toCharArray()) {
            appender = appender.add$p(ctx, c);
        }
        return appender;
    }

    @Override
    public boolean $isInfinite() {
        return Double.isInfinite($value);
    }

    @Override
    public boolean $isNaN() {
        return Double.isNaN($value);
    }

    @Override
    public boolean $isSigned() {
        return Double.doubleToRawLongBits($value) < 0L;
    }

    // ----- conversion ----------------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code Int8 toInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt8$FP$p(double thi$, Ctx ctx,
                                  boolean checkBounds, boolean dfltCheckBounds,
                                  Rounding direction) {
        return (int) $integer(thi$, ctx, 8, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt16$FP$p(double thi$, Ctx ctx,
                                   boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return (int) $integer(thi$, ctx, 16, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toInt32$FP$p(double thi$, Ctx ctx,
                                   boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return (int) $integer(thi$, ctx, 32, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt64$FP$p(double thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return $integer(thi$, ctx, 64, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toInt128$FP$p(double thi$, Ctx ctx,
                                     boolean checkBounds, boolean dfltCheckBounds,
                                     Rounding direction) {
        return $integer(thi$, ctx, 128, true,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toNibble$FP$p(double thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return (int) $integer(thi$, ctx, 4, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt8$FP$p(double thi$, Ctx ctx,
                                   boolean checkBounds, boolean dfltCheckBounds,
                                   Rounding direction) {
        return (int) $integer(thi$, ctx, 8, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt16$FP$p(double thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return (int) $integer(thi$, ctx, 16, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static int toUInt32$FP$p(double thi$, Ctx ctx,
                                    boolean checkBounds, boolean dfltCheckBounds,
                                    Rounding direction) {
        return (int) $integer(thi$, ctx, 32, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt64$FP$p(double thi$, Ctx ctx,
                                     boolean checkBounds, boolean dfltCheckBounds,
                                     Rounding direction) {
        return $integer(thi$, ctx, 64, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)}
     */
    public static long toUInt128$FP$p(double thi$, Ctx ctx,
                                      boolean checkBounds, boolean dfltCheckBounds,
                                      Rounding direction) {
        return $integer(thi$, ctx, 128, false,
                checkBounds && !dfltCheckBounds, direction);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    public static IntN toIntN$FP$p(double thi$, Ctx ctx, Rounding direction) {
        return IntN.$box($words(thi$, ctx, true, direction));
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    public static UIntN toUIntN$FP$p(double thi$, Ctx ctx, Rounding direction) {
        return UIntN.$box($words(thi$, ctx, false, direction));
    }

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    public static int toDec32$p(double thi$, Ctx ctx) {
        return Number.convB64toD32(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public static long toDec64$p(double thi$, Ctx ctx) {
        return Number.convB64toD64(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     */
    public static long toDec128$p(double thi$, Ctx ctx) {
        return Number.convB64toD128(thi$, ctx);
    }

    @Override
    public float toFloat32$p(Ctx ctx) {
        return (float) $value;
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public static float toFloat32$p(double thi$, Ctx ctx) {
        return Number.convB64toB32(thi$);
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return $value;
    }

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public static double toFloat64$p(double thi$, Ctx ctx) {
        return thi$;
    }
}
