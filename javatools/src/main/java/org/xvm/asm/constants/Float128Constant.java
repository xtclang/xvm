package org.xvm.asm.constants;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import java.util.HexFormat;

import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;

import org.xvm.compiler.Token;

import org.xvm.type.Float128;

import org.xvm.util.Hash;
import org.xvm.util.PackedInteger;

import static org.xvm.util.PackedInteger.ONE;
import static org.xvm.util.PackedInteger.ZERO;

/**
 * Represent a 128-bit binary floating point constant.
 */
public class Float128Constant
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
    public Float128Constant(ConstantPool pool, Format format, DataInput in)
            throws IOException {
        this(pool, in.readLong(), in.readLong());
    }

    /**
     * Construct a constant from the raw bits of a 128-bit binary floating-point value.
     *
     * @param pool     the ConstantPool that will contain this Constant
     * @param nHiBits  the high 64 bits
     * @param nLoBits  the low 64 bits
     */
    public Float128Constant(ConstantPool pool, long nHiBits, long nLoBits) {
        super(pool);
        m_nHiBits = nHiBits;
        m_nLoBits = nLoBits;
    }

    // ----- type-specific methods -----------------------------------------------------------------

    /**
     * Add another Float128Constant to the value of this Float128Constant.
     *
     * @param that  a Float128Constant
     *
     * @return the sum, as a Float128Constant
     */
    public Float128Constant add(Float128Constant that) {
        return arithmetic(Token.Id.ADD, that);
    }

    private int exponent() {
        return (int) (getHighBits() >>> 48) & 0x7FFF;
    }

    private int scale() {
        return Math.max(exponent(), 1) - 16383 - 112;
    }

    private boolean isNaN() {
        return exponent() == 0x7FFF && ((getHighBits() & FRACTION) | getLowBits()) != 0;
    }

    private PackedInteger significand() {
        long high = (getHighBits() & FRACTION) | (exponent() == 0 ? 0 : 1L << 48);
        return PackedInteger.valueOf(high).shl(64)
                .or(PackedInteger.valueOf(getLowBits()).and(PackedInteger.UINT64_MAX));
    }

    private Float128Constant withHigh(long high) {
        return getConstantPool().ensureFloat128Constant(high, m_nLoBits);
    }

    private Float128Constant result(boolean negative, PackedInteger n, PackedInteger d, int scale) {
        PackedInteger bits = FloatingPointLiteral.magnitude(n, d, scale, 15, 112);
        return fromBits(getConstantPool(), negative ? bits.or(ONE.shl(127)) : bits);
    }

    private Float128Constant arithmetic(Token.Id op, Float128Constant that) {
        if (isNaN()) {
            return withHigh(getHighBits() | Float128.NaN_HIGH);
        }
        if (that.isNaN()) {
            return that.withHigh(that.getHighBits() | Float128.NaN_HIGH);
        }

        boolean negX = getHighBits() < 0;
        boolean negY = (that.getHighBits() < 0) ^ (op == Token.Id.SUB);
        boolean infX = exponent() == 0x7FFF;
        boolean infY = that.exponent() == 0x7FFF;
        PackedInteger x = significand();
        PackedInteger y = that.significand();
        int sx = scale();
        int sy = that.scale();
        switch (op) {
        case ADD:
        case SUB:
            if (infX || infY) {
                if (infX && infY && negX != negY) {
                    return invalid();
                }
                return infX ? this : infinity(negY);
            }
            int common = Math.min(sx, sy);
            x = x.shl(sx - common);
            y = y.shl(sy - common);
            PackedInteger sum = (negX ? x.negate() : x).add(negY ? y.negate() : y);
            return result(sum.isNegative() || negX && negY, sum.isNegative() ? sum.negate() : sum,
                    ONE, common);

        case MUL:
            if (infX || infY) {
                return x.equals(ZERO) || y.equals(ZERO) ? invalid() : infinity(negX != negY);
            }
            return result(negX != negY, x.mul(y), ONE, sx + sy);

        case DIV:
            if (infX || y.equals(ZERO)) {
                return infY || x.equals(ZERO) ? invalid() : infinity(negX != negY);
            }
            return result(negX != negY, infY ? ZERO : x, y, sx - sy);

        case MOD:
            if (infX || infY || y.equals(ZERO)) {
                return invalid();
            }
            int scale = Math.min(sx, sy);
            x = x.shl(sx - scale);
            y = y.shl(sy - scale);
            PackedInteger r = x.mod(y);
            if (negX != negY && !r.equals(ZERO)) {
                r = y.sub(r);
            }
            PackedInteger bits = FloatingPointLiteral.magnitude(r, ONE, scale, 15, 112);
            if (bits.equals(FloatingPointLiteral.magnitude(y, ONE, scale, 15, 112))) {
                bits = bits.previous();
            }
            return fromBits(getConstantPool(), negY ? bits.or(ONE.shl(127)) : bits);

        default:
            throw new IllegalArgumentException(op.TEXT);
        }
    }

    private Float128Constant infinity(boolean negative) {
        PackedInteger field = PackedInteger.valueOf(negative ? 0xFFFF : 0x7FFF);
        return fromBits(getConstantPool(), field.shl(112));
    }

    private Float128Constant invalid() {
        return fromBits(getConstantPool(), PackedInteger.INT128_MAX);
    }

    static Float128Constant fromBits(ConstantPool pool, PackedInteger bits) {
        return pool.ensureFloat128Constant(bits.shr(64).getLong(),
                bits.and(PackedInteger.UINT64_MAX).getLong());
    }

    public long getLowBits() {
        return m_nLoBits;
    }

    public long getHighBits() {
        return m_nHiBits;
    }

    // ----- ValueConstant methods -----------------------------------------------------------------

    /**
     * {@inheritDoc}
     * @return the raw bits in a new two-element array, high word first
     */
    @Override
    public long[] getValue() {
        return new long[] {m_nHiBits, m_nLoBits};
    }

    // ----- Constant methods ----------------------------------------------------------------------

    @Override
    public Constant apply(Token.Id op, Constant that) {
        if (that == null) {
            return switch (op) {
                case ADD -> this;
                case SUB -> withHigh(getHighBits() ^ Long.MIN_VALUE);
                default  -> super.apply(op, null);
            };
        }
        if (that instanceof Float128Constant other) {
            return switch (op) {
                case ADD, SUB, MUL, DIV, MOD -> arithmetic(op, other);
                case I_RANGE_I -> getConstantPool().ensureRangeConstant(this, other);
                case COMP_EQ, COMP_NEQ, COMP_LT, COMP_LTEQ, COMP_GT, COMP_GTEQ, COMP_ORD ->
                    translateOrder(compareDetails(other), op);
                default -> super.apply(op, that);
            };
        }
        return super.apply(op, that);
    }

    @Override
    public Format getFormat() {
        return Format.Float128;
    }

    @Override
    protected int compareDetails(Constant that) {
        if (!(that instanceof Float128Constant other)) {
            return -1;
        }

        // use the same total order as the JIT, including signed zeros and NaN payloads
        if (isNaN() != other.isNaN()) {
            return isNaN() ? 1 : -1;
        }
        long x = getHighBits();
        long y = other.getHighBits();
        if ((x ^ y) < 0) {
            return x < 0 ? -1 : 1;
        }
        int cmp = x == y ? Long.compareUnsigned(getLowBits(), other.getLowBits())
                         : Long.compare(x, y);
        return x < 0 ? -cmp : cmp;
    }

    @Override
    public String getValueString() {
        String sign = getHighBits() < 0 ? "-" : "";
        int exp = exponent();
        if (exp == 0x7FFF) {
            return sign + (isNaN() ? "NaN" : "Infinity");
        }
        if (exp == 0 && ((getHighBits() & FRACTION) | getLowBits()) == 0) {
            return sign + "0.0";
        }

        HexFormat hex = HexFormat.of();
        String fraction = hex.toHexDigits(m_nHiBits, 12) + hex.toHexDigits(m_nLoBits);
        int end = fraction.length();
        while (end > 1 && fraction.charAt(end - 1) == '0') {
            --end;
        }
        return sign + (exp == 0 ? "0x0." : "0x1.") + fraction.substring(0, end)
                + "p" + (Math.max(1, exp) - 16383);
    }

    // ----- XvmStructure methods ------------------------------------------------------------------

    @Override
    protected void assemble(DataOutput out)
            throws IOException {
        out.writeByte(getFormat().ordinal());
        out.writeLong(m_nHiBits);
        out.writeLong(m_nLoBits);
    }

    @Override
    public String getDescription() {
        HexFormat hex = HexFormat.of();
        return "bytes=0x" + hex.toHexDigits(m_nHiBits) + hex.toHexDigits(m_nLoBits);
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int computeHashCode() {
        return Hash.of(m_nLoBits, Hash.of(m_nHiBits));
    }

    private static final long FRACTION = 0x0000_FFFF_FFFF_FFFFL;

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The high word of the constant value.
     */
    private final long m_nHiBits;
    /**
     * The low word of the constant value.
     */
    private final long m_nLoBits;
}
