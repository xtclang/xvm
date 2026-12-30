package org.xtclang.ecstasy.numbers;

import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;

import org.xtclang.ecstasy.nEnum;
import org.xtclang.ecstasy.nException;
import org.xtclang.ecstasy.OutOfBounds;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Native FPNumber wrapper.
 */
@JitGenerated
public abstract class FPNumber extends Number {

    // ----- JIT methods ---------------------------------------------------------------------------

    /**
     * @return true iff the sign bit is set
     */
    @Override
    public abstract boolean $isSigned();

    /**
     * Convert this value to a Java {@link BigInteger}.
     *
     * <p>If the {@code direction} parameter is {@code null}, a default direction value of
     * {@link Rounding.TowardZero} will be used.
     *
     * @param direction  an optional {@link Rounding} direction to use
     *
     * @return this value converted to a Java {@link BigInteger}
     */
    public BigInteger $toBigInteger(Rounding direction) {
        if (direction == null) {
            direction = Rounding.TowardZero.$INSTANCE;
        }
        return $toBigDecimal().setScale(0, direction.$roundingMode()).toBigInteger();
    }

    /**
     * @return zero for either zero, otherwise the sign of the float, including NaNs
     */
    public static int $signum(float value) {
        return value == 0 ? 0 : (Float.floatToRawIntBits(value) >> 30) | 1;
    }

    /**
     * @return zero for either zero, otherwise the sign of the double, including NaNs
     */
    public static int $signum(double value) {
        return value == 0 ? 0 : ((int) (Double.doubleToRawLongBits(value) >> 62)) | 1;
    }

    // ----- conversion ----------------------------------------------------------------------------

    /**
     * Convert a boxed value using the same bounds rules as the primitive operations. An unsigned
     * target rejects a negative sign before rounding, even for an unchecked conversion.
     * A width of zero denotes IntN or UIntN.
     */
    private BigInteger $integer(Ctx ctx, int width, boolean signed, boolean checked,
                                Rounding direction) {
        if ($isNaN()) {
            throw $invalidInteger(ctx, "NaN", signed, width);
        }
        if ($isInfinite()) {
            throw $invalidInteger(ctx, $isSigned() ? "-Infinity" : "Infinity", signed, width);
        }
        if (!signed && $isSigned()) {
            throw $invalidInteger(ctx, $toBigDecimal().toEngineeringString(), false, width);
        }

        BigInteger value = $toBigInteger(direction);
        if (checked && value.bitLength() > (signed ? width - 1 : width)) {
            throw $invalidInteger(ctx, $toBigDecimal().toEngineeringString(), signed, width);
        }
        return value;
    }

