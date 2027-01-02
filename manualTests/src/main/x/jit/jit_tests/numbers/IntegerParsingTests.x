/**
 * Compare each integer String constructor with its Ecstasy parser and a known value.
 */
class IntegerParsingTests {
    void run() {
        checkBit("0", 0);
        checkBit("+0b1", 1);
        checkNibble("0xF", 15);
        checkInt8("-0x80", -128);
        checkInt8("127", 127);
        checkInt16("-32Ki", -32768);
        checkInt16("32_767", 32767);
        checkInt32("-2147483648", Int32.MinValue);
        checkInt32("0X7fff_ffff", Int32.MaxValue);
        checkInt64("-0", 0);
        checkInt64("-9223372036854775808", Int64.MinValue);
        checkInt64("9223372036854775807", Int64.MaxValue);
        checkInt64("-8EiB", Int64.MinValue);
        checkInt64("+0o77", 63);
        checkInt64("1_2kB", 12000);
        checkInt128("-170141183460469231731687303715884105728", Int128.MinValue);
        checkInt128("170141183460469231731687303715884105727", Int128.MaxValue);
        checkInt128("-1", -1);
        checkIntN("-340282366920938463463374607431768211457",
                  -0x1_00000000_00000000_00000000_00000001);
        checkIntN("-1YiB", -1208925819614629174706176);
        checkUInt8("+0b1111_1111", 255);
        checkUInt16("65_535", 65535);
        checkUInt16("63kiB", 64512);
        checkUInt32("0xFFFF_FFFF", UInt32.MaxValue);
        checkUInt64("18446744073709551615", UInt64.MaxValue);
        checkUInt64("8EiB", 0x8000_0000_0000_0000);
        checkUInt128("340282366920938463463374607431768211455", UInt128.MaxValue);
        checkUInt128("1Y", 1_000_000_000_000_000_000_000_000);
        checkUIntN("0x1_00000000_00000000_00000000_00000000",
                   340282366920938463463374607431768211456);

        testNibbleParsing();
        testParseFailures();
        testRadix();
        testInvalid();
        for (String text : ["", "+", "-", "0x", "_1", "0b_1", "0o8", "12x", "1KiBx", " 1"]) {
            testMalformed(text);
        }
    }

    void testNibbleParsing() {
        (Boolean success, Nibble value, Number.ParseFailure failure, Int offset) =
                Nibble.parse("f", 16);
        assert success && value == 15 && failure == None && offset == 1;

        checkNibbleFailure("1",    InvalidRadix,  0, 1);
        checkNibbleFailure("-0",   InvalidSign,   0);
        checkNibbleFailure("0x",   InvalidFormat, 2);
        checkNibbleFailure("0b2",  InvalidDigit,  2);
        checkNibbleFailure("16!",  InvalidDigit,  2);
        checkNibbleFailure("16",   OutOfRange,    1);
        checkNibbleFailure("0x10", OutOfRange,    3);
        checkNibbleFailure("1KiB", OutOfRange,    1);

        try {
            Nibble n = new Nibble("16");
            assert as "expected OutOfBounds for Nibble overflow";
        } catch (OutOfBounds e) {
        }
        try {
            Nibble n = new Nibble("0b2");
            assert as "expected IllegalArgument for an invalid digit";
        } catch (IllegalArgument e) {
        }
    }

    void checkNibbleFailure(String text, Number.ParseFailure expected, Int expectedOffset,
                            Int? radix=Null) {
        (Boolean success, Nibble value, Number.ParseFailure failure, Int offset) =
                Nibble.parse(text, radix);
        assert !success && value == 0;
        assert failure == expected && offset == expectedOffset;
        assert failure.exceptionType == (failure == OutOfRange ? OutOfBounds : IllegalArgument);
    }

    void testParseFailures() {
        (Boolean ok, Bit bit, Number.ParseFailure reason, Int offset) = Bit.parse("2");
        assert !ok && bit == 0 && reason == OutOfRange && offset == 0;

        Int8 i8;
        (ok, i8, reason, offset) = Int8.parse("-1290");
        assert !ok && i8 == 0 && reason == OutOfRange && offset == 3;
        (ok, i8, reason, offset) = Int8.parse("128!");
        assert !ok && i8 == 0 && reason == InvalidDigit && offset == 3;

        UInt16 u16;
        (ok, u16, reason, offset) = UInt16.parse("64Ki");
        assert !ok && u16 == 0 && reason == OutOfRange && offset == 2;

        UInt64 u64;
        (ok, u64, reason, offset) = UInt64.parse("0x1_0000_0000_0000_0000");
        assert !ok && u64 == 0 && reason == OutOfRange && offset == 22;

        Int128 i128;
        (ok, i128, reason, offset) = Int128.parse("-0x80000000000000000000000000000000");
        assert ok && i128 == Int128.MinValue && reason == None && offset == 35;

        IntN big;
        (ok, big, reason, offset) = IntN.parse("1", 37);
        assert !ok && big == 0 && reason == InvalidRadix && offset == 0;

        UIntN u;
        (ok, u, reason, offset) = UIntN.parse("-0");
        assert !ok && u == 0 && reason == InvalidSign && offset == 0;
    }

