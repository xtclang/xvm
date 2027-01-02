/**
 * Compare floating-point and literal String constructors with their parsers.
 */
class FloatingParsingTests {
    void run() {
        checkFloat8e4("1.062500000000001", 1.125);
        checkFloat8e4("-0.0", -0.0);
        checkFloat8e5("1.125000000000001", 1.25);
        checkFloat8e5("-0.0", -0.0);
        checkFloat16("1.000488281250001", 1.0009765625);
        checkFloat16("-0.0", -0.0);
        checkBFloat16("1.003906250000001", 1.0078125);
        checkBFloat16("-0.0", -0.0);
        checkFloat32("-1_024.5", -1024.5);
        checkFloat32("-0.0", -0.0);
        checkFloat64("+0x1.8p4", 24.0);
        checkFloat64("-0.0", -0.0);
        checkFloat128("0x1.0000_0000_0000_0000_0000_0000_0001p0", Float128.one().nextUp());
        checkFloat128("-0.0", -0.0);
        checkDec32("-1234.567", -1234.567);
        checkDec32("-0.0", -0.0);
        checkDec64("1234567890123456", 1234567890123456);
        checkDec64("-0.0", -0.0);
        checkDec128("1234567890123456789012345678901234", 1234567890123456789012345678901234);
        checkDec128("-0.0", -0.0);
        checkDec32("0x1.8p1", 3);
        checkDec64("-Infinity", Dec64.NegativeInfinity);
        checkFloat64("Infinity", Float64.PositiveInfinity);
        assert Float32 nan := Float32.parse("NaN");
        assert nan.NaN && new Float32("NaN").NaN;
        testVariable();
        testLiterals();
        testParseFailures();
    }

    void testParseFailures() {
        (Boolean ok, IntLiteral i, Number.ParseFailure reason, Int offset) =
                IntLiteral.parse("0b2");
        assert !ok && i.toInt64() == 0 && reason == InvalidDigit && offset == 2;
        assert !IntLiteral.parse("123!");

        FPLiteral f;
        (ok, f, reason, offset) = FPLiteral.parse("1e-");
        assert !ok && f.toFloat64() == 0.0 && reason == InvalidFormat && offset == 3;

        Float16 half;
        (ok, half, reason, offset) = Float16.parse("1._0");
        assert !ok && half == 0.0 && reason == InvalidFormat && offset == 2;

        Float128 quad;
        (ok, quad, reason, offset) = Float128.parse("1e65537");
        assert !ok && quad == 0.0 && reason == OutOfRange && offset == 6;

        (ok, f, reason, offset) = FPLiteral.parse("1e65537!");
        assert !ok && reason == InvalidDigit && offset == 7;

        try {
            FPLiteral n = new FPLiteral("1e65537");
            assert as "expected OutOfBounds for an unsupported exponent";
        } catch (OutOfBounds e) {
        }

        FloatN variable;
        (ok, variable, reason, offset) = FloatN.parse("1e+");
        assert !ok && variable.toBitArray().toUInt16() == 0;
        assert reason == InvalidFormat && offset == 3;

        DecN dec;
        (ok, dec, reason, offset) = DecN.parse("1e-");
        assert !ok && dec == new DecN("0") && reason == InvalidFormat && offset == 3;

        Dec128 d;
        (ok, d, reason, offset) = Dec128.parse("1.25");
        assert ok && d == 1.25 && reason == None && offset == 4;
    }

    void testVariable() {
        assert new FloatN("1.5").toBitArray().toUInt16() == 0x3E00;
        assert new FloatN("0.1").toBitArray().toUInt64() == 0x3FB9_9999_9999_999A;
        assert new DecN("1.5").toBitArray().toUInt32() == 0x3200_000F;
        assert new FloatN("-0") != new FloatN("0");
        assert new DecN("-0") != new DecN("0");

        checkFloatN("1.5", 16);
        checkFloatN("0x1p-24", 16);
        checkFloatN("0x1p-25", 32);
        checkFloatN("65537", 32);
        checkFloatN("0.1", 64);
        checkFloatN("0.123456789012345678901234567890", 128);
        checkFloatN("0x1p-16494", 128);
        checkFloatN("0x1.00000000000000000000000000001", 256);
        checkFloatN("0x1.000000000000000000000000000000000000000000000000000000000001", 512);

        checkDecN("1.5", 32);
        checkDecN("1e96", 32);
        checkDecN("1e97", 64);
        checkDecN("10e-102", 32);
        checkDecN("1e-102", 64);
        checkDecN("10000000", 32);
        checkDecN("12345678", 64);
        checkDecN("1e400", 128);
        checkDecN("12345678901234567890123456789012345", 256);
        checkDecN("12345678901234567890123456789012345678901234567890123456789012345678901", 512);
    }

