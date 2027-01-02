/**
 * An IntLiteral is a constant type that is able to convert any text string containing a
 * legal representation of an IntNumber into any of the built-in IntNumber implementations.
 *
 * There are a number of formats for an IntLiteral:
 * <ul>
 * <li>a binary integer, e.g. 0b1010</li>
 * <li>an octal integer, e.g. 0o777</li>
 * <li>a decimal integer, e.g. 1234</li>
 * <li>a hexadecimal integer, e.g. 0xFE64</li>
 * </ul>
 * Furthermore, any of the above may be signed using the "+" or "-" sign.
 *
 * The IntLiteral is complicated by its use both for signed and unsigned integer literals;
 * there are some edge cases in which the same literal can represent a different value,
 * depending on what actual type its value is represented by. While most text strings have
 * an unambiguous translation to an integer, there are cases that are ambiguous without
 * knowing the exact integer type that the value will be converted to. For example, 0x80
 * could be an Int8 of -128, but as any other integer type (e.g. Int16, UInt8, UInt16),
 * 0x80 would be the value 128. TODO ... and???
 */
const IntLiteral(String text)
        implements Sequential
        implements IntConvertible
        implements FPConvertible
        implements Destringable
        default(0) {
    /**
     * Construct an IntLiteral from a String.
     *
     * @param text  the literal value
     */
    @Override
    construct(String text) {
        (Boolean success, IntN value, Number.ParseFailure failure, Int offset) = IntN.parse(text);
        if (!success) {
            throw failure.exception(text, offset);
        }
        construct IntLiteral(text, value);
    }

    private construct(String text, IntN value) {
        this.text      = text;
        this.magnitude = value.magnitude;

        // retain the explicit sign and radix even when the value is zero
        explicitSign = switch (text[0]) {
            case '-': Negative;
            case '+': Positive;
            default : Zero;
        };

        Int start = explicitSign == Zero ? 0 : 1;
        if (text.size >= start + 2 && text[start] == '0') {
            radix = switch (text[start+1]) {
                case 'b', 'B': 2;
                case 'o'     : 8;
                case 'x', 'X': 16;
                default      : 10;
            };
        }
    }

    // ----- parsing -------------------------------------------------------------------------------

    /**
     * @return True iff the text represents a valid IntLiteral
     * @return the parsed IntLiteral, or zero on failure
     * @return the reason for failure, or None on success
     * @return the zero-based error offset, or the length of the text on success
     */
    static (Boolean success, IntLiteral value, Number.ParseFailure failure, Int offset)
            parse(String text) {
        (Boolean ok, IntN n, Number.ParseFailure reason, Int pos) = IntN.parse(text);
        return ok, ok ? new IntLiteral(text, n) : 0, reason, pos;
    }

    /**
     * If the literal begins with an explicit "+" or "-" sign, this property indicates
     * that sign.
     */
    Signum explicitSign = Zero;

    /**
     * This is the radix of the integer literal, one of 2, 8, 10, or 16.
     */
    UInt8 radix = 10;

    /**
     * This is the value of the literal in IntN form.
     */
    UIntN magnitude;

    /**
     * The literal text.
     */
    private String text;

    /**
     * A value that holds a factor.
     */
    interface Factor {
        @RO UIntN factor;
    }

    /**
     * The decimal (1000x) factors.
     */
    enum DecimalFactor(UIntN factor)
            implements Factor {
        KB(1_000),
        MB(1_000_000),
        GB(1_000_000_000),
        TB(1_000_000_000_000),
        PB(1_000_000_000_000_000),
        EB(1_000_000_000_000_000_000),
        ZB(1_000_000_000_000_000_000_000),
        YB(1_000_000_000_000_000_000_000_000),
    }

    /**
     * The binary (1024x) factors.
     */
    enum BinaryFactor(UIntN factor)
            implements Factor {
        KI(1024),
        MI(1024 * 1024),
        GI(1024 * 1024 * 1024),
        TI(1024 * 1024 * 1024 * 1024),
        PI(1024 * 1024 * 1024 * 1024 * 1024),
        EI(1024 * 1024 * 1024 * 1024 * 1024 * 1024),
        ZI(1024 * 1024 * 1024 * 1024 * 1024 * 1024 * 1024),
        YI(1024 * 1024 * 1024 * 1024 * 1024 * 1024 * 1024 * 1024),
    }

    /**
     * The minimum number of bits to store the IntLiteral's value as a signed integer in
     * a twos-complement format, where the number of bits is a power-of-two of at least 8.
     */
    Int minIntBits.get() {
        Int count;

        if (magnitude == 0) {
            // it doesn't take much to store a zero
            count = 1;
        } else if (explicitSign == Signum.Zero && radix != 10) {
            // combination of no explicit sign and a non-decimal radix implies that the
            // number of bits necessary is the number of bits to hold the magnitude
            // itself; examples:
            //   0x7F -> 8 bits
            //   0x80 -> 8 bits
            //   0xFF -> 8 bits
            count = magnitude.leftmostBit.trailingZeroCount + 1;
        } else if (explicitSign == Signum.Negative) {
            // examples:
            //   -0x7F -> 8 bits
            //   -0x80 -> 8 bits
            //   -0x81 -> 16 bits
            //   -0xFF -> 16 bits
            count = (magnitude - 1).leftmostBit.trailingZeroCount + 2;
        } else {
            // examples:
            //   127  +0x7F  -> 8 bits
            //   128  +0x80  -> 16 bits
            count = magnitude.leftmostBit.trailingZeroCount + 2;
        }

        // round up to nearest power of 2 (at least 8)
        return (count * 2 - 1).leftmostBit.notLessThan(8);
    }

    /**
     * The minimum number of bits to store the IntLiteral's value as an unsigned integer,
     * where the number of bits is a power-of-two of at least 8.
     */
    @RO Int minUIntBits.get() {
// TODO review
        assert explicitSign != Signum.Negative;

        if (magnitude == 0) {
            // smallest int: 8 bits (1 byte)
            return 8;
        }

        return (magnitude.leftmostBit.trailingZeroCount * 2 + 1).leftmostBit.notLessThan(8);
    }

    /**
     * The minimum number of bits to store the IntLiteral's value in the IEEE754 binary floating
     * point format, where the number of bits is a power-of-two of at least 16.
     */
    @RO Int minFloatBits.get() {
        TODO
    }

    /**
     * The minimum number of bits to store the IntLiteral's value in the IEEE754 decimal floating
     * point format, where the number of bits is a power-of-two of at least 8.
     */
    @RO Int minDecBits.get() {
        TODO
    }

    // ----- IntNumber API -------------------------------------------------------------------------

    /**
     * Bitwise AND.
     */
    @Op("&")
    IntLiteral and(IntLiteral that) {
        return this & that;
    }

    /**
     * Bitwise OR.
     */
    @Op("|")
    IntLiteral or(IntLiteral that) {
        return this | that;
    }

    /**
     * Bitwise XOR.
     */
    @Op("^")
    IntLiteral xor(IntLiteral that) {
        return this ^ that;
    }

    /**
     * Bitwise NOT.
     */
    @Op("~")
    IntLiteral not() {
        return ~this;
    }

    /**
     * Shift bits left. Works like an arithmetic left shift.
     */
    @Op("<<")
    IntLiteral shiftLeft(Int count) {
        return this << count;
    }

    /**
     * Shift bits right. Works like an arithmetic right shift.
     */
    @Op(">>")
    IntLiteral shiftRight(Int count) {
        return this >> count;
    }

    /**
     * Works identically to the `shiftRight`.
     */
    @Op(">>>")
    IntLiteral shiftAllRight(Int count) {
        return this >>> count;
    }

    // ----- Number API ----------------------------------------------------------------------------

    /**
     * Calculate the negative of this number.
     *
     * @return the negative of this number, generally equal to `0-this`
     */
    @Op("-#") IntLiteral neg() {
        return -this;
    }

    /**
     * Addition: Add another number to this number, and return the result.
     */
    @Op("+")
    IntLiteral add(IntLiteral n) {
        return new IntLiteral((this.toIntN() + n.toIntN()).toString());
    }

    /**
     * Subtraction: Subtract another number from this number, and return the result.
     */
    @Op("-")
    IntLiteral sub(IntLiteral n) {
        return new IntLiteral((this.toIntN() - n.toIntN()).toString());
    }

    /**
     * Multiplication: Multiply this number by another number, and return the result.
     */
    @Op("*")
    IntLiteral mul(IntLiteral n) {
        return new IntLiteral((this.toIntN() * n.toIntN()).toString());
    }

    /**
     * Division: Divide this number by another number, and return the result.
     */
    @Op("/")
    IntLiteral div(IntLiteral n) {
        return new IntLiteral((this.toIntN() / n.toIntN()).toString());
    }

    /**
     * Modulo: Return the modulo that would result from dividing this number by another number.
     */
    @Op("%")
    IntLiteral mod(IntLiteral n) {
        return new IntLiteral((this.toIntN() % n.toIntN()).toString());
    }

    // ----- Sequential ----------------------------------------------------------------------------

    @Override
    conditional IntLiteral prev() {
        return True, this - 1;
    }

    @Override
    conditional IntLiteral next() {
        return True, this + 1;
    }

    @Override
    Int stepsTo(IntLiteral that) {
        return that - this;
    }

    @Override
    IntLiteral skip(Int steps) {
        return this + steps.toIntLiteral();
    }

    // ----- conversions ---------------------------------------------------------------------------

    /**
     * Convert the value to a single Bit.
     *
     * @return the corresponding Bit value
     *
     * @throws OutOfBounds  if the literal value is outside of the bit range
     */
    @Auto
    Bit toBit() {
        Byte byte = toByte();
        assert:bounds byte <= 1;
        return byte & 1 == 1 ? 1 : 0;
    }

    /**
     * Convert the number to a 4-bit integer.
     *
     * @return the corresponding Nibble value
     *
     * @throws OutOfBounds  if the literal value is outside of the 4-bit nibble range
     */
    @Auto
    @Override
    Nibble toNibble() {
        Byte byte = toByte();
        assert:bounds byte <= 0xF;
        return Nibble.of(byte);
    }

    /**
     * Convert the integer literal to a character.
     *
     * This conversion method always checks for out-of-bounds.
     *
     * @return the corresponding Char value
     *
     * @throws OutOfBounds  iff the Integer value is not in the legal Unicode codepoint range
     */
    Char toChar() = new Char(toUInt32());

    @Override
    IntLiteral toIntLiteral() = this;

    @Auto
    @Override
    Int8 toInt8();

    @Auto
    @Override
    Int16 toInt16();

    @Auto
    @Override
    Int32 toInt32();

    @Auto
    @Override
    Int64 toInt64();

    @Auto
    @Override
    Int128 toInt128();

    @Auto
    @Override
    IntN toIntN() = explicitSign == Negative ? magnitude.toIntN().neg() : magnitude.toIntN();

    @Auto
    @Override
    UInt8 toUInt8();

    @Auto
    @Override
    UInt16 toUInt16();

    @Auto
    @Override
    UInt32 toUInt32();

    @Auto
    @Override
    UInt64 toUInt64();

    @Auto
    @Override
    UInt128 toUInt128();

    @Auto
    @Override
    UIntN toUIntN();

    @Auto
    @Override
    Dec32 toDec32() = toFPLiteral().toDec32();

    @Auto
    @Override
    Dec64 toDec64() = toFPLiteral().toDec64();

    @Auto
    @Override
    Dec128 toDec128() = toFPLiteral().toDec128();

    @Auto
    @Override
    DecN toDecN() = toFPLiteral().toDecN();

    @Auto
    @Override
    Float8e4 toFloat8e4() = toFPLiteral().toFloat8e4();

    @Auto
    @Override
    Float8e5 toFloat8e5() = toFPLiteral().toFloat8e5();

    @Auto
    @Override
    BFloat16 toBFloat16() = toFPLiteral().toBFloat16();

    @Auto
    @Override
    Float16 toFloat16() = toFPLiteral().toFloat16();

    @Auto
    @Override
    Float32 toFloat32() = toFPLiteral().toFloat32();

    @Auto
    @Override
    Float64 toFloat64() = toFPLiteral().toFloat64();

    @Auto
    @Override
    Float128 toFloat128() = toFPLiteral().toFloat128();

    @Auto
    @Override
    FloatN toFloatN() = toFPLiteral().toFloatN();

    @Override
    FPLiteral toFPLiteral() = new FPLiteral(text);

    @Override
    String toString() = text;

    // ----- Stringable implementation -------------------------------------------------------------

    @Override
    Int estimateStringLength() = text.size;

    @Override
    Appender<Char> appendTo(Appender<Char> buf) = text.appendTo(buf);
}
