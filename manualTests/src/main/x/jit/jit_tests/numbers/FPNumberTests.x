import ecstasy.numbers.BinaryFPNumber;
import ecstasy.numbers.DecimalFPNumber;

class FPNumberTests {

    void run() {
        testExponentBitLength();
        testPrecision();
        testRadix();
        testSignificandBitLength();
        testEMax();
        testEMin();
        testBias();
        testPiConversions();
        testGenericDecimalEquality(Dec32:1.0, Dec32:1.00);
        testDecimalHashCode();
        testBinaryFields(-3.5, -3.5, -3.5, -3.5);
        testMagnitudes(-3.5, -3.5, -3.5, -3.5, -3.5);
        testFloat16toArray();
        testFloat16ConstantLoading();
        testFloat16Rounding();
    }

    void test(Number n) {
        Int32 i2 = n.toInt32();
        assert i2 == 100;
    }

    void testPiConversions() {
        Float16 pi16 = FPNumber.PI;
        Float32 pi32 = FPNumber.PI;
        Float64 pi64 = FPNumber.PI;
        Dec64   piDec = FPNumber.PI;

        assert pi16 > 3.0 && pi16 < 3.2;
        assert pi32 > 3.0 && pi32 < 3.2;
        assert pi64 > 3.0 && pi64 < 3.2;
        assert piDec > 3.0 && piDec < 3.2;
    }

    <T extends DecimalFPNumber> void testGenericDecimalEquality(T a, T b) {
        assert a == b;
    }

    void testDecimalHashCode() {
        Dec32 a32 = 1.0;
        Dec32 b32 = 1.00;
        assert a32 == b32 && a32.hashCode() == b32.hashCode();

        Dec64 a64 = 1.0;
        Dec64 b64 = 1.00;
        assert a64 == b64 && a64.hashCode() == b64.hashCode();

        Dec128 a128 = 1.0;
        Dec128 b128 = 1.00;
        assert a128 == b128 && a128.hashCode() == b128.hashCode();

        assert (Dec64:0.0).hashCode() == (Dec64:-0.000).hashCode();
        assert Dec64.PositiveNaN.hashCode() == Dec64.NegativeNaN.hashCode();
    }

    void testBinaryFields(Float16 f16, BFloat16 bf16, Float32 f32, Float64 f64) {
        // -3.5 = -1.11₂ × 2¹. The stored exponent is the bias plus one.
        assert f16.exponent.toInt()  == 16   && f16.significand.toInt()  == 0x300;
        assert bf16.exponent.toInt() == 128  && bf16.significand.toInt() == 0x60;
        assert f32.exponent.toInt()  == 128  && f32.significand.toInt()  == 0x600000;
        assert f64.exponent.toInt()  == 1024 && f64.significand.toInt()  == 0xC000000000000;
    }

    void testMagnitudes(Float8e4 e4, Float8e5 e5, Dec32 d32, Dec64 d64, Dec128 d128) {
        assert e4.abs()   == -e4   && !e4.magnitude.negative;
        assert e5.abs()   == -e5   && !e5.magnitude.negative;
        assert d32.abs()  == -d32  && !d32.magnitude.negative;
        assert d64.abs()  == -d64  && !d64.magnitude.negative;
        assert d128.abs() == -d128 && !d128.magnitude.negative;
    }

    void testFloat16toArray() {
        Float16 value = 4.2;

        assert new Float16(value.toBitArray()) == value;
        assert new Float16(value.toByteArray()) == value;
    }

    void testFloat16ConstantLoading() {
        Float16 value = 4;
        assert value.toFloat64() == 4.0;
    }

    void testFloat16Rounding() {
        Float16 three = 3;
        Float16 four  = 4;

        Float16 positive = 3.8;
        assert positive.round() == four;
        assert positive.floor() == three;
        assert positive.ceil() == four;
        assert positive.round(TowardZero) == three;

        Float16 negative = -3.8;
        assert negative.round() == -four;
        assert negative.floor() == -four;
        assert negative.ceil() == -three;
        assert negative.round(TowardZero) == -three;
    }

