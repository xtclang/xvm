const Float128
        extends BinaryFPNumber {
        // TODO default(0.0)
    // ----- constants -----------------------------------------------------------------------------

    /**
     * The value for a positive infinity Float128.
     */
    static Float128 PositiveInfinity = new Float128(#7FFF_0000_0000_0000_0000_0000_0000_0000);

    /**
     * The value for a negative infinity Float128.
     */
    static Float128 NegativeInfinity = new Float128(#FFFF_0000_0000_0000_0000_0000_0000_0000);

    /**
     * The value for a positive NaN Float128.
     */
    static Float128 PositiveNaN = new Float128(#7FFF_FFFF_FFFF_FFFF_FFFF_FFFF_FFFF_FFFF);

    /**
     * The value for a negative NaN Float128.
     */
    static Float128 NegativeNaN = new Float128(#FFFF_FFFF_FFFF_FFFF_FFFF_FFFF_FFFF_FFFF);

    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a 128-bit binary floating point number (a "quad float") from its bitwise machine
     * representation.
     *
     * @param bits  an array of bit values that represent this number, ordered from left-to-right,
     *              Most Significant Bit (MSB) to Least Significant Bit (LSB)
     */
    @Override
    construct(Bit[] bits) {
        assert:bounds bits.size == 128;
        super(bits);
    }

    /**
     * Construct a 128-bit binary floating point number from its network-portable representation.
     *
     * @param bytes  an array of byte values that represent this number, ordered from left-to-right,
     *               as they would appear on the wire or in a file
     */
    @Override
    construct(Byte[] bytes) {
        assert:bounds bytes.size == 16;
        super(bytes);
    }

    /**
     * Construct a 128-bit binary floating point number from its `String` representation.
     *
     * @param text  a floating point number, in text format
     */
    @Override
    construct(String text) {
        (Boolean success, Float128 value, ParseFailure failure, Int offset) = parse(text);
        if (!success) {
            throw failure.exception(text, offset);
        }
        construct Float128(value.bits);
    }

    // ----- parsing -------------------------------------------------------------------------------

    /**
     * @return True iff the text represents a valid Float128
     * @return the parsed Float128, or zero on failure
     * @return the reason for failure, or None on success
     * @return the zero-based error offset, or the length of the text on success
     */
    static (Boolean success, Float128 value, ParseFailure failure, Int offset) parse(String text) {
        (Boolean ok, FPLiteral literal, ParseFailure reason, Int pos) = FPLiteral.parse(text);
        return ok, ok ? literal.toFloat128() : zero(), reason, pos;
    }

    // ----- Numeric interface ---------------------------------------------------------------------

    @Override
    static conditional Int fixedBitLength() {
        return True, 128;
    }

    @Override
    static Float128 zero() {
        return new Float128(#0000_0000_0000_0000_0000_0000_0000_0000);
    }

    @Override
    static Float128 one() {
        return 1.0;
    }

    // ----- Number operations ---------------------------------------------------------------------

    @Override
    @Op Float128 add(Float128 n) {
        TODO
    }

    @Override
    @Op Float128 sub(Float128 n) {
        TODO
    }

    @Override
    @Op Float128 mul(Float128 n) {
        TODO
    }

    @Override
    @Op Float128 div(Float128 n) {
        TODO
    }

    @Override
    @Op Float128 mod(Float128 n) {
        TODO
    }

    @Override
    Float128 abs() {
        return this < 0 ? -this : this;
    }

    @Override
    @Op Float128 neg() {
        TODO
    }

    @Override
    Float128 pow(Float128 n) {
        TODO
    }

    // ----- FPNumber properties -------------------------------------------------------------------

    @Override
    Int emax.get() {
        return 16383;
    }

    @Override
    Int emin.get() {
        return 1 - emax;
    }

    @Override
    Int bias.get() {
        return emax;
    }

    @Override
    Int significandBitLength.get() {
        return 112;
    }

    @Override
    Int exponentBitLength.get() {
        return 15;
    }

    // ----- FPNumber operations -------------------------------------------------------------------

    @Override
    (Boolean negative, Int128 significand, Int exponent) split() {
        TODO
    }

    @Override
    Float128 round(Rounding direction = TiesToAway) {
        TODO
    }

    @Override
    Float128 floor() {
        TODO
    }

    @Override
    Float128 ceil() {
        TODO
    }

    @Override
    Float128 exp() {
        TODO
    }

    @Override
    Float128 scaleByPow(Int n) {
        TODO
    }

    @Override
    Float128 log() {
        TODO
    }

    @Override
    Float128 log2() {
        TODO
    }

    @Override
    Float128 log10() {
        TODO
    }

    @Override
    Float128 sqrt() {
        TODO
    }

    @Override
    Float128 cbrt() {
        TODO
    }

    @Override
    Float128 sin() {
        TODO
    }

    @Override
    Float128 cos() {
        TODO
    }

    @Override
    Float128 tan() {
        TODO
    }

    @Override
    Float128 asin() {
        TODO
    }

    @Override
    Float128 acos() {
        TODO
    }

    @Override
    Float128 atan() {
        TODO
    }

    @Override
    Float128 atan2(Float128 y) {
        TODO
    }

    @Override
    Float128 sinh() {
        TODO
    }

    @Override
    Float128 cosh() {
        TODO
    }

    @Override
    Float128 tanh() {
        TODO
    }

    @Override
    Float128 asinh() {
        TODO
    }

    @Override
    Float128 acosh() {
        TODO
    }

    @Override
    Float128 atanh() {
        TODO
    }

    @Override
    Float128 deg2rad() {
        TODO
    }

    @Override
    Float128 rad2deg() {
        TODO
    }

    @Override
    Float128 nextUp() {
        TODO
    }

    @Override
    Float128 nextDown() {
        TODO
    }

    // ----- conversions ---------------------------------------------------------------------------

    @Override
    Int8 toInt8(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    Int16 toInt16(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    Int32 toInt32(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    Int64 toInt64(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    Int128 toInt128(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    IntN toIntN(Rounding direction = TowardZero) {
        return round(direction).toIntN();
    }

    @Override
    Nibble toNibble(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    UInt8 toUInt8(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    UInt16 toUInt16(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    UInt32 toUInt32(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    UInt64 toUInt64(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    UInt128 toUInt128(Boolean checkBounds = False, Rounding direction = TowardZero);

    @Override
    UIntN toUIntN(Rounding direction = TowardZero) {
        return round(direction).toUIntN();
    }

    @Override
    Float8e4 toFloat8e4();

    @Override
    Float8e5 toFloat8e5();

    @Override
    BFloat16 toBFloat16();

    @Override
    Float16 toFloat16();

    @Override
    Float32 toFloat32();

    @Override
    Float64 toFloat64();

    @Override
    Float128 toFloat128() {
        return this;
    }

    @Auto
    @Override
    FloatN toFloatN() {
        return new FloatN(bits);
    }

    @Override
    Dec32 toDec32();

    @Override
    Dec64 toDec64();

    @Override
    Dec128 toDec128();

    @Auto
    @Override
    DecN toDecN() {
        return toFPLiteral().toDecN();
    }
}