    /**
     * Report a failed integer conversion without requiring a BigDecimal for a nonfinite value.
     */
    protected static nException $invalidInteger(Ctx ctx, java.lang.String value,
                                                boolean signed, int width) {
        java.lang.String type = width == 4 ? "Nibble"
                : (signed ? "Int" : "UInt") + (width == 0 ? "N" : width);
        return new OutOfBounds(ctx).$init(ctx, "FPNumber value " + value
                + " is not a valid " + type + " value");
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toInt8(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return this FPNumber value converted to an Int8 value inside a Java {@code int}
     */
    @JitName("toInt8")
    public int toInt8$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        BigInteger bi = $integer(ctx, 8, true, checkBounds && !dfltCheckBounds, direction);
        return bi.byteValue();
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toInt16(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return this FPNumber value converted to an Int16 value inside a Java {@code int}
     */
    @JitName("toInt16")
    public int toInt16$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        BigInteger bi = $integer(ctx, 16, true, checkBounds && !dfltCheckBounds, direction);
        return bi.shortValue();
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toInt32(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return this FPNumber value converted to an Int32 value inside a Java {@code int}
     */
    @JitName("toInt32")
    public int toInt32$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        BigInteger bi = $integer(ctx, 32, true, checkBounds && !dfltCheckBounds, direction);
        return bi.intValue();
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toInt64(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return this FPNumber value converted to an Int64 value inside a Java {@code long}
     */
    @JitName("toInt64")
    public long toInt64$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds,
                             Rounding direction) {
        BigInteger bi = $integer(ctx, 64, true, checkBounds && !dfltCheckBounds, direction);
        return bi.longValue();
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toInt128(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * <p>The high 64-bits of the Int128 will be stored in the {@link Ctx#i0} field, and the low
     * 64-bits will be returned inside a Java {@code long}.
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return the low 64-bits of this FPNumber value converted to an Int128 value inside a
     *         Java {@code long}
     */
    @JitName("toInt128")
    public long toInt128$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds,
                              Rounding direction) {
        BigInteger bi = $integer(ctx, 128, true, checkBounds && !dfltCheckBounds, direction);
        return Int128.$fromBigInteger(ctx, bi);
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toNibble(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return this FPNumber value converted to an Nibble value inside a Java {@code int}
     */
    @JitName("toNibble")
    public int toNibble$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds,
                            Rounding direction) {
        BigInteger bi = $integer(ctx, 4, false, checkBounds && !dfltCheckBounds, direction);
        return bi.intValue() & 0x0F;
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return this FPNumber value converted to an UInt8 value inside a Java {@code int}
     */
    @JitName("toUInt8")
    public int toUInt8$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds,
                            Rounding direction) {
        BigInteger bi = $integer(ctx, 8, false, checkBounds && !dfltCheckBounds, direction);
        return bi.intValue() & 0xFF;
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return this FPNumber value converted to an UInt16 value inside a Java {@code int}
     */
    @JitName("toUInt16")
    public int toUInt16$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds,
                             Rounding direction) {
        BigInteger bi = $integer(ctx, 16, false, checkBounds && !dfltCheckBounds, direction);
        return bi.shortValue() & 0xFFFF;
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return this FPNumber value converted to an UInt32 value inside a Java {@code int}
     */
    @JitName("toUInt32")
    public int toUInt32$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds,
                             Rounding direction) {
        BigInteger bi = $integer(ctx, 32, false, checkBounds && !dfltCheckBounds, direction);
        return bi.intValue();
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return this FPNumber value converted to an UInt64 value inside a Java {@code long}
     */
    @JitName("toUInt64")
    public long toUInt64$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds,
                              Rounding direction) {
        BigInteger bi = $integer(ctx, 64, false, checkBounds && !dfltCheckBounds, direction);
        return bi.longValue();
    }

    /**
     * Implementation of the FPNumber method
     * <pre>{@code
     * toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero)
     * }</pre>
     *
     * <p>The high 64-bits of the UInt128 will be stored in the {@link Ctx#i0} field, and the low
     * 64-bits will be returned inside a Java {@code long}.
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     * @param direction        an optional direction for rounding, if not specified, the default
     *                         direction of TowardZero will be used
     *
     * @return the low 64-bits of this FPNumber value converted to an UInt128 value inside a
     *         Java {@code long}
     */
    @JitName("toUInt128")
    public long toUInt128$FP$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds,
                               Rounding direction) {
        BigInteger bi = $integer(ctx, 128, false, checkBounds && !dfltCheckBounds, direction);
        return UInt128.$fromBigInteger(ctx, bi);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN(Rounding direction = TowardZero)}
     */
    @JitName("toIntN")
    public IntN toIntN$FP(Ctx ctx, Rounding direction) {
        BigInteger bi = $integer(ctx, 0, true, false, direction);
        return IntN.$box(bi);
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN(Rounding direction = TowardZero)}
     */
    @JitName("toUIntN")
    public UIntN toUIntN$FP(Ctx ctx, Rounding direction) {
        BigInteger bi = $integer(ctx, 0, false, false, direction);
        return UIntN.$box(bi);
    }

    // ----- inner class Rounding ------------------------------------------------------------------

    /**
     * Native FPNumber.Rounding enumeration wrapper.
     */
    public static abstract class Rounding
            extends nEnum {

        public Rounding(long ordinal, String name, RoundingMode mode) {
            super(null);
            $ordinal      = ordinal;
            $name         = name;
            $roundingMode = mode;
        }

        public final long $ordinal;

        public final String $name;

        private final RoundingMode $roundingMode;

        /**
         * @return the {@link MathContext} to use for this Rounding enumeration value
         */
        RoundingMode $roundingMode() {
            return $roundingMode;
        }

        @Override
        public String name$get(Ctx ctx) {
            return $name;
        }

        @Override
        public long ordinal$get$p(Ctx ctx) {
            return $ordinal;
        }

        public static class TiesToEven extends Rounding {
            private TiesToEven() {
                super(0, String.of(null, "TiesToEven"), RoundingMode.HALF_EVEN);
            }
            public static TiesToEven $INSTANCE = new TiesToEven();
        }

        public static class TiesToAway extends Rounding {
            private TiesToAway() {
                super(1, String.of(null, "TiesToAway"), RoundingMode.UP);
            }
            public static TiesToAway $INSTANCE = new TiesToAway();
        }

        public static class TowardPositive extends Rounding {
            private TowardPositive() {
                super(2, String.of(null, "TowardPositive"), RoundingMode.CEILING);
            }
            public static TowardPositive $INSTANCE = new TowardPositive();
        }

        public static class TowardZero extends Rounding {
            private TowardZero() {
                super(3, String.of(null, "TowardZero"), RoundingMode.DOWN);
            }
            public static TowardZero $INSTANCE = new TowardZero();
        }

        public static class TowardNegative extends Rounding {
            private TowardNegative() {
                super(4, String.of(null, "TowardNegative"), RoundingMode.FLOOR);
            }
            public static TowardNegative $INSTANCE = new TowardNegative();
        }
    }
}
