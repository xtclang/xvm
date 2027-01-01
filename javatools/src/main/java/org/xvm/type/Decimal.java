package org.xvm.type;

import java.io.DataOutput;
import java.io.IOException;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;

import org.xvm.util.PackedInteger;

/**
 * A representation of an IEEE-754-2008 decimal.
 *
 * <p>Implementation notes:
 *
 * <pre>{@code
 * IEEE-754 decimal interchange format parameters (table 3.5):
 * parameter                    32-bit      64-bit      128-bit     decimal{k}
 * ---------------------------  ----------  ----------  ----------  ----------------
 * k, storage width in bits     32          64          128         multiple of 32
 * p, precision in digits       7           16          34          9 * (k / 32) - 2 (or: 3*(t/10)+1)
 * emax                         96          384         6144        3 * 2^(k/16+3) (or: 3*2^(w-1))
 * emin=1-emax                  -95         -383        -6143       1-emax
 * bias, E-q                    101         398         6176        emax + p - 2
 * sign bit                     1           1           1           1
 * w, exponent bits             6           8           12          k/16 + 4 (or: k-t-6)
 * w+5, combination field bits  11          13          17          k/16 + 9
 * t, trailing significand bits 20          50          110         15 * (k/16) - 10 (or: k-w-6)
 * k, storage width in bits     32          64          128         1 + 5 + w + t
 *
 * bits are (from left to right, i.e. MSB to LSB) (figure 3.2):
 *      S       sign bit
 *      G0      first combination field bit (bit #(k-2))
 *      G1      second combination field bit
 *      ...
 *      G[w+4]  final combination field bit (bit #(k-w-6))
 *      T       trailing significand bits
 *
 * value is:
 *      (-1)^s * b^e * m
 * where:
 *      b is radix of 10
 *      s is 0 or 1
 *      e is any integer emin <= e <= emax
 *      m is a string of digits, each d[i] such that 0 <= d[i] < b
 *          d0 "." d1 d2 ... d[p-1]
 *      (thus it also holds that 0 <= m < b)
 *
 * viewing the significand as an integer instead, the value is:
 *      (-1)^s * b^q * c
 * where:
 *      b is radix of 10
 *      s is 0 or 1
 *      q is any integer emin <= (q+p-1) <= emax
 *      c is a string of digits, each d[i] such that 0 <= d[i] < b
 *          d0 d1 d2 ... d[p-1]
 *      (thus it also holds that c is an integer with 0 <= c < b^p)
 *
 * transformations:
 *      e = q + p - 1
 *      m = c * b^(1-p)
 * }</pre>
 */
public abstract class Decimal {
    // ----- shared decimal interchange tables -----------------------------------------------------

    static final short[] ENCODE = new short[1000];
    static final short[] DECODE = new short[1024];
    static final long[]  POW10  = new long[19];

    static {
        for (int i = 0; i < ENCODE.length; ++i) {
            ENCODE[i] = (short) intToDeclet(i);
        }
        for (int i = 0; i < DECODE.length; ++i) {
            DECODE[i] = (short) decletToInt(i);
        }
        POW10[0] = 1;
        for (int i = 1; i < POW10.length; ++i) {
            POW10[i] = POW10[i - 1] * 10;
        }
    }

    /**
     * Decide whether to increment a truncated magnitude. The remainder is nonnegative.
     */
    public static boolean roundUp(RoundingMode mode, boolean negative, long quotient,
                                  long remainder, long divisor) {
        if (remainder == 0) {
            return false;
        }
        long half = divisor - remainder;
        return switch (mode) {
            case DOWN        -> false;
            case UP          -> true;
            case CEILING     -> !negative;
            case FLOOR       -> negative;
            case HALF_UP     -> remainder >= half;
            case HALF_DOWN   -> remainder > half;
            case HALF_EVEN   -> remainder > half || remainder == half && (quotient & 1) != 0;
            case UNNECESSARY -> throw new ArithmeticException("Rounding required");
        };
    }

    // ----- accessors -----------------------------------------------------------------------------

