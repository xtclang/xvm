package org.xtclang.ecstasy.numbers;

import java.math.RoundingMode;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;

import org.xvm.javajit.Ctx;

import org.xvm.type.Decimal;

import org.xtclang.ecstasy.text.String;

/**
 * Native DecimalFPNumber wrapper.
 */
public abstract class DecimalFPNumber
        extends FPNumber
        implements FPConvertible {

    // ----- JIT methods ---------------------------------------------------------------------------

    /**
     * Decimal TiesToAway rounds to nearest, away from zero only on a tie. The default
     * depends on whether the caller is rounding the decimal or converting to an integer.
     */
    protected static RoundingMode $mode(Rounding direction, RoundingMode defaultMode) {
        return direction == null ? defaultMode : direction.$roundingMode();
    }

    @Override
    public String toString(Ctx ctx) {
        return String.of(ctx, toString());
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public long estimateStringLength$p(Ctx ctx) {
        return toString().length();
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        for (char c : toString().toCharArray()) {
            appender = appender.add$p(ctx, c);
        }
        return appender;
    }

    /**
     * @return the size of the IEEE-754-2008 formatted decimal, in bits, generally expected to be 32
     *         or a multiple thereof
     */
    public int $getBitLength() {
        return $getByteLength() * 8;
    }

    /**
     * @return the size of the IEEE-754-2008 formatted decimal, in bytes.
     */
    public abstract int $getByteLength();

    /**
     * Obtain a byte of the IEEE-754-2008 formatted decimal.
     *
     * @param i  the index of the byte, where 0 is the most significant byte, and
     *           {@link #$getByteLength()} minus one is the least significant byte
     *
     * @return the byte at the specified index
     */
    public abstract int $getByte(int i);

    /**
     * Obtain a byte of the IEEE-754-2008 formatted decimal stored in a Java {@code int}.
     *
     * @param i     the index of the byte, where 0 is the most significant byte, and
     *              3 is the least significant byte
     * @param bits  a Java {@code int} containing the IEEE-754-2008 formatted decimal
     *
     * @return the byte at the specified index
     */
    public static int $getByte(int i, int bits) {
        if ((i & ~0x3) != 0) {
            throw new IllegalArgumentException("index out of range: " + i);
        }
        return (bits >>> ((3 - i) * 8)) & 0xFF;
    }

    /**
     * Obtain a byte of the IEEE-754-2008 formatted decimal stored in a Java {@code long}.
     *
     * @param i     the index of the byte, where 0 is the most significant byte, and
     *              7 is the least significant byte
     * @param bits  a Java {@code long} containing the IEEE-754-2008 formatted decimal
     *
     * @return the byte at the specified index
     */
    public static int $getByte(int i, long bits) {
        if ((i & ~0x7) != 0) {
            throw new IllegalArgumentException("index out of range: " + i);
        }
        return ((int) (bits >>> ((7 - i) * 8))) & 0xFF;
    }

    /**
     * Obtain a byte of the IEEE-754-2008 formatted decimal stored in two Java {@code long}s.
     *
     * @param i         the index of the byte, where 0 is the most significant byte, and
     *                  15 is the least significant byte
     * @param lowBits   a Java {@code long} containing the low 64-bits of an IEEE-754-2008 formatted
     *                  decimal
     * @param highBits  a Java {@code long} containing the high 64-bits of an IEEE-754-2008 formatted
     *                  decimal
     *
     * @return the byte at the specified index
     */
    public static int $getByte(int i, long lowBits, long highBits) {
        if ((i & ~0xF) != 0) {
            throw new IllegalArgumentException("index out of range: " + i);
        }
        return $getByte(i & 7, i < 8 ? highBits : lowBits);
    }

    /**
     * @return an int whose 7 LSBs are (left to right): S, G0, G1, G2, G3, G4, G5
     */
    protected abstract int $leftmost7Bits();

    /**
     * @return true iff the decimal is zero, including both positive and negative zero
     */
    public abstract boolean $isZero();

    /**
     * @return the exponent of the finite decimal
     */
    public abstract int $getExponent();

    /**
     * @return true iff the sign bit is set
     */
    public boolean $isSigned() {
        // sign bit S must be 1
        // ignore G0..G5
        return ($leftmost7Bits() & 0b1000000) != 0;
    }

    /**
     * @return true iff the value is neither an infinity nor a NaN
     */
    public boolean $isFinite() {
        // ignore sign bit S
        // G0..G3 must all be 1 for Infinity or NaN
        // ignore G4..G5
        return ($leftmost7Bits() & 0b0111100) != 0b0111100;
    }

    /**
     * @return true iff the value is an infinity value, regardless of sign
     */
    public boolean $isInfinite() {
        // ignore sign bit S
        // G0..G3 must all be 1 for Infinity
        // G4 must be 0 for Infinity
        // ignore G5
        return ($leftmost7Bits() & 0b0111110) == 0b0111100;
    }

    /**
     * @return true iff the value is a NaN value, regardless of sign
     */
    public boolean $isNaN() {
        // ignore sign bit S
        // G0..G4 must all be 1 for NaN
        // ignore G5
        return ($leftmost7Bits() & 0b0111110) == 0b0111110;
    }

    /**
     * Compare any two decimal values for equality.
     *
     * @param that  any of a Dec32, Dec64, or Dec128
     *
     * @return true iff the two values are equal in terms of their sign, significand, and exponent
     */
    public boolean $isSameValue(DecimalFPNumber that) {
        if (this == that) {
            return true;
        }

        if (that == null) {
            return false;
        }

        if (this.getClass() == that.getClass()) {
            return this.equals(that);
        }

        if (!(this.$isFinite() && that.$isFinite())) {
            return this.$isSigned()   == that.$isSigned()
                    && this.$isInfinite() == that.$isInfinite()
                    && this.$isNaN()      == that.$isNaN();
        }

        return $isSigned() == that.$isSigned()
                && $getExponent() == that.$getExponent()
                && $compareForObjectOrder(that) == 0;
    }

    /**
     * Compare this decimal to another decimal for purposes of ordering. Note that this does not
     * strictly order by the numeric value of the decimal itself, since two decimals may have the
     * same numeric value, but differ in small ways, such as defined by section "3.5.1 Cohorts".
     *
     * @param that  another decimal
     *
     * @return a value that is negative, zero, or positive to indicate less than, equal, or greater
     */
    public int $compareForObjectOrder(DecimalFPNumber that) {
        if (this == that) {
            return 0;
        }

        // TODO CP need to first handle N, then 128
        // widen the narrower operand exactly; no rounding or temporary decimal objects
        if (this instanceof Dec128 wide) {
            long bits = that.toDec64$p(null); // TODO this is wrong ... could lose data
            return Dec128.$compare(wide.$lowBits, wide.$highBits,
                    Dec64.$dec128Low(bits), Dec64.$dec128High(bits));
        }
        if (that instanceof Dec128) {
            return -that.$compareForObjectOrder(this);
        }
        return Dec64.$compare(toDec64$p(null), that.toDec64$p(null));
    }

    /**
     * @return a hash code consistent with {@link #$compareForObjectOrder}
     */
    public abstract int $numericHashCode();

    /**
     * Convert the three least significant decimal digits of the passed integer value to a declet.
     *
     * <p>Details are in IEEE 754-2008 section 3.5.2, table 3.4.
     *
     * @param nDigits  the int value containing the digits
     *
     * @return a declet
     */
    public static int $intToDeclet(int nDigits) {
        return Decimal.intToDeclet(nDigits);
    }

    /**
     * Convert three decimal digits to a declet.
     *
     * <p>Details are in IEEE 754-2008 section 3.5.2, table 3.4.
     *
     * @param d1  4-bit value "d1" from table 3.4 (most significant digit)
     * @param d2  4-bit value "d2" from table 3.4
     * @param d3  4-bit value "d3" from table 3.4 (least significant digit)
     *
     * @return a declet
     */
    public static int $digitsToDeclet(int d1, int d2, int d3) {
        return Decimal.digitsToDeclet(d1, d2, d3);
    }

    /**
     * Convert the passed declet to three decimal digits, and format them as a Java <code>int</code> in
     * the range 0-999.
     *
     * <p>Details are in IEEE 754-2008 section 3.5.2, table 3.3.
     *
     * @param nBits  a declet
     *
     * @return three decimal digits in a Java <code>int</code> (000-999)
     */
    public static int $decletToInt(int nBits) {
        return Decimal.decletToInt(nBits);
    }

    /**
     * Convert the passed declet to three decimal digits, and return each of them in the three least
     * significant bytes of a Java <code>int</code>.
     *
     * <p>Details are in IEEE 754-2008 section 3.5.2, table 3.3.
     *
     * @param nBits  a declet
     *
     * @return three decimal digits in a Java <code>int</code>, such that bits 0-7 contain the least
     *         significant digit, bits 8-15 the second, and bits 16-23 the most significant digit
     */
    public static int $decletToDigits(int nBits) {
        return Decimal.decletToDigits(nBits);
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public abstract java.lang.String toString();
}
