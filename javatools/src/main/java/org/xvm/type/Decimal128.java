package org.xvm.type;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;

import org.xvm.util.Hash;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.TEN;

/**
 * A representation of an IEEE-754-2008 128-bit decimal.
 */
public class Decimal128
        extends Decimal {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Constructor used for deserialization.
     *
     * @param in  the DataInput stream to read the value from
     *
     * @throws IOException  if an issue occurs reading from the DataInput
     */
    public Decimal128(DataInput in)
            throws IOException {
        m_nHBits = in.readLong();
        m_nLBits = in.readLong();
    }

    /**
     * Construct a decimal value from two Java <code>long</code> value whose format is that of an
     * IEEE-754-2008 128-bit decimal.
     *
     * @param nHBits  a 64-bit Java <code>long</code> containing the high 64 bits of an IEEE-754-2008
     *                128-bit decimal
     * @param nLBits  a 64-bit Java <code>long</code> containing the low 64 bits of an IEEE-754-2008
     *                128-bit decimal
     */
    public Decimal128(long nHBits, long nLBits) {
        m_nHBits = nHBits;
        m_nLBits = nLBits;
    }

    /**
     * Construct a decimal value from a byte array.
     *
     * @param abValue  a byte array containing a 128-bit Decimal
     */
    public Decimal128(byte[] abValue) {
        if (abValue == null) {
            throw new IllegalArgumentException("value required");
        }

        if (abValue.length != 16) {
            throw new IllegalArgumentException("byte count != 16 (actual=" + abValue.length + ")");
        }

        int MSB = (abValue[ 0] & 0xFF) << 24
                | (abValue[ 1] & 0xFF) << 16
                | (abValue[ 2] & 0xFF) <<  8
                | (abValue[ 3] & 0xFF);
        int LSB = (abValue[ 4] & 0xFF) << 24
                | (abValue[ 5] & 0xFF) << 16
                | (abValue[ 6] & 0xFF) <<  8
                | (abValue[ 7] & 0xFF);
        m_nHBits = ((long) MSB) << 32 | LSB & 0xFFFFFFFFL;

        MSB =     (abValue[ 8] & 0xFF) << 24
                | (abValue[ 9] & 0xFF) << 16
                | (abValue[10] & 0xFF) <<  8
                | (abValue[11] & 0xFF);
        LSB =     (abValue[12] & 0xFF) << 24
                | (abValue[13] & 0xFF) << 16
                | (abValue[14] & 0xFF) <<  8
                | (abValue[15] & 0xFF);
        m_nLBits = ((long) MSB) << 32 | LSB & 0xFFFFFFFFL;
    }

    /**
     * Construct a 128-bit IEEE-754-2008 decimal value from a BigDecimal.
     *
     * @param dec  a BigDecimal value
     */
    public Decimal128(BigDecimal dec) {
        if (dec == null) {
            throw new IllegalArgumentException("value required");
        }

        convertBigDecToLongs(dec.round(MathContext.DECIMAL128));
    }

    // ----- accessors -----------------------------------------------------------------------------

    @Override
    public int getByteLength() {
        return 16;
    }

    @Override
    public MathContext getMathContext() {
        return MathContext.DECIMAL128;
    }

    @Override
    public int getByte(int i) {
        if ((i & ~0xF) != 0) {
            throw new IllegalArgumentException("index out of range: " + i);
        }

        long lBits = i < 8 ? m_nHBits : m_nLBits;
        return ((int) (lBits >>> ((i & 7) * 8))) & 0xFF;
    }

    @Override
    protected int leftmost7Bits() {
        return (int) (m_nHBits >>> 57);
    }

    @Override
    public boolean isZero() {
        return isZero(m_nLBits, m_nHBits);
    }

    @Override
    public Decimal128 scaleByPow(int n) {
        Result out = new Result();
        return out.value(scaleByPow(m_nLBits, m_nHBits, out, n));
    }

    @Override
    public Decimal128 abs() {
        Result out = new Result();
        return out.value(abs(out, m_nLBits, m_nHBits));
    }

    @Override
    public Decimal128 neg() {
        Result out = new Result();
        return out.value(neg(out, m_nLBits, m_nHBits));
    }

    @Override
    public Decimal128 floor() {
        Result out = new Result();
        return out.value(floor(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 ceil() {
        Result out = new Result();
        return out.value(ceil(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 exp() {
        Result out = new Result();
        return out.value(exp(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 log() {
        Result out = new Result();
        return out.value(log(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 log2() {
        Result out = new Result();
        return out.value(log2(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 log10() {
        Result out = new Result();
        return out.value(log10(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 sqrt() {
        Result out = new Result();
        return out.value(sqrt(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 cbrt() {
        Result out = new Result();
        return out.value(cbrt(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 sin() {
        Result out = new Result();
        return out.value(sin(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 cos() {
        Result out = new Result();
        return out.value(cos(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 tan() {
        Result out = new Result();
        return out.value(tan(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 asin() {
        Result out = new Result();
        return out.value(asin(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 acos() {
        Result out = new Result();
        return out.value(acos(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 atan() {
        Result out = new Result();
        return out.value(atan(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 sinh() {
        Result out = new Result();
        return out.value(sinh(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 cosh() {
        Result out = new Result();
        return out.value(cosh(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 tanh() {
        Result out = new Result();
        return out.value(tanh(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 asinh() {
        Result out = new Result();
        return out.value(asinh(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 acosh() {
        Result out = new Result();
        return out.value(acosh(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 atanh() {
        Result out = new Result();
        return out.value(atanh(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 deg2rad() {
        Result out = new Result();
        return out.value(deg2rad(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 rad2deg() {
        Result out = new Result();
        return out.value(rad2deg(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 nextUp() {
        Result out = new Result();
        return out.value(nextUp(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 nextDown() {
        Result out = new Result();
        return out.value(nextDown(m_nLBits, m_nHBits, out));
    }

    @Override
    public Decimal128 round(RoundingMode mode) {
        Result out = new Result();
        return out.value(round(m_nLBits, m_nHBits, out, mode));
    }

    @Override
    public Decimal128 add(Decimal that) {
        if (!(that instanceof Decimal128 other)) {
            return (Decimal128) DecimalN.of(this).add(that).toFixed(128);
        }
        Result out = new Result();
        return out.value(add(out, m_nLBits, m_nHBits, other.m_nLBits, other.m_nHBits));
    }

    @Override
    public Decimal128 subtract(Decimal that) {
        if (!(that instanceof Decimal128 other)) {
            return (Decimal128) DecimalN.of(this).subtract(that).toFixed(128);
        }
        Result out = new Result();
        return out.value(sub(out, m_nLBits, m_nHBits, other.m_nLBits, other.m_nHBits));
    }

    @Override
    public Decimal128 multiply(Decimal that) {
        if (!(that instanceof Decimal128 other)) {
            return (Decimal128) DecimalN.of(this).multiply(that).toFixed(128);
        }
        Result out = new Result();
        return out.value(mul(out, m_nLBits, m_nHBits, other.m_nLBits, other.m_nHBits));
    }

    @Override
    public Decimal128 divide(Decimal that) {
        if (!(that instanceof Decimal128 other)) {
            return (Decimal128) DecimalN.of(this).divide(that).toFixed(128);
        }
        Result out = new Result();
        return out.value(div(out, m_nLBits, m_nHBits, other.m_nLBits, other.m_nHBits));
    }

    @Override
    public Decimal128 mod(Decimal that) {
        if (!(that instanceof Decimal128 other)) {
            return (Decimal128) DecimalN.of(this).mod(that).toFixed(128);
        }
        Result out = new Result();
        return out.value(mod(out, m_nLBits, m_nHBits, other.m_nLBits, other.m_nHBits));
    }

    @Override
    public Decimal128 pow(Decimal that) {
        if (!(that instanceof Decimal128 other)) {
            return (Decimal128) DecimalN.of(this).pow(that).toFixed(128);
        }
        Result out = new Result();
        return out.value(pow(m_nLBits, m_nHBits, out, other.m_nLBits, other.m_nHBits));
    }

    @Override
    public Decimal128 pow(int nPow) {
        Result out = new Result();
        return pow(out.value(pack(out, nPow < 0, 0, Math.abs((long) nPow), 0)));
    }

    @Override
    public Decimal128 atan2(Decimal that) {
        if (!(that instanceof Decimal128 other)) {
            return (Decimal128) DecimalN.of(this).atan2(that).toFixed(128);
        }
        Result out = new Result();
        return out.value(atan2(m_nLBits, m_nHBits, out, other.m_nLBits, other.m_nHBits));
    }

    @Override
    public int compareForObjectOrder(Decimal that) {
        return that instanceof Decimal128 other
                ? compare(m_nLBits, m_nHBits, other.m_nLBits, other.m_nHBits)
                : super.compareForObjectOrder(that);
    }

    @Override
    public int numericHashCode() {
        return hashCode(m_nLBits, m_nHBits);
    }

    @Override
    public void writeBytes(DataOutput out) throws IOException {
        out.writeLong(m_nHBits);
        out.writeLong(m_nLBits);
    }

    /**
     * @return the significand of the decimal as a Java <code>BigInteger</code>
     */
    public BigInteger getSignificand() {
        return getSignificand(m_nLBits, m_nHBits);
    }

    /**
     * @return the exponent of the decimal as a Java <code>int</code>
     */
    public int getExponent() {
        return getExponent(ensureFiniteHighBits(m_nHBits));
    }

    // ----- conversions ---------------------------------------------------------------------------

    /**
     * Obtain the high 64 bits of the IEEE-754-2008 128-bit decimal.
     *
     * @return a 64-bit Java <code>long</code> containing the high bits of an IEEE-754-2008 decimal
     */
    public long getHighBits() {
        return m_nHBits;
    }

    /**
     * Obtain the low 64 bits of the IEEE-754-2008 128-bit decimal.
     *
     * @return a 64-bit Java <code>long</code> containing the low bits of an IEEE-754-2008 decimal
     */
    public long getLowBits() {
        return m_nLBits;
    }

    @Override
    public BigInteger toBigInteger() {
        return isFinite()
                ? toBigInteger(getSignificand(), getExponent())
                : null;
    }

    @Override
    public BigDecimal toBigDecimal() {
        BigDecimal dec = m_dec;
        if (dec == null && isFinite()) {
            dec = new BigDecimal(getSignificand(), -getExponent(), MathContext.DECIMAL128);
            m_dec = dec = isSigned() ? dec.negate() : dec;
        }
        return dec;
    }

    @Override
    public Decimal fromBigDecimal(BigDecimal big) {
        try {
            return new Decimal128(big);
        } catch (RangeException e) {
            return e.getDecimal();
        }
    }

    @Override
    public Decimal infinity(boolean fSigned) {
        return fSigned ? NEG_INFINITY : POS_INFINITY;
    }

    @Override
    public Decimal zero(boolean fSigned) {
        return fSigned ? NEG_ZERO : POS_ZERO;
    }

    @Override
    public Decimal nan() {
        return NaN;
    }

    @Override
    public byte[] toByteArray() {
        byte[] ab = new byte[16];

        long nBits = m_nHBits;
        int  MSB   = (int) (nBits >>> 32);
        int  LSB   = (int) nBits;

        ab[0x0] = (byte) (MSB >>> 24);
        ab[0x1] = (byte) (MSB >>> 16);
        ab[0x2] = (byte) (MSB >>>  8);
        ab[0x3] = (byte) (MSB       );
        ab[0x4] = (byte) (LSB >>> 24);
        ab[0x5] = (byte) (LSB >>> 16);
        ab[0x6] = (byte) (LSB >>>  8);
        ab[0x7] = (byte) (LSB       );

        nBits = m_nLBits;
        MSB   = (int) (nBits >>> 32);
        LSB   = (int) nBits;

        ab[0x8] = (byte) (MSB >>> 24);
        ab[0x9] = (byte) (MSB >>> 16);
        ab[0xA] = (byte) (MSB >>>  8);
        ab[0xB] = (byte) (MSB       );
        ab[0xC] = (byte) (LSB >>> 24);
        ab[0xD] = (byte) (LSB >>> 16);
        ab[0xE] = (byte) (LSB >>>  8);
        ab[0xF] = (byte) (LSB       );

        return ab;
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int hashCode() {
        return ((int) (m_nHBits >>> 32)) ^ (int) m_nHBits ^ ((int) (m_nLBits >>> 32)) ^ (int) m_nLBits;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Decimal128 that &&
            this.m_nHBits == that.m_nHBits & that.m_nLBits == that.m_nLBits;
    }

    @Override
    public String toString() {
        return format(m_nLBits, m_nHBits);
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * Test the passed high 64 bits of a 128-bit decimal to ensure that they are finite; if they are
     * not, throw an exception.
     *
     * @param nHBits  the high 64 bits of a 128-bit IEEE-754-2008 decimal value
     *
     * @return the high 64 bits of a finite 128-bit IEEE-754-2008 decimal value
     *
     * @throws NumberFormatException if the decimal is either a NaN or an Infinity value
     */
    private static long ensureFiniteHighBits(long nHBits) {
        if ((nHBits & G0_G3_MASK) == G0_G3_MASK) {
            throw new NumberFormatException("Not a finite value");
        }
        return nHBits;
    }

    /**
     * Convert a Java BigDecimal to an IEEE 754 128-bit decimal.
     *
     * @throws ArithmeticException if the value is out of range
     */
    private void convertBigDecToLongs(BigDecimal dec) {
        // get the sign
        boolean fNeg;
        switch (dec.signum()) {
        case -1:
            fNeg = true;
            break;

        case 0:
            // this is cheating a little bit, but the value is zero, so just steal the bits from
            // the well-known zero value
            m_nHBits = POS_ZERO.m_nHBits;
            m_nLBits = POS_ZERO.m_nLBits;
            return;

        case 1:
            fNeg = false;
            break;

        default:
            throw new IllegalStateException();
        }

        // get the raw significand
        BigInteger bint = dec.unscaledValue().abs();
        if (bint.bitLength() > 114) {
            // we have 113 bits for the significand, and the bitLength of a big integer includes an
            // extra bit for a sign, so we know if the big integer needs more than 114 bits, that
            // we can't translate that into a declet-based form that uses no more than 113 bits;
            // note that we could still overflow, but we'll detect that only when we're done making
            // all of the declets (because there should only be a single decimal digit value 0..9
            // left at that point)
            throw new ArithmeticException("significand is >34 digits: " + bint);
        }

        // get the biased exponent (the scale is basically a negative exponent)
        int nExp = 6176 - dec.scale();
        if (nExp < 0 || nExp >= 12288) {
            throw new ArithmeticException("biased exponent is out of range [0,12288): " + nExp);
        }

        // now we're ready to produce the bits, starting with the 11 declets
        long nHBits = 0;
        long nLBits = 0;
        for (int i = 0; i < 11 && bint.signum() > 0; ++i) {
            BigInteger[] abintDivRem = bint.divideAndRemainder(BIGINT_THOUSAND);
            BigInteger   bintTriad   = abintDivRem[1];

            int nDeclet = intToDeclet(bintTriad.intValue());
            if (i < 6) {
                nLBits |= ((long) nDeclet) << (i * 10);
            } else if (i == 6) {
                // split the declet across the high and low bits
                nLBits |= ((long) nDeclet) << 60;
                nHBits  = nDeclet >>> 4;            // rightmost 4 bits are in the "low bits" long
            } else {
                // declet 7 starts at bit 6 of the "high bits" long
                nHBits |= ((long) nDeclet) << ((i - 7) * 10 + 6);
            }

            bint = abintDivRem[0];
        }

        // store the least significant 12 bits of the exponent into the combo field starting at G5
        nHBits |=  (nExp & 0xFFFL) << 46;

        // get remaining significand
        int nSigRem = bint.intValueExact();
        if (nSigRem > 9) {
            throw new ArithmeticException("significand is >34 digits: " + dec.unscaledValue().abs());
        }

        // remaining significand of 8 or 9 is stored in G4 as 0 or 1, with remaining exponent stored
        // in G2-G3, and G0-G1 both set to 1; otherwise, remaining significand (3 bits) is stored in
        // G2-G4 with remaining exponent stored in G0-G1
        int nGBits = nSigRem >= 8                                   // G01234
                ? (0b11000 | (nSigRem & 0b00001) | ((nExp & 0b110000000_00000) >>> 11))
                : (          (nSigRem & 0b00111) | ((nExp & 0b110000000_00000) >>>  9));
        nHBits |= ((long) nGBits) << G4_SHIFT;

        // store the sign bit
        if (fNeg) {
            nHBits |= SIGN_BIT;
        }

        m_nHBits = nHBits;
        m_nLBits = nLBits;
    }

    // ----- constants -----------------------------------------------------------------------------

    /**
     * One thousand, in a BigInteger format.
     */
    private static final BigInteger BIGINT_THOUSAND     = BigInteger.valueOf(1000);

    /**
     * The sign bit for the high 64 bits of a 128-bit IEEE 754 decimal.
     */
    private static final long       SIGN_BIT            = 1L << 63;

    /**
     * The amount to shift the G3 bit in the high 64 bits of a 128-bit IEEE 754 decimal.
     */
    private static final int        G3_SHIFT            = 59;

    /**
     * The bit mask for the G0-G3 bits of the high 64 bits of a 128-bit IEEE 754 decimal.
     */
    private static final long       G0_G3_MASK          = 0b1111L << G3_SHIFT;

    /**
     * The amount to shift the G4 bit in the high 64 bits of a 128-bit IEEE 754 decimal
     */
    private static final int        G4_SHIFT            = 58;

    /**
     * The value for the G0-G4 bits of the high 64 bits of a 128-bit IEEE 754 decimal that indicate
     * that the decimal value is "Not a Number" (NaN).
     */
    private static final long       G0_G4_NAN           = 0b11111L << G4_SHIFT;

    /**
     * The value for the G0-G4 bits in the high 64 bits of a 128-bit IEEE 754 decimal that indicate
     * that the decimal value is infinite.
     */
    private static final long       G0_G4_INF           = 0b11110L << G4_SHIFT;

    /**
     * The decimal value for zero.
     */
    public static final Decimal128  POS_ZERO            = new Decimal128(0x2208000000000000L, 0);

    /**
     * The decimal value for negative zero.
     */
    public static final Decimal128  NEG_ZERO            = new Decimal128(0xA208000000000000L, 0);

    /**
     * The decimal value for positive one (1).
     */
    public static final Decimal128  POS_ONE             = new Decimal128(0x2208000000000000L, 1);

    /**
     * The decimal value for negative one (-1).
     */
    public static final Decimal128  NEG_ONE             = new Decimal128(0xA208000000000000L, 1);

    /**
     * The decimal value for Not-A-Number (NaN).
     */
    public static final Decimal128  NaN                 = new Decimal128(G0_G4_NAN, 0L);

    /**
     * The decimal value for positive infinity.
     */
    public static final Decimal128  POS_INFINITY        = new Decimal128(G0_G4_INF, 0L);

    /**
     * The decimal value for negative infinity.
     */
    public static final Decimal128  NEG_INFINITY        = new Decimal128(SIGN_BIT | G0_G4_INF, 0L);

    /**
     * A two-word operation returns the low word and writes the high word to the caller.
     */
    public interface HighWord {
        long getHigh();

        void setHigh(long high);
    }

    public static final class Result implements HighWord {
        private long high;

        @Override
        public long getHigh() {
            return high;
        }

        @Override
        public void setHigh(long high) {
            this.high = high;
        }

        public Decimal128 value(long low) {
            return new Decimal128(high, low);
        }
    }

    public static final long POS_INFINITY_HIGH = G0_G4_INF;
    public static final long NaN_HIGH          = G0_G4_NAN;
    public static final long POS_ZERO_MS64BITS = 0x2208000000000000L;

    // ----- IEEE 754 decimal128 interchange format ------------------------------------------------

    public static final boolean SIGNED = true;

    public static final int BIT_LENGTH             = 128;
    public static final int BYTE_LENGTH            = 16;
    public static final int RADIX                  = 10;
    public static final int PRECISION              = 34;
    public static final int EMAX                   = 6144;
    public static final int EMIN                   = 1 - EMAX;
    public static final int BIAS                   = 6176;
    public static final int SIGNIFICAND_BIT_LENGTH = 110;
    public static final int EXPONENT_BIT_LENGTH    = 12;
    public static final int MIN_EXPONENT           = -BIAS;
    public static final int MAX_EXPONENT           = EMAX - PRECISION + 1;

    // Keep the six low declets (18 decimal digits) together. The seventh declet straddles
    // the two words. The upper limb holds the other 16 digits, including the leading digit.
    private static final long BASE  = 1_000_000_000_000_000_000L;
    private static final long LIMIT =    10_000_000_000_000_000L;
    private static final long MASK  = (1L << 46) - 1;

    private static final BigInteger[] POWERS = new BigInteger[104];

    static {
        POWERS[0] = ONE;
        for (int i = 1; i < POWERS.length; ++i) {
            POWERS[i] = POWERS[i - 1].multiply(TEN);
        }
    }

    private static BigInteger pow10(int n) {
        return n < POWERS.length ? POWERS[n] : TEN.pow(n);
    }

    private static int digits(BigInteger n) {
        int estimate = (int) (n.bitLength() * 0.3010299956639812);
        return n.compareTo(pow10(estimate)) < 0 ? Math.max(1, estimate) : estimate + 1;
    }

    public static int digits(long n) {
        int estimate = (64 - Long.numberOfLeadingZeros(n)) * 1233 >>> 12;
        return n < POW10[estimate] ? Math.max(1, estimate) : estimate + 1;
    }

    private static int digits(long upper, long lower) {
        return upper == 0 ? digits(lower) : 18 + digits(upper);
    }

    public static boolean finite(long hi) {
        return (hi & POS_INFINITY_HIGH) != POS_INFINITY_HIGH;
    }

    public static boolean infinite(long hi) {
        return (hi & NaN_HIGH) == POS_INFINITY_HIGH;
    }

    public static boolean nan(long hi) {
        return (hi & NaN_HIGH) == NaN_HIGH;
    }

    public static boolean isZero(long lo, long hi) {
        int g = (int) (hi >>> 58) & 31;
        return lo == 0 && (hi & MASK) == 0 && g < 24 && (g & 7) == 0;
    }

    public static boolean isCanonical(long lo, long hi) {
        if (infinite(hi)) {
            return lo == 0 && (hi & Long.MAX_VALUE) == POS_INFINITY_HIGH;
        }
        if (nan(hi) && (hi & ~(SIGN_BIT | NaN_HIGH | MASK)) != 0) {
            return false;
        }
        long t = hi << 4 | lo >>> 60;
        return encode(low(lo)) == (lo & ((1L << 60) - 1))
                && encode(decode(0, t)) == (t & ((1L << 50) - 1));
    }

    public static int signum(long lo, long hi) {
        return isZero(lo, hi) ? 0 : hi < 0 ? -1 : 1;
    }

    public static boolean isSubnormal(long lo, long hi) {
        return finite(hi) && !isZero(lo, hi)
                && getExponent(hi) + digits(upper(lo, hi), low(lo)) <= EMIN;
    }

    public static boolean isNormal(long lo, long hi) {
        return finite(hi) && !isZero(lo, hi) && !isSubnormal(lo, hi);
    }

    public static int getExponent(long hi) {
        int g = (int) (ensureFiniteHighBits(hi) >>> 58) & 31;
        int e = g < 24 ? g >>> 3 : (g >>> 1) & 3;
        return (e << 12 | (int) (hi >>> 46) & 4095) - BIAS;
    }

    public static long upper(long lo, long hi) {
        int  g = (int) (hi >>> 58) & 31;
        long c = g < 24 ? g & 7 : 8 | (g & 1);
        return decode(c, hi << 4 | lo >>> 60);
    }

    public static long low(long lo) {
        return decode(DECODE[(int) (lo >>> 50) & 1023], lo);
    }

    private static long decode(long c, long t) {
        c = c * 1000 + DECODE[(int) (t >>> 40) & 1023];
        c = c * 1000 + DECODE[(int) (t >>> 30) & 1023];
        c = c * 1000 + DECODE[(int) (t >>> 20) & 1023];
        c = c * 1000 + DECODE[(int) (t >>> 10) & 1023];
        return c * 1000 + DECODE[(int) t & 1023];
    }

    public static long encode(long c) {
        long t = 0;
        for (int i = 0; c != 0; i += 10) {
            t |= (long) ENCODE[(int) (c % 1000)] << i;
            c /= 1000;
        }
        return t;
    }

    public static long pack(HighWord out, boolean negative, long upper, long lower, int q) {
        assert upper >= 0 && upper < LIMIT && lower >= 0 && lower < BASE;
        assert q >= MIN_EXPONENT && q <= MAX_EXPONENT;
        int  e = q + BIAS;
        long d = upper / (LIMIT / 10);
        long g = d < 8 ? (e >>> 12) << 3 | d : 24 | (e >>> 12) << 1 | (d & 1);
        long t = encode(upper % (LIMIT / 10));
        out.setHigh((negative ? SIGN_BIT : 0) | g << 58 | (long) (e & 4095) << 46 | t >>> 4);
        return t << 60 | encode(lower);
    }

    public static long special(HighWord out, boolean negative, long header) {
        out.setHigh(header | (negative ? SIGN_BIT : 0));
        return 0;
    }

    private static long payload(HighWord out, long lo, long hi) {
        long t = encode(decode(0, hi << 4 | lo >>> 60));
        out.setHigh((hi & SIGN_BIT) | NaN_HIGH | t >>> 4);
        return t << 60 | encode(low(lo));
    }

    private static long propagate(HighWord out, long xl, long xh, long yl, long yh) {
        return nan(xh) ? payload(out, xl, xh) : payload(out, yl, yh);
    }

    public static long canonical(HighWord out, long lo, long hi) {
        return finite(hi) ? pack(out, hi < 0, upper(lo, hi), low(lo), getExponent(hi))
                : nan(hi) ? payload(out, lo, hi)
                : special(out, hi < 0, POS_INFINITY_HIGH);
    }

    public static long neg(HighWord out, long lo, long hi) {
        out.setHigh(hi ^ SIGN_BIT);
        return lo;
    }

    public static long abs(HighWord out, long lo, long hi) {
        out.setHigh(hi & Long.MAX_VALUE);
        return lo;
    }

    public static long copySign(HighWord out, long lo, long hi, long signHigh) {
        out.setHigh((hi & Long.MAX_VALUE) | (signHigh & SIGN_BIT));
        return lo;
    }

    private static BigInteger coefficient(long upper, long lower) {
        return upper == 0 ? BigInteger.valueOf(lower) : BigInteger.valueOf(upper).multiply(POWERS[18]).add(BigInteger.valueOf(lower));
    }

    public static BigInteger getSignificand(long lo, long hi) {
        ensureFiniteHighBits(hi);
        return coefficient(upper(lo, hi), low(lo));
    }

    private static long pack(HighWord out, boolean negative, BigInteger c, int q) {
        if (c.bitLength() <= 63 && c.longValue() < BASE) {
            return pack(out, negative, 0, c.longValue(), q);
        }
        BigInteger[] parts = c.divideAndRemainder(POWERS[18]);
        return pack(out, negative, parts[0].longValue(), parts[1].longValue(), q);
    }

    // ----- rounding and exponent limits -----------------------------------------------------------

    private static long zero(HighWord out, boolean negative, int q) {
        return pack(out, negative, 0, 0, Math.clamp(q, MIN_EXPONENT, MAX_EXPONENT));
    }

    private static long finish(HighWord out, boolean negative, BigInteger c, int q) {
        return finish(out, negative, c, q, false);
    }

    /**
     * Round once, including at the subnormal boundary. A nonzero tail following the last
     * retained guard digit distinguishes a midpoint from a value just above it.
     */
    private static long finish(HighWord out, boolean negative, BigInteger c, int q, boolean sticky) {
        assert c.signum() >= 0;
        if (c.signum() == 0) {
            return zero(out, negative, q);
        }
        int digits = digits(c);
        int drop = Math.max(digits - PRECISION, MIN_EXPONENT - q);
        if (drop > digits) {
            return zero(out, negative, MIN_EXPONENT);
        }
        if (drop > 0) {
            BigInteger scale = pow10(drop);
            BigInteger[] qr = c.divideAndRemainder(scale);
            c = qr[0];
            int cmp = qr[1].shiftLeft(1).compareTo(scale);
            if (cmp > 0 || cmp == 0 && (sticky || c.testBit(0))) {
                c = c.add(ONE);
            }
            q += drop;
            if (c.equals(POWERS[PRECISION])) {
                c = POWERS[PRECISION - 1];
                ++q;
            }
        }
        if (q > MAX_EXPONENT) {
            if (q > EMAX || digits(c) + q - MAX_EXPONENT > PRECISION) {
                return special(out, negative, POS_INFINITY_HIGH);
            }
            c = c.multiply(pow10(q - MAX_EXPONENT));
            q = MAX_EXPONENT;
        }
        return pack(out, negative, c, q);
    }

    // A sum of aligned limbs can carry one extra digit. Small products can carry two.
    private static long reduce(HighWord out, boolean negative, long upper, long lower, int q) {
        return reduce(out, negative, upper, lower, q, false);
    }

    public static long reduce(HighWord out, boolean negative, long upper, long lower, int q,
                        boolean sticky) {
        if (q < MIN_EXPONENT || q > MAX_EXPONENT) {
            return finish(out, negative, coefficient(upper, lower), q, sticky);
        }
        if (upper >= LIMIT) {
            long scale = upper < 10 * LIMIT ? 10 : 100;
            long rest = lower % scale;
            lower = upper % scale * (BASE / scale) + lower / scale;
            upper /= scale;
            q += scale == 10 ? 1 : 2;
            if (rest * 2 > scale || rest * 2 == scale && (sticky || (lower & 1) != 0)) {
                if (++lower == BASE) {
                    lower = 0;
                    if (++upper == LIMIT) {
                        upper /= 10;
                        ++q;
                    }
                }
            }
            if (q > MAX_EXPONENT) {
                return special(out, negative, POS_INFINITY_HIGH);
            }
        }
        return pack(out, negative, upper, lower, q);
    }

    // ----- arithmetic ----------------------------------------------------------------------------

    public static long add(HighWord out, long xl, long xh, long yl, long yh) {
        if (!finite(xh) || !finite(yh)) {
            if (nan(xh) || nan(yh)) {
                return propagate(out, xl, xh, yl, yh);
            }
            if (infinite(xh) && infinite(yh) && (xh ^ yh) < 0) {
                return special(out, false, NaN_HIGH);
            }
            return special(out, (infinite(xh) ? xh : yh) < 0, POS_INFINITY_HIGH);
        }
        int qx = getExponent(xh);
        int qy = getExponent(yh);
        if (qx < qy) {
            return addFinite(out, yh < 0, upper(yl, yh), low(yl), qy,
                    xh < 0, upper(xl, xh), low(xl), qx);
        }
        return addFinite(out, xh < 0, upper(xl, xh), low(xl), qx,
                yh < 0, upper(yl, yh), low(yl), qy);
    }

    public static long sub(HighWord out, long xl, long xh, long yl, long yh) {
        return nan(yh) ? propagate(out, xl, xh, yl, yh)
                        : add(out, xl, xh, yl, yh ^ SIGN_BIT);
    }

    // Align at the smaller quantum when both coefficients fit in two limbs.
    private static long addFinite(HighWord out, boolean negA, long ah, long al, int qa,
                                  boolean negB, long bh, long bl, int qb) {
        int gap = qa - qb;
        if (gap != 0 && (ah | al) != 0) {
            if (gap > 18 || ah >= POW10[18 - gap]) {
                return sum(out, negA, coefficient(ah, al), qa, negB, coefficient(bh, bl), qb);
            }
            long scale = POW10[gap];
            long split = POW10[18 - gap];
            ah = ah * scale + al / split;
            al = al % split * scale;
        }
        long hi;
        long lo;
        if (negA == negB) {
            hi = ah + bh;
            lo = al + bl;
            if (lo >= BASE) {
                ++hi;
                lo -= BASE;
            }
            if (hi >= BASE) {
                return finish(out, negA, coefficient(hi, lo), qb);
            }
        } else {
            hi = ah - bh;
            lo = al - bl;
            if (hi < 0 || hi == 0 && lo < 0) {
                hi = -hi;
                lo = -lo;
                negA = negB;
            }
            if (lo < 0) {
                --hi;
                lo += BASE;
            }
            if ((hi | lo) == 0) {
                negA = false;
            }
        }
        return reduce(out, negA, hi, lo, qb);
    }

    // Either operand can be an unrounded 68-digit product. Beyond a gap of 104 places
    // even that product can only affect rounding through a carry, a borrow or a tie.
    private static long sum(HighWord out, boolean negA, BigInteger a, int qa,
                            boolean negB, BigInteger b, int qb) {
        if (qa < qb) {
            return sum(out, negB, b, qb, negA, a, qa);
        }
        if (a.signum() == 0) {
            return finish(out, negB && (negA || b.signum() != 0), b, qb);
        }
        int gap = Math.min(104, qa - qb);
        a = a.multiply(pow10(gap));
        BigInteger c = negA == negB ? a.add(b) : a.subtract(b);
        boolean negative = c.signum() == 0 ? negA && negB : negA ^ (c.signum() < 0);
        return finish(out, negative, c.abs(), qa - gap);
    }

    public static long mul(HighWord out, long xl, long xh, long yl, long yh) {
        boolean negative = (xh ^ yh) < 0;
        if (!finite(xh) || !finite(yh)) {
            if (nan(xh) || nan(yh)) {
                return propagate(out, xl, xh, yl, yh);
            }
            return isZero(xl, xh) || isZero(yl, yh) ? special(out, false, NaN_HIGH)
                    : special(out, negative, POS_INFINITY_HIGH);
        }
        int q = getExponent(xh) + getExponent(yh);
        long ah = upper(xl, xh);
        long bh = upper(yl, yh);
        long a = low(xl);
        long b = low(yl);
        // When only one operand has an upper limb, its contribution to the product
        // goes entirely into the upper limb. Split the low limbs at 10^9 to keep the
        // cross products and their sum in a signed long.
        if ((ah | bh) == 0 || (ah == 0 || bh == 0) && digits(ah, a) + digits(bh, b) <= 36) {
            long base = 1_000_000_000;
            long cross = a / base * (b % base) + b / base * (a % base);
            long lo = a % base * (b % base) + cross % base * base;
            long hi = a / base * (b / base) + cross / base + ah * b + bh * a;
            if (lo >= BASE) {
                ++hi;
                lo -= BASE;
            }
            return reduce(out, negative, hi, lo, q);
        }
        return finish(out, negative, coefficient(ah, a).multiply(coefficient(bh, b)), q);
    }

    public static long fma(long xl, long xh, HighWord out, long yl, long yh, long zl, long zh) {
        if (nan(xh) || nan(yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        if (nan(zh)) {
            return payload(out, zl, zh);
        }
        if (!finite(xh) || !finite(yh)) {
            long product = mul(out, xl, xh, yl, yh);
            return add(out, product, out.getHigh(), zl, zh);
        }
        if (infinite(zh)) {
            return canonical(out, zl, zh);
        }
        BigInteger product = getSignificand(xl, xh).multiply(getSignificand(yl, yh));
        return sum(out, (xh ^ yh) < 0, product, getExponent(xh) + getExponent(yh),
                zh < 0, getSignificand(zl, zh), getExponent(zh));
    }

    public static long div(HighWord out, long xl, long xh, long yl, long yh) {
        boolean negative = (xh ^ yh) < 0;
        if (nan(xh) || nan(yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        if (infinite(yh)) {
            return infinite(xh) ? special(out, false, NaN_HIGH)
                                 : zero(out, negative, MIN_EXPONENT);
        }
        if (infinite(xh) || isZero(yl, yh)) {
            return isZero(xl, xh) ? special(out, false, NaN_HIGH)
                                   : special(out, negative, POS_INFINITY_HIGH);
        }
        int q = getExponent(xh) - getExponent(yh);
        if (isZero(xl, xh)) {
            return zero(out, negative, q);
        }
        if (xl == yl && (xh << 1) == (yh << 1)) {
            return pack(out, negative, 0, 1, 0);
        }

        long ah = upper(xl, xh);
        long al = low(xl);
        long bh = upper(yl, yh);
        long bl = low(yl);

        // Normalize both coefficients to 34 digits, so 0.1 < a/b < 10. Bring down
        // eight digits, then nine at a time. This gives 35 or 36 digits including
        // the guard digit, with each quotient chunk strictly below 10^9.
        int ax = PRECISION - digits(ah, al);
        int bx = PRECISION - digits(bh, bl);
        if (ax >= 18) {
            ah = al * POW10[ax - 18];
            al = 0;
        } else {
            ah = ah * POW10[ax] + al / POW10[18 - ax];
            al = al % POW10[18 - ax] * POW10[ax];
        }
        if (bx >= 18) {
            bh = bl * POW10[bx - 18];
            bl = 0;
        } else {
            bh = bh * POW10[bx] + bl / POW10[18 - bx];
            bl = bl % POW10[18 - bx] * POW10[bx];
        }
        int preferred = q;
        q += bx - ax;

        long base = 1_000_000_000;
        long upper = 0;
        long lower = 0;
        for (int i = 0; i < 4; ++i) {
            long scale = i == 0 ? 100_000_000 : base;
            long split = i == 0 ? 10_000_000_000L : base;
            // The high limbs alone estimate each chunk to within one unit, since
            // bh is at least 10^15. Correct it using the exact two-limb remainder.
            long digit = (long) ((double) ah * scale / bh);
            long p = bl % base * digit;
            long t = bl / base * digit + p / base;

            // The high products may overflow. Their difference fits in a long
            // because the residual is between -b and 2b.
            ah = ah * scale + al / split - bh * digit - t / base;
            al = al % split * scale - (t % base * base + p % base);
            if (al < 0) {
                --ah;
                al += BASE;
            }
            if (ah < 0) {
                --digit;
                ah += bh;
                al += bl;
                if (al >= BASE) {
                    ++ah;
                    al -= BASE;
                }
            } else if (ah > bh || ah == bh && al >= bl) {
                ++digit;
                ah -= bh;
                al -= bl;
                if (al < 0) {
                    --ah;
                    al += BASE;
                }
            }
            assert ah >= 0 && (ah < bh || ah == bh && al < bl);
            assert digit >= 0 && digit < base;
            upper = upper * scale + lower / split;
            lower = lower % split * scale + digit;
            q -= i == 0 ? 8 : 9;
            if ((ah | al) == 0 && q <= preferred) {
                // Remove trailing zeros only for exact quotients, stopping at the
                // preferred exponent even if more zeros could be removed.
                while (q < preferred && lower % 10 == 0) {
                    lower = lower / 10 + upper % 10 * (BASE / 10);
                    upper /= 10;
                    ++q;
                }
                return reduce(out, negative, upper, lower, q);
            }
        }
        return reduce(out, negative, upper, lower, q, true);
    }

    /**
     * Bring down up to nine digits. The estimate is below 10^9 before rounding, so its
     * error is less than one unit. Subtraction modulo 2^64 recovers the exact residual
     * even when both products overflow, since the residual lies between -b and 2b.
     */
    private static long chunk(long remainder, long scale, long digits, long b) {
        long estimate = (long) (((double) remainder * scale + digits) / b);
        long residual = remainder * scale + digits - estimate * b;
        return residual < 0 ? estimate - 1 : residual >= b ? estimate + 1 : estimate;
    }

    private static long exact(HighWord out, boolean negative, BigInteger c, int q, int preferred) {
        while (q < preferred && !c.testBit(0)) {
            BigInteger[] qr = c.divideAndRemainder(TEN);
            if (qr[1].signum() != 0) {
                break;
            }
            c = qr[0];
            ++q;
        }
        return finish(out, negative, c, q);
    }

    public static long quotient(long xl, long xh, HighWord out, long yl, long yh) {
        if (!finite(xh) || !finite(yh) || isZero(yl, yh)) {
            return div(out, xl, xh, yl, yh);
        }
        boolean negative = (xh ^ yh) < 0;
        int gap = getExponent(xh) - getExponent(yh);
        if (isZero(xl, xh) || gap < -PRECISION) {
            return zero(out, negative, 0);
        }
        BigInteger a = getSignificand(xl, xh);
        BigInteger b = getSignificand(yl, yh);
        if (gap < 0) {
            return pack(out, negative, a.divide(b.multiply(pow10(-gap))), 0);
        }
        // Digits beyond the guard digit only matter if the integral quotient has
        // a nonzero tail. Discard any fractional part before testing that tail.
        int shift = Math.min(gap, 2 * PRECISION + 1);
        BigInteger[] qr = a.multiply(pow10(shift)).divideAndRemainder(b);
        int tail = gap - shift;
        boolean sticky = tail > 0 && qr[1].signum() != 0 && (tail >= PRECISION
                || qr[1].multiply(pow10(tail)).compareTo(b) >= 0);
        return finish(out, negative, qr[0], tail, sticky);
    }

    public static long remainder(long xl, long xh, HighWord out, long yl, long yh) {
        return remainder(out, xl, xh, yl, yh, false);
    }

    public static long ieeeRemainder(long xl, long xh, HighWord out, long yl, long yh) {
        return remainder(out, xl, xh, yl, yh, true);
    }

    private static long remainder(HighWord out, long xl, long xh, long yl, long yh, boolean nearest) {
        if (nan(xh) || nan(yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        if (infinite(xh) || isZero(yl, yh)) {
            return special(out, false, NaN_HIGH);
        }
        if (infinite(yh)) {
            return canonical(out, xl, xh);
        }
        int q = getExponent(yh);
        int gap = getExponent(xh) - q;
        if (gap == 0) {
            return alignedRemainder(out, xh < 0, upper(xl, xh), low(xl),
                    upper(yl, yh), low(yl), q, nearest);
        }
        if (gap < -PRECISION) {
            return canonical(out, xl, xh);
        }
        BigInteger a = getSignificand(xl, xh);
        BigInteger b = getSignificand(yl, yh);
        if (gap < 0) {
            b = b.multiply(pow10(-gap));
            q += gap;
        }
        BigInteger modulus = nearest ? b.shiftLeft(1) : b;
        if (gap > 0) {
            a = a.multiply(gap <= 68 ? pow10(gap) : TEN.modPow(BigInteger.valueOf(gap), modulus));
        }
        BigInteger r = a.remainder(modulus);
        boolean odd = r.compareTo(b) >= 0;
        if (odd) {
            r = r.subtract(b);
        }
        if (nearest) {
            int cmp = r.shiftLeft(1).compareTo(b);
            if (cmp > 0 || cmp == 0 && odd) {
                r = r.subtract(b);
            }
        }
        return pack(out, xh < 0 ^ r.signum() < 0, r.abs(), q);
    }

    /**
     * Reduce two coefficients at the same quantum by binary long division. Each shift
     * crosses the decimal limb boundary exactly because the base is even. The final
     * subtraction gives the quotient's parity for IEEE remainder.
     */
    private static long alignedRemainder(HighWord out, boolean negative, long ah, long al,
                                         long bh, long bl, int q, boolean nearest) {
        boolean odd;
        if ((ah | bh) == 0) {
            odd = (al / bl & 1) != 0;
            al %= bl;
        } else {
            int shifts = 0;
            while (bh < ah || bh == ah && bl < al) {
                bh *= 2;
                bl *= 2;
                if (bl >= BASE) {
                    ++bh;
                    bl -= BASE;
                }
                ++shifts;
            }
            while (true) {
                odd = ah > bh || ah == bh && al >= bl;
                if (odd) {
                    ah -= bh;
                    al -= bl;
                    if (al < 0) {
                        --ah;
                        al += BASE;
                    }
                }
                if (shifts-- == 0) {
                    break;
                }
                bl = bl / 2 + (bh & 1) * (BASE / 2);
                bh /= 2;
            }
        }
        if (nearest) {
            long hi = bh - ah;
            long lo = bl - al;
            if (lo < 0) {
                --hi;
                lo += BASE;
            }
            if (ah > hi || ah == hi && (al > lo || al == lo && odd)) {
                return pack(out, !negative, hi, lo, q);
            }
        }
        return pack(out, negative, ah, al, q);
    }

    public static long mod(HighWord out, long xl, long xh, long yl, long yh) {
        if (infinite(yh) && !nan(xh)) {
            return special(out, false, NaN_HIGH);
        }
        if (finite(xh) && finite(yh) && !isZero(yl, yh) && upper(yl, yh) == 0) {
            int q = getExponent(yh);
            int gap = getExponent(xh) - q;
            long ah = upper(xl, xh);
            long al = low(xl);
            long b = low(yl);
            if (gap < 0) {
                if (-gap > 18 - digits(b)) {
                    return modWide(out, xl, xh, yl, yh);
                }
                b *= POW10[-gap];
                q += gap;
            } else if (gap > 18) {
                return modWide(out, xl, xh, yl, yh);
            }

            long r = ah % b;
            if (r == 0) {
                r = al % b;
            } else {
                long base = 1_000_000_000;
                r = r * base + al / base - chunk(r, base, al / base, b) * b;
                r = r * base + al % base - chunk(r, base, al % base, b) * b;
            }
            while (gap > 0) {
                int shift = Math.min(gap, 9);
                long scale = POW10[shift];
                r = r * scale - chunk(r, scale, 0, b) * b;
                gap -= shift;
            }
            if (r != 0 && (xh ^ yh) < 0) {
                r = b - r;
            }
            return pack(out, yh < 0, 0, r, q);
        }
        return modWide(out, xl, xh, yl, yh);
    }

    private static long modWide(HighWord out, long xl, long xh, long yl, long yh) {
        long rl = remainder(xl, xh, out, yl, yh);
        long rh = out.getHigh();
        if (nan(rh) || (xh ^ yh) >= 0) {
            return rl;
        }
        if (isZero(rl, rh)) {
            return neg(out, rl, rh);
        }
        long m = add(out, yl, yh, rl, rh);
        // Ecstasy excludes the divisor even when the corrected result rounds back to it.
        return compare(m, out.getHigh(), yl, yh) == 0 ? next(yl, yh, out, yh < 0) : m;
    }

    // ----- rounding, scaling and adjacent values --------------------------------------------------

    public static long floor(long lo, long hi, HighWord out) {
        return round(lo, hi, out, RoundingMode.FLOOR);
    }

    public static long ceil(long lo, long hi, HighWord out) {
        return round(lo, hi, out, RoundingMode.CEILING);
    }

    public static long round(long lo, long hi, HighWord out, RoundingMode direction) {
        if (nan(hi)) {
            return payload(out, lo, hi);
        }
        if (infinite(hi) || getExponent(hi) >= 0) {
            return canonical(out, lo, hi);
        }
        return roundTo(lo, hi, out, 0, direction);
    }

    public static long quantize(long xl, long xh, HighWord out, long yl, long yh, RoundingMode direction) {
        if (nan(xh) || nan(yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        if (infinite(xh) || infinite(yh)) {
            return infinite(xh) && infinite(yh) ? canonical(out, xl, xh)
                    : special(out, false, NaN_HIGH);
        }
        return roundTo(xl, xh, out, getExponent(yh), direction);
    }

    private static long roundTo(long lo, long hi, HighWord out, int q, RoundingMode direction) {
        long upper = upper(lo, hi);
        long lower = low(lo);
        int drop = q - getExponent(hi);
        if (drop == 0 || (upper | lower) == 0) {
            return pack(out, hi < 0, upper, lower, q);
        }
        if (drop < 0) {
            if (digits(upper, lower) - drop > PRECISION) {
                return special(out, false, NaN_HIGH);
            }
            return pack(out, hi < 0, coefficient(upper, lower).multiply(pow10(-drop)), q);
        }
        lower = integerLow(upper, lower, drop, hi < 0,
                direction == null ? RoundingMode.HALF_UP : direction);
        upper = drop >= 18 ? 0 : upper / POW10[drop];
        if (lower == BASE) {
            ++upper;
            lower = 0;
        }
        return pack(out, hi < 0, upper, lower, q);
    }

    public static long scaleByPow(long lo, long hi, HighWord out, long n) {
        if (!finite(hi)) {
            return canonical(out, lo, hi);
        }
        int q = getExponent(hi) + Math.clamp(n, -2 * BIAS, 2 * BIAS);
        return reduce(out, hi < 0, upper(lo, hi), low(lo), q);
    }

    public static long nextUp(long lo, long hi, HighWord out) {
        return next(lo, hi, out, true);
    }

    public static long nextDown(long lo, long hi, HighWord out) {
        return next(lo, hi, out, false);
    }

    private static long next(long lo, long hi, HighWord out, boolean up) {
        if (nan(hi)) {
            return payload(out, lo, hi);
        }
        boolean negative = hi < 0;
        boolean increase = up != negative;
        if (infinite(hi)) {
            return increase ? canonical(out, lo, hi)
                            : pack(out, negative, LIMIT - 1, BASE - 1, MAX_EXPONENT);
        }
        if (isZero(lo, hi)) {
            return pack(out, !up, 0, 1, MIN_EXPONENT);
        }
        long upper = upper(lo, hi);
        long lower = low(lo);
        int q = getExponent(hi);
        int shift = Math.min(q - MIN_EXPONENT, PRECISION - digits(upper, lower));
        q -= shift;
        if (shift >= 18) {
            upper = lower * POW10[shift - 18];
            lower = 0;
        } else if (shift > 0) {
            upper = upper * POW10[shift] + lower / POW10[18 - shift];
            lower = lower % POW10[18 - shift] * POW10[shift];
        }
        if (increase) {
            if (++lower == BASE) {
                lower = 0;
                ++upper;
            }
            return reduce(out, negative, upper, lower, q);
        }
        if (lower == 0) {
            if (upper == LIMIT / 10 && q > MIN_EXPONENT) {
                return pack(out, negative, LIMIT - 1, BASE - 1, q - 1);
            }
            --upper;
            lower = BASE;
        }
        return pack(out, negative, upper, lower - 1, q);
    }

    // ----- roots ---------------------------------------------------------------------------------

    public static long sqrt(long lo, long hi, HighWord out) {
        return root(lo, hi, out, 2);
    }

    public static long cbrt(long lo, long hi, HighWord out) {
        return root(lo, hi, out, 3);
    }

    private static long root(long lo, long hi, HighWord out, int degree) {
        if (nan(hi)) {
            return payload(out, lo, hi);
        }
        if (degree == 2 && hi < 0 && !isZero(lo, hi)) {
            return special(out, false, NaN_HIGH);
        }
        if (infinite(hi)) {
            return canonical(out, lo, hi);
        }
        int q = getExponent(hi);
        int preferred = Math.floorDiv(q, degree);
        if (isZero(lo, hi)) {
            return zero(out, hi < 0, preferred);
        }
        BigInteger c = getSignificand(lo, hi);
        int e = Math.floorDiv(q + digits(c) - 1, degree) - PRECISION + 1;
        BigInteger n = c.multiply(pow10(q - degree * e));
        BigInteger r;
        boolean exact;
        if (degree == 2) {
            BigInteger[] parts = n.sqrtAndRemainder();
            r = parts[0];
            exact = parts[1].signum() == 0;
            if (parts[1].compareTo(r) > 0) {
                r = r.add(ONE);
            }
        } else {
            // Integer Newton iteration from above, followed by an exact midpoint test.
            r = ONE.shiftLeft((n.bitLength() + 2) / 3);
            while (true) {
                BigInteger next = r.shiftLeft(1).add(n.divide(r.multiply(r))).divide(BigInteger.valueOf(3));
                if (next.compareTo(r) >= 0) {
                    break;
                }
                r = next;
            }
            exact = r.pow(3).equals(n);
            if (r.shiftLeft(1).add(ONE).pow(3).compareTo(n.shiftLeft(3)) < 0) {
                r = r.add(ONE);
            }
        }
        return exact ? exact(out, hi < 0, r, e, preferred) : finish(out, hi < 0, r, e);
    }

    // ----- ordering and hashing ------------------------------------------------------------------

    private static int rank(long hi) {
        return nan(hi) ? -2 : finite(hi) ? 0 : hi < 0 ? -1 : 1;
    }

    public static int compare(long xl, long xh, long yl, long yh) {
        if (!finite(xh) || !finite(yh)) {
            return Integer.compare(rank(xh), rank(yh));
        }
        int sign = xh < 0 ? -1 : 1;
        if (isZero(xl, xh)) {
            return isZero(yl, yh) ? 0 : yh < 0 ? 1 : -1;
        }
        if ((xh ^ yh) < 0 || isZero(yl, yh)) {
            return sign;
        }
        return sign * compareMagnitude(upper(xl, xh), low(xl), getExponent(xh),
                upper(yl, yh), low(yl), getExponent(yh));
    }

    /**
     * Compare positive base-10^18 coefficients with their decimal exponents.
     */
    public static int compareMagnitude(long ah, long al, int aq, long bh, long bl, int bq) {
        int gap = aq - bq;
        if (gap != 0) {
            int order = gap + digits(ah, al) - digits(bh, bl);
            if (order != 0) {
                return Integer.signum(order);
            }
            if (gap < 0) {
                return -compareMagnitude(bh, bl, bq, ah, al, aq);
            }
            if (gap >= 18) {
                ah = al * POW10[gap - 18];
                al = 0;
            } else {
                ah = ah * POW10[gap] + al / POW10[18 - gap];
                al = al % POW10[18 - gap] * POW10[gap];
            }
        }
        return ah == bh ? Long.compare(al, bl) : Long.compare(ah, bh);
    }

    public static boolean equals(long xl, long xh, long yl, long yh) {
        return xl == yl && xh == yh || compare(xl, xh, yl, yh) == 0;
    }

    public static boolean isEqual(long xl, long xh, long yl, long yh) {
        return !nan(xh) && !nan(yh) && equals(xl, xh, yl, yh);
    }

    public static int hashCode(long lo, long hi) {
        if (!finite(hi) || isZero(lo, hi)) {
            return rank(hi);
        }
        long upper = upper(lo, hi);
        long lower = low(lo);
        int q = getExponent(hi);
        while (lower % 10 == 0) {
            lower = lower / 10 + (upper % 10) * (BASE / 10);
            upper /= 10;
            ++q;
        }
        // Match the normalized BigDecimal hash without constructing a Java decimal.
        long low = upper * BASE + lower;
        long high = binaryHigh(upper, lower, low);
        int hash = Hash.of((int) (high >>> 32), 0);
        hash = Hash.of((int) high, hash);
        hash = Hash.of((int) (low >>> 32), hash);
        hash = Hash.of((int) low, hash);
        return Hash.of(-q, hi < 0 ? -hash : hash);
    }

    public static long binaryHigh(long upper, long lower, long low) {
        return Math.multiplyHigh(upper, BASE) + (Long.compareUnsigned(low, lower) < 0 ? 1 : 0);
    }

    public static long of(HighWord out, boolean negative, BigInteger significand, int exponent) {
        if (significand.signum() < 0) {
            throw new IllegalArgumentException("Negative significand");
        }
        return finish(out, negative, significand, Math.min(exponent, EMAX + 1));
    }

    // ----- text interchange ----------------------------------------------------------------------

    public static long parse(String text, HighWord out) {
        boolean negative = text.startsWith("-");
        int i = negative || text.startsWith("+") ? 1 : 0;
        int end = text.length();
        if (i < end && Character.isLetter(text.charAt(i))) {
            String special = text.substring(i);
            if (special.equalsIgnoreCase("Infinity") || special.equalsIgnoreCase("Inf")) {
                return special(out, negative, POS_INFINITY_HIGH);
            }
            if (special.equalsIgnoreCase("NaN")) {
                return special(out, negative, NaN_HIGH);
            }
            throw new NumberFormatException(text);
        }

        boolean point = false;
        boolean digits = false;
        boolean sticky = false;
        long upper = 0;
        long c = 0;
        long q = 0;
        for (; i < end; ++i) {
            char ch = text.charAt(i);
            if (ch == '.' && !point) {
                point = true;
            } else if (ch >= '0' && ch <= '9') {
                digits = true;
                if (point) {
                    --q;
                }
                if (upper < LIMIT) {
                    upper = upper * 10 + c / (BASE / 10);
                    c = c % (BASE / 10) * 10 + ch - '0';
                } else {
                    ++q;
                    sticky |= ch != '0';
                }
            } else {
                break;
            }
        }
        if (!digits) {
            throw new NumberFormatException(text);
        }
        if (i < end) {
            char marker = text.charAt(i++);
            if (marker != 'e' && marker != 'E') {
                throw new NumberFormatException(text);
            }
            boolean minus = i < end && text.charAt(i) == '-';
            if (minus || i < end && text.charAt(i) == '+') {
                ++i;
            }
            if (i == end) {
                throw new NumberFormatException(text);
            }
            long exp = 0;
            for (; i < end; ++i) {
                int digit = text.charAt(i) - '0';
                if (digit < 0 || digit > 9) {
                    throw new NumberFormatException(text);
                }
                exp = Math.min(1L << 32, exp * 10 + digit);
            }
            q += minus ? -exp : exp;
        }
        int exponent = Math.clamp(q, -100_000, 100_000);
        return sticky ? finish(out, negative, coefficient(upper, c), exponent, true)
                      : reduce(out, negative, upper, c, exponent);
    }

    private static int length(boolean negative, int n, int q) {
        int sign = negative ? 1 : 0;
        if (q == 0) {
            return sign + n;
        }
        int point = n + q;
        if (q < 0 && point >= -5) {
            return sign + (point <= 0 ? 2 - q : n + 1);
        }
        // Scientific notation includes a signed exponent and, for multiple digits, a point.
        return sign + n + (n > 1 ? 1 : 0) + 2 + digits(Math.abs(point - 1));
    }

    public static int stringLength(long lo, long hi) {
        return finite(hi) ? length(hi < 0, digits(upper(lo, hi), low(lo)), getExponent(hi))
                           : toString(lo, hi).length();
    }

    /**
     * Format an Ecstasy decimal, rendering negative zero as "-0" regardless of its exponent.
     */
    public static String format(long lo, long hi) {
        return hi < 0 && isZero(lo, hi) ? "-0" : toString(lo, hi);
    }

    public static String toString(long lo, long hi) {
        boolean negative = hi < 0;
        if (infinite(hi)) {
            return negative ? "-Infinity" : "Infinity";
        }
        if (nan(hi)) {
            return negative ? "-NaN" : "NaN";
        }
        int  q     = getExponent(hi);
        long upper = upper(lo, hi);
        long c     = low(lo);
        if (q == 0 && upper == 0) {
            return negative && c == 0 ? "-0" : Long.toString(negative ? -c : c);
        }

        int    n     = digits(upper, c);
        int    point = n + q;
        char[] text  = new char[length(negative, n, q)];
        int    i     = text.length;
        if (q > 0 || point < -5) {
            int e = Math.abs(point - 1);
            do {
                text[--i] = (char) ('0' + e % 10);
                e /= 10;
            } while (e > 0);
            text[--i] = point > 1 ? '+' : '-';
            text[--i] = 'E';
            point = 1;
        }
        // Fill from the least significant digit so that zeros in the quantum are preserved.
        int remaining = 18;
        while (n > 0) {
            if (remaining-- == 0) {
                c = upper;
            }
            text[--i] = (char) ('0' + c % 10);
            c /= 10;
            if (--n == point && point > 0) {
                text[--i] = '.';
            }
        }
        if (point <= 0) {
            while (point++ < 0) {
                text[--i] = '0';
            }
            text[--i] = '.';
            text[--i] = '0';
        }
        if (negative) {
            text[--i] = '-';
        }
        assert i == 0;
        return new String(text);
    }

    // ----- elementary functions ------------------------------------------------------------------

    // Allow for cancellation in ln(1 + x), powers near one and inverse functions near ±1.
    // These series approximate the result, without a correct-rounding guarantee for every input.
    private static final int SCALE = 112;
    private static final BigInteger UNIT = TEN.pow(SCALE);
    private static final BigInteger SQUARE = UNIT.multiply(UNIT);
    private static final BigInteger LN2 = new BigInteger(
            "693147180559945309417232121458176568075500134360255254120680009493393621969" +
            "6947156058633269964186875420014810205");
    private static final BigInteger LN10 = new BigInteger(
            "230258509299404568401799145468436420760110148862877297603332790096757260967" +
            "73524802359972050895982983419677840422");

    // Keep twice the working precision for ordinary arguments. Only the largest arguments
    // need the rest of the 6272 fractional digits of 2π, loaded on first use below.
    private static final String PERIOD_PREFIX =
            "628318530717958647692528676655900576839433879875021164194988918461563281257" +
            "241799725606965068423413596429617302656461329418768921910116446345071881625" +
            "696223490056820540387704221111928924589790986076392885762195133186689225695";
    private static final BigInteger PERIOD = new BigInteger(PERIOD_PREFIX);
    private static final BigInteger FIXED_PI = PERIOD.divide(UNIT).shiftRight(1);
    private static final BigInteger HALF_PI = FIXED_PI.shiftRight(1);
    private static final BigInteger TO_RADIANS = FIXED_PI.divide(BigInteger.valueOf(180));
    private static final BigInteger TO_DEGREES = ratio(UNIT.multiply(BigInteger.valueOf(180)), FIXED_PI);
    private static volatile BigInteger widePeriod;

    // Below 10^-20, cubic and higher terms cannot change the rounded input. For a ratio
    // of two decimals, retain more terms to distinguish values near a rounding midpoint.
    private static final BigInteger TINY = TEN.pow(SCALE - 20);
    private static final BigInteger TINY_RATIO = TEN.pow(SCALE - 38);
    private static final BigInteger LARGE = UNIT.multiply(BigInteger.valueOf(90));
    private static final BigInteger EXP_LIMIT = UNIT.multiply(BigInteger.valueOf(15_000));

    private static BigInteger fixed(long xl, long xh) {
        int exp = getExponent(xh) + SCALE;
        if (exp <= -PRECISION) {
            return BigInteger.ZERO;
        }
        BigInteger c = getSignificand(xl, xh);
        if (xh < 0) {
            c = c.negate();
        }
        return exp >= 0 ? c.multiply(pow10(exp)) : c.divide(pow10(-exp));
    }

    private static BigInteger product(BigInteger a, BigInteger b) {
        return a.multiply(b).divide(UNIT);
    }

    private static BigInteger ratio(BigInteger a, BigInteger b) {
        return a.multiply(UNIT).divide(b);
    }

    private static long rounded(HighWord out, BigInteger a) {
        return a.signum() == 0 ? special(out, false, POS_ZERO_MS64BITS)
                               : finish(out, a.signum() < 0, a.abs(), -SCALE);
    }

    // ----- exponentials and logarithms ----------------------------------------------------------

    public static long exp(long xl, long xh, HighWord out) {
        if (nan(xh)) {
            return payload(out, xl, xh);
        }
        if (infinite(xh)) {
            return special(out, false, xh < 0 ? POS_ZERO_MS64BITS : POS_INFINITY_HIGH);
        }
        return isZero(xl, xh) ? pack(out, false, 0, 1, 0)
                               : exponential(out, fixed(xl, xh), false, false);
    }

    /**
     * Keep the power of ten separate to retain the full subnormal range. The sign and
     * optional division by two are applied before rounding for pow, sinh and cosh.
     */
    private static long exponential(HighWord out, BigInteger x, boolean negative, boolean halve) {
        if (x.abs().compareTo(EXP_LIMIT) > 0) {
            return x.signum() < 0 ? pack(out, negative, 0, 0, MIN_EXPONENT)
                                  : special(out, negative, POS_INFINITY_HIGH);
        }
        BigInteger[] parts = x.divideAndRemainder(LN10);
        BigInteger result = expReduced(parts[1]);
        return finish(out, negative, halve ? result.shiftRight(1) : result,
                parts[0].intValue() - SCALE);
    }

    /**
     * Compute exp(x / 256) by Taylor series, then square eight times. Callers ensure |x| ≤ 180.
     */
    private static BigInteger expReduced(BigInteger x) {
        BigInteger r = x.shiftRight(8);
        BigInteger sum = UNIT;
        BigInteger term = UNIT;
        for (int i = 1; term.signum() != 0; i++) {
            term = product(term, r).divide(BigInteger.valueOf(i));
            sum = sum.add(term);
        }
        for (int i = 0; i < 8; i++) {
            sum = product(sum, sum);
        }
        return sum;
    }

    public static long log(long xl, long xh, HighWord out) {
        return logarithm(xl, xh, out, UNIT);
    }

    public static long log2(long xl, long xh, HighWord out) {
        return logarithm(xl, xh, out, LN2);
    }

    public static long log10(long xl, long xh, HighWord out) {
        return logarithm(xl, xh, out, LN10);
    }

    private static long logarithm(long xl, long xh, HighWord out, BigInteger baseLog) {
        if (nan(xh)) {
            return payload(out, xl, xh);
        }
        if (isZero(xl, xh)) {
            return special(out, true, POS_INFINITY_HIGH);
        }
        if (xh < 0 || infinite(xh)) {
            return special(out, false, xh < 0 ? NaN_HIGH : POS_INFINITY_HIGH);
        }

        // recognize exact integer results, including all the cohorts of one
        BigInteger c = getSignificand(xl, xh);
        int exp = getExponent(xh);
        while (c.mod(TEN).signum() == 0) {
            c = c.divide(TEN);
            exp++;
        }
        if (c.equals(ONE) && (exp == 0 || baseLog.equals(LN10))) {
            return pack(out, exp < 0, 0, Math.abs(exp), 0);
        }
        if (baseLog.equals(LN2) && exp <= 0 && -exp <= c.bitLength()) {
            int shift = c.getLowestSetBit();
            if (c.shiftRight(shift).equals(BigInteger.valueOf(5).pow(-exp))) {
                int result = shift + exp;
                return pack(out, result < 0, 0, Math.abs(result), 0);
            }
        }
        BigInteger ln = log(c, exp);
        return rounded(out, baseLog.equals(UNIT) ? ln : ratio(ln, baseLog));
    }

    /**
     * Reduce the coefficient to m in [1, 2) using its highest bit, then use
     * ln(m) = 2 atanh((m - 1) / (m + 1)). The series argument is at most 1/3.
     */
    private static BigInteger log(BigInteger coeff, int exp) {
        int bit = coeff.bitLength() - 1;
        BigInteger power = ONE.shiftLeft(bit);
        BigInteger t = ratio(coeff.subtract(power), coeff.add(power));
        return oddSeries(t, false).shiftLeft(1).add(LN2.multiply(BigInteger.valueOf(bit)))
                .add(LN10.multiply(BigInteger.valueOf(exp)));
    }

    /**
     * Sum x + x³/3 + x⁵/5 + … for atanh, or the alternating series for atan.
     */
    private static BigInteger oddSeries(BigInteger x, boolean alternate) {
        BigInteger step = product(x, x);
        if (alternate) {
            step = step.negate();
        }
        BigInteger sum = x;
        BigInteger power = x;
        for (int i = 3; power.signum() != 0; i += 2) {
            power = product(power, step);
            sum = sum.add(power.divide(BigInteger.valueOf(i)));
        }
        return sum;
    }

    public static long pow(long xl, long xh, HighWord out, long yl, long yh) {
        if (isZero(yl, yh) || nan(yh) && !nan(xh)
                && compare(xl, xh, 1, POS_ZERO_MS64BITS) == 0) {
            return pack(out, false, 0, 1, 0);
        }
        if (nan(xh) || nan(yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        if (infinite(yh)) {
            int cmp = compare(xl, xh & Long.MAX_VALUE, 1, POS_ZERO_MS64BITS);
            return cmp == 0 ? pack(out, false, 0, 1, 0)
                    : special(out, false, (cmp < 0) == (yh < 0)
                            ? POS_INFINITY_HIGH : POS_ZERO_MS64BITS);
        }

        // preserve parity even for integral powers that do not fit in a long
        BigInteger n = getSignificand(yl, yh);
        int exp = getExponent(yh);
        while (exp < 0 && n.mod(TEN).signum() == 0) {
            n = n.divide(TEN);
            exp++;
        }
        boolean negative = xh < 0 && exp == 0 && n.testBit(0);
        if (isZero(xl, xh) || infinite(xh)) {
            return special(out, negative, isZero(xl, xh) == (yh < 0)
                    ? POS_INFINITY_HIGH : POS_ZERO_MS64BITS);
        }
        if (xh < 0 && exp < 0) {
            return special(out, false, NaN_HIGH);
        }
        if (exp == -1 && n.equals(BigInteger.valueOf(5)) && yh >= 0) {
            return sqrt(xl, xh, out);
        }
        if (exp == 1 && n.compareTo(BigInteger.valueOf(6)) <= 0) {
            n = n.multiply(TEN);
            exp--;
        }
        if (exp == 0 && n.compareTo(BigInteger.valueOf(64)) <= 0) {
            int power = n.intValue();
            if (power == 1) {
                return yh < 0 ? div(out, 1, POS_ZERO_MS64BITS, xl, xh)
                              : canonical(out, xl, xh);
            }
            if (power == 2 && yh >= 0) {
                return mul(out, xl, xh, xl, xh);
            }
            return integerPower(out, negative, xl, xh, yh < 0 ? -power : power);
        }
        if (compare(xl, xh & Long.MAX_VALUE, 1, POS_ZERO_MS64BITS) == 0) {
            return pack(out, negative, 0, 1, 0);
        }

        BigInteger ln = log(getSignificand(xl, xh), getExponent(xh));
        return exponential(out, product(ln, fixed(yl, yh)), negative, false);
    }

    /**
     * Compute small integer powers exactly, including halfway cases. For negative powers
     * keep at least two guard digits and account for the remainder in the final rounding.
     */
    private static long integerPower(HighWord out, boolean negative, long xl, long xh, int n) {
        int exp = getExponent(xh) * n;
        BigInteger c = getSignificand(xl, xh).pow(Math.abs(n));
        if (n > 0) {
            return finish(out, negative, c, exp);
        }

        int digits = digits(c) + PRECISION + 1;
        BigInteger[] parts = pow10(digits).divideAndRemainder(c);
        exp -= digits;
        c = parts[0];
        if (parts[1].signum() != 0) {
            return finish(out, negative, c, exp, true);
        }
        while (c.mod(TEN).signum() == 0) {
            c = c.divide(TEN);
            exp++;
        }
        return finish(out, negative, c, exp);
    }

    // ----- trigonometric functions ---------------------------------------------------------------

    public static long sin(long xl, long xh, HighWord out) {
        if (!finite(xh)) {
            return nan(xh) ? payload(out, xl, xh) : special(out, false, NaN_HIGH);
        }
        BigInteger a = fixed(xl, xh);
        return a.abs().compareTo(TINY) < 0 ? canonical(out, xl, xh)
                : rounded(out, sinCos(reduceAngle(a), false));
    }

    public static long cos(long xl, long xh, HighWord out) {
        if (!finite(xh)) {
            return nan(xh) ? payload(out, xl, xh) : special(out, false, NaN_HIGH);
        }
        return isZero(xl, xh) ? pack(out, false, 0, 1, 0)
                : rounded(out, sinCos(reduceAngle(fixed(xl, xh)), true));
    }

    public static long tan(long xl, long xh, HighWord out) {
        if (!finite(xh)) {
            return nan(xh) ? payload(out, xl, xh) : special(out, false, NaN_HIGH);
        }
        BigInteger a = fixed(xl, xh);
        if (a.abs().compareTo(TINY) < 0) {
            return canonical(out, xl, xh);
        }
        a = reduceAngle(a);
        return rounded(out, ratio(sinCos(a, false), sinCos(a, true)));
    }

    /**
     * Reduce to [-π, π]. Scaling both operands before the remainder preserves the phase
     * even after removing 6145 integer digits from the largest finite argument.
     */
    private static BigInteger reduceAngle(BigInteger a) {
        if (a.abs().compareTo(FIXED_PI) > 0) {
            if (a.abs().compareTo(SQUARE) < 0) {
                a = a.multiply(UNIT).remainder(PERIOD).divide(UNIT);
            } else {
                BigInteger widen = pow10(6272 - SCALE);
                a = a.multiply(widen).remainder(getWidePeriod()).divide(widen);
            }
            if (a.abs().compareTo(FIXED_PI) > 0) {
                a = a.subtract(FIXED_PI.shiftLeft(1).multiply(BigInteger.valueOf(a.signum())));
            }
        }
        return a;
    }

    /**
     * The exact integer floor(2π × 10^6272). Defer its construction until an argument
     * exceeds the range of the shorter period.
     */
    private static BigInteger getWidePeriod() {
        BigInteger period = widePeriod;
        if (period == null) {
            period = new BigInteger(PERIOD_PREFIX +
                    "129646757356633054240381829129713384692069722090865329642678721452049828" +
                    "254744917401321263117634976304184192565850818343072873578518072002266106" +
                    "109764093304276829390388302321886611454073151918390618437223476386522358" +
                    "621023709614892475992549913470377150544978245587636602389825966734672488" +
                    "131328617204278989279044947438140435972188740554107843435258635350476934" +
                    "963693533881026400113625429052712165557154268551557921834727435744293688" +
                    "180244990686029309917074210158455937851784708403991222425804392172806883" +
                    "631962725954954261992103741442269999999674595609990211946346563219263719" +
                    "004891891069381660528504461650668937007052386237634202000627567750577317" +
                    "506641676284123435533829460719650698085751093746231912572776470757518750" +
                    "391556371556106434245361322600385575322239181843284039787619051440213097" +
                    "172655773187230676365593646060390407060370593799154724519882778249944355" +
                    "056695826303114971448490830139190165906623372345571177815019676350927492" +
                    "987863851012080185540334227801969764802571672320712741532020942036388591" +
                    "119239789353567489889651075954945369420809506929241609336851813898258662" +
                    "735405797830420950432411393204811607630038702250676486007117528049499294" +
                    "652782839854520853984559356470956327201868344328243984917263006057236594" +
                    "911141349967701098917717385399138185442159501860591064233068997440551192" +
                    "047296133099823976366959550713273961485308505572510363683514934578195554" +
                    "558760016329412003229049838434643442954470028288394713709632272231470510" +
                    "426695148369893687704664781478828666909552483372503796713897112419843844" +
                    "436854510050851377534358098920330693360997725446558357217156876765593595" +
                    "336290820190776757272190136012845025041023478596979216825697725389120848" +
                    "393057004442132237261348855724407838989009424742757392191272874383457493" +
                    "552931514792482778173166529199162678095605518019893152815790253893679670" +
                    "519141965164524104497881545343895653696520295398180528027278887491061013" +
                    "640699250490349879930286285961838131850187444339292303141971677482119577" +
                    "191954595099786032350785693627653736773788554831198371185049190791886209" +
                    "994504936169197454728939169730767347244525219824921610248776878090248827" +
                    "309952556159543138287199540025923217888338973711169681270684414445165697" +
                    "729631691205701203368547890453493535779050427704509990933345564797291319" +
                    "223270977246115491299607118726913634864822503015213895890219319218805045" +
                    "775942178629133827373445749788112020300661723585736184174952183564987717" +
                    "801942981935197052273109956378625956964336599789744531760971512802854095" +
                    "511026475928290304749246872908571688959053173564210228270947147904622685" +
                    "433220427193907246288590496987437422029153080718055986880748401462115707" +
                    "812439677489561695697936664289142773750388701286043690638209696201074122" +
                    "936134983855638239587990412283932685750888128749024743638435999678203183" +
                    "912362935028538247949788181437298846392313589041619029310045046320776386" +
                    "028418752427571191327787557416607813958415469344436512519932300284300613" +
                    "607689546909840521082933185040299488570146503733200426486817638142097266" +
                    "346929930290781159253712201101621331759399632714947276810514291820579412" +
                    "828022194241256087807951903135431540084067573987201446111752635271884374" +
                    "625029424106585638365237225173464315839682969765832894121915054139144418" +
                    "351342334458219633818305603470134254971664457436704187079314502421671583" +
                    "027397641828884201350206693422062825342227398173170327966300394033030233" +
                    "703428753152367031130176981997971996477469105666327101529583707178645237" +
                    "097926426586617971412840935051814183096283309971892327436054196398861984" +
                    "897791514256578118464665219459942416886714653097876478238651949273346116" +
                    "720828562776606407649807517970487488340582655312361875468880614149384224" +
                    "038260406607603952422022008985864303216848897192753396779045736956624710" +
                    "531642628991537145248668837860793728524868215464539560561463783088220208" +
                    "936465054324021053045442233207933311461850942211157075269336413062197930" +
                    "538372411295386251411727132403711620145872131975297223582090669770069222" +
                    "731537350649888333607925315957543711216910593082533081706122868886371735" +
                    "395029132281360140047575531826880342549894084112446107798912262814225400" +
                    "081570946653987816290932929176159454165336612686571757139661047161786613" +
                    "151481359091432755050840422991152316280050025245718826043294310195851846" +
                    "198159309475225103531350271503565933290955834900225992297806092798942659" +
                    "242146808750379147192291780387794262235808595657129500640639738302805741" +
                    "617198096021882429444263589529554524482850970908066431437061228457627517" +
                    "008612664350365959732447434431832154333850949747797330989890022930812568" +
                    "673278758007953853134429277061347219314241836152766543328325497776015738" +
                    "512058045694420806344237216408380008459323423927558426751502299190031320" +
                    "992637258945309472850461635407350318134700470145670811340807734870272444" +
                    "495431783009906196889786661926817561538651987956108386828947548836852625" +
                    "972161997773748265209443139032479317291460432631963863903347076259483354" +
                    "589573448458493087336019613538564765613799280096487080740283262993179588" +
                    "184864757938141395588447250164433779147675972460031875529433024578715720" +
                    "317632351156594704668920856302525440746862930639555483206398133108375279" +
                    "585866883904308268379897088946913476632499868382636296185555420772775468" +
                    "635441509130906441554184240381033219256098185272039519765632266463332730" +
                    "572386533726721254713526070895525607009015544710942117190974055816287124" +
                    "802903436124928725358912255063626815666067250846556788995076487441167062" +
                    "295423985212762669355375939194061966782615421974081718267492828856455452" +
                    "693189409491756955744038554305614635358154143144268894612114014669848738" +
                    "622767009863262568085024385130359613882270560262940260956328757703705818" +
                    "570904023316786839312426982868319125173173114110538099304197160677014448" +
                    "529658794571695663261155551213777528924964937158520790705546960609605801" +
                    "175215165020949418328792272535208985125484084166417132238125090867442630" +
                    "719169013754492058032375335904812326850451543908583259838612910755982807" +
                    "468086575052577792799175895145834928527149105081581829027142227388218238" +
                    "786503821520416504052375970637754116859451833556262993980180384233943474" +
                    "556953694537216980067540484858330260100103366467287007790340597878446690");
            widePeriod = period;
        }
        return period;
    }

    /**
     * Evaluate the sine or cosine series on [-π, π].
     */
    private static BigInteger sinCos(BigInteger angle, boolean cosine) {
        BigInteger step = product(angle, angle).negate();
        BigInteger term = cosine ? UNIT : angle;
        BigInteger sum = term;
        for (int i = cosine ? 2 : 3; term.signum() != 0; i += 2) {
            term = product(term, step).divide(BigInteger.valueOf(i * (i - 1)));
            sum = sum.add(term);
        }
        return sum;
    }

    public static long asin(long xl, long xh, HighWord out) {
        return inverse(xl, xh, out, false);
    }

    public static long acos(long xl, long xh, HighWord out) {
        return inverse(xl, xh, out, true);
    }

    private static long inverse(long xl, long xh, HighWord out, boolean cosine) {
        if (nan(xh)) {
            return payload(out, xl, xh);
        }
        if (compare(xl, xh & Long.MAX_VALUE, 1, POS_ZERO_MS64BITS) > 0) {
            return special(out, false, NaN_HIGH);
        }

        BigInteger a = fixed(xl, xh).abs();
        if (!cosine && a.compareTo(TINY) < 0) {
            return canonical(out, xl, xh);
        }
        BigInteger b = SQUARE.subtract(a.multiply(a)).sqrt();
        BigInteger angle = b.signum() == 0 ? HALF_PI : atan(ratio(a, b));
        if (xh < 0) {
            angle = angle.negate();
        }
        return rounded(out, cosine ? HALF_PI.subtract(angle) : angle);
    }

    public static long atan(long xl, long xh, HighWord out) {
        if (nan(xh)) {
            return payload(out, xl, xh);
        }
        BigInteger angle;
        if (infinite(xh)) {
            angle = HALF_PI;
        } else {
            BigInteger a = fixed(xl, xh).abs();
            if (a.compareTo(TINY) < 0) {
                return canonical(out, xl, xh);
            }
            angle = atan(a);
        }
        return rounded(out, xh < 0 ? angle.negate() : angle);
    }

    /**
     * The Ecstasy receiver is the x coordinate, and its argument is y.
     */
    public static long atan2(long xl, long xh, HighWord out, long yl, long yh) {
        if (nan(xh) || nan(yh)) {
            return propagate(out, xl, xh, yl, yh);
        }
        BigInteger angle;
        if (infinite(xh) && infinite(yh)) {
            angle = HALF_PI.shiftRight(1);
        } else if (isZero(yl, yh) || infinite(xh)) {
            if (xh >= 0) {
                return special(out, yh < 0, POS_ZERO_MS64BITS);
            }
            angle = BigInteger.ZERO;
        } else if (isZero(xl, xh) || infinite(yh)) {
            angle = HALF_PI;
        } else {
            // scale the ratio, since either coordinate on its own could be subnormal
            int exp = getExponent(yh) - getExponent(xh);
            if (exp >= PRECISION + 38) {
                angle = HALF_PI;
            } else {
                BigInteger t = ratio(getSignificand(yl, yh), getSignificand(xl, xh));
                BigInteger r = exp <= -PRECISION - 38 ? BigInteger.ZERO
                        : exp >= 0 ? t.multiply(pow10(exp)) : t.divide(pow10(-exp));
                if (xh >= 0 && r.compareTo(TINY_RATIO) < 0) {
                    // at a rounding midpoint atan(r) lies strictly below the positive ratio
                    return finish(out, yh < 0, t.subtract(ONE), exp - SCALE);
                }
                angle = atan(r);
            }
        }
        if (xh < 0) {
            angle = FIXED_PI.subtract(angle);
        }
        return rounded(out, yh < 0 ? angle.negate() : angle);
    }

    /**
     * Reduce a nonnegative argument to [−1/3, 1/2] using reciprocal and π/4 identities.
     */
    private static BigInteger atan(BigInteger x) {
        boolean reciprocal = x.compareTo(UNIT) > 0;
        if (reciprocal) {
            x = ratio(UNIT, x);
        }
        boolean shift = x.compareTo(UNIT.shiftRight(1)) > 0;
        if (shift) {
            x = ratio(x.subtract(UNIT), x.add(UNIT));
        }
        BigInteger result = oddSeries(x, true);
        if (shift) {
            result = HALF_PI.shiftRight(1).add(result);
        }
        return reciprocal ? HALF_PI.subtract(result) : result;
    }

    public static long deg2rad(long xl, long xh, HighWord out) {
        return convertAngle(xl, xh, out, TO_RADIANS);
    }

    public static long rad2deg(long xl, long xh, HighWord out) {
        return convertAngle(xl, xh, out, TO_DEGREES);
    }

    private static long convertAngle(long xl, long xh, HighWord out, BigInteger scale) {
        if (nan(xh)) {
            return payload(out, xl, xh);
        }
        if (isZero(xl, xh) || infinite(xh)) {
            return canonical(out, xl, xh);
        }
        return finish(out, xh < 0, getSignificand(xl, xh).multiply(scale),
                getExponent(xh) - SCALE);
    }

    // ----- hyperbolic functions -----------------------------------------------------------------

    public static long sinh(long xl, long xh, HighWord out) {
        return hyperbolic(xl, xh, out, false);
    }

    public static long cosh(long xl, long xh, HighWord out) {
        return hyperbolic(xl, xh, out, true);
    }

    private static long hyperbolic(long xl, long xh, HighWord out, boolean cosine) {
        if (nan(xh)) {
            return payload(out, xl, xh);
        }
        if (infinite(xh)) {
            return special(out, !cosine && xh < 0, POS_INFINITY_HIGH);
        }
        if (isZero(xl, xh)) {
            return cosine ? pack(out, false, 0, 1, 0) : canonical(out, xl, xh);
        }
        BigInteger a = fixed(xl, xh).abs();
        if (a.compareTo(LARGE) > 0) {
            // the relative contribution from exp(-a) is less than exp(-180)
            return exponential(out, a, !cosine && xh < 0, true);
        }
        if (!cosine && a.compareTo(TINY) < 0) {
            return canonical(out, xl, xh);
        }
        BigInteger exp = expReduced(a);
        BigInteger inv = SQUARE.divide(exp);
        BigInteger result = (cosine ? exp.add(inv) : exp.subtract(inv)).shiftRight(1);
        return finish(out, !cosine && xh < 0, result, -SCALE);
    }

    public static long tanh(long xl, long xh, HighWord out) {
        if (nan(xh)) {
            return payload(out, xl, xh);
        }
        if (finite(xh)) {
            BigInteger a = fixed(xl, xh).abs();
            if (a.compareTo(TINY) < 0) {
                return canonical(out, xl, xh);
            }
            if (a.compareTo(LARGE) <= 0) {
                BigInteger exp = expReduced(a.shiftLeft(1));
                BigInteger result = ratio(exp.subtract(UNIT), exp.add(UNIT));
                return finish(out, xh < 0, result, -SCALE);
            }
        }
        return pack(out, xh < 0, 0, 1, 0);
    }

    public static long asinh(long xl, long xh, HighWord out) {
        if (!finite(xh)) {
            return canonical(out, xl, xh);
        }
        return inverseHyperbolic(xl, xh, out, false);
    }

    public static long acosh(long xl, long xh, HighWord out) {
        if (nan(xh)) {
            return payload(out, xl, xh);
        }
        if (infinite(xh)) {
            return special(out, false, xh < 0 ? NaN_HIGH : POS_INFINITY_HIGH);
        }
        int cmp = compare(xl, xh, 1, POS_ZERO_MS64BITS);
        if (cmp <= 0) {
            return special(out, false, cmp == 0 ? POS_ZERO_MS64BITS : NaN_HIGH);
        }
        return inverseHyperbolic(xl, xh, out, true);
    }

    private static long inverseHyperbolic(long xl, long xh, HighWord out, boolean cosine) {
        int exp = getExponent(xh);
        BigInteger result;
        if (exp >= 40 && !isZero(xl, xh)) {
            // for |x| ≥ 10^40 both magnitudes differ from ln(2|x|) by less than 10^-80
            result = log(getSignificand(xl, xh).shiftLeft(1), exp);
        } else {
            BigInteger a = fixed(xl, xh).abs();
            if (!cosine && a.compareTo(TINY) < 0) {
                return canonical(out, xl, xh);
            }
            BigInteger square = a.multiply(a);
            BigInteger root = (cosine ? square.subtract(SQUARE) : square.add(SQUARE)).sqrt();
            result = log(a.add(root), -SCALE);
        }
        return finish(out, xh < 0, result, -SCALE);
    }

    public static long atanh(long xl, long xh, HighWord out) {
        if (nan(xh)) {
            return payload(out, xl, xh);
        }
        int cmp = compare(xl, xh & Long.MAX_VALUE, 1, POS_ZERO_MS64BITS);
        if (cmp > 0) {
            return special(out, false, NaN_HIGH);
        }
        if (cmp == 0) {
            return special(out, xh < 0, POS_INFINITY_HIGH);
        }
        BigInteger a = fixed(xl, xh).abs();
        if (a.compareTo(TINY) < 0) {
            return canonical(out, xl, xh);
        }
        BigInteger ln = log(UNIT.add(a), 0).subtract(log(UNIT.subtract(a), 0));
        return finish(out, xh < 0, ln.shiftRight(1), -SCALE);
    }

    public static long integerLow(long upper, long lower, int drop, boolean negative,
            RoundingMode direction) {
        long quotient;
        long remainder;
        long divisor;
        if (drop <= 18) {
            divisor   = POW10[drop];
            quotient  = upper % divisor * POW10[18 - drop] + lower / divisor;
            remainder = lower % divisor;
        } else {
            // retain the contribution of the low limb to an otherwise exact midpoint
            divisor   = POW10[Math.min(drop - 18, 17)];
            quotient  = upper / divisor;
            remainder = upper % divisor * 10 + (lower == 0 ? 0 : 1);
            divisor  *= 10;
        }
        // integer conversions default to TowardZero
        return direction != null && remainder != 0
                && roundUp(direction, negative, quotient, remainder, divisor)
                ? quotient + 1 : quotient;
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The high bits of the decimal value.
     */
    private long m_nHBits;

    /**
     * The low bits of the decimal value.
     */
    private long m_nLBits;

    /**
     * A cached BigDecimal value.
     */
    private transient BigDecimal m_dec;
}