    /**
     * @return the size of the IEEE-754-2008 formatted decimal, in bits, generally expected to be 32
     *         or a multiple thereof
     */
    public int getBitLength() {
        return getByteLength() * 8;
    }

    /**
     * @return the size of the IEEE-754-2008 formatted decimal, in bytes.
     */
    public abstract int getByteLength();

    /**
     * @return the MathContext to use for math operations that can utilize it
     */
    public abstract MathContext getMathContext();

    /**
     * Obtain a byte of the IEEE-754-2008 formatted decimal.
     *
     * @param i  the index of the byte, where 0 is the most significant byte, and
     *           <code>({@link #getBitLength()}-1)</code> is the least significant byte
     * @return
     */
    public abstract int getByte(int i);

    /**
     * @return an int whose 7 LSBs are (left to right): S, G0, G1, G2, G3, G4, G5
     */
    protected int leftmost7Bits() {
        return getByte(0) >>> 1;
    }

    /**
     * @return true iff the decimal is zero, including both positive and negative zero
     */
    public abstract boolean isZero();

    /**
     * @return -1, 0, or 1, depending on if the value is less than zero, zero (regardless of sign),
     *         or greater than zero
     */
    public int getSignum() {
        if (isZero()) {
            return 0;
        }

        return isSigned() ? -1 : 1;
    }

    /**
     * @return true iff the sign bit is set
     */
    public boolean isSigned() {
        // sign bit S must be 1
        // ignore G0..G5
        return (leftmost7Bits() & 0b1000000) == 0b1000000;
    }

    /**
     * @return true iff the value is neither an infinity nor a NaN
     */
    public boolean isFinite() {
        // ignore sign bit S
        // G0..G3 must all be 1 for Infinity or NaN
        // ignore G4..G5
        return (leftmost7Bits() & 0b0111100) != 0b0111100;
    }

    /**
     * @return true iff the value is an infinity value, regardless of sign
     */
    public boolean isInfinite() {
        // ignore sign bit S
        // G0..G3 must all be 1 for Infinity
        // G4 must be 0 for Infinity
        // ignore G5
        return (leftmost7Bits() & 0b0111110) == 0b0111100;
    }

    /**
     * @return true iff the value is a NaN value, regardless of sign
     */
    public boolean isNaN() {
        // ignore sign bit S
        // G0..G4 must all be 1 for NaN
        // ignore G5
        return (leftmost7Bits() & 0b0111110) == 0b0111110;
    }

    /**
     * Convert the specified BigDecimal value to the smallest Decimal form (32-bit, 64-bit, or
     * 128-bit) that can hold it.
     *
     * @param bigdec  the value to convert to a Decimal form
     *
     * @return the smallest Decimal form that can hold the specified value
     */
    public static Decimal valueOf(BigDecimal bigdec) {
        Decimal dec128 = new Decimal128(bigdec);
        Decimal dec64  = new Decimal64(bigdec);
        if (!dec64.isSameValue(dec128)) {
            return dec128;
        }
        Decimal dec32 = new Decimal32(bigdec);
        return dec32.isSameValue(dec64) ? dec32 : dec64;
    }

