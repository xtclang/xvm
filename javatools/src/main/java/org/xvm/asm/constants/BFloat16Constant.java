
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
        super(pool);
        m_flVal = toFloat(in.readUnsignedShort());
    }

    /**
     * Construct a constant whose value is a 16-bit binary floating point.
     *
     * @param pool   the ConstantPool that will contain this Constant
     * @param flVal  the floating point value
     */
    public BFloat16Constant(ConstantPool pool, float flVal) {
        super(pool);
        float flVal16 = toFloat(toBf16(flVal));
        if (Float.isFinite(flVal) && !Float.isFinite(flVal16)) {
            throw new ArithmeticException("value out of range: " + flVal);
        }
        m_flVal = flVal16;
    }

    // ----- type-specific methods -----------------------------------------------------------------

    /**
     * Add another BFloatConstant to the value of this BFloatConstant.
     *
     * @param that  a BFloat16Constant
     *
     * @return the sum, as a BFloat16Constant
     */
    public BFloat16Constant add(BFloat16Constant that) {
        return getConstantPool().ensureBFloat16Constant(this.m_flVal + that.m_flVal);
    }

    // ----- ValueConstant methods -----------------------------------------------------------------

    /**
     * {@inheritDoc}
     * @return  the constant's value as a Java Float
     */
    @Override
    public Float getValue() {
        return Float.valueOf(m_flVal);
    }

    // ----- Constant methods ----------------------------------------------------------------------

    @Override
    public Format getFormat() {
        return Format.BFloat16;
    }

    @Override
    protected Object getLocator() {
        return getValue();
    }

    @Override
    protected int compareDetails(Constant that) {
        if (!(that instanceof BFloat16Constant)) {
            return -1;
        }
        return Float.compare(this.m_flVal, ((BFloat16Constant) that).m_flVal);
    }

    @Override
    public String getValueString() {
        return Float.toString(m_flVal);
    }

    // ----- XvmStructure methods ------------------------------------------------------------------

    @Override
    protected void assemble(DataOutput out)
            throws IOException {
        out.writeByte(getFormat().ordinal());
        out.writeShort(toBf16(m_flVal));
    }

    @Override
    public String getDescription() {
        return "value=" + getValueString();
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int computeHashCode() {
        return Hash.of(m_flVal);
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
            // an infinity; keep the quiet bit so that it stays a NaN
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
     * The constant value, stored as a 32-bit float.
     */
    private final float m_flVal;
}
