const Int64
        extends IntNumber
        default(0) {
    // ----- constants -----------------------------------------------------------------------------

    /**
     * The minimum value for an Int64.
     */
    static IntLiteral MinValue = -0x8000_0000_0000_0000;

    /**
     * The maximum value for an Int64.
     */
    static IntLiteral MaxValue =  0x7FFF_FFFF_FFFF_FFFF;

    // ----- Numeric funky interface ---------------------------------------------------------------

    @Override
    static conditional Int fixedBitLength() = (True, 64);

    @Override
    static Int64 zero() = 0;

    @Override
    static Int64 one()  = 1;

    @Override
    static conditional Range<Int64> range() = (True, MinValue..MaxValue);

    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a 64-bit signed integer number from its bitwise machine representation.
     *
     * @param bits  an array of bit values that represent this number, ordered from left-to-right,
     *              Most Significant Bit (MSB) to Least Significant Bit (LSB)
     */
    @Override
    construct(Bit[] bits) {
        assert bits.size == 64;
        super(bits);
    }

    /**
     * Construct a 64-bit signed integer number from its network-portable representation.
     *
     * @param bytes  an array of byte values that represent this number, ordered from left-to-right,
     *               as they would appear on the wire or in a file
     */
    @Override
    construct(Byte[] bytes) {
        assert bytes.size == 8;
        super(bytes);
    }

    /**
     * Construct a 64-bit signed integer number from its `String` representation.
     *
     * @param text  an integer number, in text format
     */
    @Override
    construct(String text) {
        (Boolean success, Int64 value, ParseFailure failure, Int offset) = parse(text);
        if (!success) {
            throw failure.exception(text, offset);
        }
        this.bits = value.bits;
    }

    // ----- parsing -------------------------------------------------------------------------------

    /**
     * Parse a Int64 value from the passed String.
     *
     * @param text   the string value
     * @param radix  (optional) the radix of the passed String value, in the range `2..36`
     *
     * @return True iff the passed String value represents a legal Int64 value
     * @return the parsed Int64, or zero on failure
     * @return the reason for failure, or None on success
     * @return the zero-based error offset, or the length of the text on success
     */
    static (Boolean success, Int64 value, ParseFailure failure, Int offset)
            parse(String text, Int? radix=Null) {
        return parseInt(text, radix, MinValue, MaxValue);
    }

    // ----- properties ----------------------------------------------------------------------------

    @Override
    Signum sign.get() {
        return switch (this <=> 0) {
            case Lesser : Negative;
            case Equal  : Zero;
            case Greater: Positive;
        };
    }

    @Override
    UInt64 magnitude.get() = toInt128().abs().toUInt64();

    // ----- operations ----------------------------------------------------------------------------

    @Override
    @Op("-#")
    Int64 neg() = ~this + 1;

    @Override
    @Op("+")
    Int64 add(Int64! n) = this + n;

    @Override
    @Op("-")
    Int64 sub(Int64! n) = this + ~n + 1;

    @Override
    @Op("*")
    Int64 mul(Int64! n) = this * n;

    @Override
    @Op("/")
    Int64 div(Int64! n) = this / n;

    @Override
    @Op("%")
    Int64 mod(Int64! n) = this % n;

    @Override
    Int64 abs() = this < 0 ? -this : this;

    @Override
    Int64 pow(Int64! n) {
        Int64 result = 1;

        while (n-- > 0) {
            result *= this;
        }

        return result;
    }

    // ----- Sequential interface ------------------------------------------------------------------

    @Override
    conditional Int64 next() {
        if (this < MaxValue) {
            return True, this + 1;
        }

        return False;
    }

    @Override
    conditional Int64 prev() {
        if (this > MinValue) {
            return True, this - 1;
        }

        return False;
    }

    // ----- conversions ---------------------------------------------------------------------------

    /**
     * Convert this Int64 to an Int8.
     *
     * Conversion is performed after optionally checking the bounds, by preserving the low-order 8
     * bits of this Int64.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of an Int8
     *
     * @return  an Int8 that is equivalent to this Int64
     *
     * @throws OutOfBounds if this Int64 if checkBounds is True and this Int64 does not fit within
     *         the bounds of an Int8
     */
    @Override
    Int8 toInt8(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this >= Int8.MinValue && this <= Int8.MaxValue;
        return new Int8(bits[bitLength-8 ..< bitLength]);
    }

    /**
     * Convert this Int64 to an Int16.
     *
     * Conversion is performed after optionally checking the bounds, by preserving the low-order 16
     * bits of this Int64.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of an Int16
     *
     * @return  an Int16 that is equivalent to this Int64
     *
     * @throws OutOfBounds if this Int64 if checkBounds is True and this Int64 does not fit within
     *         the bounds of an Int16
     */
    @Override
    Int16 toInt16(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this >= Int16.MinValue && this <= Int16.MaxValue;
        return new Int16(bits[bitLength-16 ..< bitLength]);
    }

    /**
     * Convert this Int64 to an Int32.
     *
     * Conversion is performed after optionally checking the bounds, by preserving the low-order 32
     * bits of this Int64.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of an Int32
     *
     * @return  an Int32 that is equivalent to this Int64
     *
     * @throws OutOfBounds if this Int64 if checkBounds is True and this Int64 does not fit within
     *         the bounds of an Int32
     */
    @Override
    Int32 toInt32(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this >= Int32.MinValue && this <= Int32.MaxValue;
        return new Int32(bits[bitLength-32 ..< bitLength]);
    }

    /**
     * Convert this Int64 to an Int64, which is effectively a no-op and returns this Int64.
     *
     * @param checkBounds  this parameter will be ignored
     *
     * @return  this Int64
     */
    @Override
    Int64 toInt64(Boolean checkBounds = False) = this;

    /**
     * Convert this Int64 to an Int128.
     *
     * Conversion is performed by sign extending this Int64 up to an Int128.
     * An Int64 will always fit within an Int128, so the checkBounds parameter is effectively ignored.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of an Int128
     *
     * @return  an Int128 that is equivalent to this Int64
     */
    @Auto
    @Override
    Int128 toInt128(Boolean checkBounds = False) = new Int128(new Bit[128](i -> bits[i < 128-bitLength ? 0 : i]));

    /**
     * Convert this Int64 to a Nibble.
     *
     * Conversion is performed after optionally checking the bounds, by preserving the low-order 4
     * bits of this Int64.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of a Nibble
     *
     * @return  a Nibble that is equivalent to this Int64
     *
     * @throws OutOfBounds if checkBounds is True and this Int64 is negative, or does not fit within
     *         the bounds of a Nibble
     */
    @Override
    Nibble toNibble(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this >= Nibble.MinValue && this <= Nibble.MaxValue;
        return new Nibble(bits[bitLength-4 ..< bitLength]);
    }

    /**
     * Convert this Int64 to a UInt8.
     *
     * Conversion is performed after optionally checking the bounds, by preserving the low-order 8
     * bits of this Int64.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of a UInt8
     *
     * @return  a UInt8 that is equivalent to this Int64
     *
     * @throws OutOfBounds if checkBounds is True and this Int64 is negative, or does not fit within
     *         the bounds of a UInt8
     */
    @Override
    UInt8 toUInt8(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this >= UInt8.MinValue && this <= UInt8.MaxValue;
        return new UInt8(bits[bitLength-8 ..< bitLength]);
    }

    /**
     * Convert this Int64 to a UInt16.
     *
     * Conversion is performed after optionally checking the bounds, by preserving the low-order 16
     * bits of this Int64.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of a UInt16
     *
     * @return  a UInt16 that is equivalent to this Int64
     *
     * @throws OutOfBounds if checkBounds is True and this Int64 is negative, or does not fit within
     *         the bounds of a UInt16
     */
    @Override
    UInt16 toUInt16(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this >= UInt16.MinValue && this <= UInt16.MaxValue;
        return new UInt16(bits[bitLength-16 ..< bitLength]);
    }

    /**
     * Convert this Int64 to a UInt32.
     *
     * Conversion is performed after optionally checking the bounds, by preserving the low-order 32
     * bits of this Int64.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of a UInt32
     *
     * @return  a UInt32 that is equivalent to this Int64
     *
     * @throws OutOfBounds if checkBounds is True and this Int64 is negative, or does not fit within
     *         the bounds of a UInt32
     */
    @Override
    UInt32 toUInt32(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this >= UInt32.MinValue && this <= UInt32.MaxValue;
        return new UInt32(bits[bitLength-32 ..< bitLength]);
    }

    /**
     * Convert this Int64 to a UInt64.
     *
     * Conversion is performed after optionally checking the bounds, by preserving the bit pattern
     * of this Int64, the high-order bit loses its function as a sign bit.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of a UInt64
     *
     * @return  a UInt64 that is equivalent to this Int64
     *
     * @throws OutOfBounds if this Int64 is negative and checkBounds is True
     */
    @Override
    UInt64 toUInt64(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this >= 0;
        return new UInt64(bits);
    }

    /**
     * Convert this Int64 to a UInt128.
     *
     * Conversion is performed after optionally checking the bounds, by sign-extending this Int64
     * to an Int128 converting to a UInt128, the high-order bit loses its function as a sign bit.
     *
     * @param checkBounds  whether to check whether the result fits within the bounds of an UInt128
     *
     * @return  a UInt128 that is equivalent to this Int64
     *
     * @throws OutOfBounds if this Int64 is negative and checkBounds is True
     */
    @Override
    UInt128 toUInt128(Boolean checkBounds = False) {
        assert:bounds !checkBounds || this >= 0;
        return new UInt128(new Bit[128](i -> (i < 128-bitLength ? 0 : bits[i])));
    }
}
