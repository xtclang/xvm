/**
 * An IntNumber is a Number that represents an integer value.
 */
@Abstract const IntNumber
        extends Number
        implements Sequential {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct an integer number from its bitwise machine representation.
     *
     * @param bits  an array of bit values that represent this number, ordered from left-to-right,
     *              Most Significant Bit (MSB) to Least Significant Bit (LSB)
     */
    @Override
    construct(Bit[] bits) {
        super(bits);
    }

    /**
     * Construct an integer number from its network-portable representation.
     *
     * @param bytes  an array of byte values that represent this number, ordered from left-to-right,
     *               as they would appear on the wire or in a file
     */
    @Override
    construct(Byte[] bytes) {
        super(bytes);
    }

    // ----- parsing -------------------------------------------------------------------------------

    /**
     * Parse an integer whose range fits in an Int64. A minimum of zero denotes an unsigned type.
     */
    static (Boolean, Int, ParseFailure, Int) parseInt(String text, Int? radix, Int min, Int max) {
        (ParseFailure failure, Int base, Int start, Int end, Int scale, Int power) =
                parseFormat(text, radix, min == 0);
        if (failure != None) {
            return False, 0, failure, start;
        }

        // accumulate negatively so that MinValue is representable
        Boolean negative = text[0] == '-';
        Int     limit    = negative ? min : -max;
        Int     cutoff   = limit / base;
        Int     n        = 0;
        Int     overflow = -1;
        for (Int i : start ..< end) {
            Char ch = text[i];
            if (ch == '_') {
                continue;
            }
            Int digit = parseDigit(ch);
            if (digit < 0 || digit >= base) {
                return False, 0, InvalidDigit, i;
            }

            // keep validating digits after overflow without growing the accumulator
            if (overflow < 0) {
                if (n < cutoff || n * base < limit + digit) {
                    overflow = i;
                } else {
                    n = n * base - digit;
                }
            }
        }
        if (overflow >= 0) {
            return False, 0, OutOfRange, overflow;
        }

        while (power-- > 0) {
            if (n < limit / scale) {
                return False, 0, OutOfRange, end;
            }
            n *= scale;
        }
        return True, negative ? n : -n, None, text.size;
    }

    /**
     * Parse an integer that may exceed an Int64. A zero limit denotes unbounded precision.
     */
    protected static (Boolean, IntN, ParseFailure, Int)
            parseWide(String text, Int? radix, Boolean unsigned, IntN min, IntN max) {
        (ParseFailure failure, Int base, Int start, Int end, Int scale, Int power) =
                parseFormat(text, radix, unsigned);
        if (failure != None) {
            return False, 0, failure, start;
        }

        Int last = end-1;
        while (text[last] == '_') {
            --last;
        }

        // accumulate whole groups of digits in an Int before doing any wide arithmetic
        Boolean negative = text[0] == '-';
        IntN    limit    = negative ? -min : max;
        Int     cutoff   = Int64.MaxValue / base;
        Int     factor   = 1;
        Int     group    = 0;
        IntN    n        = 0;
        Int     overflow = -1;
        for (Int i : start ..< end) {
            Char ch = text[i];
            if (ch == '_') {
                continue;
            }
            Int digit = parseDigit(ch);
            if (digit < 0 || digit >= base) {
                return False, 0, InvalidDigit, i;
            }
            if (overflow >= 0) {
                continue;
            }
            factor *= base;
            group   = group * base + digit;
            if (factor > cutoff || i == last) {
                n      = n == 0 ? group.toIntN() : n * factor.toIntN() + group.toIntN();
                factor = 1;
                group  = 0;
                if (limit != 0 && n > limit) {
                    // locate the first overflowing digit only when the group did not fit
                    overflow = i;
                    n /= base.toIntN();
                    while (n > limit) {
                        n /= base.toIntN();
                        do {
                            --overflow;
                        } while (text[overflow] == '_');
                    }
                }
            }
        }
        if (overflow >= 0) {
            return False, 0, OutOfRange, overflow;
        }
        while (power-- > 0) {
            n *= scale.toIntN();
            if (limit != 0 && n > limit) {
                return False, 0, OutOfRange, end;
            }
        }
        return True, negative ? -n : n, None, text.size;
    }

    /**
     * Locate the digits of an integer, accounting for the optional sign, radix prefix and
     * decimal or binary scale suffix. The caller applies the sign and checks the range.
     *
     * @return the format error, or None if a digit is possible
     * @return the radix
     * @return the first digit offset, or the error offset on failure
     * @return the offset just past the digits
     * @return the scale (1000 or 1024)
     * @return the number of times to apply the scale
     */
    private static (ParseFailure, Int, Int, Int, Int, Int)
            parseFormat(String text, Int? radix, Boolean unsigned) {
        if (radix != Null && !(2 <= radix <= 36)) {
            return InvalidRadix, 0, 0, 0, 0, 0;
        }
        if (text.empty) {
            return InvalidFormat, 0, 0, 0, 0, 0;
        }
        if (unsigned && text[0] == '-') {
            return InvalidSign, 0, 0, 0, 0, 0;
        }

        Int start = text[0] == '+' || text[0] == '-' ? 1 : 0;
        Int end   = text.size;
        if (end >= start + 2 && text[start] == '0') {
            Int prefix = switch (text[start+1]) {
                case 'b', 'B': 2;
                case 'o'     : 8;
                case 'O'     : radix == 8 ? 8 : 0;
                case 'x', 'X': 16;
                default      : 0;
            };
            if (prefix != 0 && (radix == Null || radix == prefix)) {
                radix  = prefix;
                start += 2;
            }
        }

        Int base  = radix ?: 10;
        Int scale = 1000;
        Int power = 0;
        if (base == 10 && end > start && text[end-1] > '9' && text[end-1] != '_') {
            // K, KB, Ki and KiB (and similarly for M through Y)
            if (text[end-1] == 'B' || text[end-1] == 'b') {
                --end;
            }
            if (end > start && (text[end-1] == 'I' || text[end-1] == 'i')) {
                --end;
                scale = 1024;
            }
            if (end <= start) {
                return InvalidFormat, 0, end, 0, 0, 0;
            }
            power = switch (text[--end]) {
                case 'K', 'k': 1;
                case 'M', 'm': 2;
                case 'G', 'g': 3;
                case 'T', 't': 4;
                case 'P', 'p': 5;
                case 'E', 'e': 6;
                case 'Z', 'z': 7;
                case 'Y', 'y': 8;
                default      : 0;
            };
            if (power == 0) {
                end = text.size; // not a suffix; let the digit scan locate the invalid character
            }
        }
        if (start >= end || text[start] == '_') {
            return InvalidFormat, 0, start, 0, 0, 0;
        }
        return None, base, start, end, scale, power;
    }

    /**
     * Return the value of an ASCII digit in radix 2..36, or -1 for a non-digit.
     */
    protected static Int parseDigit(Char ch) {
        return switch (ch) {
            case '0'..'9': ch - '0';
            case 'A'..'Z': ch - 'A' + 10;
            case 'a'..'z': ch - 'a' + 10;
            default      : -1;
        };
    }

    // ----- IntNumber properties ------------------------------------------------------------------

    @Override
    @RO UIntNumber magnitude;

    /**
     * If any bits are set in this integer, then return an integer with only the most significant
     * (left-most) of those bits set, otherwise return zero.
     */
    @RO IntNumber leftmostBit.get() {
        if (bitCount <= 0) {
            return this;
        }

        Bit[] bits = this.bits.reify(Mutable);
        Int index = 0;
        Int size  = bits.size;
        while (index < size) {
            if (bits[index++] != 0) {
                break;
            }
        }

        while (index < size) {
            bits[index++] = 0;
        }

        return this.new(bits);
    }

    /**
     * If any bits are set in this integer, then return an integer with only the least significant
     * (right-most) of those bits set, otherwise return zero.
     */
    @RO IntNumber rightmostBit.get() {
        if (bitCount <= 0) {
            return this;
        }

        Bit[] bits  = this.bits.reify(Mutable);
        Int   index = bits.size - 1;
        while (index >= 0) {
            if (bits[index--] != 0) {
                break;
            }
        }

        while (index >= 0) {
            bits[index--] = 0;
        }

        return this.new(bits);
    }

    /**
     * The number of bits that are zero preceding the most significant (left-most) `1` bit.
     * This scans from left-to-right (most significant to least significant).
     */
    Int leadingZeroCount.get() {
        for (Int count : 0 ..< bitLength) {
            if (bits[count] == 1) {
                return count;
            }
        }
        return bitLength;
    }

    /**
     * The number of bits that are zero following the least significant (right-most) `1` bit.
     * This scans from right-to-left (least significant to most significant).
     *
     * For an integer with `bitCount==1`, this provides the log2 value of the integer.
     */
    Int trailingZeroCount.get() {
        for (Int count : 0 ..< bitLength) {
            if (bits[bitLength - count - 1] == 1) {
                return count;
            }
        }
        return bitLength;
    }

    /**
     * The number of bits that are set (non-zero) in the integer. This is also referred to as a
     * _population count_, or `POPCNT`.
     */
    Int bitCount.get() {
        Int count = 0;
        for (Bit bit : bits) {
            if (bit == 1) {
                ++count;
            }
        }
        return count;
    }

    // ----- Bitwise operations --------------------------------------------------------------------

    /**
     * Bitwise AND.
     */
    @Op("&") IntNumber and(IntNumber that) = this.new(this.bits & that.bits);

    /**
     * Bitwise OR.
     */
    @Op("|") IntNumber or(IntNumber that) = this.new(this.bits | that.bits);

    /**
     * Bitwise XOR.
     */
    @Op("^") IntNumber xor(IntNumber that) = this.new(this.bits ^ that.bits);

    /**
     * Bitwise NOT.
     */
    @Op("~") IntNumber not() = this.new(~bits);

    /**
     * Shift bits left. This is both a logical left shift and arithmetic left shift, for
     * both signed and unsigned integer values.
     */
    @Op("<<") IntNumber shiftLeft(Int count) = this.new(bits << count);

    /**
     * Shift bits right. For signed integer values, this is an arithmetic right shift. For
     * unsigned integer values, this is both a logical right shift and arithmetic right
     * shift.
     */
    @Op(">>") IntNumber shiftRight(Int count) = this.new(bits >> count);

    /**
     * "Unsigned" shift bits right. For signed integer values, this is an logical right
     * shift. For unsigned integer values, this is both a logical right shift and arithmetic
     * right shift.
     */
    @Op(">>>") IntNumber shiftAllRight(Int count) = this.new(bits >>> count);

    /**
     * Rotate bits left.
     */
    IntNumber rotateLeft(Int count) = this.new(bits.rotateLeft(count));

    /**
     * Rotate bits right.
     */
    IntNumber rotateRight(Int count) = this.new(bits.rotateRight(count));

    /**
     * Keep the specified number of least-significant (right-most) bit values unchanged, zeroing any
     * remaining bits. Note that for negative values, if any bits are zeroed, this will change the
     * sign of the resulting value.
     */
    IntNumber retainLSBits(Int count) = this & ~(~(zero().as(IntNumber)) << count);

    /**
     * Keep the specified number of most-significant (left-most) bit values unchanged, zeroing any
     * remaining bits.
     */
    IntNumber retainMSBits(Int count) = this & ~(~(zero().as(IntNumber)) >>> count);

    /**
     * Swap the bit ordering of this integer's bits to produce a new integer with the
     * opposite bit order.
     */
    IntNumber reverseBits() = this.new(bits.reversed());

    /**
     * Swap the byte ordering of this integer's bytes to produce a new integer with the
     * opposite byte order. This can be used to convert a little endian integer to a big endian
     * integer, and vice versa.
     */
    IntNumber reverseBytes() = this.new(toByteArray().reversed());

    // ----- Sequential interface ------------------------------------------------------------------

    @Override
    Int stepsTo(IntNumber that) = (that - this).toInt64();

    @Override
    IntNumber skip(Int steps) = this + steps;

    @Op
    @Override
    IntNumber prevValue() {
        return skip(-1);
    }

    @Op
    @Override
    IntNumber nextValue() {
        return skip(1);
    }

    // ----- conversions ---------------------------------------------------------------------------

    /**
     * Convert the integer number to a character.
     *
     * This conversion method always checks for out-of-bounds.
     *
     * @return the corresponding Char value
     *
     * @throws OutOfBounds  iff the Integer value is not in the legal Unicode codepoint range
     */
    Char toChar() = new Char(toUInt32(checkBounds = True));

    /**
     * Convert the IntNumber to a Nibble.
     *
     * @param checkBounds  pass `True` to bounds-check this value before conversion, or `False` to
     *                     blindly retain only the necessary number of least significant bits, which
     *                     may lose magnitude or change the sign of the result
     *
     * @return the `Nibble` for the least significant 4 bits of the integer value
     *
     * @throws OutOfBounds  iff `checkBounds` is `True` and the resulting value is out of the
     *                      Nibble range
     */
    @Override
    Nibble toNibble(Boolean checkBounds = False) {
        Byte byte = toByte(checkBounds);
        assert:bounds !checkBounds || byte <= 0xF;
        return Nibble.of(byte & 0xF);
    }

    /**
     * Convert the least significant 4 bits of the integer value to a hexadecimal digit (hexit).
     *
     * This method never checks for out-of-bounds.
     *
     * @return the hexit for the least significant 4 bits of the integer value
     */
    Char toHexit() = toNibble().toChar();

    @Auto
    @Override
    IntN toIntN() = new IntN(bits);

    @Override
    UIntN toUIntN() {
        assert:bounds this.sign != Negative;
        return new UIntN(bits);
    }

    @Auto
    @Override
    Float8e4 toFloat8e4();

    @Auto
    @Override
    Float8e5 toFloat8e5();

    @Auto
    @Override
    BFloat16 toBFloat16();

    @Auto
    @Override
    Float16 toFloat16();

    @Auto
    @Override
    Float32 toFloat32();

    @Auto
    @Override
    Float64 toFloat64();

    @Auto
    @Override
    Float128 toFloat128();

    @Auto
    @Override
    FloatN toFloatN() = toIntLiteral().toFloatN();

    @Auto
    @Override
    Dec32 toDec32();

    @Auto
    @Override
    Dec64 toDec64();

    @Auto
    @Override
    Dec128 toDec128();

    @Auto
    @Override
    DecN toDecN() = toIntLiteral().toDecN();

    @Override
    IntLiteral toIntLiteral() = new IntLiteral(toString());

    @Override
    FPLiteral toFPLiteral() = new FPLiteral(toString());

    /**
     * Obtain the number as an array of boolean values, each corresponding to one bit.
     *
     * @param mutability  the mutability of the resulting array
     *
     * @return the number as an array of booleans.
     */
    Boolean[] toBooleanArray() = toBitArray().toBooleanArray();

    // ----- Orderable -----------------------------------------------------------------------------

    @Override
    static <CompileType extends IntNumber> Ordered compare(CompileType value1, CompileType value2) {
        return switch (value1.sign <=> value2.sign) {
               case Lesser : Lesser;
               case Equal  : value1.magnitude <=> value2.magnitude;
               case Greater: Greater;
               };
    }

    @Override
    static <CompileType extends IntNumber> Boolean equals(CompileType value1, CompileType value2) {
        return (value1 <=> value2) == Equal;
    }

    // ----- Stringable ----------------------------------------------------------------------------

    @Override
    Int estimateStringLength() = magnitude.estimateStringLength() + (sign == Negative ? 1 : 0);

    @Override
    Appender<Char> appendTo(Appender<Char> buf) {
        if (sign == Negative) {
            buf.add('-');
        }
        return magnitude.appendTo(buf);
    }

    /**
     * Calculate the string size for the specified IntNumber and type specific size array.
     */
    protected static <IntType extends IntNumber> Int calculateStringSize(IntType n, IntType[] sizeArray) {
        for (Int index = 0; True; index++) {
            if (n <= sizeArray[index]) {
                return index + 1;
            }
        }
    }
}
