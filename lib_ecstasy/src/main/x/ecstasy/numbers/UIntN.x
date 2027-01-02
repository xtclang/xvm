/**
 * An unsigned integer with a power-of-2 number of bits (at least 8).
 */
const UIntN
        extends UIntNumber
        default(0) {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a variable-length unsigned integer number from its bitwise machine representation.
     *
     * @param bits  an array of bit values that represent this number, ordered from left-to-right,
     *              Most Significant Bit (MSB) to Least Significant Bit (LSB)
     */
    @Override
    construct(Bit[] bits) {
        if (bits.size & 0b111 != 0) {
            // force the bit array to be a size that can be divided into bytes
            bits = bits.toUIntN().bits;
        }
        super(bits);
    }

    /**
     * Construct a variable-length unsigned integer number from its network-portable representation.
     *
     * @param bytes  an array of byte values that represent this number, ordered from left-to-right,
     *               as they would appear on the wire or in a file
     */
    @Override
    construct(Byte[] bytes) {
        assert bytes.size >= 1;
        super(bytes);
    }

    /**
     * Construct a variable-length unsigned integer number from its `String` representation.
     *
     * @param text  an integer number, in text format
     */
    @Override
    construct(String text) {
        (Boolean success, UIntN value, ParseFailure failure, Int offset) = parse(text);
        if (!success) {
            throw failure.exception(text, offset);
        }
        this.bits = value.bits;
    }

    // ----- parsing -------------------------------------------------------------------------------

    /**
     * Parse an UIntN value from the passed String.
     *
     * @param text   the string value
     * @param radix  (optional) the radix of the passed String value, in the range `2..36`
     *
     * @return True iff the passed String value represents a legal UIntN value
     * @return the parsed UIntN, or zero on failure
     * @return the reason for failure, or None on success
     * @return the zero-based error offset, or the length of the text on success
     */
    static (Boolean success, UIntN value, ParseFailure failure, Int offset)
            parse(String text, Int? radix=Null) {
        (Boolean ok, IntN n, ParseFailure reason, Int pos) =
                parseWide(text, radix, True, 0, 0);
        return ok, n.toUIntN(), reason, pos;
    }

    // ----- Numeric funky interface ---------------------------------------------------------------

    @Override
    static UIntN zero() {
        return 0;
    }

    @Override
    static UIntN one() {
        return 1;
    }

    // ----- properties ----------------------------------------------------------------------------

    @Override
    Signum sign.get() {
        return this == 0 ? Zero : Positive;
    }

    // ----- operations ----------------------------------------------------------------------------

    @Override
    @Op("+")
    UIntN add(UIntN! n) {
        return this + n;
    }

    @Override
    @Op("-")
    UIntN sub(UIntN! n) {
        return this - n;
    }

    @Override
    @Op("*")
    UIntN mul(UIntN! n) {
        return this * n;
    }

    @Override
    @Op("/")
    UIntN div(UIntN! n) {
        return this / n;
    }

    @Override
    @Op("%")
    UIntN mod(UIntN! n) {
        return this % n;
    }

    @Override
    UIntN pow(UIntN! n) {
        UIntN result = 1;

        while (n-- > 0) {
            result *= this;
        }

        return result;
    }

    // ----- Sequential interface ------------------------------------------------------------------

    @Override
    conditional UIntN next() {
        return True, this + 1;
    }

    @Override
    conditional UIntN prev() {
        if (this > 0) {
            return True, this - 1;
        }

        return False;
    }

    // ----- conversions ---------------------------------------------------------------------------

    @Override
    Int8 toInt8(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= Int8.MaxValue;
        return bitLength < 8
                ? new Int8(new Bit[8](i -> i < 8-bitLength ? 0 : bits[i]))
                : new Int8(bits[bitLength-8 ..< bitLength]);
    }

    @Override
    Int16 toInt16(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= Int16.MaxValue;
        return bitLength < 16
                ? new Int16(new Bit[16](i -> i < 16-bitLength ? 0 : bits[i]))
                : new Int16(bits[bitLength-16 ..< bitLength]);
    }

    @Override
    Int32 toInt32(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= Int32.MaxValue;
        return bitLength < 32
                ? new Int32(new Bit[32](i -> i < 32-bitLength ? 0 : bits[i]))
                : new Int32(bits[bitLength-32 ..< bitLength]);
    }

    @Override
    Int64 toInt64(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= Int64.MaxValue;
        return bitLength < 64
                ? new Int64(new Bit[64](i -> i < 64-bitLength ? 0 : bits[i]))
                : new Int64(bits[bitLength-64 ..< bitLength]);
    }

    @Override
    Int128 toInt128(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= Int128.MaxValue;
        return bitLength < 128
                ? new Int128(new Bit[128](i -> i < 128-bitLength ? 0 : bits[i]))
                : new Int128(bits[bitLength-128 ..< bitLength]);
    }

    @Override
    Nibble toNibble(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= Nibble.MaxValue;
        return bitLength < 4
                ? new Nibble(new Bit[4](i -> i < 4-bitLength ? 0 : bits[i]))
                : new Nibble(bits[bitLength-4 ..< bitLength]);
    }

    @Override
    UInt8 toUInt8(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= UInt8.MaxValue;
        return bitLength < 8
                ? new UInt8(new Bit[8](i -> i < 8-bitLength ? 0 : bits[i]))
                : new UInt8(bits[bitLength-8 ..< bitLength]);
    }

    @Override
    UInt16 toUInt16(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= UInt16.MaxValue;
        return bitLength < 16
                ? new UInt16(new Bit[16](i -> i < 16-bitLength ? 0 : bits[i]))
                : new UInt16(bits[bitLength-16 ..< bitLength]);
    }

    @Override
    UInt32 toUInt32(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= UInt32.MaxValue;
        return bitLength < 32
                ? new UInt32(new Bit[32](i -> i < 32-bitLength ? 0 : bits[i]))
                : new UInt32(bits[bitLength-32 ..< bitLength]);
    }

    @Override
    UInt64 toUInt64(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= UInt64.MaxValue;
        return bitLength < 64
                ? new UInt64(new Bit[64](i -> i < 64-bitLength ? 0 : bits[i]))
                : new UInt64(bits[bitLength-64 ..< bitLength]);
    }

    @Override
    UInt128 toUInt128(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this <= UInt64.MaxValue;
        return bitLength < 128
                ? new UInt128(new Bit[128](i -> i < 128-bitLength ? 0 : bits[i]))
                : new UInt128(bits[bitLength-128 ..< bitLength]);
    }

    @Override
    UIntN toUIntN() = this;

    // ----- Stringable implementation -------------------------------------------------------------

    @Override
    Int estimateStringLength() {
        if (this <= UInt64.MaxValue) {
            return toUInt64().estimateStringLength();
        }

        static UIntN chunkVal = 10_000_000_000_000_000_000;
        static Int   chunkLen = 19;

        UIntN left     = this;
        Int   rightLen = 0;
        do {
            (left, _) = left /% chunkVal;
            rightLen += chunkLen;
        } while (left > UInt64.MaxValue);
        return left.toUInt64().estimateStringLength() + rightLen;
    }

    @Override
    Appender<Char> appendTo(Appender<Char> buf) {
        if (this <= UInt64.MaxValue) {
            return toUInt64().appendTo(buf);
        }

        static UIntN chunkVal = 10_000_000_000_000_000_000;
        (UIntN dividend, UIntN remainder) = this /% chunkVal;
        dividend.appendTo(buf);
        return remainder.appendTo(buf);
    }
}