    void testExponentBitLength() {
        assert Dec32.one().exponentBitLength == 6;
        testExponentBitLengthDecimalFPNumber(Dec32.one(), 6);
        assert Dec64.one().exponentBitLength == 8;
        testExponentBitLengthDecimalFPNumber(Dec64.one(), 8);
        assert Dec128.one().exponentBitLength == 12;
        testExponentBitLengthDecimalFPNumber(Dec128.one(), 12);

        assert Float16.one().exponentBitLength == 5;
        testExponentBitLengthBinaryFPNumber(Float16.one(), 5);
        assert Float32.one().exponentBitLength == 8;
        testExponentBitLengthBinaryFPNumber(Float32.one(), 8);
        assert Float64.one().exponentBitLength == 11;
        testExponentBitLengthBinaryFPNumber(Float64.one(), 11);
    }

    void testExponentBitLengthFPNumber(FPNumber n, Int expected) {
        assert n.exponentBitLength == expected;
    }

    void testExponentBitLengthBinaryFPNumber(BinaryFPNumber n, Int expected) {
        assert n.exponentBitLength == expected;
        testExponentBitLengthFPNumber(n, expected);
    }

    void testExponentBitLengthDecimalFPNumber(DecimalFPNumber n, Int expected) {
        assert n.exponentBitLength == expected;
        testExponentBitLengthFPNumber(n, expected);
    }

    void testPrecision() {
        assert Dec32.one().precision == 7;
        testPrecisionDecimalFPNumber(Dec32.one(), 7);
        assert Dec64.one().precision == 16;
        testPrecisionDecimalFPNumber(Dec64.one(), 16);
        assert Dec128.one().precision == 34;
        testPrecisionDecimalFPNumber(Dec128.one(), 34);

        assert Float16.one().precision == 11;
        testPrecisionBinaryFPNumber(Float16.one(), 11);
        assert Float32.one().precision == 24;
        testPrecisionBinaryFPNumber(Float32.one(), 24);
        assert Float64.one().precision == 53;
        testPrecisionBinaryFPNumber(Float64.one(), 53);
    }

    void testPrecisionFPNumber(FPNumber n, Int expected) {
        assert n.precision == expected;
    }

    void testPrecisionBinaryFPNumber(BinaryFPNumber n, Int expected) {
        assert n.precision == expected;
        testPrecisionFPNumber(n, expected);
    }

    void testPrecisionDecimalFPNumber(DecimalFPNumber n, Int expected) {
        assert n.precision == expected;
        testPrecisionFPNumber(n, expected);
    }

    void testRadix() {
        assert Dec32.one().radix == 10;
        testRadixDecimalFPNumber(Dec32.one(), 10);
        assert Dec64.one().radix == 10;
        testRadixDecimalFPNumber(Dec64.one(), 10);
        assert Dec128.one().radix == 10;
        testRadixDecimalFPNumber(Dec128.one(), 10);

        assert Float16.one().radix == 2;
        testRadixBinaryFPNumber(Float16.one(), 2);
        assert Float32.one().radix == 2;
        testRadixBinaryFPNumber(Float32.one(), 2);
        assert Float64.one().radix == 2;
        testRadixBinaryFPNumber(Float64.one(), 2);
    }

    void testRadixFPNumber(FPNumber n, Int expected) {
        assert n.radix == expected;
    }

    void testRadixBinaryFPNumber(BinaryFPNumber n, Int expected) {
        assert n.radix == expected;
        testRadixFPNumber(n, expected);
    }

    void testRadixDecimalFPNumber(DecimalFPNumber n, Int expected) {
        assert n.radix == expected;
        testRadixFPNumber(n, expected);
    }

    void testSignificandBitLength() {
        assert Dec32.one().significandBitLength == 20;
        testSignificandBitLengthDecimalFPNumber(Dec32.one(), 20);
        assert Dec64.one().significandBitLength == 50;
        testSignificandBitLengthDecimalFPNumber(Dec64.one(), 50);
        assert Dec128.one().significandBitLength == 110;
        testSignificandBitLengthDecimalFPNumber(Dec128.one(), 110);

        assert Float16.one().significandBitLength == 10;
        testSignificandBitLengthBinaryFPNumber(Float16.one(), 10);
        assert Float32.one().significandBitLength == 23;
        testSignificandBitLengthBinaryFPNumber(Float32.one(), 23);
        assert Float64.one().significandBitLength == 52;
        testSignificandBitLengthBinaryFPNumber(Float64.one(), 52);
    }