    /**
     * Compare any two decimal values for equality.
     *
     * @param that  another decimal value of any width
     *
     * @return true iff the two values are equal in terms of their sign, significand, and exponent
     */
    public boolean isSameValue(Decimal that) {
        if (this == that) {
            return true;
        }

        if (that == null) {
            return false;
        }

        if (this.getClass() == that.getClass()) {
            return this.equals(that);
        }

        if (!(this.isFinite() && that.isFinite())) {
            return this.isSigned()   == that.isSigned()
                && this.isInfinite() == that.isInfinite()
                && this.isNaN()      == that.isNaN();
        }

        if (this instanceof DecimalN || that instanceof DecimalN) {
            return DecimalN.of(this).sameEncodingValue(DecimalN.of(that));
        }

        Decimal dec1 = this;
        Decimal dec2 = that;
        switch ((dec1.getBitLength() << 8) | dec2.getBitLength()) {
        case ( 64 << 8) | 32:
            dec1 = that;
            dec2 = this;
            // fall through
        case ( 32 << 8) | 64: {
            Decimal32 dec32 = (Decimal32) dec1;
            Decimal64 dec64 = (Decimal64) dec2;
            return dec32.isSigned()       == dec64.isSigned()
                && dec32.getExponent()    == dec64.getExponent()
                && dec32.getSignificand() == dec64.getSignificand();
        }

        case (128 << 8) | 32:
            dec1 = that;
            dec2 = this;
            // fall through
        case ( 32 << 8) | 128: {
            Decimal32  dec32  = (Decimal32)  dec1;
            Decimal128 dec128 = (Decimal128) dec2;
            return dec32.isSigned()       == dec128.isSigned()
                && dec32.getExponent()    == dec128.getExponent()
                && BigInteger.valueOf(dec32.getSignificand()).equals(dec128.getSignificand());
        }

        case (128 << 8) | 64:
            dec1 = that;
            dec2 = this;
            // fall through
        case ( 64 << 8) | 128: {
            Decimal64  dec64  = (Decimal64)  dec1;
            Decimal128 dec128 = (Decimal128) dec2;
            return dec64.isSigned()       == dec128.isSigned()
                && dec64.getExponent()    == dec128.getExponent()
                && BigInteger.valueOf(dec64.getSignificand()).equals(dec128.getSignificand());
        }

        default:
            throw new UnsupportedOperationException("dec1=" + dec1.getClass().getName()
                                                + ", dec2=" + dec1.getClass().getName());
        }
    }

