package org.xtclang.ecstasy.numbers;

import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;

import org.xtclang.ecstasy.nEnum;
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
    public boolean $isSigned() {
        throw new UnsupportedOperationException();
    }

    /**
     * Convert this decimal to a Java {@link BigInteger}.
     *
     * <p>If the {@code direction} parameter is {@code null}, a default direction value of
     * {@link Rounding.TowardZero} will be used. This is
     *
     * @param direction  an optional {@link Rounding} direction to use
     *
     * @return this decimal converted to a Java {@link BigInteger}
     */
    public BigInteger $toBigInteger(Rounding direction) {
        if (direction == null) {
            direction = Rounding.TowardZero.$INSTANCE;
        }
        return $toBigDecimal().setScale(0, direction.$roundingMode()).toBigInteger();
    }

    /**
     * Return the signum of the given IEEE 754-2008 floating point number held in an float value.
     * In IEEE 754-2008, zero, infinity, and NaN can all be signed, so the signum will never be
     * zero, it can only be -1 for negative or +1 for positive values.
     */
    public static int $signum(float value, Ctx ctx, boolean async) {
        return $signum(Float.floatToRawIntBits(value), ctx, false);
    }

    /**
     * Return the signum of the given IEEE 754-2008 floating point number held in an float value.
     * In IEEE 754-2008, zero, infinity, and NaN can all be signed, so the signum will never be
     * zero, it can only be -1 for negative or +1 for positive values.
     */
    public static int $signum(double value, Ctx ctx, boolean async) {
        return $signum(Double.doubleToRawLongBits(value), ctx, false);
    }

    /**
     * Return the signum of the given IEEE 754-2008 floating point number held in an integer value.
     * In IEEE 754-2008, zero, infinity, and NaN can all be signed, so the signum will never be
     * zero, it can only be -1 for negative or +1 for positive values.
     */
    public static int $signum(int value, Ctx ctx, boolean async) {
        return value < 0 ? -1 : 1;
    }

    /**
     * Return the signum of the given IEEE 754-2008 floating point number held in an long value.
     * In IEEE 754-2008, zero, infinity, and NaN can all be signed, so the signum will never be
     * zero, it can only be -1 for negative or +1 for positive values.
     */
    public static int $signum(long value, Ctx ctx, boolean async) {
        return value < 0 ? -1 : 1;
    }

    /**
     * Return the signum of the given IEEE 754-2008 floating point number held in an long value.
     * In IEEE 754-2008, zero, infinity, and NaN can all be signed, so the signum will never be
     * zero, it can only be -1 for negative or +1 for positive values.
     */
    public static int $signum(long lowBits, long highBits, Ctx ctx, boolean async) {
        return highBits < 0 ? -1 : 1;
    }

    // ----- conversion ----------------------------------------------------------------------------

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
    public int toInt8$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits >= Byte.SIZE)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid Int8 value");
        }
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
    public int toInt16$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits >= Short.SIZE)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid Int16 value");
        }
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
    public int toInt32$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds, Rounding direction) {
        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits >= Integer.SIZE)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid Int32 value");
        }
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
    public long toInt64$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds,
                             Rounding direction) {
        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits >= Long.SIZE)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid Int64 value");
        }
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
    public long toInt128$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds,
                              Rounding direction) {

        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits >= 128)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid Int128 value");
        }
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
    public int toNibble$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds,
                            Rounding direction) {
        if ($isSigned()) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid Nibble value");
        }
        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits > 4)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid Nibble value");
        }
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
    public int toUInt8$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds,
                            Rounding direction) {
        if ($isSigned()) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt8 value");
        }
        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits > Byte.SIZE)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt8 value");
        }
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
    public int toUInt16$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds,
                             Rounding direction) {
        if ($isSigned()) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt8 value");
        }
        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits > Short.SIZE)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt16 value");
        }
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
    public int toUInt32$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds,
                             Rounding direction) {
        if ($isSigned()) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt32 value");
        }
        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits > Integer.SIZE)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt32 value");
        }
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
    public long toUInt64$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds,
                              Rounding direction) {
        if ($isSigned()) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt64 value");
        }
        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits > Long.SIZE)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt64 value");
        }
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
    public long toUInt128$FP$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds,
                               Rounding direction) {
        if ($isSigned()) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt128 value");
        }

        BigInteger bi   = $toBigInteger(direction);
        int        bits = bi.bitLength();
        if (!dfltCheckBounds && checkBounds && (bits > 128)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UInt128 value");
        }
        return UInt128.$fromBigInteger(ctx, bi);
    }

    @JitName("toIntN")
    public IntN toIntN$FP(Ctx ctx, boolean async, Rounding direction) {
        BigInteger bi = $toBigInteger(direction);
        return IntN.$box(bi);
    }

    @JitName("toUIntN")
    public UIntN toUIntN$FP(Ctx ctx, boolean async, Rounding direction) {
        if ($isSigned()) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "FPNumber value " + $toBigDecimal().toEngineeringString()
                    + " is not a valid UIntN value");
        }
        BigInteger bi = $toBigInteger(direction);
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
        public String name$get(Ctx ctx, boolean async) {
            return $name;
        }

        @Override
        public long ordinal$get$p(Ctx ctx, boolean async) {
            return $ordinal;
        }

        public static class TiesToEven extends Rounding {
            private TiesToEven() {
                super(0, String.of(null, false, "TiesToEven"), RoundingMode.HALF_EVEN);
            }
            public static TiesToEven $INSTANCE = new TiesToEven();
        }

        public static class TiesToAway extends Rounding {
            private TiesToAway() {
                super(1, String.of(null, false, "TiesToAway"), RoundingMode.UP);
            }
            public static TiesToAway $INSTANCE = new TiesToAway();
        }

        public static class TowardPositive extends Rounding {
            private TowardPositive() {
                super(2, String.of(null, false, "TowardPositive"), RoundingMode.CEILING);
            }
            public static TowardPositive $INSTANCE = new TowardPositive();
        }

        public static class TowardZero extends Rounding {
            private TowardZero() {
                super(3, String.of(null, false, "TowardZero"), RoundingMode.DOWN);
            }
            public static TowardZero $INSTANCE = new TowardZero();
        }

        public static class TowardNegative extends Rounding {
            private TowardNegative() {
                super(4, String.of(null, false, "TowardNegative"), RoundingMode.FLOOR);
            }
            public static TowardNegative $INSTANCE = new TowardNegative();
        }
    }
}
