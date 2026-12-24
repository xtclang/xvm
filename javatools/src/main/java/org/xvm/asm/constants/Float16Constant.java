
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
        extends FloatConstant {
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
        super(pool);
        m_flVal = Float.float16ToFloat(in.readShort());
    }

    /**
     * Construct a constant whose value is a 16-bit binary floating point.
     *
     * @param pool   the ConstantPool that will contain this Constant
     * @param flVal  the floating point value
     */
    public Float16Constant(ConstantPool pool, float flVal) {
        super(pool);

        float flVal16 = Float.float16ToFloat(Float.floatToFloat16(flVal));

        if (Float.isFinite(flVal) && !Float.isFinite(flVal16)) {
            throw new ArithmeticException("value out of range: " + flVal);
        }
        m_flVal = flVal16;
    }

    // ----- type-specific methods -----------------------------------------------------------------

    /**
     * Add another FloatConstant to the value of this FloatConstant.
     *
     * @param that  a Float16Constant
     *
     * @return the sum, as a Float16Constant
     */
    public Float16Constant add(Float16Constant that) {
        return getConstantPool().ensureFloat16Constant(this.m_flVal + that.m_flVal);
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
        return Format.Float16;
    }

    @Override
    protected Object getLocator() {
        return getValue();
    }

    @Override
    protected int compareDetails(Constant that) {
        if (!(that instanceof Float16Constant)) {
            return -1;
        }
        return Float.compare(this.m_flVal, ((Float16Constant) that).m_flVal);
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
        out.writeShort(Float.floatToFloat16(m_flVal));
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

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The constant value, stored as a 32-bit float.
     */
    private final float m_flVal;
}