    void testLiterals() {
        assert IntLiteral i := IntLiteral.parse("-0xFF");
        assert i.toString() == "-0xFF";
        assert i.toInt64() == -255 && i == new IntLiteral("-0xFF");
        assert !IntLiteral.parse("0x");
        assert !IntLiteral.parse("1KiBx");
        assert IntLiteral scaled := IntLiteral.parse("+2KiB");
        assert scaled.toInt64() == 2048 && scaled.toString() == "+2KiB";
        assert new IntLiteral("-2KiB").toInt64() == -2048;

        assert FPLiteral f := FPLiteral.parse("+1_024.50");
        assert f.toString() == "+1_024.50";
        assert f.toFloat64() == 1024.5 && f == new FPLiteral("+1_024.50");
        assert !FPLiteral.parse("1e-");
        assert !FPLiteral.parse("1e65537");
        assert !FPLiteral.parse(".");
        assert !FPLiteral.parse("1._0");
        assert !FPLiteral.parse("0x");
        assert !FPLiteral.parse("");

        try {
            Float64 n = new Float64("1e-");
            assert as "expected IllegalArgument for invalid floating-point text";
        } catch (IllegalArgument e) {
        }
    }

    void checkFloat8e4(String text, Float8e4 expected) {
        assert Float8e4 n := Float8e4.parse(text);
        assert n == expected;
        assert new Float8e4(text) == n;
        assert !Float8e4.parse("1e+");
    }

    void checkFloat8e5(String text, Float8e5 expected) {
        assert Float8e5 n := Float8e5.parse(text);
        assert n == expected;
        assert new Float8e5(text) == n;
        assert !Float8e5.parse("1e+");
    }

    void checkFloat16(String text, Float16 expected) {
        assert Float16 n := Float16.parse(text);
        assert n == expected;
        assert new Float16(text) == n;
        assert !Float16.parse("1e+");
    }

    void checkBFloat16(String text, BFloat16 expected) {
        assert BFloat16 n := BFloat16.parse(text);
        assert n == expected;
        assert new BFloat16(text) == n;
        assert !BFloat16.parse("1e+");
    }

    void checkFloat32(String text, Float32 expected) {
        assert Float32 n := Float32.parse(text);
        assert n == expected;
        assert new Float32(text) == n;
        assert !Float32.parse("1e+");
    }

    void checkFloat64(String text, Float64 expected) {
        assert Float64 n := Float64.parse(text);
        assert n == expected;
        assert new Float64(text) == n;
        assert !Float64.parse("1e+");
    }

    void checkFloat128(String text, Float128 expected) {
        assert Float128 n := Float128.parse(text);
        assert n == expected;
        assert new Float128(text) == n;
        assert !Float128.parse("1e+");
    }

    void checkDec32(String text, Dec32 expected) {
        assert Dec32 n := Dec32.parse(text);
        assert n == expected;
        assert new Dec32(text) == n;
        assert !Dec32.parse("1e+");
    }

    void checkDec64(String text, Dec64 expected) {
        assert Dec64 n := Dec64.parse(text);
        assert n == expected;
        assert new Dec64(text) == n;
        assert !Dec64.parse("1e+");
    }

    void checkDec128(String text, Dec128 expected) {
        assert Dec128 n := Dec128.parse(text);
        assert n == expected;
        assert new Dec128(text) == n;
        assert !Dec128.parse("1e+");
    }

    void checkFloatN(String text, Int width) {
        assert FloatN n := FloatN.parse(text);
        assert n.bitLength == width;
        assert n == new FloatN(text);
        assert !FloatN.parse("1e+");
    }

    void checkDecN(String text, Int width) {
        assert DecN n := DecN.parse(text);
        assert n.bitLength == width;
        assert n == new DecN(text);
        assert !DecN.parse("1e+");
    }
}
