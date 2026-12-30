
package org.xvm.asm.constants;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;

import org.xvm.util.Hash;

/**
 * Represent a 16-bit binary floating point constant.
 */
public class Float16Constant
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
    public Float16Constant(ConstantPool pool, Format format, DataInput in)
            throws IOException {
        this(pool, in.readShort());
    }

    /**
     * Construct a constant whose value is a 16-bit binary floating point.
     *
     * @param pool   the ConstantPool that will contain this Constant
     * @param nBits  the raw Float16 bits
     */
    public Float16Constant(ConstantPool pool, short nBits) {
        super(pool);
        m_nBits = nBits;
    }

    // ----- type-specific methods -----------------------------------------------------------------

    /**
     * @return the raw Float16 bits
     */
    public short getBits() {
        return m_nBits;
    }

    /**
     * Add another Float16Constant to the value of this Float16Constant.
     *
     * @param that  a Float16Constant
     *
     * @return the sum, as a Float16Constant
     */
    public Float16Constant add(Float16Constant that) {
        return getConstantPool().ensureFloat16Constant(
                Float.float16ToFloat(this.m_nBits) + Float.float16ToFloat(that.m_nBits));
    }

    // ----- ValueConstant methods -----------------------------------------------------------------

    /**
     * {@inheritDoc}
     * @return  the constant's value as a Java Float
     */
    @Override
    public Float getValue() {
        return Float.float16ToFloat(m_nBits);
    }

    // ----- Constant methods ----------------------------------------------------------------------

    @Override
    public Format getFormat() {
        return Format.Float16;
    }

    @Override
    protected Object getLocator() {
        return m_nBits;
    }

    @Override
    protected int compareDetails(Constant that) {
        if (that instanceof Float16Constant thatFP) {
            int result = Float.compare(Float.float16ToFloat(m_nBits),
                                       Float.float16ToFloat(thatFP.m_nBits));
            // retain the sign and payload of distinct NaN encodings
            return result == 0 ? Short.compareUnsigned(m_nBits, thatFP.m_nBits) : result;
        }
        return -1;
    }

    @Override
    public String getValueString() {
        return Float.toString(Float.float16ToFloat(m_nBits));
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

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The raw Float16 bits.
     */
    private final short m_nBits;
}