    void testSignificandBitLengthFPNumber(FPNumber n, Int expected) {
        assert n.significandBitLength == expected;
    }

    void testSignificandBitLengthBinaryFPNumber(BinaryFPNumber n, Int expected) {
        assert n.significandBitLength == expected;
        testSignificandBitLengthFPNumber(n, expected);
    }

    void testSignificandBitLengthDecimalFPNumber(DecimalFPNumber n, Int expected) {
        assert n.significandBitLength == expected;
        testSignificandBitLengthFPNumber(n, expected);
    }

    void testEMax() {
        assert Dec32.one().emax == 96;
        testEMaxDecimalFPNumber(Dec32.one(), 96);
        assert Dec64.one().emax == 384;
        testEMaxDecimalFPNumber(Dec64.one(), 384);
        assert Dec128.one().emax == 6144;
        testEMaxDecimalFPNumber(Dec128.one(), 6144);

        assert Float16.one().emax == 15;
        testEMaxBinaryFPNumber(Float16.one(), 15);
        assert Float32.one().emax == 127;
        testEMaxBinaryFPNumber(Float32.one(), 127);
        assert Float64.one().emax == 1023;
        testEMaxBinaryFPNumber(Float64.one(), 1023);
    }

    void testEMaxFPNumber(FPNumber n, Int expected) {
        assert n.emax.toInt() == expected;
    }

    void testEMaxBinaryFPNumber(BinaryFPNumber n, Int expected) {
        assert n.emax.toInt() == expected;
        testEMaxFPNumber(n, expected);
    }

    void testEMaxDecimalFPNumber(DecimalFPNumber n, Int expected) {
        assert n.emax.toInt() == expected;
        testEMaxFPNumber(n, expected);
    }

    void testEMin() {
        assert Dec32.one().emin == -95;
        testEMinDecimalFPNumber(Dec32.one(), -95);
        assert Dec64.one().emin == -383;
        testEMinDecimalFPNumber(Dec64.one(), -383);
        assert Dec128.one().emin == -6143;
        testEMinDecimalFPNumber(Dec128.one(), -6143);

        assert Float16.one().emin == -14;
        testEMinBinaryFPNumber(Float16.one(), -14);
        assert Float32.one().emin == -126;
        testEMinBinaryFPNumber(Float32.one(), -126);
        assert Float64.one().emin == -1022;
        testEMinBinaryFPNumber(Float64.one(), -1022);
    }

    void testEMinFPNumber(FPNumber n, Int expected) {
        assert n.emin.toInt() == expected;
    }

    void testEMinBinaryFPNumber(BinaryFPNumber n, Int expected) {
        assert n.emin.toInt() == expected;
        testEMinFPNumber(n, expected);
    }

    void testEMinDecimalFPNumber(DecimalFPNumber n, Int expected) {
        assert n.emin.toInt() == expected;
        testEMinFPNumber(n, expected);
    }

    void testBias() {
        assert Dec32.one().bias == 101;
        testBiasDecimalFPNumber(Dec32.one(), 101);
        assert Dec64.one().bias == 398;
        testBiasDecimalFPNumber(Dec64.one(), 398);
        assert Dec128.one().bias == 6176;
        testBiasDecimalFPNumber(Dec128.one(), 6176);

        assert Float16.one().bias == 15;
        testBiasBinaryFPNumber(Float16.one(), 15);
        assert Float32.one().bias == 127;
        testBiasBinaryFPNumber(Float32.one(), 127);
        assert Float64.one().bias == 1023;
        testBiasBinaryFPNumber(Float64.one(), 1023);
    }

    void testBiasFPNumber(FPNumber n, Int expected) {
        assert n.bias.toInt() == expected;
    }

    void testBiasBinaryFPNumber(BinaryFPNumber n, Int expected) {
        assert n.bias.toInt() == expected;
        testBiasFPNumber(n, expected);
    }

    void testBiasDecimalFPNumber(DecimalFPNumber n, Int expected) {
        assert n.bias.toInt() == expected;
        testBiasFPNumber(n, expected);
    }

}
