const Float64
        extends BinaryFPNumber
        default(0.0) {
    // ----- constants -----------------------------------------------------------------------------

    /**
     * The value for a positive infinity Float64.
     */
    static Float64 PositiveInfinity = new Float64(#7FF0_0000_0000_0000);

    /**
     * The value for a negative infinity Float64.
     */
    static Float64 NegativeInfinity = new Float64(#FFF0_0000_0000_0000);

    /**
     * The value for a positive NaN Float64.
     */
    static Float64 PositiveNaN = new Float64(#7FFF_FFFF_FFFF_FFFF);

    /**
     * The value for a negative NaN Float64.
     */
    static Float64 NegativeNaN = new Float64(#FFFF_FFFF_FFFF_FFFF);

    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a 64-bit binary floating point number (a "double float") from its bitwise machine
     * representation.
     *
     * @param bits  an array of bit values that represent this number, ordered from left-to-right,
     *              Most Significant Bit (MSB) to Least Significant Bit (LSB)
     */
    @Override
    construct(Bit[] bits) {
        assert:bounds bits.size == 64;
        super(bits);
    }

    /**
     * Construct a 64-bit binary floating point number from its network-portable representation.
     *
     * @param bytes  an array of byte values that represent this number, ordered from left-to-right,
     *               as they would appear on the wire or in a file
     */
    @Override
    construct(Byte[] bytes) {
        assert:bounds bytes.size == 8;
        super(bytes);
    }

    /**
     * Construct a 64-bit binary floating point number from its `String` representation.
     *
     * @param text  a floating point number, in text format
     */
    @Override
    construct(String text) {
        (Boolean success, Float64 value, ParseFailure failure, Int offset) = parse(text);
        if (!success) {
            throw failure.exception(text, offset);
        }
        construct Float64(value.bits);
    }

    // ----- parsing -------------------------------------------------------------------------------

    /**
     * @return True iff the text represents a valid Float64
     * @return the parsed Float64, or zero on failure
     * @return the reason for failure, or None on success
     * @return the zero-based error offset, or the length of the text on success
     */
    static (Boolean success, Float64 value, ParseFailure failure, Int offset) parse(String text) {
        (Boolean ok, FPLiteral literal, ParseFailure reason, Int pos) = FPLiteral.parse(text);
        return ok, literal.toFloat64(), reason, pos;
    }

    // ----- Numeric funky interface ---------------------------------------------------------------

    @Override
    static conditional Int fixedBitLength() {
        return True, 64;
    }

    @Override
    static Float64 zero() {
        return 0.0;
    }

    @Override
    static Float64 one() {
        return 1.0;
    }

    // ----- Number operations ---------------------------------------------------------------------

    @Override
    @Op Float64 add(Float64 n) {
        TODO
    }

    @Override
    @Op Float64 sub(Float64 n) {
        TODO
    }

    @Override
    @Op Float64 mul(Float64 n) {
        TODO
    }

    @Override
    @Op Float64 div(Float64 n) {
        TODO
    }

    @Override
    @Op Float64 mod(Float64 n) {
        TODO
    }

    @Override
    Float64 abs() {
        return this < 0 ? -this : this;
    }

    @Override
    @Op Float64 neg() {
        TODO
    }

    @Override
    Float64 pow(Float64 n) {
        TODO
    }

    // ----- FPNumber properties -------------------------------------------------------------------

    @Override
    Int emax.get() {
        return 1023;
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
        return 52;
    }

    @Override
    Int exponentBitLength.get() {
        return 11;
    }

    // ----- FPNumber operations -------------------------------------------------------------------

    @Override
    (Boolean negative, Int significand, Int exponent) split() {
        TODO
    }

    @Override
    Float64 round(Rounding direction = TiesToAway) {
        TODO
    }

    @Override
    Float64 floor() {
        TODO
    }

    @Override
    Float64 ceil() {
        TODO
    }

    @Override
    Float64 exp() {
        TODO
    }

    @Override
    Float64 scaleByPow(Int n) {
        TODO
    }

    @Override
    Float64 log() {
        TODO
    }

    @Override
    Float64 log2() {
        TODO
    }

    @Override
    Float64 log10() {
        TODO
    }

    @Override
    Float64 sqrt() {
        TODO
    }

    @Override
    Float64 cbrt() {
        TODO
    }

    @Override
    Float64 sin() {
        TODO
    }

    @Override
    Float64 cos() {
        TODO
    }

    @Override
    Float64 tan() {
        TODO
    }

    @Override
    Float64 asin() {
        TODO
    }

    @Override
    Float64 acos() {
        TODO
    }

    @Override
    Float64 atan() {
        TODO
    }

    @Override
    Float64 atan2(Float64 y) {
        TODO
    }

    @Override
    Float64 sinh() {
        TODO
    }

    @Override
    Float64 cosh() {
        TODO
    }

    @Override
    Float64 tanh() {
        TODO
    }

    @Override
    Float64 asinh() {
        TODO
    }

    @Override
    Float64 acosh() {
        TODO
    }

    @Override
    Float64 atanh() {
        TODO
    }

    @Override
    Float64 deg2rad() {
        TODO
    }

    @Override
    Float64 rad2deg() {
        TODO
    }

    @Override
    Float64 nextUp() {
        TODO
    }

    @Override
    Float64 nextDown() {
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
    Float64 toFloat64() {
        return this;
    }

    @Auto
    @Override
    Float128 toFloat128();

    @Auto
    @Override
    FloatN toFloatN() {
        return new FloatN(bits);
    }

    @Override
    Dec32 toDec32();

    @Override
    Dec64 toDec64();

    @Auto
    @Override
    Dec128 toDec128();

    @Auto
    @Override
    DecN toDecN() {
        return toFPLiteral().toDecN();
    }
}
