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
 * A representation of an IEEE-754-2008 64-bit decimal.
 */
public class Decimal64
        extends Decimal {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Constructor used for deserialization.
     *
     * @param in  the DataInput stream to read the value from
     *
     * @throws IOException  if an issue occurs reading from the DataInput
     */
    public Decimal64(DataInput in)
            throws IOException {
        m_nBits = in.readLong();
    }

    /**
     * Construct a decimal value from a Java <code>long</code> whose format is that of an IEEE-754-2008
     * 64-bit decimal.
     *
     * @param nBits  a 64-bit Java <code>long</code> containing the bits of an IEEE-754-2008 decimal
     */
    public Decimal64(long nBits) {
        m_nBits = nBits;
    }

    /**
     * Construct a decimal value from a byte array.
     *
     * @param abValue  a byte array containing a 64-bit Decimal
     */
    public Decimal64(byte[] abValue) {
        if (abValue == null) {
            throw new IllegalArgumentException("value required");
        }

        if (abValue.length != 8) {
            throw new IllegalArgumentException("byte count != 8 (actual=" + abValue.length + ")");
        }

        int MSB = (abValue[0] & 0xFF) << 24
                | (abValue[1] & 0xFF) << 16
                | (abValue[2] & 0xFF) <<  8
                | (abValue[3] & 0xFF);
        int LSB = (abValue[4] & 0xFF) << 24
                | (abValue[5] & 0xFF) << 16
                | (abValue[6] & 0xFF) <<  8
                | (abValue[7] & 0xFF);
        m_nBits = ((long) MSB) << 32 | LSB & 0xFFFFFFFFL;
    }

    /**
     * Construct a 64-bit IEEE-754-2008 decimal value from a BigDecimal.
     *
     * @param dec  a BigDecimal value
     *
     * @throws RangeException if the BigDecimal is out of range
     */
    public Decimal64(BigDecimal dec) {
        if (dec == null) {
            throw new IllegalArgumentException("value required");
        }

        m_nBits = toLongBits(dec);
    }

    // ----- accessors -----------------------------------------------------------------------------

    @Override
    public int getByteLength() {
        return 8;
    }

    @Override
    public MathContext getMathContext() {
        return MathContext.DECIMAL64;
    }

    @Override
    public int getByte(int i) {
        if ((i & ~0x7) != 0) {
            throw new IllegalArgumentException("index out of range: " + i);
        }

        return ((int) (m_nBits >>> (i * 8))) & 0xFF;
    }

    @Override
    protected int leftmost7Bits() {
        return (int) (m_nBits >>> 57);
    }

    @Override
    public boolean isZero() {
        return isZero(m_nBits);
    }

    @Override
    public Decimal64 scaleByPow(int n) {
        return new Decimal64(scaleByPow(m_nBits, n));
    }

    @Override
    public Decimal64 abs() {
        return new Decimal64(abs(m_nBits));
    }

    @Override
    public Decimal64 neg() {
        return new Decimal64(neg(m_nBits));
    }

    @Override
    public Decimal64 floor() {
        return new Decimal64(floor(m_nBits));
    }

    @Override
    public Decimal64 ceil() {
        return new Decimal64(ceil(m_nBits));
    }

    @Override
    public Decimal64 exp() {
        return new Decimal64(exp(m_nBits));
    }

    @Override
    public Decimal64 log() {
        return new Decimal64(log(m_nBits));
    }

    @Override
    public Decimal64 log2() {
        return new Decimal64(log2(m_nBits));
    }

    @Override
    public Decimal64 log10() {
        return new Decimal64(log10(m_nBits));
    }

    @Override
    public Decimal64 sqrt() {
        return new Decimal64(sqrt(m_nBits));
    }

    @Override
    public Decimal64 cbrt() {
        return new Decimal64(cbrt(m_nBits));
    }

    @Override
    public Decimal64 sin() {
        return new Decimal64(sin(m_nBits));
    }

    @Override
    public Decimal64 cos() {
        return new Decimal64(cos(m_nBits));
    }

    @Override
    public Decimal64 tan() {
        return new Decimal64(tan(m_nBits));
    }

    @Override
    public Decimal64 asin() {
        return new Decimal64(asin(m_nBits));
    }

    @Override
    public Decimal64 acos() {
        return new Decimal64(acos(m_nBits));
    }

    @Override
    public Decimal64 atan() {
        return new Decimal64(atan(m_nBits));
    }

    @Override
    public Decimal64 sinh() {
        return new Decimal64(sinh(m_nBits));
    }

    @Override
    public Decimal64 cosh() {
        return new Decimal64(cosh(m_nBits));
    }

    @Override
    public Decimal64 tanh() {
        return new Decimal64(tanh(m_nBits));
    }

    @Override
    public Decimal64 asinh() {
        return new Decimal64(asinh(m_nBits));
    }

    @Override
    public Decimal64 acosh() {
        return new Decimal64(acosh(m_nBits));
    }

    @Override
    public Decimal64 atanh() {
        return new Decimal64(atanh(m_nBits));
    }

    @Override
    public Decimal64 deg2rad() {
        return new Decimal64(deg2rad(m_nBits));
    }

    @Override
    public Decimal64 rad2deg() {
        return new Decimal64(rad2deg(m_nBits));
    }

    @Override
    public Decimal64 nextUp() {
        return new Decimal64(nextUp(m_nBits));
    }

    @Override
    public Decimal64 nextDown() {
        return new Decimal64(nextDown(m_nBits));
    }

    @Override
    public Decimal64 round(RoundingMode mode) {
        return new Decimal64(round(m_nBits, mode));
    }

    @Override
    public Decimal64 add(Decimal that) {
        return that instanceof Decimal64 other
                ? new Decimal64(add(m_nBits, other.m_nBits))
                : (Decimal64) DecimalN.of(this).add(that).toFixed(64);
    }

    @Override
    public Decimal64 subtract(Decimal that) {
        return that instanceof Decimal64 other
                ? new Decimal64(sub(m_nBits, other.m_nBits))
                : (Decimal64) DecimalN.of(this).subtract(that).toFixed(64);
    }

    @Override
    public Decimal64 multiply(Decimal that) {
        return that instanceof Decimal64 other
                ? new Decimal64(mul(m_nBits, other.m_nBits))
                : (Decimal64) DecimalN.of(this).multiply(that).toFixed(64);
    }

    @Override
    public Decimal64 divide(Decimal that) {
        return that instanceof Decimal64 other
                ? new Decimal64(div(m_nBits, other.m_nBits))
                : (Decimal64) DecimalN.of(this).divide(that).toFixed(64);
    }

    @Override
    public Decimal64 mod(Decimal that) {
        return that instanceof Decimal64 other
                ? new Decimal64(mod(m_nBits, other.m_nBits))
                : (Decimal64) DecimalN.of(this).mod(that).toFixed(64);
    }

    @Override
    public Decimal64 pow(Decimal that) {
        return that instanceof Decimal64 other
                ? new Decimal64(pow(m_nBits, other.m_nBits))
                : (Decimal64) DecimalN.of(this).pow(that).toFixed(64);
    }

    @Override
    public Decimal64 pow(int nPow) {
        return pow(new Decimal64(of(nPow < 0, Math.abs((long) nPow), 0)));
    }

    @Override
    public Decimal64 atan2(Decimal that) {
        return that instanceof Decimal64 other
                ? new Decimal64(atan2(m_nBits, other.m_nBits))
                : (Decimal64) DecimalN.of(this).atan2(that).toFixed(64);
    }

    @Override
    public int compareForObjectOrder(Decimal that) {
        return that instanceof Decimal64 other
                ? compare(m_nBits, other.m_nBits)
                : super.compareForObjectOrder(that);
    }

    @Override
    public int numericHashCode() {
        return hashCode(m_nBits);
    }

    @Override
    public void writeBytes(DataOutput out)
            throws IOException {
        out.writeLong(m_nBits);
    }

    /**
     * @return the significand of the decimal as a Java <code>long</code>
     */
    public long getSignificand() {
        return significand(ensureFiniteBits(m_nBits));
    }

    /**
     * @return the exponent of the decimal as a Java <code>int</code>
     */
    public int getExponent() {
        return exponent(ensureFiniteBits(m_nBits));
    }

    // ----- conversions ---------------------------------------------------------------------------

    /**
     * Obtain the decimal value as a Java <code>long</code> whose format is that of an IEEE-754-2008
     * 64-bit decimal.
     *
     * @return a 64-bit Java <code>long</code> containing the bits of an IEEE-754-2008 decimal
     */
    public long toLongBits() {
        return m_nBits;
    }

    @Override
    public BigInteger toBigInteger() {
        return isFinite()
                ? toBigInteger(BigInteger.valueOf(getSignificand()), getExponent())
                : null;
    }

    @Override
    public BigDecimal toBigDecimal() {
        BigDecimal dec = m_dec;
        if (dec == null && isFinite()) {
            m_dec = dec = toBigDecimal(m_nBits);
        }
        return dec;
    }

    @Override
    public Decimal fromBigDecimal(BigDecimal big) {
        try {
            return new Decimal64(big);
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
        long   nBits = m_nBits;
        int    MSB   = (int) (nBits >>> 32);
        int    LSB   = (int) nBits;
        byte[] ab    = new byte[8];

        ab[0] = (byte) (MSB >>> 24);
        ab[1] = (byte) (MSB >>> 16);
        ab[2] = (byte) (MSB >>>  8);
        ab[3] = (byte) (MSB       );
        ab[4] = (byte) (LSB >>> 24);
        ab[5] = (byte) (LSB >>> 16);
        ab[6] = (byte) (LSB >>>  8);
        ab[7] = (byte) (LSB       );

        return ab;
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int hashCode() {
        return ((int) (m_nBits >>> 32)) ^ (int) m_nBits;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Decimal64 that && this.m_nBits == that.m_nBits;
    }

    @Override
    public String toString() {
        return format(m_nBits);
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * Test the passed bits to ensure that they are finite; if they are not, throw an exception.
     *
     * @param nBits  the 64-bit IEEE-754-2008 decimal value
     *
     * @return a finite 64-bit IEEE-754-2008 decimal value
     *
     * @throws NumberFormatException if the decimal is either a NaN or an Infinity value
     */
    public static long ensureFiniteBits(long nBits) {
        if ((nBits & G0_G3_MASK) == G0_G3_MASK) {
            throw new NumberFormatException("Not a finite value");
        }
        return nBits;
    }

    /**
     * Convert a Java BigDecimal to an IEEE 754 64-bit decimal.
     *
     * @param dec  a Java BigDecimal value
     *
     * @return a Java <code>long</code> that contains a 64-bit IEEE 754 decimal value
     *
     * @throws RangeException if the value is out of range
     */
    public static long toLongBits(BigDecimal dec) {
        dec = dec.round(MathContext.DECIMAL64);

        // obtain the significand
        long nSig = dec.movePointRight(dec.scale()).longValueExact();
        if (nSig < -9999999999999999L || nSig > 9999999999999999L) {
            throw new RangeException("significand is >16 digits: " + nSig,
                    nSig > 0 ? POS_INFINITY : NEG_INFINITY);
        }

        // bias the exponent (the scale is basically a negative exponent)
        int nExp = 398 - dec.scale();
        if (nExp < 0 || nExp >= 768) {
            throw new RangeException("biased exponent is out of range [0,768): " + nExp,
                    nSig > 0
                        ? nExp > 0
                            ? POS_INFINITY
                            : POS_ZERO
                        : nExp > 0
                            ? NEG_INFINITY
                            : NEG_ZERO);
        }

        long nBits = 0;
        if (nSig < 0) {
            nBits = SIGN_BIT;
            nSig  = -nSig;
        }

        // store the least significant 8 bits of the exponent into the combo field starting at G5
        // store the least significant 15 decimal digits of the significand in 5 10-bit declets in T
        int nLeft  = (int) (nSig / 1_000_000_000L);
        int nRight = (int) (nSig % 1_000_000_000L);
        nBits |=   (((long) (nExp & 0xFF)                         ) << 50)
                 | (((long) intToDeclet(nLeft  /     1_000 % 1000)) << 40)
                 | (((long) intToDeclet(nLeft              % 1000)) << 30)
                 | (((long) intToDeclet(nRight / 1_000_000 % 1000)) << 20)
                 | (((long) intToDeclet(nRight /     1_000 % 1000)) << 10)
                 | (((long) intToDeclet(nRight             % 1000))      );

        // remaining significand of 8 or 9 is stored in G4 as 0 or 1, with remaining exponent stored
        // in G2-G3, and G0-G1 both set to 1; otherwise, remaining significand (3 bits) is stored in
        // G2-G4 with remaining exponent stored in G0-G1
        int nSigRem = nLeft / 1_000_000;
        int nGBits  = nSigRem >= 8                              // G01234
                ? (0b11000 | (nSigRem & 0b00001) | ((nExp & 0b11000_00000) >>> 7))
                : (          (nSigRem & 0b00111) | ((nExp & 0b11000_00000) >>> 5));

        return nBits | ((long) nGBits) << G4_SHIFT;
    }

    /**
     * Convert the bits of an IEEE 754 decimal to a Java BigDecimal.
     *
     * @param nBits  a 64-bit value containing an IEEE 754 decimal
     *
     * @return a Java BigDecimal
     */
    public static BigDecimal toBigDecimal(long nBits) {
        ensureFiniteBits(nBits);

        // combination field is 13 bits (from bit 50 to bit 62), including 8 "pure" exponent bits
        int  nCombo = (int) (nBits >>> 50);
        int  nExp   = nCombo & 0xFF;
        long nSig;

        // test G0 and G1
        if ((nCombo & 0b0_11000_00000000) == 0b0_11000_00000000) {
            // when the most significant five bits of G are 110xx or 1110x, the leading significand
            // digit d0 is 8+G4, a value 8 or 9, and the leading biased exponent bits are 2*G2 + G3,
            // a value of 0, 1, or 2
            nExp |= ((nCombo & 0b0_00110_00000000) >>> 1);   // shift right 9, but then shift left 8
            nSig  = ((nCombo & 0b0_00001_00000000) >>> 8) + 8;
        } else {
            // when the most significant five bits of G are 0xxxx or 10xxx, the leading significand
            // digit d0 is 4*G2 + 2*G3 + G4, a value in the range 0 through 7, and the leading
            // biased exponent bits are 2*G0 + G1, a value 0, 1, or 2; consequently if T is 0 and
            // the most significant five bits of G are 00000, 01000, or 10000, then the value is 0:
            //      v = (−1) S * (+0)
            nExp |= (nCombo & 0b0_11000_00000000) >>> 3;    // shift right 11, but then shift left 8
            nSig  = (nCombo & 0b0_00111_00000000) >>> 8;
        }

        // unbias the exponent
        nExp -= 398;

        // unpack the digits from most significant declet to least significant declet
        nSig = (((((nSig * 1000 + decletToInt((int) (nBits >>> 40)))
                         * 1000 + decletToInt((int) (nBits >>> 30)))
                         * 1000 + decletToInt((int) (nBits >>> 20)))
                         * 1000 + decletToInt((int) (nBits >>> 10)))
                         * 1000 + decletToInt((int) (nBits       )))
                         * (((nBits & SIGN_BIT) >> 63) | 1);            // apply sign

        return BigDecimal.valueOf(nSig, -nExp);
    }

    // ----- constants -----------------------------------------------------------------------------

    /**
     * The sign bit for a 64-bit IEEE 754 decimal.
     */
    private static final long       SIGN_BIT        = 1L << 63;

    /**
     * The amount to shift the G3 bit of a 64-bit IEEE 754 decimal.
     */
    private static final int        G3_SHIFT        = 59;

    /**
     * The bit mask for the G0-G3 bits of a 64-bit IEEE 754 decimal.
     */
    private static final long       G0_G3_MASK      = 0b1111L << G3_SHIFT;

    /**
     * The amount to shift the G4 bit of a 64-bit IEEE 754 decimal.
     */
    private static final int        G4_SHIFT        = 58;

    /**
     * The value for the G0-G4 bits of a 64-bit IEEE 754 decimal that indicate that the decimal
     * value is "Not a Number" (NaN).
     */
    private static final long       G0_G4_NAN       = 0b11111L << G4_SHIFT;

    /**
     * The value for the G0-G4 bits of a 64-bit IEEE 754 decimal that indicate that the decimal
     * value is infinite.
     */
    private static final long       G0_G4_INF       = 0b11110L << G4_SHIFT;

    /**
     * The decimal value for zero.
     */
    public static final Decimal64   POS_ZERO        = new Decimal64(0x2238000000000000L);

    /**
     * The decimal value for negative zero.
     */
    public static final Decimal64   NEG_ZERO        = new Decimal64(0xA238000000000000L);

    /**
     * The decimal value for positive one (1).
     */
    public static final Decimal64   POS_ONE         = new Decimal64(0x2238000000000001L);

    /**
     * The decimal value for negative one (-1).
     */
    public static final Decimal64   NEG_ONE         = new Decimal64(0xA238000000000001L);

    /**
     * The decimal value for Not-A-Number (NaN).
     */
    public static final Decimal64   NaN             = new Decimal64(G0_G4_NAN);

    /**
     * The decimal value for positive infinity.
     */
    public static final Decimal64   POS_INFINITY    = new Decimal64(G0_G4_INF);

    /**
     * The decimal value for negative infinity.
     */
    public static final Decimal64   NEG_INFINITY    = new Decimal64(SIGN_BIT | G0_G4_INF);

    public static final long POS_INFINITY_BITS = G0_G4_INF;
    public static final long NaN_BITS = G0_G4_NAN;

    public static int compare(long x, long y) {
        if (!isFinite(x) || !isFinite(y)) {
            return Integer.compare(rank(x), rank(y));
        }
        int sign = signum(x);
        if (sign == 0 || sign != signum(y)) {
            return Integer.compare(sign, signum(y));
        }
        long a = significand(x);
        long b = significand(y);
        int gap = exponent(x) - exponent(y);
        if (gap != 0) {
            int order = gap + digits(a) - digits(b);
            if (order != 0) {
                return sign * Integer.signum(order);
            }
            if (gap > 0) {
                a *= POW10[gap];
            } else {
                b *= POW10[-gap];
            }
        }
        return sign * Long.compare(a, b);
    }

    public static boolean equals(long value1, long value2) {
        return value1 == value2 || compare(value1, value2) == 0;
    }

    // ----- IEEE 754 decimal64 constants and declet lookup tables ---------------------------------

    public static final boolean SIGNED = true;

    public static final int BIT_LENGTH             = 64;
    public static final int BYTE_LENGTH            = 8;
    public static final int RADIX                  = 10;
    public static final int PRECISION              = 16;
    public static final int EMAX                   = 384;
    public static final int EMIN                   = 1 - EMAX;
    public static final int BIAS                   = 398;
    public static final int SIGNIFICAND_BIT_LENGTH = 50;
    public static final int EXPONENT_BIT_LENGTH    = 8;

    private static final int  MIN_EXPONENT  = -BIAS;
    private static final int  MAX_EXPONENT  = EMAX + 1 - PRECISION;
    private static final int  EXPONENT_MASK = (1 << EXPONENT_BIT_LENGTH) - 1;
    public static final long TRAILING_MASK = (1L << SIGNIFICAND_BIT_LENGTH) - 1;
    private static final long LIMIT         = 10_000_000_000_000_000L;

    public static final long ZERO_BITS = pack(false, 0, 0);
    public static final long ONE_BITS  = pack(false, 1, 0);
    public static final long PI   = of(false, 3_141_592_653_589_793L, 1 - PRECISION);
    public static final long E    = of(false, 2_718_281_828_459_045L, 1 - PRECISION);

    // ----- IEEE 754 interchange format -----------------------------------------------------------

    public static int combination(long x) {
        return (int) (x >>> G4_SHIFT) & 31;
    }

    public static boolean negative(long x) {
        return x < 0;
    }

    public static boolean isFinite(long x) {
        return (x & POS_INFINITY_BITS) != POS_INFINITY_BITS;
    }

    public static boolean isInfinite(long x) {
        return (x & NaN_BITS) == POS_INFINITY_BITS;
    }

    public static boolean isNaN(long x) {
        return (x & NaN_BITS) == NaN_BITS;
    }

    public static boolean isZero(long x) {
        int g = combination(x);
        return g < 24 && (g & 7) == 0 && (x & TRAILING_MASK) == 0;
    }

    public static boolean isCanonical(long x) {
        return x == canonical(x);
    }

    public static boolean isNormal(long x) {
        return isFinite(x) && !isZero(x) && !isSubnormal(x);
    }

    public static boolean isSubnormal(long x) {
        return isFinite(x) && !isZero(x)
                && exponent(x) + digits(significand(x)) < MIN_EXPONENT + PRECISION;
    }

    public static int signum(long x) {
        return isZero(x) ? 0 : negative(x) ? -1 : 1;
    }

    public static long abs(long x) {
        return x & Long.MAX_VALUE;
    }

    public static long copySign(long x, long y) {
        return negative(x) == negative(y) ? x : neg(x);
    }

    public static long neg(long x) {
        return x ^ SIGN_BIT;
    }

    /**
     * Canonicalize redundant DPD declets and unused bits without changing the quantum,
     * the sign or the digits of a NaN payload.
     */
    public static long canonical(long x) {
        if (isInfinite(x)) {
            return (x & SIGN_BIT) | POS_INFINITY_BITS;
        }
        long header = isNaN(x) ? x & (SIGN_BIT | NaN_BITS) : x & ~TRAILING_MASK;
        return header | encode(decode(0, x));
    }

    private static long propagate(long x, long y) {
        return canonical(isNaN(x) ? x : y);
    }

    public static int exponent(long x) {
        int g = combination(x);
        if (g >= 30) {
            throw new ArithmeticException("Non-finite decimal");
        }
        int high = g < 24 ? g >>> 3 : (g >>> 1) & 3;
        int low  = (int) (x >>> SIGNIFICAND_BIT_LENGTH) & EXPONENT_MASK;
        return ((high << EXPONENT_BIT_LENGTH) | low) + MIN_EXPONENT;
    }

    public static long significand(long x) {
        int g = combination(x);
        if (g >= 30) {
            throw new ArithmeticException("Non-finite decimal");
        }
        return decode(g < 24 ? g & 7 : 8 + (g & 1), x);
    }

    private static long decode(long leading, long x) {
        long top = leading * 1000 + DECODE[(int) (x >>> 40) & 1023];
        int mid = DECODE[(int) (x >>> 30) & 1023] * 1000 + DECODE[(int) (x >>> 20) & 1023];
        int low = DECODE[(int) (x >>> 10) & 1023] * 1000 + DECODE[(int) x & 1023];
        return (top * 1_000_000 + mid) * 1_000_000 + low;
    }

    public static long encode(long coefficient) {
        int low = (int) (coefficient % 1_000_000);
        long upper = coefficient / 1_000_000;
        int mid = (int) (upper % 1_000_000);
        int top = (int) (upper / 1_000_000) % 1000;
        return (long) ENCODE[top] << 40
                | (long) ENCODE[mid / 1000] << 30 | (long) ENCODE[mid % 1000] << 20
                | ENCODE[low / 1000] << 10 | ENCODE[low % 1000];
    }

    private static long pack(boolean negative, long coefficient, int exponent) {
        assert coefficient >= 0 && coefficient < LIMIT;
        assert exponent >= MIN_EXPONENT && exponent <= MAX_EXPONENT;

        int biased  = exponent - MIN_EXPONENT;
        int high    = biased >>> EXPONENT_BIT_LENGTH;
        int leading = (int) (coefficient / 1_000_000_000_000_000L);
        int g       = leading < 8 ? (high << 3) | leading : 24 | (high << 1) | (leading & 1);
        return (negative ? SIGN_BIT : 0) | ((long) g << G4_SHIFT)
                | ((long) (biased & EXPONENT_MASK) << SIGNIFICAND_BIT_LENGTH) | encode(coefficient);
    }

    /**
     * Count decimal digits in a nonnegative long. The bit length gives an estimate within one
     * digit using 1233/4096 as a lower bound for log10(2).
     */
    public static int digits(long n) {
        int estimate = (64 - Long.numberOfLeadingZeros(n)) * 1233 >>> 12;
        return n < POW10[estimate] ? Math.max(1, estimate) : estimate + 1;
    }

    // ----- rounding and range --------------------------------------------------------------------

    private static long finish(boolean negative, long c, int q) {
        return finish(negative, c, q, false);
    }

    /**
     * Round once, even when precision and the minimum quantum exponent both constrain the
     * result. If sticky is set, the caller retained at least one guard digit in c and there
     * are further non-zero digits below it.
     */
    public static long finish(boolean negative, long c, int q, boolean sticky) {
        assert c >= 0;
        if (c == 0) {
            return pack(negative, 0, Math.clamp(q, MIN_EXPONENT, MAX_EXPONENT));
        }

        if (q < MIN_EXPONENT - 19) {
            return pack(negative, 0, MIN_EXPONENT);
        }
        int drop = Math.max(c < LIMIT ? 0 : digits(c) - PRECISION, MIN_EXPONENT - q);
        if (drop > 0) {
            if (drop == 19) {
                c = c > 5_000_000_000_000_000_000L
                        || sticky && c == 5_000_000_000_000_000_000L ? 1 : 0;
            } else {
                long scale = POW10[drop];
                long rem   = c % scale;
                c /= scale;
                if (rem > scale / 2 || rem == scale / 2 && (sticky || (c & 1) != 0)) {
                    ++c;
                }
            }
            q += drop;
            if (c == LIMIT) {
                c /= 10;
                ++q;
            }
        }
        if (q > MAX_EXPONENT) {
            // a short coefficient can absorb excess exponent without overflowing
            if (q - MAX_EXPONENT > PRECISION - digits(c)) {
                return negative ? neg(POS_INFINITY_BITS) : POS_INFINITY_BITS;
            }
            c *= POW10[q - MAX_EXPONENT];
            q = MAX_EXPONENT;
        }
        return pack(negative, c, q);
    }

    public static long scaleByPow(long x, long n) {
        if (!isFinite(x)) {
            return canonical(x);
        }
        // even the full distance from smallest to largest is less than 1000 powers of ten
        return finish(negative(x), significand(x), exponent(x) + Math.clamp(n, -1000, 1000));
    }

    public static long floor(long x) {
        return round(x, RoundingMode.FLOOR);
    }

    public static long ceil(long x) {
        return round(x, RoundingMode.CEILING);
    }

    public static long round(long x) {
        return round(x, RoundingMode.HALF_UP);
    }

    public static long round(long x, RoundingMode mode) {
        if (!isFinite(x)) {
            return canonical(x);
        }
        int q = exponent(x);
        if (q >= 0) {
            return canonical(x);
        }
        return roundTo(x, 0, mode);
    }

    public static long quantize(long x, long y, RoundingMode mode) {
        if (isNaN(x) || isNaN(y)) {
            return propagate(x, y);
        }
        if (!isFinite(x) || !isFinite(y)) {
            return isInfinite(x) && isInfinite(y) ? canonical(x) : NaN_BITS;
        }
        return roundTo(x, exponent(y), mode);
    }

    private static long roundTo(long x, int target, RoundingMode mode) {
        boolean negative = negative(x);
        long    c        = significand(x);
        int     shift    = exponent(x) - target;
        if (c == 0) {
            return pack(negative, 0, target);
        }
        if (shift >= 0) {
            return digits(c) + shift > PRECISION ? NaN_BITS : pack(negative, c * POW10[shift], target);
        }

        return pack(negative, roundDigits(negative, c, -shift, mode), target);
    }

    public static long roundDigits(boolean negative, long c, int drop, RoundingMode mode) {
        long scale = POW10[Math.min(drop, PRECISION + 1)];
        long quotient = c / scale;
        return roundUp(mode, negative, quotient, c % scale, scale) ? quotient + 1 : quotient;
    }

    // ----- arithmetic ----------------------------------------------------------------------------

    public static long add(long x, long y) {
        if (!isFinite(x) || !isFinite(y)) {
            if (isNaN(x) || isNaN(y)) {
                return propagate(x, y);
            }
            if (isInfinite(x) && isInfinite(y) && negative(x) != negative(y)) {
                return NaN_BITS;
            }
            return canonical(isInfinite(x) ? x : y);
        }

        return addFinite(negative(x), significand(x), exponent(x),
                negative(y), significand(y), exponent(y));
    }

    /**
     * Align two finite coefficients. The product in a fused operation can have an
     * exponent outside the destination range.
     */
    private static long addFinite(
            boolean negX, long a, int qx, boolean negY, long b, int qy) {
        if (qx < qy) {
            boolean sign = negX;
            negX = negY;
            negY = sign;
            long c = a;
            a = b;
            b = c;
            int q = qx;
            qx = qy;
            qy = q;
        }

        if (a == 0) {
            return finish(negY && (b != 0 || negX), b, qy);
        }

        // keep two extra digits so that borrowing across a power of ten still leaves a
        // guard digit; operands close enough to cancel are aligned exactly
        int     gap    = qx - qy;
        int     shift  = gap <= 2 ? gap : Math.min(gap, 18 - digits(a));
        boolean sticky = false;
        boolean same   = negX == negY;
        a *= POW10[shift];
        if (shift < gap) {
            long scale = POW10[Math.min(gap - shift, 16)];
            sticky = b % scale != 0;
            b /= scale;
            if (!same && sticky) {
                ++b;
            }
        }
        long sum = same ? a + b : a - b;
        return finish(sum != 0 && (negX ^ (sum < 0)), Math.abs(sum), qx - shift, sticky);
    }

    public static long sub(long x, long y) {
        return isNaN(y) ? propagate(x, y) : add(x, neg(y));
    }

    public static long mul(long x, long y) {
        boolean negative = negative(x) ^ negative(y);
        if (!isFinite(x) || !isFinite(y)) {
            if (isNaN(x) || isNaN(y)) {
                return propagate(x, y);
            }
            return isZero(x) || isZero(y) ? NaN_BITS : negative ? neg(POS_INFINITY_BITS) : POS_INFINITY_BITS;
        }
        long a       = significand(x);
        long b       = significand(y);
        int  q       = exponent(x) + exponent(y);
        long product = a * b;
        if (product >= 0 && Math.multiplyHigh(a, b) == 0) {
            return finish(negative, product, q);
        }

        // multiply two 16-digit coefficients in base 10^8, then keep 16 digits, a guard
        // digit and the sticky bit; no allocation is required even for a 32-digit product
        final long base = 100_000_000L;
        long ah    = a / base;
        long al    = a % base;
        long bh    = b / base;
        long bl    = b % base;
        long cross = al * bh + ah * bl;
        long low   = al * bl + (cross % base) * base;
        long high  = ah * bh + cross / base + low / LIMIT;
        low %= LIMIT;

        int  drop  = digits(high) - 1;
        long scale = POW10[drop];
        long c     = high * POW10[PRECISION - drop] + low / scale;
        return finish(negative, c, q + drop, low % scale != 0);
    }

    /**
     * Fused multiply-add. Align the unrounded product and the addend as integers, allowing
     * cancellation even if the product by itself would have overflowed.
     */
    public static long fma(long x, long y, long z) {
        if (isNaN(x) || isNaN(y)) {
            return propagate(x, y);
        }
        if (isNaN(z)) {
            // preserve the addend's payload even for 0 * infinity (IEEE 754-2008 §6.2.3)
            return canonical(z);
        }
        if (!isFinite(x) || !isFinite(y)) {
            return add(mul(x, y), z);
        }
        if (isInfinite(z)) {
            return canonical(z);
        }
        long a = significand(x);
        long b = significand(y);
        int  q = exponent(x) + exponent(y);
        boolean negative = negative(x) ^ negative(y);
        if (a == 0 || b <= (LIMIT - 1) / a) {
            return addFinite(negative, a * b, q, negative(z), significand(z), exponent(z));
        }

        int e = Math.min(q, exponent(z));
        BigInteger product = BigInteger.valueOf(negative ? -a : a).multiply(BigInteger.valueOf(b));
        long c = significand(z);
        BigInteger addend = BigInteger.valueOf(negative(z) ? -c : c);
        BigInteger sum = product.multiply(BigInteger.TEN.pow(q - e))
                .add(addend.multiply(BigInteger.TEN.pow(exponent(z) - e)));
        return sum.signum() == 0 ? finish(negative && negative(z), 0, e) : fromBigInteger(sum, e);
    }

    public static long div(long x, long y) {
        boolean negative = negative(x) ^ negative(y);
        if (isNaN(x) || isNaN(y)) {
            return propagate(x, y);
        }
        if (isInfinite(y)) {
            return isInfinite(x) ? NaN_BITS : pack(negative, 0, MIN_EXPONENT);
        }
        if (isInfinite(x) || isZero(y)) {
            return isZero(x) ? NaN_BITS : negative ? neg(POS_INFINITY_BITS) : POS_INFINITY_BITS;
        }

        long a         = significand(x);
        long b         = significand(y);
        int  preferred = exponent(x) - exponent(y);
        int  q         = preferred;
        long c         = a / b;
        long r         = a % b;

        // stop at the preferred exponent for exact integer quotients; otherwise generate
        // up to one guard digit, retaining any further remainder for halfway cases
        while (r != 0 && c < LIMIT && q >= MIN_EXPONENT) {
            int count = Math.min(18 - digits(r), PRECISION + 1 - (c == 0 ? 0 : digits(c)));
            long scale = POW10[count];
            r *= scale;
            c = c * scale + r / b;
            r %= b;
            q -= count;
            if (r == 0) {
                while (c % 10 == 0 && q < preferred) {
                    c /= 10;
                    ++q;
                }
            }
        }
        return finish(negative, c, q, r != 0);
    }

    /**
     * Integral quotient for divrem. Truncate before rounding to the destination precision.
     */
    public static long quotient(long x, long y) {
        if (!isFinite(x) || !isFinite(y) || isZero(y)) {
            return div(x, y);
        }
        boolean negative = negative(x) ^ negative(y);
        long a = significand(x);
        long b = significand(y);
        int  q = exponent(x) - exponent(y);
        if (q <= 0) {
            return pack(negative, a / b / POW10[Math.min(-q, PRECISION)], 0);
        }
        if (a == 0 || q + digits(a) <= 18) {
            return finish(negative, a == 0 ? 0 : a * POW10[q] / b, 0);
        }
        // Divide in groups of decimal digits until we have at least one guard digit.
        // Both the quotient and the scaled remainder stay below 10^18 at each step.
        long c = a / b;
        long r = a % b;
        while (q > 0 && c < LIMIT) {
            int  step  = Math.min(q, 18 - digits(Math.max(c, r)));
            long scale = POW10[step];
            r *= scale;
            c = c * scale + r / b;
            r %= b;
            q -= step;
        }

        // Only omitted *integer* digits count as sticky for a truncated quotient.
        boolean sticky = r > (b - 1) / POW10[Math.min(q, PRECISION)];
        return finish(negative, c, q, sticky);
    }

    /**
     * Ecstasy remainder uses a quotient truncated toward zero. IEEE remainder instead uses
     * the nearest integer quotient, resolving ties to even. Reducing modulo twice the divisor
     * retains that parity even if the full quotient would overflow.
     */
    private static long remainder(long x, long y, boolean nearest) {
        if (isNaN(x) || isNaN(y)) {
            return propagate(x, y);
        }
        if (isInfinite(x) || isZero(y)) {
            return NaN_BITS;
        }
        if (isInfinite(y)) {
            return canonical(x);
        }

        long a   = significand(x);
        long b   = significand(y);
        int  q   = Math.min(exponent(x), exponent(y));
        int  gap = exponent(x) - exponent(y);
        if (gap < 0) {
            if (digits(b) - gap > PRECISION + 1) {
                return canonical(x);
            }
            b *= POW10[-gap];
        }

        long modulus = nearest ? 2 * b : b;
        long r = a % modulus;
        while (gap > 0 && r != 0) {
            int shift = Math.min(gap, 18 - digits(r));
            r = r * POW10[shift] % modulus;
            gap -= shift;
        }
        boolean odd = r >= b;
        if (odd) {
            r -= b;
        }
        if (nearest && (r * 2 > b || r * 2 == b && odd)) {
            r -= b;
        }
        return pack(negative(x) ^ (r < 0), Math.abs(r), q);
    }

    /**
     * Remainder with the sign of the dividend, using an integral quotient.
     */
    public static long remainder(long x, long y) {
        return remainder(x, y, false);
    }

    /**
     * IEEE remainder with the nearest integral quotient, ties to even.
     */
    public static long ieeeRemainder(long x, long y) {
        return remainder(x, y, true);
    }

    public static long mod(long x, long y) {
        if (isInfinite(y) && !isNaN(x)) {
            return NaN_BITS;
        }
        // With a common exponent (including a dividend that only needs scaling up),
        // both the remainder and its complement fit in the divisor's coefficient.
        if (isFinite(x) && isFinite(y) && !isZero(y)) {
            int q = exponent(y);
            int gap = exponent(x) - q;
            if (gap >= 0 && gap <= 18 - PRECISION) {
                long b = significand(y);
                long r = significand(x) * POW10[gap] % b;
                if (r != 0 && negative(x) != negative(y)) {
                    r = b - r;
                }
                return pack(negative(y), r, q);
            }
        }
        long r = remainder(x, y, false);
        if (isNaN(r) || negative(x) == negative(y)) {
            return r;
        }
        if (isZero(r)) {
            return neg(r);
        }
        long m = add(y, r);
        // Ecstasy's modulo interval excludes the divisor even if the sum rounds back to it
        return compare(m, y) == 0 ? next(y, negative(y)) : m;
    }

    // ----- ordering ------------------------------------------------------------------------------

    private static int rank(long x) {
        return isNaN(x) ? -2 : isFinite(x) ? 0 : negative(x) ? -1 : 1;
    }

    public static boolean isEqual(long x, long y) {
        return !isNaN(x) && !isNaN(y) && equals(x, y);
    }

    public static int hashCode(long x) {
        if (!isFinite(x) || isZero(x)) {
            return rank(x);
        }
        long c = significand(x);
        int  q = exponent(x);
        while (c % 10 == 0) {
            c /= 10;
            ++q;
        }
        // Match the other JIT decimal widths (BigDecimal.stripTrailingZeros().hashCode()).
        int magnitude = Hash.of((int) c, (int) (c >>> 32));
        return Hash.of(-q, negative(x) ? -magnitude : magnitude);
    }

    private static long next(long x, boolean up) {
        if (isNaN(x)) {
            return canonical(x);
        }
        boolean negative = negative(x);
        boolean increase = up != negative;
        if (isInfinite(x)) {
            return increase ? canonical(x) : pack(negative, LIMIT - 1, MAX_EXPONENT);
        }
        long c = significand(x);
        if (c == 0) {
            return pack(!up, 1, MIN_EXPONENT);
        }

        int q = exponent(x);
        int shift = Math.min(q - MIN_EXPONENT, PRECISION - digits(c));
        c *= POW10[shift];
        q -= shift;
        if (increase) {
            return finish(negative, c + 1, q);
        }
        if (c == LIMIT / 10 && q > MIN_EXPONENT) {
            return pack(negative, LIMIT - 1, q - 1);
        }
        return pack(negative, c - 1, q);
    }

    // ----- roots ---------------------------------------------------------------------------------

    public static long nextUp(long x) {
        return next(x, true);
    }

    public static long nextDown(long x) {
        return next(x, false);
    }

    public static long sqrt(long x) {
        return root(x, 2);
    }

    public static long cbrt(long x) {
        return root(x, 3);
    }

    private static long root(long x, int degree) {
        if (isNaN(x)) {
            return canonical(x);
        }
        if (degree == 2 && negative(x) && !isZero(x)) {
            return NaN_BITS;
        }
        if (isInfinite(x)) {
            return canonical(x);
        }

        long c         = significand(x);
        int  q         = exponent(x);
        int  preferred = Math.floorDiv(q, degree);
        if (c == 0) {
            return pack(negative(x), 0, preferred);
        }

        // scale the radicand so the integer root has exactly p significant digits
        int e = Math.floorDiv(q + digits(c) - 1, degree) - PRECISION + 1;
        int shift = q - degree * e;
        long r;
        boolean exact;
        BigInteger n = BigInteger.valueOf(c).multiply(BigInteger.TEN.pow(shift));
        if (degree == 2) {
            BigInteger[] parts = n.sqrtAndRemainder();
            r = parts[0].longValueExact();
            exact = parts[1].signum() == 0;
            if (parts[1].compareTo(parts[0]) > 0) {
                ++r;
            }
        } else {
            // use the hardware approximation only as a starting point; compare cubes
            // exactly on both sides and at the midpoint
            r = (long) Math.cbrt(n.doubleValue());
            while (BigInteger.valueOf(r).pow(3).compareTo(n) > 0) {
                --r;
            }
            while (BigInteger.valueOf(r + 1).pow(3).compareTo(n) <= 0) {
                ++r;
            }
            exact = BigInteger.valueOf(r).pow(3).equals(n);
            if (BigInteger.valueOf(2 * r + 1).pow(3).compareTo(n.shiftLeft(3)) < 0) {
                ++r;
            }
        }
        if (exact) {
            while (e < preferred && r % 10 == 0) {
                r /= 10;
                ++e;
            }
        }
        return finish(negative(x), r, e);
    }

    // ----- integer conversions -------------------------------------------------------------------

    public static long of(boolean negative, long significand, int exponent) {
        if (significand < 0) {
            throw new IllegalArgumentException("Negative significand");
        }
        return finish(negative, significand, Math.clamp(exponent, -1000, 1000));
    }

    private static long fromBigInteger(BigInteger value, int exponent) {
        BigInteger magnitude = value.abs();
        if (magnitude.bitLength() < 64) {
            return finish(value.signum() < 0, magnitude.longValue(), exponent);
        }

        // retain at least one guard digit and the sticky bit from the remaining digits
        int drop = (int) ((magnitude.bitLength() - 1L) * 301_029_995 / 1_000_000_000) - PRECISION;
        if ((long) exponent + drop >= MAX_EXPONENT) {
            return value.signum() < 0 ? neg(POS_INFINITY_BITS) : POS_INFINITY_BITS;
        }
        BigInteger[] parts = magnitude.divideAndRemainder(BigInteger.TEN.pow(drop));
        return finish(value.signum() < 0, parts[0].longValueExact(), exponent + drop,
                parts[1].signum() != 0);
    }

    // ----- text interchange ----------------------------------------------------------------------

    public static long parse(String text) {
        boolean negative = text.startsWith("-");
        int i = negative || text.startsWith("+") ? 1 : 0;
        int end = text.length();
        if (i < end && Character.isLetter(text.charAt(i))) {
            String special = text.substring(i);
            if (special.equalsIgnoreCase("Infinity") || special.equalsIgnoreCase("Inf")) {
                return negative ? neg(POS_INFINITY_BITS) : POS_INFINITY_BITS;
            }
            if (special.equalsIgnoreCase("NaN")) {
                return negative ? neg(NaN_BITS) : NaN_BITS;
            }
            throw new NumberFormatException(text);
        }

        boolean point = false;
        boolean digits = false;
        boolean sticky = false;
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
                if (c < LIMIT) {
                    c = c * 10 + ch - '0';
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
        return finish(negative, c, Math.clamp(q, -1000, 1000), sticky);
    }

    public static int stringLength(long x) {
        return isFinite(x) ? length(negative(x), digits(significand(x)), exponent(x))
                           : toString(x).length();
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

    /**
     * Format an Ecstasy decimal, rendering negative zero as "-0" regardless of its exponent.
     */
    public static String format(long bits) {
        return bits < 0 && isZero(bits) ? "-0" : toString(bits);
    }

    public static String toString(long x) {
        boolean negative = negative(x);
        if (isInfinite(x)) {
            return negative ? "-Infinity" : "Infinity";
        }
        if (isNaN(x)) {
            return negative ? "-NaN" : "NaN";
        }
        int  q = exponent(x);
        long c = significand(x);
        if (q == 0) {
            return negative && c == 0 ? "-0" : Long.toString(negative ? -c : c);
        }

        int    n     = digits(c);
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
        while (n > 0) {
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

    // Use fixed-point integers with guard digits during range reduction and cancellation.
    // These series approximate the result, without a correct-rounding guarantee for every input.
    private static final int SCALE = 50;
    private static final BigInteger UNIT = TEN.pow(SCALE);
    private static final BigInteger SQUARE = UNIT.multiply(UNIT);
    private static final BigInteger LN2 = new BigInteger(
            "69314718055994530941723212145817656807550013436026");
    private static final BigInteger LN10 = new BigInteger(
            "230258509299404568401799145468436420760110148862877");

    // 450 fractional digits of 2π preserve the phase even after removing up to 385 integer digits
    private static final BigInteger WIDE_PERIOD = new BigInteger(
            "628318530717958647692528676655900576839433879875021164194988918461563281257" +
            "241799725606965068423413596429617302656461329418768921910116446345071881625" +
            "696223490056820540387704221111928924589790986076392885762195133186689225695" +
            "129646757356633054240381829129713384692069722090865329642678721452049828254" +
            "744917401321263117634976304184192565850818343072873578518072002266106109764" +
            "0933042768293903883023218866114540731519183906184372234763865223586210237096");
    private static final BigInteger WIDEN = TEN.pow(450 - SCALE);
    private static final BigInteger FIXED_PI = WIDE_PERIOD.divide(WIDEN).shiftRight(1);
    private static final BigInteger HALF_PI = FIXED_PI.shiftRight(1);
    private static final BigInteger TO_RADIANS = FIXED_PI.divide(BigInteger.valueOf(180));
    private static final BigInteger TO_DEGREES = ratio(UNIT.multiply(BigInteger.valueOf(180)), FIXED_PI);

    // below this magnitude, terms of order x³ are negligible even in decimal64
    private static final BigInteger TINY = TEN.pow(SCALE - 12);
    private static final BigInteger TINY_RATIO = TEN.pow(SCALE - 18);
    private static final BigInteger LARGE = UNIT.multiply(BigInteger.valueOf(30));
    private static final BigInteger EXP_LIMIT = UNIT.multiply(BigInteger.valueOf(1000));

    private static BigInteger fixed(long x) {
        int exp = exponent(x) + SCALE;
        if (exp <= -PRECISION) {
            return BigInteger.ZERO;
        }
        long sig = significand(x);
        BigInteger coeff = BigInteger.valueOf(negative(x) ? -sig : sig);
        return exp >= 0 ? coeff.multiply(TEN.pow(exp)) : coeff.divide(TEN.pow(-exp));
    }

    private static BigInteger product(BigInteger a, BigInteger b) {
        return a.multiply(b).divide(UNIT);
    }

    private static BigInteger ratio(BigInteger a, BigInteger b) {
        return a.multiply(UNIT).divide(b);
    }

    private static long rounded(BigInteger a) {
        return a.signum() == 0 ? ZERO_BITS : fromBigInteger(a, -SCALE);
    }

    // ----- exponentials and logarithms ----------------------------------------------------------

    public static long exp(long x) {
        if (isNaN(x)) {
            return canonical(x);
        }
        if (isInfinite(x)) {
            return negative(x) ? ZERO_BITS : POS_INFINITY_BITS;
        }
        return isZero(x) ? ONE_BITS : exponential(fixed(x), false);
    }

    /**
     * Return exp(x), optionally divided by two before rounding, for the large-argument cases of
     * sinh and cosh. Keep the power of ten separate to retain the full subnormal range.
     */
    private static long exponential(BigInteger x, boolean halve) {
        if (x.abs().compareTo(EXP_LIMIT) > 0) {
            return x.signum() < 0 ? finish(false, 0, -1000) : POS_INFINITY_BITS;
        }
        BigInteger[] parts = x.divideAndRemainder(LN10);
        BigInteger result = expReduced(parts[1]);
        return fromBigInteger(halve ? result.shiftRight(1) : result, parts[0].intValue() - SCALE);
    }

    /**
     * Compute exp(x / 64) by Taylor series, then square six times. Callers ensure |x| ≤ 60.
     */
    private static BigInteger expReduced(BigInteger x) {
        BigInteger r = x.shiftRight(6);
        BigInteger sum = UNIT;
        BigInteger term = UNIT;
        for (int i = 1; term.signum() != 0; i++) {
            term = product(term, r).divide(BigInteger.valueOf(i));
            sum = sum.add(term);
        }
        for (int i = 0; i < 6; i++) {
            sum = product(sum, sum);
        }
        return sum;
    }

    public static long log(long x) {
        return logarithm(x, UNIT);
    }

    public static long log2(long x) {
        return logarithm(x, LN2);
    }

    public static long log10(long x) {
        return logarithm(x, LN10);
    }

    private static long logarithm(long x, BigInteger baseLog) {
        if (isNaN(x)) {
            return canonical(x);
        }
        if (isZero(x)) {
            return neg(POS_INFINITY_BITS);
        }
        if (negative(x) || isInfinite(x)) {
            return negative(x) ? NaN_BITS : POS_INFINITY_BITS;
        }

        // recognize exact integer results, including all the cohorts of one
        long coeff = significand(x);
        int exp = exponent(x);
        while (coeff % 10 == 0) {
            coeff /= 10;
            exp++;
        }
        if (coeff == 1 && (exp == 0 || baseLog.equals(LN10))) {
            return finish(exp < 0, Math.abs(exp), 0);
        }
        if (baseLog.equals(LN2) && exp <= 0) {
            long n = coeff;
            int powers = exp;
            while (powers < 0 && n % 5 == 0) {
                n /= 5;
                powers++;
            }
            if (powers == 0 && Long.bitCount(n) == 1) {
                int result = Long.numberOfTrailingZeros(n) + exp;
                return finish(result < 0, Math.abs(result), 0);
            }
        }

        BigInteger ln = log(BigInteger.valueOf(coeff), exp);
        return rounded(baseLog.equals(UNIT) ? ln : ratio(ln, baseLog));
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

    public static long pow(long x, long y) {
        if (isZero(y) || isNaN(y) && compare(x, ONE_BITS) == 0) {
            return ONE_BITS;
        }
        if (isNaN(x) || isNaN(y)) {
            return propagate(x, y);
        }
        if (isInfinite(y)) {
            int cmp = compare(abs(x), ONE_BITS);
            return cmp == 0 ? ONE_BITS : (cmp < 0) == negative(y) ? POS_INFINITY_BITS : ZERO_BITS;
        }

        // find integral exponents and parity without losing the low bit of large odd integers
        long n = significand(y);
        int exp = exponent(y);
        while (exp < 0 && n % 10 == 0) {
            n /= 10;
            exp++;
        }
        boolean negative = negative(x) && exp == 0 && (n & 1) != 0;
        if (isZero(x) || isInfinite(x)) {
            long result = isZero(x) == negative(y) ? POS_INFINITY_BITS : ZERO_BITS;
            return negative ? neg(result) : result;
        }
        if (negative(x) && exp < 0) {
            return NaN_BITS;
        }
        if (exp == -1 && n == 5 && !negative(y)) {
            return sqrt(x);
        }
        if (exp == 1 && n <= 6) {
            n *= 10;
            exp--;
        }
        if (exp == 0 && n <= 64) {
            if (n == 1) {
                return negative(y) ? div(ONE_BITS, x) : canonical(x);
            }
            if (n == 2 && !negative(y)) {
                return mul(x, x);
            }
            long result = integerPower(x, negative(y) ? (int) -n : (int) n);
            return negative ? neg(result) : result;
        }
        if (compare(abs(x), ONE_BITS) == 0) {
            return negative ? neg(ONE_BITS) : ONE_BITS;
        }

        BigInteger ln = log(BigInteger.valueOf(significand(x)), exponent(x));
        long result = exponential(product(ln, fixed(y)), false);
        return negative ? neg(result) : result;
    }

    /**
     * Compute small integer powers exactly, including halfway cases. For negative exponents,
     * preserve at least two guard digits and fold any nonzero division remainder into the last.
     */
    private static long integerPower(long x, int n) {
        int  exp       = exponent(x) * n;
        long base      = significand(x);
        long limit     = Long.MAX_VALUE / base;
        long power     = base;
        int  remaining = Math.abs(n) - 1;
        while (remaining > 0 && power <= limit) {
            power *= base;
            --remaining;
        }
        if (remaining == 0) {
            if (n > 0) {
                return finish(false, power, exp);
            }
        }

        BigInteger coeff = remaining == 0 ? BigInteger.valueOf(power) : BigInteger.valueOf(base).pow(Math.abs(n));
        if (n < 0) {
            int digits = coeff.bitLength() / 3 + PRECISION + 2;
            BigInteger[] parts = TEN.pow(digits).divideAndRemainder(coeff);
            coeff = parts[0];
            exp -= digits;
            if (parts[1].signum() != 0) {
                coeff = coeff.setBit(0);
            } else {
                while (coeff.mod(TEN).signum() == 0) {
                    coeff = coeff.divide(TEN);
                    exp++;
                }
            }
        }
        return fromBigInteger(coeff, exp);
    }

    // ----- trigonometric functions ---------------------------------------------------------------

    public static long sin(long x) {
        if (!isFinite(x)) {
            return isNaN(x) ? canonical(x) : NaN_BITS;
        }
        BigInteger angle = fixed(x);
        return angle.abs().compareTo(TINY) < 0
                ? canonical(x) : rounded(sinCos(reduce(angle), false));
    }

    public static long cos(long x) {
        if (!isFinite(x)) {
            return isNaN(x) ? canonical(x) : NaN_BITS;
        }
        return isZero(x) ? ONE_BITS : rounded(sinCos(reduce(fixed(x)), true));
    }

    public static long tan(long x) {
        if (!isFinite(x)) {
            return isNaN(x) ? canonical(x) : NaN_BITS;
        }
        BigInteger angle = fixed(x);
        if (angle.abs().compareTo(TINY) < 0) {
            return canonical(x);
        }
        angle = reduce(angle);
        return rounded(ratio(sinCos(angle, false), sinCos(angle, true)));
    }

    private static BigInteger reduce(BigInteger angle) {
        if (angle.abs().compareTo(FIXED_PI) > 0) {
            angle = angle.multiply(WIDEN).remainder(WIDE_PERIOD).divide(WIDEN);
            if (angle.abs().compareTo(FIXED_PI) > 0) {
                angle = angle.subtract(FIXED_PI.shiftLeft(1).multiply(BigInteger.valueOf(angle.signum())));
            }
        }
        return angle;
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

    public static long asin(long x) {
        return inverse(x, false);
    }

    public static long acos(long x) {
        return inverse(x, true);
    }

    private static long inverse(long x, boolean cosine) {
        if (isNaN(x)) {
            return canonical(x);
        }
        if (compare(abs(x), ONE_BITS) > 0) {
            return NaN_BITS;
        }

        BigInteger a = fixed(x).abs();
        if (!cosine && a.compareTo(TINY) < 0) {
            return canonical(x);
        }
        BigInteger b = SQUARE.subtract(a.multiply(a)).sqrt();
        BigInteger angle = b.signum() == 0 ? HALF_PI : atan(ratio(a, b));
        if (negative(x)) {
            angle = angle.negate();
        }
        return rounded(cosine ? HALF_PI.subtract(angle) : angle);
    }

    public static long atan(long x) {
        if (isNaN(x)) {
            return canonical(x);
        }
        BigInteger angle;
        if (isInfinite(x)) {
            angle = HALF_PI;
        } else {
            BigInteger a = fixed(x).abs();
            if (a.compareTo(TINY) < 0) {
                return canonical(x);
            }
            angle = atan(a);
        }
        return rounded(negative(x) ? angle.negate() : angle);
    }

    /**
     * The Ecstasy receiver is the x coordinate, and its argument is y.
     */
    public static long atan2(long x, long y) {
        if (isNaN(x) || isNaN(y)) {
            return propagate(x, y);
        }
        BigInteger angle;
        if (isInfinite(x) && isInfinite(y)) {
            angle = HALF_PI.shiftRight(1);
        } else if (isZero(y) || isInfinite(x)) {
            angle = BigInteger.ZERO;
        } else if (isZero(x) || isInfinite(y)) {
            angle = HALF_PI;
        } else {
            // scale the ratio, since either coordinate on its own could be subnormal
            int exp = exponent(y) - exponent(x);
            BigInteger t = ratio(BigInteger.valueOf(significand(y)), BigInteger.valueOf(significand(x)));
            BigInteger r = exp >= 0 ? t.multiply(TEN.pow(exp)) : t.divide(TEN.pow(-exp));
            if (!negative(x) && r.compareTo(TINY_RATIO) < 0) {
                // atan(r) is just below r at a rounding midpoint
                long result = fromBigInteger(t.subtract(ONE), exp - SCALE);
                return negative(y) ? neg(result) : result;
            }
            angle = atan(r);
        }
        long result = rounded(negative(x) ? FIXED_PI.subtract(angle) : angle);
        return negative(y) ? neg(result) : result;
    }

    /**
     * Reduce a nonnegative argument to [−1/3, 1/2] by using reciprocal and π/4 identities.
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

    public static long deg2rad(long x) {
        return convertAngle(x, TO_RADIANS);
    }

    public static long rad2deg(long x) {
        return convertAngle(x, TO_DEGREES);
    }

    private static long convertAngle(
            long x, BigInteger scale) {
        if (isNaN(x)) {
            return canonical(x);
        }
        if (isZero(x) || isInfinite(x)) {
            return canonical(x);
        }
        long    c        = significand(x);
        int     q        = exponent(x);
        boolean negative = negative(x);
        BigInteger result = BigInteger.valueOf(c).multiply(scale);
        return fromBigInteger(negative ? result.negate() : result, q - SCALE);
    }

    // ----- hyperbolic functions -----------------------------------------------------------------

    public static long sinh(long x) {
        return hyperbolic(x, false);
    }

    public static long cosh(long x) {
        return hyperbolic(x, true);
    }

    private static long hyperbolic(long x, boolean cosine) {
        if (isNaN(x)) {
            return canonical(x);
        }
        if (isInfinite(x)) {
            return cosine ? POS_INFINITY_BITS : canonical(x);
        }
        if (isZero(x)) {
            return cosine ? ONE_BITS : canonical(x);
        }
        BigInteger a = fixed(x).abs();
        long result;
        if (a.compareTo(LARGE) > 0) {
            // the relative contribution from exp(-a) is less than exp(-60)
            result = exponential(a, true);
        } else if (!cosine && a.compareTo(TINY) < 0) {
            return canonical(x);
        } else {
            BigInteger exp = expReduced(a);
            BigInteger inv = SQUARE.divide(exp);
            result = rounded((cosine ? exp.add(inv) : exp.subtract(inv)).shiftRight(1));
        }
        return !cosine && negative(x) ? neg(result) : result;
    }

    public static long tanh(long x) {
        if (isNaN(x)) {
            return canonical(x);
        }
        long result = ONE_BITS;
        if (isFinite(x)) {
            BigInteger a = fixed(x).abs();
            if (a.compareTo(TINY) < 0) {
                return canonical(x);
            }
            if (a.compareTo(LARGE) <= 0) {
                BigInteger exp = expReduced(a.shiftLeft(1));
                result = rounded(ratio(exp.subtract(UNIT), exp.add(UNIT)));
            }
        }
        return negative(x) ? neg(result) : result;
    }

    public static long asinh(long x) {
        if (!isFinite(x)) {
            return canonical(x);
        }
        BigInteger a = fixed(x).abs();
        if (a.compareTo(TINY) < 0) {
            return canonical(x);
        }
        long result = rounded(log(a.add(a.multiply(a).add(SQUARE).sqrt()), -SCALE));
        return negative(x) ? neg(result) : result;
    }

    public static long acosh(long x) {
        if (isNaN(x)) {
            return canonical(x);
        }
        if (isInfinite(x)) {
            return negative(x) ? NaN_BITS : POS_INFINITY_BITS;
        }
        int cmp = compare(x, ONE_BITS);
        if (cmp <= 0) {
            return cmp == 0 ? ZERO_BITS : NaN_BITS;
        }
        BigInteger a = fixed(x);
        return rounded(log(a.add(a.multiply(a).subtract(SQUARE).sqrt()), -SCALE));
    }

    public static long atanh(long x) {
        if (isNaN(x)) {
            return canonical(x);
        }
        int cmp = compare(abs(x), ONE_BITS);
        if (cmp > 0) {
            return NaN_BITS;
        }
        long result = POS_INFINITY_BITS;
        if (cmp < 0) {
            BigInteger a = fixed(x).abs();
            if (a.compareTo(TINY) < 0) {
                return canonical(x);
            }
            BigInteger ln = log(UNIT.add(a), 0).subtract(log(UNIT.subtract(a), 0));
            result = rounded(ln.shiftRight(1));
        }
        return negative(x) ? neg(result) : result;
    }

    public static long dec128High(long bits) {
        long sign = bits & Long.MIN_VALUE;
        if (!isFinite(bits)) {
            return sign | (isNaN(bits) ? Decimal128.NaN_HIGH : Decimal128.POS_INFINITY_HIGH);
        }
        int biased = exponent(bits) + Decimal128.BIAS;
        return sign | ((long) (biased >>> 12) << 61) | ((long) (biased & 0xFFF) << 46);
    }

    public static long dec128Low(long bits) {
        if (!isFinite(bits)) {
            return isNaN(bits) ? canonical(bits) & TRAILING_MASK : 0;
        }
        int g = combination(bits);
        int leading = g < 24 ? g & 7 : 8 + (g & 1);
        return ((long) leading << 50) | (canonical(bits) & TRAILING_MASK);
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The bits of the decimal value.
     */
    private final long m_nBits;

    /**
     * A cached BigDecimal value.
     */
    private transient BigDecimal m_dec;
}