    void testRadix() {
        assert Int8 binary := Int8.parse("-0B1000_0000", 2);
        assert binary == -128;
        assert UInt8 octal := UInt8.parse("0o377", 8);
        assert octal == 255;
        assert Nibble hex := Nibble.parse("f", 16);
        assert hex == 15;
        assert UInt128 wide := UInt128.parse("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF", 16);
        assert wide == UInt128.MaxValue;
        assert IntN base36 := IntN.parse("-Zz", 36);
        assert base36 == -1295;
        assert !Int64.parse("1", 1);
        assert !IntN.parse("1", 37);
        assert !Int32.parse("102", 2);
        assert !UInt64.parse("0x10", 10);
    }

    void testMalformed(String text) {
        assert !Int64.parse(text);
        assert !IntN.parse(text);
        try {
            Int64 n = new Int64(text);
            assert as "expected IllegalArgument for invalid integer";
        } catch (IllegalArgument e) {
        }
    }

    void testInvalid() {
        assert !Bit.parse("2");
        assert !Nibble.parse("0x10");
        assert !Int8.parse("128");
        assert !UInt8.parse("256");
        assert !Int16.parse("-32769");
        assert !UInt16.parse("64Ki");
        assert !Int32.parse("2147483648");
        assert !UInt32.parse("4294967296");
        assert !Int64.parse("9223372036854775808");
        assert !Int64.parse("-9223372036854775809");
        assert !Int64.parse("22000000000000000000");
        assert !UInt64.parse("18446744073709551616");
        assert !Int128.parse("170141183460469231731687303715884105728");
        assert !UInt128.parse("340282366920938463463374607431768211456");
        assert !IntN.parse("+0b");
        assert !UIntN.parse("-0");

        try {
            UInt8 n = new UInt8("-0");
            assert as "expected IllegalArgument for unsigned minus sign";
        } catch (IllegalArgument e) {
        }
        try {
            Int64 n = new Int64("9223372036854775808");
            assert as "expected OutOfBounds for signed overflow";
        } catch (OutOfBounds e) {
        }
        try {
            UInt128 n = new UInt128("340282366920938463463374607431768211456");
            assert as "expected OutOfBounds for unsigned overflow";
        } catch (OutOfBounds e) {
        }
    }

    void checkBit(String text, Bit expected) {
        assert Bit n := Bit.parse(text);
        assert n == expected;
        assert new Bit(text) == n;
    }

    void checkNibble(String text, Nibble expected) {
        assert Nibble n := Nibble.parse(text);
        assert n == expected;
        assert new Nibble(text) == n;
    }

    void checkInt8(String text, Int8 expected) {
        assert Int8 n := Int8.parse(text);
        assert n == expected;
        assert new Int8(text) == n;
    }

    void checkInt16(String text, Int16 expected) {
        assert Int16 n := Int16.parse(text);
        assert n == expected;
        assert new Int16(text) == n;
    }

    void checkInt32(String text, Int32 expected) {
        assert Int32 n := Int32.parse(text);
        assert n == expected;
        assert new Int32(text) == n;
    }

    void checkInt64(String text, Int64 expected) {
        assert Int64 n := Int64.parse(text);
        assert n == expected;
        assert new Int64(text) == n;
    }

    void checkInt128(String text, Int128 expected) {
        assert Int128 n := Int128.parse(text);
        assert n == expected;
        assert new Int128(text) == n;
    }

    void checkIntN(String text, IntN expected) {
        assert IntN n := IntN.parse(text);
        assert n == expected;
        assert new IntN(text) == n;
    }

    void checkUInt8(String text, UInt8 expected) {
        assert UInt8 n := UInt8.parse(text);
        assert n == expected;
        assert new UInt8(text) == n;
    }

    void checkUInt16(String text, UInt16 expected) {
        assert UInt16 n := UInt16.parse(text);
        assert n == expected;
        assert new UInt16(text) == n;
    }

    void checkUInt32(String text, UInt32 expected) {
        assert UInt32 n := UInt32.parse(text);
        assert n == expected;
        assert new UInt32(text) == n;
    }

    void checkUInt64(String text, UInt64 expected) {
        assert UInt64 n := UInt64.parse(text);
        assert n == expected;
        assert new UInt64(text) == n;
    }

    void checkUInt128(String text, UInt128 expected) {
        assert UInt128 n := UInt128.parse(text);
        assert n == expected;
        assert new UInt128(text) == n;
    }

    void checkUIntN(String text, UIntN expected) {
        assert UIntN n := UIntN.parse(text);
        assert n == expected;
        assert new UIntN(text) == n;
    }
}
