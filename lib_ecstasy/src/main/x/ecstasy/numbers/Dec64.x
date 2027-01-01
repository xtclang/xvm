const Dec64
        extends DecimalFPNumber
        default(0.0) {
    // ----- constants -----------------------------------------------------------------------------

    /**
     * The value for a positive infinity Dec64.
     */
    static Dec64 PositiveInfinity = new Dec64(#7800_0000_0000_0000);

    /**
     * The value for a negative infinity Dec64.
     */
    static Dec64 NegativeInfinity = new Dec64(#F800_0000_0000_0000);

    /**
     * The value for a positive NaN Dec64.
     */
    static Dec64 PositiveNaN = new Dec64(#7C00_0000_0000_0000);

    /**
     * The value for a negative NaN Dec64.
     */
    static Dec64 NegativeNaN = new Dec64(#FC00_0000_0000_0000);

    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a 64-bit decimal floating point number from its bitwise machine representation.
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
     * Construct a 64-bit decimal floating point number from its network-portable representation.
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
     * Construct a 64-bit decimal floating point number from its `String` representation.
     *
     * @param text  a floating point number, in text format
     */
    @Override
    construct(String text) {
        (Boolean success, Dec64 value, ParseFailure failure, Int offset) = parse(text);
        if (!success) {
            throw failure.exception(text, offset);
        }
        construct Dec64(value.bits);
    }

    // ----- parsing -------------------------------------------------------------------------------

    /**
     * @return True iff the text represents a valid Dec64
     * @return the parsed Dec64, or zero on failure
     * @return the reason for failure, or None on success
     * @return the zero-based error offset, or the length of the text on success
     */
    static (Boolean success, Dec64 value, ParseFailure failure, Int offset) parse(String text) {
        (Boolean ok, FPLiteral literal, ParseFailure reason, Int pos) = FPLiteral.parse(text);
        return ok, literal.toDec64(), reason, pos;
    }

    // ----- Numeric funky interface ---------------------------------------------------------------

    @Override
    static conditional Int fixedBitLength() {
        return True, 64;
    }

    @Override
    static Dec64 zero() {
        return 0.0;
    }

    @Override
    static Dec64 one() {
        return 1.0;
    }

    // ----- Number operations ---------------------------------------------------------------------

    @Override
    @Op Dec64 add(Dec64 n) {
        TODO
    }

    @Override
    @Op Dec64 sub(Dec64 n) {
        TODO
    }

    @Override
    @Op Dec64 mul(Dec64 n) {
        TODO
    }

    @Override
    @Op Dec64 div(Dec64 n) {
        TODO
    }

    @Override
    @Op Dec64 mod(Dec64 n) {
        TODO
    }

    @Override
    Dec64 abs() {
        return this < 0 ? -this : this;
    }

    @Override
    @Op Dec64 neg() {
        TODO
    }

    @Override
    Dec64 pow(Dec64 n) {
        TODO
    }

    // ----- FPNumber properties -------------------------------------------------------------------

    @Override
    @RO Int emax.get() {
        return 384;
    }

    @Override
    Int emin.get() {
        return 1 - emax;
    }

    @Override
    Int bias.get() {
        return 398;
    }

    // ----- FPNumber operations -------------------------------------------------------------------

    @Override
    (Boolean negative, Int significand, Int exponent) split() {
        TODO
    }

    @Override
    Dec64 round(Rounding direction = TiesToAway) {
        TODO
    }

    @Override
    Dec64 floor() {
        TODO
    }

    @Override
    Dec64 ceil() {
        TODO
    }

    @Override
    Dec64 exp() {
        TODO
    }

    @Override
    Dec64 scaleByPow(Int n) {
        TODO
    }

    @Override
    Dec64 log() {
        TODO
    }

    @Override
    Dec64 log2() {
        TODO
    }

    @Override
    Dec64 log10() {
        TODO
    }

    @Override
    Dec64 sqrt() {
        TODO
    }

    @Override
    Dec64 cbrt() {
        TODO
    }

    @Override
    Dec64 sin() {
        TODO
    }

    @Override
    Dec64 cos() {
        TODO
    }

    @Override
    Dec64 tan() {
        TODO
    }

    @Override
    Dec64 asin() {
        TODO
    }

    @Override
    Dec64 acos() {
        TODO
    }

    @Override
    Dec64 atan() {
        TODO
    }

    @Override
    Dec64 atan2(Dec64 y) {
        TODO
    }

    @Override
    Dec64 sinh() {
        TODO
    }

    @Override
    Dec64 cosh() {
        TODO
    }

    @Override
    Dec64 tanh() {
        TODO
    }

    @Override
    Dec64 asinh() {
        TODO
    }

    @Override
    Dec64 acosh() {
        TODO
    }

    @Override
    Dec64 atanh() {
        TODO
    }

    @Override
    Dec64 deg2rad() {
        TODO
    }

    @Override
    Dec64 rad2deg() {
        TODO
    }

    @Override
    Dec64 nextUp() {
        TODO
    }

    @Override
    Dec64 nextDown() {
        TODO
    }

    // ----- conversions ---------------------------------------------------------------------------

    @Auto
    @Override
    Float128 toFloat128();

    @Override
    Dec64 toDec64() = this;

    @Auto
    @Override
    Dec128 toDec128();
}