    /**
     * Write the bytes of the decimal to the specified output stream.
     *
     * @param out  a DataOutput stream
     *
     * @throws IOException if an error occurs writing the decimal to the stream
     */
    public void writeBytes(DataOutput out)
            throws IOException {
        for (int i = 0, c = getByteLength(); i < c; ++i) {
            out.writeByte(getByte(i));
        }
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
    public int compareForObjectOrder(Decimal that) {
        if (this == that) {
            return 0;
        }

        return DecimalN.of(this).compareForObjectOrder(that);
    }

    // ----- operations ----------------------------------------------------------------------------

    /**
     * Scale this value by a power of the radix, which for a decimal floating point type is ten.
     *
     * @param n  the power of ten to scale by
     *
     * @return this value multiplied by ten raised to the power of n
     */
    public abstract Decimal scaleByPow(int n);

    public abstract Decimal abs();

    public abstract Decimal neg();

    public abstract Decimal floor();

    public abstract Decimal ceil();

    public abstract Decimal exp();

    public abstract Decimal log();

    public abstract Decimal log2();

    public abstract Decimal log10();

    public abstract Decimal sqrt();

    public abstract Decimal cbrt();

    public abstract Decimal sin();

    public abstract Decimal cos();

    public abstract Decimal tan();

    public abstract Decimal asin();

    public abstract Decimal acos();

    public abstract Decimal atan();

    public abstract Decimal sinh();

    public abstract Decimal cosh();

    public abstract Decimal tanh();

    public abstract Decimal asinh();

    public abstract Decimal acosh();

    public abstract Decimal atanh();

    public abstract Decimal deg2rad();

    public abstract Decimal rad2deg();

    public abstract Decimal nextUp();

    public abstract Decimal nextDown();

    public abstract Decimal round(RoundingMode mode);

    public abstract Decimal add(Decimal that);

    public abstract Decimal subtract(Decimal that);

    public abstract Decimal multiply(Decimal that);

    public abstract Decimal divide(Decimal that);

    public abstract Decimal mod(Decimal that);

    public abstract Decimal pow(Decimal that);

    public abstract Decimal pow(int nPow);

    public abstract Decimal atan2(Decimal that);

    public abstract int numericHashCode();

    // ----- conversions ---------------------------------------------------------------------------

    /**
     * @return the integer part, truncated toward zero, or null if the decimal is not finite
     */
    public abstract BigInteger toBigInteger();

    /**
     * @return the integer part, truncated toward zero, or null if the decimal is not finite
     */
    public PackedInteger toPackedInteger() {
        BigInteger n = toBigInteger();
        if (n == null) {
            return null;
        }
        return n.bitLength() < 64 ? PackedInteger.valueOf(n.longValue()) : new PackedInteger(n);
    }

    /**
     * Apply the exponent and sign to a finite decimal's unsigned significand.
     */
    protected BigInteger toBigInteger(BigInteger n, int exponent) {
        // avoid building a power of ten for zero or a value smaller than one
        if (n.signum() == 0 || exponent <= -n.bitLength()) {
            return BigInteger.ZERO;
        }
        if (exponent > 0) {
            n = n.multiply(BigInteger.TEN.pow(exponent));
        } else if (exponent < 0) {
            n = n.divide(BigInteger.TEN.pow(-exponent));
        }
        return isSigned() ? n.negate() : n;
    }

    /**
     * Obtain the decimal value as a Java BigDecimal, iff the decimal is finite.
     *
     * @return a BigDecimal, or null if the decimal is not finite
     */
    public abstract BigDecimal toBigDecimal();

    /**
     * Obtain the decimal value for the specified Java BigDecimal.
     *
     * @return a decimal
     */
    public abstract Decimal fromBigDecimal(BigDecimal big);

    /**
     * Obtain the decimal value for an infinity.
     *
     * @return a decimal representing the corresponding infinity value
     */
    public abstract Decimal infinity(boolean fSigned);

    /**
     * Obtain the decimal value for a zero.
     *
     * @return a decimal representing the corresponding zero value
     */
    public abstract Decimal zero(boolean fSigned);

    /**
     * Obtain the decimal value for a not-a-number
     *
     * @return a decimal representing NaN
     */
    public abstract Decimal nan();

    /**
     * Obtain the decimal value as a byte array.
     *
     * @return a byte array containing an IEEE-754-2008 32-bit decimal
     */
    public abstract byte[] toByteArray();

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public abstract int hashCode();

    @Override
    public abstract boolean equals(Object obj);

    @Override
    public abstract String toString();

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * Convert the three least significant decimal digits of the passed integer value to a declet.
     *
     * <p>Details are in IEEE 754-2008 section 3.5.2, table 3.4.
     *
     * @param nDigits  the int value containing the digits
     *
     * @return a declet
     */
    public static int intToDeclet(int nDigits) {
        return digitsToDeclet((nDigits / 100) % 10, (nDigits / 10) % 10, nDigits % 10);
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
    public static int digitsToDeclet(int d1, int d2, int d3) {
        return switch ((d1 & 0b1000) >>> 1 | (d2 & 0b1000) >>> 2 | (d3 & 0b1000) >>> 3) {
            // table 3.4   (const 1's)
            // d1.0-d3.0   b0123456789   b0 b1 b2                         b3 b4 b5                         b7 b8 b9
            // ---------  ------------   ------------------------------   ------------------------------   ----------
            case 0b000 -> 0b0000000000 | (d1 & 0b111)              << 7 | (d2 & 0b111)              << 4 | d3 & 0b111;
            case 0b001 -> 0b0000001000 | (d1 & 0b111)              << 7 | (d2 & 0b111)              << 4 | d3 & 0b001;
            case 0b010 -> 0b0000001010 | (d1 & 0b111)              << 7 | (d3 & 0b110 | d2 & 0b001) << 4 | d3 & 0b001;
            case 0b011 -> 0b0001001110 | (d1 & 0b111)              << 7 | (d2 & 0b001)              << 4 | d3 & 0b001;
            case 0b100 -> 0b0000001100 | (d3 & 0b110 | d1 & 0b001) << 7 | (d2 & 0b111)              << 4 | d3 & 0b001;
            case 0b101 -> 0b0000101110 | (d2 & 0b110 | d1 & 0b001) << 7 | (d2 & 0b001)              << 4 | d3 & 0b001;
            case 0b110 -> 0b0000001110 | (d3 & 0b110 | d1 & 0b001) << 7 | (d2 & 0b001)              << 4 | d3 & 0b001;
            case 0b111 -> 0b0001101110 | (d1 & 0b001)              << 7 | (d2 & 0b001)              << 4 | d3 & 0b001;

            default -> throw new IllegalArgumentException("d1=" + d1 + ", d2=" + d2 + ", d3=" + d3);
        };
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
    public static int decletToInt(int nBits) {
        //               b6 b7 b8                b3 b4
        switch ((nBits & 0b1110) << 1 | (nBits & 0b1100000) >>> 5) {
        //     0xxxx                     b0123456789
        default:
            return 100 * (    ((nBits & 0b1110000000) >>> 7)) +   // d1 = b0 b1 b2
                    10 * (    ((nBits & 0b0001110000) >>> 4)) +   // d2 = b3 b4 b5
                         (    ((nBits & 0b0000000111)      ));    // d3 = b7 b8 b9
        //     100xx
        case 0b10000:
        case 0b10001:
        case 0b10010:
        case 0b10011:
            return 100 * (    ((nBits & 0b1110000000) >>> 7)) +   // d1 = b0 b1 b2
                    10 * (    ((nBits & 0b0001110000) >>> 4)) +   // d2 = b3 b4 b5
                         (8 + ((nBits & 0b0000000001)      ));    // d3 = 8 + b9
        //     101xx
        case 0b10100:
        case 0b10101:
        case 0b10110:
        case 0b10111:
            return 100 * (    ((nBits & 0b1110000000) >>> 7)) +   // d1 = b0 b1 b2
                    10 * (8 + ((nBits & 0b0000010000) >>> 4)) +   // d2 = 8 + b5
                         (    ((nBits & 0b0001100000) >>> 4)      // d3 = b3 b4
                            + ((nBits & 0b0000000001)      ));    //    + b9
        //     110xx
        case 0b11000:
        case 0b11001:
        case 0b11010:
        case 0b11011:
            return 100 * (8 + ((nBits & 0b0010000000) >>> 7)) +   // d1 = 8 + b2
                    10 * (    ((nBits & 0b0001110000) >>> 4)) +   // d2 = b3 b4 b5
                         (    ((nBits & 0b1100000000) >>> 7)      // d3 = b0 b1
                            + ((nBits & 0b0000000001)      ));    //    + b9
        //     11100
        case 0b11100:
            return 100 * (8 + ((nBits & 0b0010000000) >>> 7)) +   // d1 = 8 + b2
                    10 * (8 + ((nBits & 0b0000010000) >>> 4)) +   // d2 = 8 + b5
                         (    ((nBits & 0b1100000000) >>> 7)      // d3 = b0 b1
                            + ((nBits & 0b0000000001)      ));    //    + b9
        //     11101
        case 0b11101:
            return 100 * (8 + ((nBits & 0b0010000000) >>> 7)) +   // d1 = 8 + b2
                    10 * (    ((nBits & 0b1100000000) >>> 7)      // d2 = b0 b1
                            + ((nBits & 0b0000010000) >>> 4)) +   //    + b5
                         (8 + ((nBits & 0b0000000001)      ));    // d3 = 8 + b9
        //     11110
        case 0b11110:
            return 100 * (    ((nBits & 0b1110000000) >>> 7)) +   // d1 = b0 b1 b2
                    10 * (8 + ((nBits & 0b0000010000) >>> 4)) +   // d2 = 8 + b5
                         (8 + ((nBits & 0b0000000001)      ));    // d3 = 8 + b9
        //     11111
        case 0b11111:
            return 100 * (8 + ((nBits & 0b0010000000) >>> 7)) +   // d1 = 8 + b2
                    10 * (8 + ((nBits & 0b0000010000) >>> 4)) +   // d2 = 8 + b5
                         (8 + ((nBits & 0b0000000001)      ));    // d3 = 8 + b9
        }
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
    public static int decletToDigits(int nBits) {
        //               b6 b7 b8                b3 b4
        switch ((nBits & 0b1110) << 1 | (nBits & 0b1100000) >>> 5) {
        //     0xxxx                     b0123456789
        default:
            return 256 * (    ((nBits & 0b1110000000) >>> 7)) +   // d1 = b0 b1 b2
                    16 * (    ((nBits & 0b0001110000) >>> 4)) +   // d2 = b3 b4 b5
                         (    ((nBits & 0b0000000111)      ));    // d3 = b7 b8 b9
        //     100xx
        case 0b10000:
        case 0b10001:
        case 0b10010:
        case 0b10011:
            return 256 * (    ((nBits & 0b1110000000) >>> 7)) +   // d1 = b0 b1 b2
                    16 * (    ((nBits & 0b0001110000) >>> 4)) +   // d2 = b3 b4 b5
                         (8 + ((nBits & 0b0000000001)      ));    // d3 = 8 + b9
        //     101xx
        case 0b10100:
        case 0b10101:
        case 0b10110:
        case 0b10111:
            return 256 * (    ((nBits & 0b1110000000) >>> 7)) +   // d1 = b0 b1 b2
                    16 * (8 + ((nBits & 0b0000010000) >>> 4)) +   // d2 = 8 + b5
                         (    ((nBits & 0b0001100000) >>> 4)      // d3 = b3 b4
                            + ((nBits & 0b0000000001)      ));    //    + b9
        //     110xx
        case 0b11000:
        case 0b11001:
        case 0b11010:
        case 0b11011:
            return 256 * (8 + ((nBits & 0b0010000000) >>> 7)) +   // d1 = 8 + b2
                    16 * (    ((nBits & 0b0001110000) >>> 4)) +   // d2 = b3 b4 b5
                         (    ((nBits & 0b1100000000) >>> 7)      // d3 = b0 b1
                            + ((nBits & 0b0000000001)      ));    //    + b9
        //     11100
        case 0b11100:
            return 256 * (8 + ((nBits & 0b0010000000) >>> 7)) +   // d1 = 8 + b2
                    16 * (8 + ((nBits & 0b0000010000) >>> 4)) +   // d2 = 8 + b5
                         (    ((nBits & 0b1100000000) >>> 7)      // d3 = b0 b1
                            + ((nBits & 0b0000000001)      ));    //    + b9
        //     11101
        case 0b11101:
            return 256 * (8 + ((nBits & 0b0010000000) >>> 7)) +   // d1 = 8 + b2
                    16 * (    ((nBits & 0b1100000000) >>> 7)      // d2 = b0 b1
                            + ((nBits & 0b0000010000) >>> 4)) +   //    + b5
                         (8 + ((nBits & 0b0000000001)      ));    // d3 = 8 + b9
        //     11110
        case 0b11110:
            return 256 * (    ((nBits & 0b1110000000) >>> 7)) +   // d1 = b0 b1 b2
                    16 * (8 + ((nBits & 0b0000010000) >>> 4)) +   // d2 = 8 + b5
                         (8 + ((nBits & 0b0000000001)      ));    // d3 = 8 + b9
        //     11111
        case 0b11111:
            return 256 * (8 + ((nBits & 0b0010000000) >>> 7)) +   // d1 = 8 + b2
                    16 * (8 + ((nBits & 0b0000010000) >>> 4)) +   // d2 = 8 + b5
                         (8 + ((nBits & 0b0000000001)      ));    // d3 = 8 + b9
        }
    }

    /**
     * An extension of the ArithmeticException that carries a suggested infinite or NaN Decimal.
     */
    public static class RangeException
            extends ArithmeticException {
        public RangeException(String s, Decimal decNaN) {
            super(s);

            f_decNaN = decNaN;
        }

        public Decimal getDecimal() {
            return f_decNaN;
        }

        private final Decimal f_decNaN;
    }

    /**
     * The natural logarithm of two, shared with the binary FP templates to compute log2(x)
     * as log(x) / log(2).
     */
    public static final double LOG_2 = Math.log(2);
}
