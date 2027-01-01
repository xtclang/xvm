package org.xvm.asm.constants;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.compiler.Token;

import org.xvm.type.DecimalN;

import org.xvm.util.Hash;

import static org.xvm.util.Handy.byteArrayToHexString;

/**
 * Represent a variable-length floating point constant.
 */
public class FPNConstant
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
    public FPNConstant(ConstantPool pool, Format format, DataInput in)
            throws IOException {
        this(pool, format, readVarBytes(in));
    }

    /**
     * Construct a constant whose value is an n-bit binary or decimal floating point.
     *
     * @param pool   the ConstantPool that will contain this Constant
     * @param abVal  the floating point value, provided as an array of 16 bytes
     */
    public FPNConstant(ConstantPool pool, Format format, byte[] abVal) {
        super(pool);

        if (format == null) {
            throw new IllegalStateException("format required");
        }

        int cbMin = switch (format) {
            case DecN -> 4;
            case FloatN -> 2;
            default -> throw new IllegalStateException("unsupported format: " + format);
        };

        if (abVal == null) {
            throw new IllegalArgumentException("value required");
        }
        int cbVal = abVal.length;
        if (cbVal < cbMin || cbVal > 16384 || Integer.bitCount(cbVal) != 1) {
            throw new ArithmeticException("value length (" + cbVal
                    + ") must be a power-of-two between " + cbMin + " and 16384");
        }

        m_fmt   = format;
        m_abVal = abVal;
    }

    /**
     * Helper to read in the bytes of the variable length floating point value.
     *
     * @param in  the DataInput to read from
     *
     * @return the bytes of the floating point value, as a byte array
     *
     * @throws IOException  if an error occurs while reading
     */
    private static byte[] readVarBytes(DataInput in)
            throws IOException {
        int cb = 1 << in.readUnsignedByte();
        byte[] ab = new byte[cb];
        in.readFully(ab);
        return ab;
    }

    // ----- ValueConstant methods -----------------------------------------------------------------

    /**
     * {@inheritDoc}
     * @return  the constant's value as a byte array, which must be treated as an immutable
     */
    @Override
    public byte[] getValue() {
        return m_abVal;
    }

    // ----- Constant methods ----------------------------------------------------------------------

    @Override
    public Format getFormat() {
        return m_fmt;
    }

    @Override
    protected int compareDetails(Constant that) {
        if (!(that instanceof FPNConstant)) {
            return -1;
        }
        // note: this is a simple byte-wise comparison; it does not actually determine the floating
        // point values represented by the bytes

        byte[] abThis = this.m_abVal;
        byte[] abThat = ((FPNConstant) that).m_abVal;

        int cbThis = abThis.length;
        int cbThat = abThat.length;
        if (cbThis != cbThat) {
            return cbThis - cbThat;
        }

        for (int of = 0; of < cbThis; ++of) {
            if (abThis[of] != abThat[of]) {
                return (abThis[of] & 0xFF) - (abThat[of] & 0xFF);
            }
        }

        return 0;
    }

    @Override
    public Constant apply(Token.Id op, Constant that) {
        if (m_fmt != Format.DecN) {
            return super.apply(op, that);
        }
        DecimalN a = new DecimalN(m_abVal);
        if (that == null) {
            return switch (op) {
                case ADD -> this;
                case SUB -> getConstantPool().ensureDecNConstant(a.neg().toByteArray());
                default  -> super.apply(op, null);
            };
        }
        if (!(that instanceof FPNConstant other) || other.m_fmt != Format.DecN) {
            return super.apply(op, that);
        }
        DecimalN b = new DecimalN(other.m_abVal);
        DecimalN result;
        switch (op) {
        case ADD:
            result = a.add(b);
            break;
        case SUB:
            result = a.subtract(b);
            break;
        case MUL:
            result = a.multiply(b);
            break;
        case DIV:
            result = a.divide(b);
            break;
        case MOD:
            result = a.mod(b);
            break;
        case I_RANGE_I:
            return getConstantPool().ensureRangeConstant(this, other);
        case COMP_EQ, COMP_NEQ, COMP_LT, COMP_LTEQ, COMP_GT, COMP_GTEQ, COMP_ORD:
            return translateOrder(a.compareForObjectOrder(b), op);
        default:
            return super.apply(op, that);
        }
        return getConstantPool().ensureDecNConstant(result.toByteArray());
    }

    @Override
    public String getValueString() {
        if (m_fmt == Format.DecN) {
            return new DecimalN(m_abVal).toString();
        }
        // TODO format a variable length binary floating point value into a string
        return "(unsupported)";
    }

    // ----- XvmStructure methods ------------------------------------------------------------------

    @Override
    protected void assemble(DataOutput out)
            throws IOException {
        out.writeByte(getFormat().ordinal());
        out.writeByte(Integer.numberOfTrailingZeros(Integer.highestOneBit(m_abVal.length)));
        out.write(m_abVal);
    }

    @Override
    public String getDescription() {
        return "bytes=" + byteArrayToHexString(m_abVal);
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int computeHashCode() {
        return Hash.of(m_abVal);
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The format of the constant
     */
    private final Format m_fmt;

    /**
     * The constant value.
     */
    private final byte[] m_abVal;
}
