package org.xtclang.ecstasy.numbers;

import java.math.BigInteger;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

/**
 * Native UInt128 wrapper.
 */
public class UInt128 extends UIntNumber {
    /**
     * Construct an Ecstasy UInt128 object.
     */
    private UInt128(long lowValue, long highValue) {
        $lowValue  = lowValue;
        $highValue = highValue;
    }

    public final long $lowValue;
    public final long $highValue;

    private BigInteger $bigInteger = null;

    private String $toString = null;

    @Override
    public String toString(Ctx ctx) {
        String toString = $toString;
        if (toString == null) {
            toString = $toString = String.of(ctx, $asBigInteger().toString());
        }
        return toString;
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(long thi$Lo, long thi$Hi, Ctx ctx) {
        return String.of(ctx, $toBigInteger(thi$Lo, thi$Hi).toString());
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(long thi$Lo, long thi$Hi, Ctx ctx) {
        return $toBigInteger(thi$Lo, thi$Hi).toString().length();
    }

    /**
     * Obtain a UInt128 for two 64-bit "primitive" long values.
     *
     * @return a UInt128 reference
     */
    public static UInt128 $box(long lowValue, long highValue) {
        return new UInt128(lowValue, highValue);
    }

    @Override
    protected long $lowWord() {
        return $lowValue;
    }

    @Override
    protected long $highWord(long low) {
        return $highValue;
    }

    /**
     * A helper method to perform 128-bit integer division.
     *
     * @param ctx    the context
     * @param low1   the low 64 bits of the first Int128
     * @param high1  the high 64 bits of the first Int128
     * @param low2   the low 64 bits of the second Int128
     * @param high2  the high 64 bits of the second Int128
     *
     * @return  the low 64 bits of the result
     */
    public static long $div(Ctx ctx, long low1, long high1, long low2, long high2) {
        BigInteger n1 = $toBigInteger(low1, high1);
        BigInteger n2 = $toBigInteger(low2, high2);
        return $fromBigInteger(ctx, n1.divide(n2));
    }

    /**
     * A helper method to perform 128-bit integer modulus division.
     *
     * @param ctx    the context
     * @param low1   the low 64 bits of the first Int128
     * @param high1  the high 64 bits of the first Int128
     * @param low2   the low 64 bits of the second Int128
     * @param high2  the high 64 bits of the second Int128
     *
     * @return  the low 64 bits of the result
     */
    public static long $mod(Ctx ctx, long low1, long high1, long low2, long high2) {
        BigInteger n1 = $toBigInteger(low1, high1);
        BigInteger n2 = $toBigInteger(low2, high2);
        return $fromBigInteger(ctx, n1.mod(n2));
    }

    /**
     * @return this Int128 as an unsigned {@link BigInteger}
     */
    private BigInteger $asBigInteger() {
        BigInteger bi = $bigInteger;
        if (bi == null) {
            bi = $bigInteger = $toBigInteger($lowValue, $highValue);
        }
        return bi;
    }

    /**
     * This method is called at the end of a JIT primitive method to return the value of a
     * {@link BigInteger}.
     *
     * <p>The high 64 bits of the value will be set into the {@link Ctx#i0} field and the low 64
     * bits will be returned as a {@code long}.
     *
     * @param ctx  the current context
     * @param bi   the {@link BigInteger} to return
     *
     * @return  a {@code long} representing the low 64 bits of the {@code BigInteger}
     */
    public static long $fromBigInteger(Ctx ctx, BigInteger bi) {
        ctx.i0 = bi.shiftRight(64).longValue();
        return bi.longValue();
    }

    /**
     * Convert a 128-bit integer represented as two long values into an unsigned {@link BigInteger}.
     *
     * @param lowValue   the low 64 bits of the {@code BigInteger}
     * @param highValue  the high 64 bits of the {@code BigInteger}
     *
     * @return an unsigned {@link BigInteger} created from the two long values
     */
    private static BigInteger $toBigInteger(long lowValue, long highValue) {
        return toUnsignedBigInteger(lowValue).
                or(toUnsignedBigInteger(highValue).shiftLeft(64));
    }

    /**
     * @return  a {@code long} value converted to an unsigned {@link BigInteger}
     */
    private static BigInteger toUnsignedBigInteger(long value) {
        if (value >= 0L) {
            return BigInteger.valueOf(value);
        }
        int nHigh = (int) (value >>> 32);
        int nLow  = (int) value;
        return (BigInteger.valueOf(Integer.toUnsignedLong(nHigh))).shiftLeft(32).
                add(BigInteger.valueOf(Integer.toUnsignedLong(nLow)));
    }

    // ----- internal JIT support ------------------------------------------------------------------

    /**
     * The internal compare method for two UInt128 values called by the compare methods generated
     * in {@link org.xvm.javajit.builders.CommonBuilder#assembleConstCompare}
     * and also in {@link TypeConstant#buildCompare}
     *
     * @param low1   the low 64 bits of the first UInt128
     * @param high1  the high 64 bits of the first UInt128
     * @param low2   the low 64 bits of the second UInt128
     * @param high2  the high 64 bits of the second UInt128
     *
     * @return a negative integer if the first UInt128 is lower than the second, zero if both
     * UInt128 values are equal, or a positive integer if the first UInt128 is greater than the
     * second.
     */
    public static int $compare(long low1, long high1, long low2, long high2) {
        return high1 == high2 ? Long.compareUnsigned(low1, low2)
                              : Long.compareUnsigned(high1, high2);
    }

    /**
     * The internal equals method for two UInt128 values called by the equals methods generated
     * in {@link org.xvm.javajit.builders.CommonBuilder#assembleConstEquals}
     * and also in {@link TypeConstant#buildCompare}
     *
     * @param low1   the low 64 bits of the first UInt128
     * @param high1  the high 64 bits of the first UInt128
     * @param low2   the low 64 bits of the second UInt128
     * @param high2  the high 64 bits of the second UInt128
     *
     * @return {@code true} if the two UInt128 values are equal, {@code false} otherwise.
     */
    public static boolean $equals(long low1, long high1, long low2, long high2) {
        return high1 == high2 && low1 == low2;
    }

    // ----- debugging support ---------------------------------------------------------------------

    @Override
    public java.lang.String toString() {
        return $asBigInteger().toString();
    }
}
