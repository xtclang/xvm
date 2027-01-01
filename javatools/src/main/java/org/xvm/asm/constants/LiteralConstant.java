package org.xvm.asm.constants;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import java.math.BigInteger;

import java.util.function.Consumer;

import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;

import org.xvm.compiler.Token;

import org.xvm.type.Decimal;
import org.xvm.type.Decimal128;
import org.xvm.type.DecimalN;

import org.xvm.util.Hash;
import org.xvm.util.PackedInteger;

import static org.xvm.util.Handy.hexitValue;
import static org.xvm.util.Handy.readMagnitude;
import static org.xvm.util.Handy.toByteArray;
import static org.xvm.util.Handy.writeMagnitude;

/**
 * Represent a constant that stores its value as a StringConstant.
 *
 * <p>This class implements the following constant formats:
 * <ul>
 * <li>IntLiteral</li>
 * <li>FPLiteral</li>
 * <li>Date</li>
 * <li>TimeOfDay</li>
 * <li>Time</li>
 * <li>Duration</li>
 * <li>TimeInterval</li>
 * <li>Version (but via the {@link VersionConstant} sub-class)</li>
 * </ul>
 */
public class LiteralConstant
        extends ValueConstant {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a constant whose value is a literal.
     *
     * @param pool    the ConstantPool that will contain this Constant
     * @param format  the Constant Format
     * @param sVal    the literal value
     * @param oVal    (optional) the format-specific value
     */
    public LiteralConstant(ConstantPool pool, Format format, String sVal, Object oVal) {
        this(pool, format);

        if (sVal == null) {
            throw new IllegalStateException("literal value required");
        }

        // validate literal value
        switch (format) {
        case IntLiteral:
            // TODO
            break;

        case FPLiteral:
            // TODO
            break;

        case Date:
            // TODO
            break;

        case TimeOfDay:
            // TODO
            break;

        case Time:
            // TODO
            break;

        case TimeZone:
            // TODO
            break;

        case Duration:
            // TODO
            break;

        case Version:
            if (!(this instanceof VersionConstant)) {
                throw new IllegalStateException("version requires VersionConstant subclass");
            }
            break;

        case Path:
            // TODO
            break;

        default:
            throw new IllegalStateException("unsupported format: " + format);
        }

        m_constStr = pool.ensureStringConstant(sVal);
        if (oVal instanceof PackedInteger || oVal instanceof DecimalN) {
            m_oVal = oVal;
        }
    }

    /**
     * Internal constructor.
     *
     * @param pool    constant pool
     * @param format  format of this constant
     */
    private LiteralConstant(ConstantPool pool, Format format) {
        super(pool);

        if (format == null) {
            throw new IllegalStateException("format required");
        }

        switch (format) {
        case IntLiteral:
        case FPLiteral:
        case Date:
        case TimeOfDay:
        case Time:
        case TimeZone:
        case Duration:
        case Version:
        case Path:
            break;

        default:
            throw new IllegalStateException("unsupported format: " + format);
        }

        m_fmt = format;
    }

    /**
     * Constructor used for deserialization.
     *
     * @param pool    the ConstantPool that will contain this Constant
     * @param format  the format of the Constant in the stream
     * @param in      the DataInput stream to read the Constant value from
     *
     * @throws IOException  if an issue occurs reading the Constant value
     */
    public LiteralConstant(ConstantPool pool, Format format, DataInput in)
            throws IOException {
        this(pool, format);

        m_iStr = readMagnitude(in);
    }

    @Override
    protected void resolveConstants() {
        m_constStr = getConstantPool().getConstant(m_iStr, StringConstant.class);
    }

    // ----- type-specific functionality -----------------------------------------------------------

    @Override
    public TypeConstant getType() {
        ConstantPool pool = getConstantPool();
        return switch (m_fmt) {
            case IntLiteral -> pool.typeIntLiteral();
            case FPLiteral  -> pool.typeFPLiteral();
            case Date       -> pool.typeDate();
            case TimeOfDay  -> pool.typeTimeOfDay();
            case Time       -> pool.typeTime();
            case TimeZone   -> pool.typeTimeZone();
            case Duration   -> pool.typeDuration();
            case Version    -> pool.typeVersion();
            case Path       -> pool.typePath();
            default         -> super.getType();
        };
    }

    /**
     * {@inheritDoc}
     * @return  the constant's value as a String
     */
    @Override
    public String getValue() {
        return m_constStr.getValue();
    }

    /**
     * @return the underlying string constant
     */
    public StringConstant getStringConstant() {
        return m_constStr;
    }

     /**
     * Obtain the radix of the numeric literal.
     *
     * <p>This must not be called if the constant is not an IntLiteral or FPLiteral.
     *
     * @return the radix of an IntLiteral
     */
    public int getRadix() {
        assert getFormat() == Format.IntLiteral || getFormat() == Format.FPLiteral;

        // if the first character is '0', it is potentially part of a prefix denoting a radix
        // (note that the literal may begin with a minus sign)
        String s  = getValue();
        int    of = s.startsWith("-") || s.startsWith("+") ? 1 : 0;
        if (s.length() > of + 2 && s.charAt(of) == '0') {
            switch (s.charAt(of + 1)) {
            case 'B':
            case 'b':
                return 2;
            case 'o':
                return 8;
            case 'X':
            case 'x':
                return 16;
            }
        }

        return 10;
    }

    /**
     * Obtain the value of the integer literal.
     *
     * <p>This must not be called if the constant is not an IntLiteral.
     *
     * @return the PackedInteger value of an IntLiteral
     */
    public PackedInteger getPackedInteger() {
        assert getFormat() == Format.IntLiteral;

        PackedInteger pint = m_oVal instanceof PackedInteger ? (PackedInteger) m_oVal : null;
        if (pint == null) {
            String s   = getValue();
            char   ch  = s.charAt(0);
            int    of  = 1;
            int    cch = s.length();

            // the first character could be a sign (+ or -)
            boolean fNeg = false;
            if (ch == '+' || ch == '-') {
                fNeg = (ch == '-');
                ch   = s.charAt(of++);
            }

            // if the next character is '0', it is potentially part of a prefix denoting a radix
            int radix = 10;
            if (ch == '0' && of < cch) {
                switch (s.charAt(of++)) {
                case 'B':
                case 'b':
                    radix = 2;
                    break;
                case 'o':
                    radix = 8;
                    break;
                case 'X':
                case 'x':
                    radix = 16;
                    break;
                default:
                    --of;           // oops, bad guess
                    break;
                }
            }

            long       lValue = 0;
            BigInteger bigint = null;   // just in case
            EatDigits: while (true) {
                switch (ch) {
                    case 'A': case 'B': case 'C': case 'D': case 'E': case 'F':     // base 16
                    case 'a': case 'b': case 'c': case 'd': case 'e': case 'f':
                        if (radix < 16) {
                            break EatDigits;
                        }
                        // fall through
                    case '9': case '8':                                             // base 10
                    case '7': case '6': case '5': case '4': case '3': case '2':     // base 8
                    case '1': case '0':                                             // base 2
                        if (bigint == null) {
                            lValue = lValue * radix + hexitValue(ch);
                            if (lValue > 0x00FFFFFFFFFFFFFFL) {
                                bigint = BigInteger.valueOf(lValue);
                            }
                        } else {
                            bigint = bigint.multiply(BigInteger.valueOf(radix)).add(BigInteger.valueOf(hexitValue(ch)));
                        }
                        break;

                    case '_':
                        break;

                    default:
                        // anything else (including '.') means go to the next step
                        break EatDigits;
                }

                if (of < cch) {
                    ch = s.charAt(of++);
                } else {
                    ch = 0; // EOF
                    break EatDigits;
                }
            }
            pint = bigint == null
                    ? new PackedInteger(fNeg ? -lValue : lValue)
                    : new PackedInteger(fNeg ? bigint.negate() : bigint);

            PossibleSuffix: if (radix == 10) {
                // allow KI/KB, MI/MB, GI/GB TI/TB, PI/PB, EI/EB, ZI/ZB, YI/YB
                int iMul;
                switch (ch) {
                case 'K': case 'k':
                    iMul = 0;
                    break;

                case 'M': case 'm':
                    iMul = 1;
                    break;

                case 'G': case 'g':
                    iMul = 2;
                    break;

                case 'T': case 't':
                    iMul = 3;
                    break;

                case 'P': case 'p':
                    iMul = 4;
                    break;

                case 'E': case 'e':
                    iMul = 5;
                    break;

                case 'Z': case 'z':
                    iMul = 6;
                    break;

                case 'Y': case 'y':
                    iMul = 7;
                    break;

                default:
                    break PossibleSuffix;
                }

                PackedInteger[] factors = PackedInteger.xB_FACTORS;
                if (of < cch && (s.charAt(of) == 'I' || s.charAt(of) == 'i')) {
                    factors = PackedInteger.xI_FACTORS;
                }

                pint = pint.mul(factors[iMul]);
            }

            m_oVal = pint;
        }

        return pint;
    }

    /**
     * Obtain the numeric value for literal arithmetic without rounding to a fixed precision.
     */
    private DecimalN getDecimalN() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;

        if (m_oVal instanceof DecimalN dec) {
            return dec;
        }

        if (m_fmt == Format.IntLiteral || m_oVal instanceof PackedInteger) {
            PackedInteger n = m_fmt == Format.IntLiteral
                    ? getPackedInteger() : (PackedInteger) m_oVal;
            if (n.isBig()) {
                return DecimalN.fromInteger(n.getBigInteger(), 0);
            }
            long value = n.getLong();
            boolean negative = value < 0 || value == 0 && getValue().startsWith("-");
            return DecimalN.fromMagnitude(negative, new long[] {Math.abs(value)}, 0);
        }

        DecimalN dec = DecimalN.parse(getValue());
        m_oVal = dec;
        return dec;
    }

    /**
     * A binary exponent can require more decimal digits than even DecimalN can represent.
     * Round such literals directly to the destination format.
     */
    private boolean isBinaryLiteral() {
        if (m_fmt != Format.FPLiteral || m_oVal instanceof PackedInteger) {
            return false;
        }
        String text = getValue();
        return getRadix() != 10 || text.indexOf('p') >= 0 || text.indexOf('P') >= 0;
    }

    private long binaryBits(int exponentBits, int fractionBits) {
        if (isBinaryLiteral()) {
            FloatingPointLiteral value = FloatingPointLiteral.parse(getValue());
            return value.binaryBits(exponentBits, fractionBits).getLong();
        }
        return getDecimalN().binaryBits(fractionBits, (1 << (exponentBits - 1)) - 1);
    }

    /**
     * Obtain the Decimal value of the floating point literal.
     *
     * <p>This must not be called if the constant is not an IntLiteral or an FPLiteral.
     *
     * @return the Decimal value of the floating point literal
     */
    public Decimal getDecimal(Format format) {
        if (isBinaryLiteral()) {
            return FloatingPointLiteral.parse(getValue()).toDecimal(format);
        }

        DecimalN value = getDecimalN();
        Decimal result = value.toFixed(switch (format) {
            case Dec32  -> 32;
            case Dec64  -> 64;
            case Dec128 -> 128;
            default     -> throw new IllegalArgumentException(format.name());
        });
        if (result.isInfinite() && value.isFinite()) {
            throw new ArithmeticException("Decimal exponent out of range");
        }
        return result.isZero() ? result.zero(result.isSigned()) : result;
    }

    /**
     * Obtain the radix-2 value of the floating point literal.
     *
     * <p>This must not be called if the constant is not an IntLiteral or an FPLiteral.
     *
     * @return the Java "float" value of the floating point literal
     */
    public float getFloat() {
        return Float.intBitsToFloat((int) binaryBits(8, 23));
    }

    /**
     * Obtain the radix-2 value of the floating point literal.
     *
     * <p>This must not be called if the constant is not an IntLiteral or an FPLiteral.
     *
     * @return the Java "double" value of the floating point literal
     */
    public double getDouble() {
        return Double.longBitsToDouble(binaryBits(11, 52));
    }

    /**
     * Convert the LiteralConstant to an UInt8Constant of type bit, iff the LiteralConstant is an
     * IntLiteral whose value is in the range 0..1.
     *
     * @return a UInt8Constant
     *
     * @throws ArithmeticException  on overflow
     */
    public ByteConstant toBitConstant() {
        if (getFormat() != Format.IntLiteral) {
            throw new IllegalStateException("format=" + getFormat());
        }

        PackedInteger pi = getPackedInteger();
        if (pi.isBig() || pi.getLong() < 0 || pi.getLong() > 1) {
            throw new ArithmeticException("out of range: " + pi);
        }

        return getConstantPool().ensureBitConstant(pi.getInt());
    }

    /**
     * Convert the LiteralConstant to an UInt8Constant of type bit, iff the LiteralConstant is an
     * IntLiteral whose value is in the range 0..1.
     *
     * @return a UInt8Constant
     *
     * @throws ArithmeticException  on overflow
     */
    public ByteConstant toNibbleConstant() {
        if (getFormat() != Format.IntLiteral) {
            throw new IllegalStateException("format=" + getFormat());
        }

        PackedInteger pi = getPackedInteger();
        if (pi.isBig() || pi.getLong() < 0x0 || pi.getLong() > 0xF) {
            throw new ArithmeticException("out of range: " + pi);
        }

        return getConstantPool().ensureNibbleConstant(pi.getInt());
    }

    /**
     * Convert the LiteralConstant to an Int8 or UInt8 ByteConstant, iff the LiteralConstant is an
     * IntLiteral whose value is in the range -128..127 (signed) or 0..255 (unsigned).
     *
     * @param format  Int8 or UInt8
     *
     * @return an Int8 or UInt8 ByteConstant
     *
     * @throws ArithmeticException  on overflow
     */
    public ByteConstant toByteConstant(Format format) {
        if (getFormat() != Format.IntLiteral) {
            throw new IllegalStateException("format=" + getFormat());
        }

        PackedInteger pi = getPackedInteger();
        switch (format) {
        case Int8:
            if (pi.isBig() || pi.getLong() < -128 || pi.getLong() > 127) {
                throw new ArithmeticException("out of range: " + pi);
            }
            break;

        case UInt8:
            if (pi.isBig() || pi.getLong() < 0 || pi.getLong() > 255) {
                throw new ArithmeticException("out of range: " + pi);
            }
            break;

        default:
            throw new IllegalArgumentException("unsupported format: " + format);
        }

        return getConstantPool().ensureByteConstant(format, pi.getInt());
    }

    /**
     * Convert the LiteralConstant to an IntConstant of the specified format.
     *
     * @param format  the format of the IntConstant to use
     *
     * @return an IntConstant
     *
     * @throws ArithmeticException  on overflow
     */
    public IntConstant toIntConstant(Format format) {
        if (getFormat() != Format.IntLiteral) {
            throw new IllegalStateException("format=" + getFormat());
        }

        PackedInteger pi = getPackedInteger();
        if (       pi.compareTo(IntConstant.getMinLimit(format)) < 0
                || pi.compareTo(IntConstant.getMaxLimit(format)) > 0) {
            throw new ArithmeticException("out of range: " + pi);
        }

        return getConstantPool().ensureIntConstant(pi, format);
    }

    /**
     * @return the equivalent Float8e4Constant for this LiteralConstant
     */
    public Float8e4Constant toFloat8e4Constant() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;
        int bits = (int) binaryBits(4, 3);
        return getConstantPool().ensureFloat8e4Constant(Float8e4Constant.toFloat(bits));
    }

    /**
     * @return the equivalent Float8e5Constant for this LiteralConstant
     */
    public Float8e5Constant toFloat8e5Constant() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;
        int bits = (int) binaryBits(5, 2);
        return getConstantPool().ensureFloat8e5Constant(Float8e5Constant.toFloat(bits));
    }

    /**
     * @return the equivalent BFloat16Constant for this LiteralConstant
     */
    public BFloat16Constant toBFloat16Constant() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;
        int bits = (int) binaryBits(8, 7);
        if ((bits & 0x7FFF) == 0x7F80 && getDecimalN().isFinite()) {
            throw new ArithmeticException("BFloat16 out of range");
        }
        return getConstantPool().ensureBFloat16Constant(BFloat16Constant.toFloat(bits));
    }

    /**
     * @return the equivalent Float16Constant for this LiteralConstant
     */
    public Float16Constant toFloat16Constant() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;
        short bits = (short) binaryBits(5, 10);
        if ((bits & 0x7FFF) == 0x7C00 && getDecimalN().isFinite()) {
            throw new ArithmeticException("Float16 out of range");
        }
        return getConstantPool().ensureFloat16Constant(Float.float16ToFloat(bits));
    }

    /**
     * @return the equivalent Float32Constant for this LiteralConstant
     */
    public Float32Constant toFloat32Constant() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;
        return getConstantPool().ensureFloat32Constant(getFloat());
    }

    /**
     * @return the equivalent Float64Constant for this LiteralConstant
     */
    public Float64Constant toFloat64Constant() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;
        return getConstantPool().ensureFloat64Constant(getDouble());
    }

    /**
     * @return the equivalent Float128Constant for this LiteralConstant
     */
    public Float128Constant toFloat128Constant() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;

        if (isBinaryLiteral()) {
            PackedInteger bits = FloatingPointLiteral.parse(getValue()).binaryBits(15, 112);
            return Float128Constant.fromBits(getConstantPool(), bits);
        }

        Decimal128.Result out = new Decimal128.Result();
        long low = getDecimalN().toFloat128(out);
        byte[] bytes = new byte[16];
        toByteArray(out.getHigh(), bytes, 0);
        toByteArray(low, bytes, 8);
        return getConstantPool().ensureFloat128Constant(bytes);
    }

    /**
     * @return the equivalent FPNConstant of type FloatN for this LiteralConstant holding a
     *         FPLiteral value
     */
    public FPNConstant toFloatNConstant() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;

        byte[] ab = null;

        if (m_fmt == Format.IntLiteral) {
            PackedInteger pi = getPackedInteger();
            if (!pi.isBig()) {
                long l = pi.getLong();
                if (l == 0) {
                    ab = new byte[2];
                    if (getValue().startsWith("-")) {
                        ab[0] = (byte) 0x80;
                    }
                }
            }
        }

        // TODO

        if (ab != null) {
            return getConstantPool().ensureFloatNConstant(ab);
        }

        throw new UnsupportedOperationException();
    }

    /**
     * @return the equivalent DecimalConstant of the specified format for this LiteralConstant
     *         holding a FPLiteral value
     */
    public Constant toDecimalConstant(Format format) {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;
        return getConstantPool().ensureDecConstant(getDecimal(format));
    }

    /**
     * @return the equivalent FPNConstant of type FloatN for this LiteralConstant holding a
     *         FPLiteral value
     */
    public FPNConstant toDecNConstant() {
        assert m_fmt == Format.IntLiteral || m_fmt == Format.FPLiteral;

        return getConstantPool().ensureDecNConstant(getDecimalN().toByteArray());
    }

    // ----- Constant methods ----------------------------------------------------------------------

    @Override
    public Format getFormat() {
        return m_fmt;
    }

    @Override
    public boolean containsUnresolved() {
        return !isHashCached() && m_constStr.containsUnresolved();
    }

    @Override
    public Constant apply(Token.Id op, Constant that) {
        ConstantPool pool = getConstantPool();
        switch (that == null
                    ? op.TEXT + this.getFormat().name()
                    : this.getFormat().name() + op.TEXT + that.getFormat().name()) {
        case "-IntLiteral": {
            PackedInteger piThis = this.getPackedInteger();
            return pool.ensureLiteralConstant(Format.IntLiteral, piThis.negate().toString());
        }

        case "IntLiteral+IntLiteral":
        case "IntLiteral-IntLiteral":
        case "IntLiteral*IntLiteral":
        case "IntLiteral/IntLiteral":
        case "IntLiteral%IntLiteral":
        case "IntLiteral&IntLiteral":
        case "IntLiteral|IntLiteral":
        case "IntLiteral^IntLiteral":
        case "IntLiteral<<IntLiteral":
        case "IntLiteral>>IntLiteral":
        case "IntLiteral>>>IntLiteral": {
            PackedInteger piThis = this.getPackedInteger();
            PackedInteger piThat = ((LiteralConstant) that).getPackedInteger();
            PackedInteger piResult;
            switch (op) {
            case ADD:
                piResult = piThis.add(piThat);
                break;
            case SUB:
                piResult = piThis.sub(piThat);
                break;
            case MUL:
                piResult = piThis.mul(piThat);
                break;
            case DIV:
                piResult = piThis.div(piThat);
                break;
            case MOD:
                piResult = piThis.mod(piThat);
                break;
            case BIT_AND:
                piResult = piThis.and(piThat);
                break;
            case BIT_OR:
                piResult = piThis.or(piThat);
                break;
            case BIT_XOR:
                piResult = piThis.xor(piThat);
                break;
            case SHL:
                piResult = piThis.shl(piThat);
                break;
            case SHR:
                piResult = piThis.shr(piThat);
                break;
            case USHR:
                piResult = piThis.ushr(piThat);
                break;
            default:
                throw new IllegalStateException();
            }
            return pool.ensureLiteralConstant(Format.IntLiteral, piResult.toString(this.getRadix()));
        }

        case "IntLiteral==IntLiteral":
        case "IntLiteral!=IntLiteral":
        case "IntLiteral<IntLiteral":
        case "IntLiteral<=IntLiteral":
        case "IntLiteral>IntLiteral":
        case "IntLiteral>=IntLiteral":
        case "IntLiteral<=>IntLiteral": {
            return translateOrder(getPackedInteger().cmp(((LiteralConstant) that).getPackedInteger()), op);
        }

        case "FPLiteral+IntLiteral":
        case "IntLiteral+FPLiteral":
        case "FPLiteral+FPLiteral":
        case "FPLiteral-IntLiteral":
        case "FPLiteral-FPLiteral":
        case "IntLiteral-FPLiteral":
        case "FPLiteral*IntLiteral":
        case "FPLiteral*FPLiteral":
        case "IntLiteral*FPLiteral":
        case "FPLiteral/IntLiteral":
        case "FPLiteral/FPLiteral":
        case "IntLiteral/FPLiteral": {
            DecimalN left   = getDecimalN();
            DecimalN right  = ((LiteralConstant) that).getDecimalN();
            DecimalN result = switch (op) {
                case ADD -> left.add(right);
                case SUB -> left.subtract(right);
                case MUL -> left.multiply(right);
                case DIV -> left.divide(right);
                default  -> throw new IllegalStateException();
            };
            return pool.ensureLiteralConstant(Format.FPLiteral, result.toString(), result);
        }

        case "FPLiteral==FPLiteral":
        case "FPLiteral!=FPLiteral":
        case "FPLiteral<FPLiteral":
        case "FPLiteral<=FPLiteral":
        case "FPLiteral>FPLiteral":
        case "FPLiteral>=FPLiteral":
        case "FPLiteral<=>FPLiteral": {
            DecimalN right = ((LiteralConstant) that).getDecimalN();
            return translateOrder(getDecimalN().compareForObjectOrder(right), op);
        }

        case "IntLiteral+Int":
        case "IntLiteral-Int":
        case "IntLiteral*Int":
        case "IntLiteral/Int":
        case "IntLiteral%Int":
        case "IntLiteral&Int":
        case "IntLiteral|Int":
        case "IntLiteral^Int":
        case "IntLiteral<<Int":
        case "IntLiteral>>Int":
        case "IntLiteral>>>Int":
        case "IntLiteral+UInt":
        case "IntLiteral-UInt":
        case "IntLiteral*UInt":
        case "IntLiteral/UInt":
        case "IntLiteral%UInt":
        case "IntLiteral&UInt":
        case "IntLiteral|UInt":
        case "IntLiteral^UInt": {
            PackedInteger piThis = this.getPackedInteger();
            PackedInteger piThat = ((IntConstant) that).getValue();
            PackedInteger piResult;
            switch (op) {
            case ADD:
                piResult = piThis.add(piThat);
                break;
            case SUB:
                piResult = piThis.sub(piThat);
                break;
            case MUL:
                piResult = piThis.mul(piThat);
                break;
            case DIV:
                piResult = piThis.div(piThat);
                break;
            case MOD:
                piResult = piThis.mod(piThat);
                break;
            case BIT_AND:
                piResult = piThis.and(piThat);
                break;
            case BIT_OR:
                piResult = piThis.or(piThat);
                break;
            case BIT_XOR:
                piResult = piThis.xor(piThat);
                break;
            case SHL:
                piResult = piThis.shl(piThat);
                break;
            case SHR:
                piResult = piThis.shr(piThat);
                break;
            case USHR:
                piResult = piThis.ushr(piThat);
                break;
            default:
                throw new UnsupportedOperationException(op.TEXT);
            }
            return pool.ensureLiteralConstant(Format.IntLiteral, piResult.toString(this.getRadix()));
        }

        case "IntLiteral==Int":
        case "IntLiteral!=Int":
        case "IntLiteral<Int":
        case "IntLiteral<=Int":
        case "IntLiteral>Int":
        case "IntLiteral>=Int":
        case "IntLiteral<=>Int":

        case "IntLiteral==UInt":
        case "IntLiteral!=UInt":
        case "IntLiteral<UInt":
        case "IntLiteral<=UInt":
        case "IntLiteral>UInt":
        case "IntLiteral>=UInt":
        case "IntLiteral<=>UInt":
            return this.toIntConstant(that.getFormat()).apply(op, that);

        case "IntLiteral+Int8":
        case "IntLiteral-Int8":
        case "IntLiteral*Int8":
        case "IntLiteral/Int8":
        case "IntLiteral%Int8":
        case "IntLiteral&Int8":
        case "IntLiteral|Int8":
        case "IntLiteral^Int8":
        case "IntLiteral==Int8":
        case "IntLiteral!=Int8":
        case "IntLiteral<Int8":
        case "IntLiteral<=Int8":
        case "IntLiteral>Int8":
        case "IntLiteral>=Int8":
        case "IntLiteral<=>Int8":

        case "IntLiteral+UInt8":
        case "IntLiteral-UInt8":
        case "IntLiteral*UInt8":
        case "IntLiteral/UInt8":
        case "IntLiteral%UInt8":
        case "IntLiteral&UInt8":
        case "IntLiteral|UInt8":
        case "IntLiteral^UInt8":
        case "IntLiteral==UInt8":
        case "IntLiteral!=UInt8":
        case "IntLiteral<UInt8":
        case "IntLiteral<=UInt8":
        case "IntLiteral>UInt8":
        case "IntLiteral>=UInt8":
        case "IntLiteral<=>UInt8":
            return this.toByteConstant(that.getFormat()).apply(op, that);

        case "IntLiteral+Int16":
        case "IntLiteral-Int16":
        case "IntLiteral*Int16":
        case "IntLiteral/Int16":
        case "IntLiteral%Int16":
        case "IntLiteral&Int16":
        case "IntLiteral|Int16":
        case "IntLiteral^Int16":
        case "IntLiteral==Int16":
        case "IntLiteral!=Int16":
        case "IntLiteral<Int16":
        case "IntLiteral<=Int16":
        case "IntLiteral>Int16":
        case "IntLiteral>=Int16":
        case "IntLiteral<=>Int16":

        case "IntLiteral+Int32":
        case "IntLiteral-Int32":
        case "IntLiteral*Int32":
        case "IntLiteral/Int32":
        case "IntLiteral%Int32":
        case "IntLiteral&Int32":
        case "IntLiteral|Int32":
        case "IntLiteral^Int32":
        case "IntLiteral==Int32":
        case "IntLiteral!=Int32":
        case "IntLiteral<Int32":
        case "IntLiteral<=Int32":
        case "IntLiteral>Int32":
        case "IntLiteral>=Int32":
        case "IntLiteral<=>Int32":

        case "IntLiteral+Int64":
        case "IntLiteral-Int64":
        case "IntLiteral*Int64":
        case "IntLiteral/Int64":
        case "IntLiteral%Int64":
        case "IntLiteral&Int64":
        case "IntLiteral|Int64":
        case "IntLiteral^Int64":
        case "IntLiteral==Int64":
        case "IntLiteral!=Int64":
        case "IntLiteral<Int64":
        case "IntLiteral<=Int64":
        case "IntLiteral>Int64":
        case "IntLiteral>=Int64":
        case "IntLiteral<=>Int64":

        case "IntLiteral+Int128":
        case "IntLiteral-Int128":
        case "IntLiteral*Int128":
        case "IntLiteral/Int128":
        case "IntLiteral%Int128":
        case "IntLiteral&Int128":
        case "IntLiteral|Int128":
        case "IntLiteral^Int128":
        case "IntLiteral==Int128":
        case "IntLiteral!=Int128":
        case "IntLiteral<Int128":
        case "IntLiteral<=Int128":
        case "IntLiteral>Int128":
        case "IntLiteral>=Int128":
        case "IntLiteral<=>Int128":

        case "IntLiteral+IntN":
        case "IntLiteral-IntN":
        case "IntLiteral*IntN":
        case "IntLiteral/IntN":
        case "IntLiteral%IntN":
        case "IntLiteral&IntN":
        case "IntLiteral|IntN":
        case "IntLiteral^IntN":
        case "IntLiteral==IntN":
        case "IntLiteral!=IntN":
        case "IntLiteral<IntN":
        case "IntLiteral<=IntN":
        case "IntLiteral>IntN":
        case "IntLiteral>=IntN":
        case "IntLiteral<=>IntN":

        case "IntLiteral+UInt16":
        case "IntLiteral-UInt16":
        case "IntLiteral*UInt16":
        case "IntLiteral/UInt16":
        case "IntLiteral%UInt16":
        case "IntLiteral&UInt16":
        case "IntLiteral|UInt16":
        case "IntLiteral^UInt16":
        case "IntLiteral==UInt16":
        case "IntLiteral!=UInt16":
        case "IntLiteral<UInt16":
        case "IntLiteral<=UInt16":
        case "IntLiteral>UInt16":
        case "IntLiteral>=UInt16":
        case "IntLiteral<=>UInt16":

        case "IntLiteral+UInt32":
        case "IntLiteral-UInt32":
        case "IntLiteral*UInt32":
        case "IntLiteral/UInt32":
        case "IntLiteral%UInt32":
        case "IntLiteral&UInt32":
        case "IntLiteral|UInt32":
        case "IntLiteral^UInt32":
        case "IntLiteral==UInt32":
        case "IntLiteral!=UInt32":
        case "IntLiteral<UInt32":
        case "IntLiteral<=UInt32":
        case "IntLiteral>UInt32":
        case "IntLiteral>=UInt32":
        case "IntLiteral<=>UInt32":

        case "IntLiteral+UInt64":
        case "IntLiteral-UInt64":
        case "IntLiteral*UInt64":
        case "IntLiteral/UInt64":
        case "IntLiteral%UInt64":
        case "IntLiteral&UInt64":
        case "IntLiteral|UInt64":
        case "IntLiteral^UInt64":
        case "IntLiteral==UInt64":
        case "IntLiteral!=UInt64":
        case "IntLiteral<UInt64":
        case "IntLiteral<=UInt64":
        case "IntLiteral>UInt64":
        case "IntLiteral>=UInt64":
        case "IntLiteral<=>UInt64":

        case "IntLiteral+UInt128":
        case "IntLiteral-UInt128":
        case "IntLiteral*UInt128":
        case "IntLiteral/UInt128":
        case "IntLiteral%UInt128":
        case "IntLiteral&UInt128":
        case "IntLiteral|UInt128":
        case "IntLiteral^UInt128":
        case "IntLiteral==UInt128":
        case "IntLiteral!=UInt128":
        case "IntLiteral<UInt128":
        case "IntLiteral<=UInt128":
        case "IntLiteral>UInt128":
        case "IntLiteral>=UInt128":
        case "IntLiteral<=>UInt128":

        case "IntLiteral+UIntN":
        case "IntLiteral-UIntN":
        case "IntLiteral*UIntN":
        case "IntLiteral/UIntN":
        case "IntLiteral%UIntN":
        case "IntLiteral&UIntN":
        case "IntLiteral|UIntN":
        case "IntLiteral^UIntN":
        case "IntLiteral==UIntN":
        case "IntLiteral!=UIntN":
        case "IntLiteral<UIntN":
        case "IntLiteral<=UIntN":
        case "IntLiteral>UIntN":
        case "IntLiteral>=UIntN":
        case "IntLiteral<=>UIntN":
            return this.toIntConstant(that.getFormat()).apply(op, that);

        case "IntLiteral+Dec":
        case "IntLiteral-Dec":
        case "IntLiteral*Dec":
        case "IntLiteral/Dec":
        case "IntLiteral==Dec":
        case "IntLiteral!=Dec":
        case "IntLiteral<Dec":
        case "IntLiteral<=Dec":
        case "IntLiteral>Dec":
        case "IntLiteral>=Dec":
        case "IntLiteral<=>Dec":
        case "FPLiteral+Dec":
        case "FPLiteral-Dec":
        case "FPLiteral*Dec":
        case "FPLiteral/Dec":
        case "FPLiteral==Dec":
        case "FPLiteral!=Dec":
        case "FPLiteral<Dec":
        case "FPLiteral<=Dec":
        case "FPLiteral>Dec":
        case "FPLiteral>=Dec":
        case "FPLiteral<=>Dec":

        case "IntLiteral+Dec32":
        case "IntLiteral-Dec32":
        case "IntLiteral*Dec32":
        case "IntLiteral/Dec32":
        case "IntLiteral==Dec32":
        case "IntLiteral!=Dec32":
        case "IntLiteral<Dec32":
        case "IntLiteral<=Dec32":
        case "IntLiteral>Dec32":
        case "IntLiteral>=Dec32":
        case "IntLiteral<=>Dec32":
        case "FPLiteral+Dec32":
        case "FPLiteral-Dec32":
        case "FPLiteral*Dec32":
        case "FPLiteral/Dec32":
        case "FPLiteral==Dec32":
        case "FPLiteral!=Dec32":
        case "FPLiteral<Dec32":
        case "FPLiteral<=Dec32":
        case "FPLiteral>Dec32":
        case "FPLiteral>=Dec32":
        case "FPLiteral<=>Dec32":

        case "IntLiteral+Dec64":
        case "IntLiteral-Dec64":
        case "IntLiteral*Dec64":
        case "IntLiteral/Dec64":
        case "IntLiteral==Dec64":
        case "IntLiteral!=Dec64":
        case "IntLiteral<Dec64":
        case "IntLiteral<=Dec64":
        case "IntLiteral>Dec64":
        case "IntLiteral>=Dec64":
        case "IntLiteral<=>Dec64":
        case "FPLiteral+Dec64":
        case "FPLiteral-Dec64":
        case "FPLiteral*Dec64":
        case "FPLiteral/Dec64":
        case "FPLiteral==Dec64":
        case "FPLiteral!=Dec64":
        case "FPLiteral<Dec64":
        case "FPLiteral<=Dec64":
        case "FPLiteral>Dec64":
        case "FPLiteral>=Dec64":
        case "FPLiteral<=>Dec64":

        case "IntLiteral+Dec128":
        case "IntLiteral-Dec128":
        case "IntLiteral*Dec128":
        case "IntLiteral/Dec128":
        case "IntLiteral==Dec128":
        case "IntLiteral!=Dec128":
        case "IntLiteral<Dec128":
        case "IntLiteral<=Dec128":
        case "IntLiteral>Dec128":
        case "IntLiteral>=Dec128":
        case "IntLiteral<=>Dec128":
        case "FPLiteral+Dec128":
        case "FPLiteral-Dec128":
        case "FPLiteral*Dec128":
        case "FPLiteral/Dec128":
        case "FPLiteral==Dec128":
        case "FPLiteral!=Dec128":
        case "FPLiteral<Dec128":
        case "FPLiteral<=Dec128":
        case "FPLiteral>Dec128":
        case "FPLiteral>=Dec128":
        case "FPLiteral<=>Dec128":
            return this.toDecimalConstant(that.getFormat()).apply(op, that);

        case "IntLiteral+DecN":
        case "IntLiteral-DecN":
        case "IntLiteral*DecN":
        case "IntLiteral/DecN":
        case "IntLiteral==DecN":
        case "IntLiteral!=DecN":
        case "IntLiteral<DecN":
        case "IntLiteral<=DecN":
        case "IntLiteral>DecN":
        case "IntLiteral>=DecN":
        case "IntLiteral<=>DecN":
        case "FPLiteral+DecN":
        case "FPLiteral-DecN":
        case "FPLiteral*DecN":
        case "FPLiteral/DecN":
        case "FPLiteral==DecN":
        case "FPLiteral!=DecN":
        case "FPLiteral<DecN":
        case "FPLiteral<=DecN":
        case "FPLiteral>DecN":
        case "FPLiteral>=DecN":
        case "FPLiteral<=>DecN":
            return this.toDecNConstant().apply(op, that);

        case "IntLiteral+Float8e4":
        case "IntLiteral-Float8e4":
        case "IntLiteral*Float8e4":
        case "IntLiteral/Float8e4":
        case "IntLiteral==Float8e4":
        case "IntLiteral!=Float8e4":
        case "IntLiteral<Float8e4":
        case "IntLiteral<=Float8e4":
        case "IntLiteral>Float8e4":
        case "IntLiteral>=Float8e4":
        case "IntLiteral<=>Float8e4":
        case "FPLiteral+Float8e4":
        case "FPLiteral-Float8e4":
        case "FPLiteral*Float8e4":
        case "FPLiteral/Float8e4":
        case "FPLiteral==Float8e4":
        case "FPLiteral!=Float8e4":
        case "FPLiteral<Float8e4":
        case "FPLiteral<=Float8e4":
        case "FPLiteral>Float8e4":
        case "FPLiteral>=Float8e4":
        case "FPLiteral<=>Float8e4":
            return this.toFloat8e4Constant().apply(op, that);

        case "IntLiteral+Float8e5":
        case "IntLiteral-Float8e5":
        case "IntLiteral*Float8e5":
        case "IntLiteral/Float8e5":
        case "IntLiteral==Float8e5":
        case "IntLiteral!=Float8e5":
        case "IntLiteral<Float8e5":
        case "IntLiteral<=Float8e5":
        case "IntLiteral>Float8e5":
        case "IntLiteral>=Float8e5":
        case "IntLiteral<=>Float8e5":
        case "FPLiteral+Float8e5":
        case "FPLiteral-Float8e5":
        case "FPLiteral*Float8e5":
        case "FPLiteral/Float8e5":
        case "FPLiteral==Float8e5":
        case "FPLiteral!=Float8e5":
        case "FPLiteral<Float8e5":
        case "FPLiteral<=Float8e5":
        case "FPLiteral>Float8e5":
        case "FPLiteral>=Float8e5":
        case "FPLiteral<=>Float8e5":
            return this.toFloat8e5Constant().apply(op, that);

        case "IntLiteral+BFloat16":
        case "IntLiteral-BFloat16":
        case "IntLiteral*BFloat16":
        case "IntLiteral/BFloat16":
        case "IntLiteral==BFloat16":
        case "IntLiteral!=BFloat16":
        case "IntLiteral<BFloat16":
        case "IntLiteral<=BFloat16":
        case "IntLiteral>BFloat16":
        case "IntLiteral>=BFloat16":
        case "IntLiteral<=>BFloat16":
        case "FPLiteral+BFloat16":
        case "FPLiteral-BFloat16":
        case "FPLiteral*BFloat16":
        case "FPLiteral/BFloat16":
        case "FPLiteral==BFloat16":
        case "FPLiteral!=BFloat16":
        case "FPLiteral<BFloat16":
        case "FPLiteral<=BFloat16":
        case "FPLiteral>BFloat16":
        case "FPLiteral>=BFloat16":
        case "FPLiteral<=>BFloat16":
            return this.toBFloat16Constant().apply(op, that);

        case "IntLiteral+Float16":
        case "IntLiteral-Float16":
        case "IntLiteral*Float16":
        case "IntLiteral/Float16":
        case "IntLiteral==Float16":
        case "IntLiteral!=Float16":
        case "IntLiteral<Float16":
        case "IntLiteral<=Float16":
        case "IntLiteral>Float16":
        case "IntLiteral>=Float16":
        case "IntLiteral<=>Float16":
        case "FPLiteral+Float16":
        case "FPLiteral-Float16":
        case "FPLiteral*Float16":
        case "FPLiteral/Float16":
        case "FPLiteral==Float16":
        case "FPLiteral!=Float16":
        case "FPLiteral<Float16":
        case "FPLiteral<=Float16":
        case "FPLiteral>Float16":
        case "FPLiteral>=Float16":
        case "FPLiteral<=>Float16":
            return this.toFloat16Constant().apply(op, that);

        case "IntLiteral+Float32":
        case "IntLiteral-Float32":
        case "IntLiteral*Float32":
        case "IntLiteral/Float32":
        case "IntLiteral==Float32":
        case "IntLiteral!=Float32":
        case "IntLiteral<Float32":
        case "IntLiteral<=Float32":
        case "IntLiteral>Float32":
        case "IntLiteral>=Float32":
        case "IntLiteral<=>Float32":
        case "FPLiteral+Float32":
        case "FPLiteral-Float32":
        case "FPLiteral*Float32":
        case "FPLiteral/Float32":
        case "FPLiteral==Float32":
        case "FPLiteral!=Float32":
        case "FPLiteral<Float32":
        case "FPLiteral<=Float32":
        case "FPLiteral>Float32":
        case "FPLiteral>=Float32":
        case "FPLiteral<=>Float32":
            return this.toFloat32Constant().apply(op, that);

        case "IntLiteral+Float64":
        case "IntLiteral-Float64":
        case "IntLiteral*Float64":
        case "IntLiteral/Float64":
        case "IntLiteral==Float64":
        case "IntLiteral!=Float64":
        case "IntLiteral<Float64":
        case "IntLiteral<=Float64":
        case "IntLiteral>Float64":
        case "IntLiteral>=Float64":
        case "IntLiteral<=>Float64":
        case "FPLiteral+Float64":
        case "FPLiteral-Float64":
        case "FPLiteral*Float64":
        case "FPLiteral/Float64":
        case "FPLiteral==Float64":
        case "FPLiteral!=Float64":
        case "FPLiteral<Float64":
        case "FPLiteral<=Float64":
        case "FPLiteral>Float64":
        case "FPLiteral>=Float64":
        case "FPLiteral<=>Float64":
            return this.toFloat64Constant().apply(op, that);

        case "IntLiteral+Float128":
        case "IntLiteral-Float128":
        case "IntLiteral*Float128":
        case "IntLiteral/Float128":
        case "IntLiteral==Float128":
        case "IntLiteral!=Float128":
        case "IntLiteral<Float128":
        case "IntLiteral<=Float128":
        case "IntLiteral>Float128":
        case "IntLiteral>=Float128":
        case "IntLiteral<=>Float128":
        case "FPLiteral+Float128":
        case "FPLiteral-Float128":
        case "FPLiteral*Float128":
        case "FPLiteral/Float128":
        case "FPLiteral==Float128":
        case "FPLiteral!=Float128":
        case "FPLiteral<Float128":
        case "FPLiteral<=Float128":
        case "FPLiteral>Float128":
        case "FPLiteral>=Float128":
        case "FPLiteral<=>Float128":
            return this.toFloat128Constant().apply(op, that);

        case "IntLiteral+FloatN":
        case "IntLiteral-FloatN":
        case "IntLiteral*FloatN":
        case "IntLiteral/FloatN":
        case "IntLiteral==FloatN":
        case "IntLiteral!=FloatN":
        case "IntLiteral<FloatN":
        case "IntLiteral<=FloatN":
        case "IntLiteral>FloatN":
        case "IntLiteral>=FloatN":
        case "IntLiteral<=>FloatN":
        case "FPLiteral+FloatN":
        case "FPLiteral-FloatN":
        case "FPLiteral*FloatN":
        case "FPLiteral/FloatN":
        case "FPLiteral==FloatN":
        case "FPLiteral!=FloatN":
        case "FPLiteral<FloatN":
        case "FPLiteral<=FloatN":
        case "FPLiteral>FloatN":
        case "FPLiteral>=FloatN":
        case "FPLiteral<=>FloatN":
            return this.toFloatNConstant().apply(op, that);

        // case Date: // TODO can add a duration
        // case TimeOfDay: // TODO can add a duration
        // case Time: // TODO can add a duration
        // case Duration: // TODO can add another duration
        // case TimeInterval: // TODO not sure why we even have this type - can you add another time interval? a duration?
        }

        return super.apply(op, that);
    }

    @Override
    public Constant convertTo(TypeConstant typeOut) {
        ConstantPool pool = getConstantPool();
        switch (this.getFormat()) {
        case IntLiteral: {
            if (typeOut.equals(pool.typeBit())) {
                return toBitConstant();
            } else if (typeOut.equals(pool.typeNibble())) {
                return toNibbleConstant();
            } else if (typeOut.equals(pool.typeInt8())) {
                return toByteConstant(Format.Int8);
            } else if (typeOut.equals(pool.typeInt16())) {
                return toIntConstant(Format.Int16);
            } else if (typeOut.equals(pool.typeInt32())) {
                return toIntConstant(Format.Int32);
            } else if (typeOut.equals(pool.typeInt64())) {
                return toIntConstant(Format.Int64);
            } else if (typeOut.equals(pool.typeInt128())) {
                return toIntConstant(Format.Int128);
            } else if (typeOut.equals(pool.typeIntN())) {
                return toIntConstant(Format.IntN);
            } else if (typeOut.equals(pool.typeUInt8())) {
                return toByteConstant(Format.UInt8);
            } else if (typeOut.equals(pool.typeUInt16())) {
                return toIntConstant(Format.UInt16);
            } else if (typeOut.equals(pool.typeUInt32())) {
                return toIntConstant(Format.UInt32);
            } else if (typeOut.equals(pool.typeUInt64())) {
                return toIntConstant(Format.UInt64);
            } else if (typeOut.equals(pool.typeUInt128())) {
                return toIntConstant(Format.UInt128);
            } else if (typeOut.equals(pool.typeUIntN())) {
                return toIntConstant(Format.UIntN);
            }

            String sSimpleName = typeOut.getEcstasyClassName();
            int ofDot = sSimpleName.lastIndexOf('.');
            if (ofDot > 0) {
                sSimpleName = sSimpleName.substring(ofDot + 1);
            }
            switch (sSimpleName) {
            case "Dec":
                return toDecimalConstant(Format.Dec64);
            case "Dec32":
                return toDecimalConstant(Format.Dec32);
            case "Dec64":
                return toDecimalConstant(Format.Dec64);
            case "Dec128":
                return toDecimalConstant(Format.Dec128);
            case "DecN":
                return toDecNConstant();
            case "Float8e4":
                return toFloat8e4Constant();
            case "Float8e5":
                return toFloat8e5Constant();
            case "BFloat16":
                return toBFloat16Constant();
            case "Float16":
                return toFloat16Constant();
            case "Float32":
                return toFloat32Constant();
            case "Float64":
                return toFloat64Constant();
            case "Float128":
                return toFloat128Constant();
            case "FloatN":
                return toFloatNConstant();
            }

            if (pool.typeInt64().isA(typeOut)) {
                return toIntConstant(Format.Int64);
            } else if (pool.typeUInt8().isA(typeOut)) {
                return toByteConstant(Format.UInt8);
            } else {
                // go through the entire list of possibilities
                for (Format format = Format.Bit;
                     format.ordinal() <= Format.FloatN.ordinal(); format = format.next()) {
                    TypeConstant typeSupported = format.getType(pool);
                    if (typeSupported.isA(typeOut)) {
                        return convertTo(typeSupported);
                    }
                }
            }
        }
            break;

        case FPLiteral: {
            String sSimpleName = typeOut.getEcstasyClassName();
            int    ofDot       = sSimpleName.lastIndexOf('.');
            if (ofDot > 0) {
                sSimpleName = sSimpleName.substring(ofDot + 1);
            }
            switch (sSimpleName) {
            case "Dec":
                return toDecimalConstant(Format.Dec64);
            case "Dec32":
                return toDecimalConstant(Format.Dec32);
            case "Dec64":
                return toDecimalConstant(Format.Dec64);
            case "Dec128":
                return toDecimalConstant(Format.Dec128);
            case "DecN":
                return toDecNConstant();
            case "Float8e4":
                return toFloat8e4Constant();
            case "Float8e5":
                return toFloat8e5Constant();
            case "BFloat16":
                return toBFloat16Constant();
            case "Float16":
                return toFloat16Constant();
            case "Float32":
                return toFloat32Constant();
            case "Float64":
                return toFloat64Constant();
            case "Float128":
                return toFloat128Constant();
            case "FloatN":
                return toFloatNConstant();
            }

            // go through the entire list of possibilities
            for (Format format = Format.Dec32;
                 format.ordinal() <= Format.FloatN.ordinal(); format = format.next()) {
                TypeConstant typeSupported = format.getType(pool);
                if (typeSupported.isA(typeOut)) {
                    return convertTo(typeSupported);
                }
            }
        }
        }

        return super.convertTo(typeOut);
    }

    @Override
    public void forEachUnderlying(Consumer<Constant> visitor) {
        visitor.accept(m_constStr);
    }

    @Override
    public Object getLocator() {
        return getValue();
    }

    @Override
    protected int compareDetails(Constant that) {
        if (!(that instanceof LiteralConstant)) {
            return -1;
        }
        return this.getValue().compareTo(((LiteralConstant) that).getValue());
    }

    @Override
    public String getValueString() {
        return '\"' + getValue() + '\"';
    }

    // ----- XvmStructure methods ------------------------------------------------------------------

    @Override
    protected void registerConstants(ConstantPool pool) {
        m_constStr = pool.register(m_constStr);
    }

    @Override
    protected void assemble(DataOutput out)
            throws IOException {
        out.writeByte(getFormat().ordinal());
        writeMagnitude(out, m_constStr.getPosition());
    }

    @Override
    public String getDescription() {
        return "value=" + getValueString();
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int computeHashCode() {
        return Hash.of(getValue());
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * The format of the constant
     */
    private final Format m_fmt;

    /**
     * Used during deserialization: holds the index of the string constant.
     */
    private transient int m_iStr;

    /**
     * The String Constant that is the literal value.
     */
    private StringConstant m_constStr;

    /**
     * Cached value.
     */
    private transient Object m_oVal;
}
