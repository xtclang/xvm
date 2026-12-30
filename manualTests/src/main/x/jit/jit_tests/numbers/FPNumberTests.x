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
        testSigns();
        testSignedZeros();
        testPiConversions();
        testGenericDecimalEquality(Dec32:1.0, Dec32:1.00);
        testDecimalHashCode();
        testFloat16toArray();
        testFloat16ConstantLoading();
        testFloat16Rounding();
        testFloat16Storage();
    }

    void test(Number n) {
        Int32 i2 = n.toInt32();
        assert i2 == 100;
    }

    void testSigns() {
        checkSigns(Float8e4:1.5, Float8e4:-1.5);
        checkSigns(Float8e5:1.5, Float8e5:-1.5);
        checkSigns(BFloat16:1.5, BFloat16:-1.5);
        checkSigns(Float16:1.5, Float16:-1.5);
        checkSigns(Float32:1.5, Float32:-1.5);
        checkSigns(Float64:1.5, Float64:-1.5);

        checkSigns(Dec32:1.5, Dec32:-1.5);
        checkSigns(Dec64:1.5, Dec64:-1.5);
        checkSigns(Dec128:1.5, Dec128:-1.5);

        checkSigns(Float8e4.PositiveNaN, Float8e4.NegativeNaN);
        checkSigns(Float8e5.PositiveNaN, Float8e5.NegativeNaN);
        checkSigns(BFloat16.PositiveNaN, BFloat16.NegativeNaN);
        checkSigns(Float8e5.PositiveInfinity, Float8e5.NegativeInfinity);
        checkSigns(BFloat16.PositiveInfinity, BFloat16.NegativeInfinity);
    }

    void checkSigns(FPNumber positive, FPNumber negative) {
        assert positive.sign == Positive;
        assert !positive.negative;
        assert negative.sign == Negative;
        assert negative.negative;
    }

    void testSignedZeros() {
        checkZeros(Float8e4.zero(), -Float8e4.zero());
        checkZeros(Float8e5.zero(), -Float8e5.zero());
        checkZeros(BFloat16.zero(), -BFloat16.zero());
        checkZeros(Float16.zero(), -Float16.zero());
        checkZeros(Float32.zero(), -Float32.zero());
        checkZeros(Float64.zero(), -Float64.zero());
    }

    void checkZeros(FPNumber plus, FPNumber minus) {
        assert plus.sign == Zero && !plus.negative;
        assert minus.sign == Zero && minus.negative;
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

    void testFloat16Storage() {
        // a load and store must not quiet a signaling NaN or change its payload
        Byte[] halfBits  = [0xFC, 0x01];
        Byte[] brainBits = [0xFF, 0x81];
        Float16  half  = new Float16(halfBits);
        BFloat16 brain = new BFloat16(brainBits);
        assert half.NaN && brain.NaN;
        Float16[]  halves = new Float16[5](half);
        BFloat16[] brains = new BFloat16[5](brain);
        Byte[] halfBytes  = halves[4].toByteArray();
        Byte[] brainBytes = brains[4].toByteArray();
        assert halfBytes[0] == 0xFC && halfBytes[1] == 0x01;
        assert brainBytes[0] == 0xFF && brainBytes[1] == 0x81;

        Float16  h = -2.5;
        BFloat16 b = -2.5;
        assert h < -1.0 && b < -1.0;
        assert h.abs() == 2.5 && b.abs() == 2.5;
        assert h - 1.0 == -3.5 && b - 1.0 == -3.5;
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
        assert Dec32.one().precision == 26;
        testPrecisionDecimalFPNumber(Dec32.one(), 26);
        assert Dec64.one().precision == 56;
        testPrecisionDecimalFPNumber(Dec64.one(), 56);
        assert Dec128.one().precision == 116;
        testPrecisionDecimalFPNumber(Dec128.one(), 116);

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
        assert Dec32.one().significandBitLength == 25;
        testSignificandBitLengthDecimalFPNumber(Dec32.one(), 25);
        assert Dec64.one().significandBitLength == 55;
        testSignificandBitLengthDecimalFPNumber(Dec64.one(), 55);
        assert Dec128.one().significandBitLength == 115;
        testSignificandBitLengthDecimalFPNumber(Dec128.one(), 115);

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
