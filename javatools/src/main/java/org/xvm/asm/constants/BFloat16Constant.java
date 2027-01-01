
package org.xvm.asm.constants;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.util.Hash;

/**
 * Represent a 16-bit "brain" binary floating point constant.
 */
public class BFloat16Constant
        extends ValueConstant {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Constructor used for deserialization.
     *
     * @param pool    the ConstantPool that will contain this Constant
     * @param format  the format of the Constant in the stream
     * @param in      the DataInput stream to read the Constant value from
     *
     * @throws IOException  if an issue occurs reading the Constant value
     */
    public BFloat16Constant(ConstantPool pool, Format format, DataInput in)
            throws IOException {
        this(pool, in.readShort());
    }

    /**
     * Construct a constant whose value is a 16-bit binary floating point.
     *
     * @param pool   the ConstantPool that will contain this Constant
     * @param nBits  the raw BFloat16 bits
     */
    public BFloat16Constant(ConstantPool pool, short nBits) {
        super(pool);
        m_nBits = nBits;
    }

    // ----- type-specific methods -----------------------------------------------------------------

    /**
     * @return the raw BFloat16 bits
     */
    public short getBits() {
        return m_nBits;
    }

    /**
     * Add another BFloatConstant to the value of this BFloatConstant.
     *
     * @param that  a BFloat16Constant
     *
     * @return the sum, as a BFloat16Constant
     */
    public BFloat16Constant add(BFloat16Constant that) {
        return getConstantPool().ensureBFloat16Constant(
                toFloat(this.m_nBits) + toFloat(that.m_nBits));
    }

    // ----- ValueConstant methods -----------------------------------------------------------------

    /**
     * {@inheritDoc}
     * @return  the constant's value as a Java Float
     */
    @Override
    public Float getValue() {
        return toFloat(m_nBits);
    }

    // ----- Constant methods ----------------------------------------------------------------------

    @Override
    public Format getFormat() {
        return Format.BFloat16;
    }

    @Override
    protected Object getLocator() {
        return m_nBits;
    }

    @Override
    protected int compareDetails(Constant that) {
        if (that instanceof BFloat16Constant thatFP) {
            int result = Float.compare(toFloat(m_nBits), toFloat(thatFP.m_nBits));
            // retain the sign and payload of distinct NaN encodings
            return result == 0 ? Short.compareUnsigned(m_nBits, thatFP.m_nBits) : result;
        }
        return -1;
    }

    @Override
    public String getValueString() {
        return Float.toString(toFloat(m_nBits));
    }

    // ----- XvmStructure methods ------------------------------------------------------------------

    @Override
    protected void assemble(DataOutput out)
            throws IOException {
        out.writeByte(getFormat().ordinal());
        out.writeShort(m_nBits);
    }

    @Override
    public String getDescription() {
        return "value=" + getValueString();
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int computeHashCode() {
        return Hash.of(m_nBits);
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * Convert a 16-bit "brain float" value to a "full precision" 32-bit float.
     *
     * @param bf16  the 16-bit "brain float" floating point value stored in the least significant 16
     *              bits of a Java int (i.e. the caller can pass either a short or an int)
     *
     * @return a 32-bit Java float
     */
    public static float toFloat(int bf16) {
        return Float.intBitsToFloat(bf16 << 16);
    }

    /**
     * Convert a "full precision" 32-bit Java float to a 16-bit "brain float" floating point value
     * stored in the least significant 16 bits of a Java int.
     *
     * @param fp32  a 32-bit float
     *
     * @return a 16-bit "brain float" floating point value stored in the least significant 16 bits
     *         of a Java int
     */
    public static int toBf16(float fp32) {
        // note: floatToRawIntBits() rather than floatToIntBits(), because the latter collapses
        // every NaN onto the canonical positive 0x7FC00000 and would thus lose the sign
        final int nBits = Float.floatToRawIntBits(fp32);
        if ((nBits & 0xFFFF) == 0) {
            return nBits >>> 16;
        }

        if (Float.isNaN(fp32)) {
            // truncating a NaN could leave an all-1s exponent with an empty significand, which is
            // an infinity; set the leading fraction bit so that it stays a NaN
            return nBits >>> 16 | 0x0040;
        }

        // a BFloat16 is the top half of a float, so encoding is a truncation, and rounding it to
        // nearest with ties to even is a matter of adding half an LSB plus the LSB itself before
        // truncating. Overflow carries into the exponent and on into an infinity, as it should.
        //
        // NOTE: this used to multiply the value by 1.001957f, described as a "magic number [that]
        // rounds the result instead of truncating it". Scaling is not rounding: it happens to
        // leave exactly representable values alone, so round trips looked clean, but it moved
        // 12.5% of the values that actually need rounding to the wrong neighbor.
        int nLsb = nBits >>> 16 & 0x1;
        return nBits + 0x7FFF + nLsb >>> 16;
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The raw BFloat16 bits.
     */
    private final short m_nBits;
}
