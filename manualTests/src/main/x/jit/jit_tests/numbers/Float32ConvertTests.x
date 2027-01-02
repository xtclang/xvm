/**
 * Tests for Float32 conversions to other numeric types.
 */
class Float32ConvertTests {

    void run() {

        testFloat32ToFloat32(-1000.456, -1000.456);
        testFloat32ToFloat32(1000.456, 1000.456);
        testFloat32ToFloat64(-1000.456, -1000.45599365234375);
        testFloat32ToFloat64(1000.456, 1000.45599365234375);
        testFloat32ToFloat64(1.0000001, 1.00000011920928955078125);
        testFloat32ToFloat64(16777216.0, 16777216.0);
        testFloat32ToFloat64(-Float32.zero(), -Float64.zero());

        testFloat32ToDec32(-1000.456, -1000.456);
        testFloat32ToDec32(1000.456, 1000.456);
        testFloat32ToDec64(-1000.456, -1000.455993652344);
        testFloat32ToDec64(1000.456, 1000.455993652344);
        testFloat32ToDec128(-1000.456, -1000.45599365234375);
        testFloat32ToDec128(1000.456, 1000.45599365234375);

        testFloat32ToInt8(-200, 56);
        testFloat32ToInt8(-128.4, -128);
        testFloat32ToInt8(-100, -100);
        testFloat32ToInt8(0, 0);
        testFloat32ToInt8(100, 100);
        testFloat32ToInt8(256.4, 0); // rounds to 256 == 0x100 converted to Int8 == 0
        testFloat32ToInt8Rounding(10.4, 10, TowardZero); // rounds towards zero
        testFloat32ToInt8Rounding(10.5, 10, TowardZero);
        testFloat32ToInt8Rounding(10.9, 10, TowardZero);
        testFloat32ToInt8Rounding(-10.4, -10, TowardZero);
        testFloat32ToInt8Rounding(-10.5, -10, TowardZero);
        testFloat32ToInt8Rounding(-10.9, -10, TowardZero);
        testFloat32ToInt8Rounding(10.1, 10, TiesToEven); // .5 rounds to the even number up or down
        testFloat32ToInt8Rounding(10.5, 10, TiesToEven);
        testFloat32ToInt8Rounding(10.9, 11, TiesToEven);
        testFloat32ToInt8Rounding(11.1, 11, TiesToEven);
        testFloat32ToInt8Rounding(11.5, 12, TiesToEven);
        testFloat32ToInt8Rounding(11.9, 12, TiesToEven);
        testFloat32ToInt8Rounding(-10.1, -10, TiesToEven);
        testFloat32ToInt8Rounding(-10.5, -10, TiesToEven);
        testFloat32ToInt8Rounding(-10.9, -11, TiesToEven);
        testFloat32ToInt8Rounding(-11.1, -11, TiesToEven);
        testFloat32ToInt8Rounding(-11.5, -12, TiesToEven);
        testFloat32ToInt8Rounding(-11.9, -12, TiesToEven);
        testFloat32ToInt8Rounding(10.1, 10, TiesToAway);
        testFloat32ToInt8Rounding(10.5, 11, TiesToAway);
        testFloat32ToInt8Rounding(10.9, 11, TiesToAway);
        testFloat32ToInt8Rounding(-10.1, -10, TiesToAway);
        testFloat32ToInt8Rounding(-10.5, -11, TiesToAway);
        testFloat32ToInt8Rounding(-10.9, -11, TiesToAway);
        testFloat32ToInt8Rounding(10.4, 11, TowardPositive); // rounds towards +ve infinity
        testFloat32ToInt8Rounding(10.5, 11, TowardPositive);
        testFloat32ToInt8Rounding(10.9, 11, TowardPositive);
        testFloat32ToInt8Rounding(-10.4, -10, TowardPositive);
        testFloat32ToInt8Rounding(-10.5, -10, TowardPositive);
        testFloat32ToInt8Rounding(-10.9, -10, TowardPositive);
        testFloat32ToInt8Rounding(10.4, 10, TowardNegative); // rounds towards -ve infinity
        testFloat32ToInt8Rounding(10.5, 10, TowardNegative);
        testFloat32ToInt8Rounding(10.9, 10, TowardNegative);
        testFloat32ToInt8Rounding(-10.4, -11, TowardNegative);
        testFloat32ToInt8Rounding(-10.5, -11, TowardNegative);
        testFloat32ToInt8Rounding(-10.9, -11, TowardNegative);
        testFloat32ToInt8WithBoundsCheck(-129.3, 0, True);
        testFloat32ToInt8WithBoundsCheck(-128.9, Int8.MinValue, False);
        testFloat32ToInt8WithBoundsCheck(-128.4, Int8.MinValue, False);
        testFloat32ToInt8WithBoundsCheck(-100, -100, False);
        testFloat32ToInt8WithBoundsCheck(0, 0, False);
        testFloat32ToInt8WithBoundsCheck(100, 100, False);
        testFloat32ToInt8WithBoundsCheck(127.4, 127, False);
        testFloat32ToInt8WithBoundsCheck(128.4, 0, True);

        testFloat32ToInt16(-33768.9, 31768);
        testFloat32ToInt16(-32768.4, -32768);
        testFloat32ToInt16(-100, -100);
        testFloat32ToInt16(0, 0);
        testFloat32ToInt16(100, 100);
        testFloat32ToInt16(65536.4, 0); // rounds to 65536 == 0x10000 converted to Int16 == 0
        testFloat32ToInt16Rounding(10.4, 10, TowardZero); // rounds towards zero
        testFloat32ToInt16Rounding(10.5, 10, TowardZero);
        testFloat32ToInt16Rounding(10.9, 10, TowardZero);
        testFloat32ToInt16Rounding(-10.4, -10, TowardZero);
        testFloat32ToInt16Rounding(-10.5, -10, TowardZero);
        testFloat32ToInt16Rounding(-10.9, -10, TowardZero);
        testFloat32ToInt16Rounding(10.1, 10, TiesToEven); // .5 rounds to the even number up or down
        testFloat32ToInt16Rounding(10.5, 10, TiesToEven);
        testFloat32ToInt16Rounding(10.9, 11, TiesToEven);
        testFloat32ToInt16Rounding(11.1, 11, TiesToEven);
        testFloat32ToInt16Rounding(11.5, 12, TiesToEven);
        testFloat32ToInt16Rounding(11.9, 12, TiesToEven);
        testFloat32ToInt16Rounding(-10.1, -10, TiesToEven);
        testFloat32ToInt16Rounding(-10.5, -10, TiesToEven);
        testFloat32ToInt16Rounding(-10.9, -11, TiesToEven);
        testFloat32ToInt16Rounding(-11.1, -11, TiesToEven);
        testFloat32ToInt16Rounding(-11.5, -12, TiesToEven);
        testFloat32ToInt16Rounding(-11.9, -12, TiesToEven);
        testFloat32ToInt16Rounding(10.1, 10, TiesToAway);
        testFloat32ToInt16Rounding(10.5, 11, TiesToAway);
        testFloat32ToInt16Rounding(10.9, 11, TiesToAway);
        testFloat32ToInt16Rounding(-10.1, -10, TiesToAway);
        testFloat32ToInt16Rounding(-10.5, -11, TiesToAway);
        testFloat32ToInt16Rounding(-10.9, -11, TiesToAway);
        testFloat32ToInt16Rounding(10.4, 11, TowardPositive); // rounds towards +ve infinity
        testFloat32ToInt16Rounding(10.5, 11, TowardPositive);
        testFloat32ToInt16Rounding(10.9, 11, TowardPositive);
        testFloat32ToInt16Rounding(-10.4, -10, TowardPositive);
        testFloat32ToInt16Rounding(-10.5, -10, TowardPositive);
        testFloat32ToInt16Rounding(-10.9, -10, TowardPositive);
        testFloat32ToInt16Rounding(10.4, 10, TowardNegative); // rounds towards -ve infinity
        testFloat32ToInt16Rounding(10.5, 10, TowardNegative);
        testFloat32ToInt16Rounding(10.9, 10, TowardNegative);
        testFloat32ToInt16Rounding(-10.4, -11, TowardNegative);
        testFloat32ToInt16Rounding(-10.5, -11, TowardNegative);
        testFloat32ToInt16Rounding(-10.9, -11, TowardNegative);
        testFloat32ToInt16WithBoundsCheck(-32769.1, 0, True);
        testFloat32ToInt16WithBoundsCheck(-32768.9, Int16.MinValue, False);
        testFloat32ToInt16WithBoundsCheck(-32768.4, Int16.MinValue, False);
        testFloat32ToInt16WithBoundsCheck(-100, -100, False);
        testFloat32ToInt16WithBoundsCheck(0, 0, False);
        testFloat32ToInt16WithBoundsCheck(100, 100, False);
        testFloat32ToInt16WithBoundsCheck(32767.7, 32767, False);
        testFloat32ToInt16WithBoundsCheck(32768.1, 0, True);

        testFloat32ToInt32(-2147483904.0, 2147483392);
        testFloat32ToInt32(-2147483649.1, Int32.MinValue);
        testFloat32ToInt32(-100, -100);
        testFloat32ToInt32(0, 0);
        testFloat32ToInt32(100, 100);
        testFloat32ToInt32(2147483648.1, Int32.MinValue);
        testFloat32ToInt32Rounding(10.4, 10, TowardZero); // rounds towards zero
        testFloat32ToInt32Rounding(10.5, 10, TowardZero);
        testFloat32ToInt32Rounding(10.9, 10, TowardZero);
        testFloat32ToInt32Rounding(-10.4, -10, TowardZero);
        testFloat32ToInt32Rounding(-10.5, -10, TowardZero);
        testFloat32ToInt32Rounding(-10.9, -10, TowardZero);
        testFloat32ToInt32Rounding(10.1, 10, TiesToEven); // .5 rounds to the even number up or down
        testFloat32ToInt32Rounding(10.5, 10, TiesToEven);
        testFloat32ToInt32Rounding(10.9, 11, TiesToEven);
        testFloat32ToInt32Rounding(11.1, 11, TiesToEven);
        testFloat32ToInt32Rounding(11.5, 12, TiesToEven);
        testFloat32ToInt32Rounding(11.9, 12, TiesToEven);
        testFloat32ToInt32Rounding(-10.1, -10, TiesToEven);
        testFloat32ToInt32Rounding(-10.5, -10, TiesToEven);
        testFloat32ToInt32Rounding(-10.9, -11, TiesToEven);
        testFloat32ToInt32Rounding(-11.1, -11, TiesToEven);
        testFloat32ToInt32Rounding(-11.5, -12, TiesToEven);
        testFloat32ToInt32Rounding(-11.9, -12, TiesToEven);
        testFloat32ToInt32Rounding(10.1, 10, TiesToAway);
        testFloat32ToInt32Rounding(10.5, 11, TiesToAway);
        testFloat32ToInt32Rounding(10.9, 11, TiesToAway);
        testFloat32ToInt32Rounding(-10.1, -10, TiesToAway);
        testFloat32ToInt32Rounding(-10.5, -11, TiesToAway);
        testFloat32ToInt32Rounding(-10.9, -11, TiesToAway);
        testFloat32ToInt32Rounding(10.4, 11, TowardPositive); // rounds towards +ve infinity
        testFloat32ToInt32Rounding(10.5, 11, TowardPositive);
        testFloat32ToInt32Rounding(10.9, 11, TowardPositive);
        testFloat32ToInt32Rounding(-10.4, -10, TowardPositive);
        testFloat32ToInt32Rounding(-10.5, -10, TowardPositive);
        testFloat32ToInt32Rounding(-10.9, -10, TowardPositive);
        testFloat32ToInt32Rounding(10.4, 10, TowardNegative); // rounds towards -ve infinity
        testFloat32ToInt32Rounding(10.5, 10, TowardNegative);
        testFloat32ToInt32Rounding(10.9, 10, TowardNegative);
        testFloat32ToInt32Rounding(-10.4, -11, TowardNegative);
        testFloat32ToInt32Rounding(-10.5, -11, TowardNegative);
        testFloat32ToInt32Rounding(-10.9, -11, TowardNegative);
        testFloat32ToInt32WithBoundsCheck(-2147483904.0, 0, True);
        testFloat32ToInt32WithBoundsCheck(-2147483649.1, Int32.MinValue, False);
        testFloat32ToInt32WithBoundsCheck(-100, -100, False);
        testFloat32ToInt32WithBoundsCheck(0, 0, False);
        testFloat32ToInt32WithBoundsCheck(100, 100, False);
        testFloat32ToInt32WithBoundsCheck(2147483648.1, 0, True);

        testFloat32ToInt64(-100, -100);
        testFloat32ToInt64(0, 0);
        testFloat32ToInt64(100, 100);
        testFloat32ToInt64Rounding(10.5, 10, TowardZero);
        testFloat32ToInt64Rounding(10.5, 10, TiesToEven);
        testFloat32ToInt64Rounding(10.5, 11, TiesToAway);
        testFloat32ToInt64Rounding(10.5, 11, TowardPositive);
        testFloat32ToInt64Rounding(10.5, 10, TowardNegative);
        testFloat32ToInt64WithBoundsCheck(-100, -100, False);
        testFloat32ToInt64WithBoundsCheck(0, 0, False);
        testFloat32ToInt64WithBoundsCheck(100, 100, False);

        testFloat32ToInt128(-100, -100);
        testFloat32ToInt128(0, 0);
        testFloat32ToInt128(100, 100);
        testFloat32ToInt128Rounding(10.5, 10, TowardZero);
        testFloat32ToInt128Rounding(10.5, 10, TiesToEven);
        testFloat32ToInt128Rounding(10.5, 11, TiesToAway);
        testFloat32ToInt128Rounding(10.5, 11, TowardPositive);
        testFloat32ToInt128Rounding(10.5, 10, TowardNegative);
        testFloat32ToInt128WithBoundsCheck(-100, -100, False);
        testFloat32ToInt128WithBoundsCheck(0, 0, False);
        testFloat32ToInt128WithBoundsCheck(100, 100, False);

        testFloat32ToUInt8(0, 0);
        testFloat32ToUInt8(100, 100);
        testFloat32ToUInt8(256.4, 0);
        testFloat32ToUInt8Rounding(10.5, 10, TowardZero);
        testFloat32ToUInt8Rounding(10.5, 10, TiesToEven);
        testFloat32ToUInt8Rounding(10.5, 11, TiesToAway);
        testFloat32ToUInt8Rounding(10.5, 11, TowardPositive);
        testFloat32ToUInt8Rounding(10.5, 10, TowardNegative);
        testFloat32ToUInt8WithBoundsCheck(-1, 0, True);
        testFloat32ToUInt8WithBoundsCheck(0, 0, False);
        testFloat32ToUInt8WithBoundsCheck(255, 255, False);
        testFloat32ToUInt8WithBoundsCheck(256, 0, True);

        testFloat32ToUInt16(0, 0);
        testFloat32ToUInt16(100, 100);
        testFloat32ToUInt16(65536.4, 0);
        testFloat32ToUInt16Rounding(10.5, 10, TowardZero);
        testFloat32ToUInt16Rounding(10.5, 10, TiesToEven);
        testFloat32ToUInt16Rounding(10.5, 11, TiesToAway);
        testFloat32ToUInt16Rounding(10.5, 11, TowardPositive);
        testFloat32ToUInt16Rounding(10.5, 10, TowardNegative);
        testFloat32ToUInt16WithBoundsCheck(-1, 0, True);
        testFloat32ToUInt16WithBoundsCheck(0, 0, False);
        testFloat32ToUInt16WithBoundsCheck(65535, 65535, False);
        testFloat32ToUInt16WithBoundsCheck(65536, 0, True);

        testFloat32ToUInt32(0, 0);
        testFloat32ToUInt32(100, 100);
        testFloat32ToUInt32Rounding(10.5, 10, TowardZero);
        testFloat32ToUInt32Rounding(10.5, 10, TiesToEven);
        testFloat32ToUInt32Rounding(10.5, 11, TiesToAway);
        testFloat32ToUInt32Rounding(10.5, 11, TowardPositive);
        testFloat32ToUInt32Rounding(10.5, 10, TowardNegative);
        testFloat32ToUInt32WithBoundsCheck(-1, 0, True);
        testFloat32ToUInt32WithBoundsCheck(0, 0, False);
        testFloat32ToUInt32WithBoundsCheck(100, 100, False);
        testFloat32ToUInt32WithBoundsCheck(42949679898.9296, 0, True);

        testFloat32ToUInt64(0, 0);
        testFloat32ToUInt64(100, 100);
        testFloat32ToUInt64Rounding(10.5, 10, TowardZero);
        testFloat32ToUInt64Rounding(10.5, 10, TiesToEven);
        testFloat32ToUInt64Rounding(10.5, 11, TiesToAway);
        testFloat32ToUInt64Rounding(10.5, 11, TowardPositive);
        testFloat32ToUInt64Rounding(10.5, 10, TowardNegative);
        testFloat32ToUInt64WithBoundsCheck(-1, 0, True);
        testFloat32ToUInt64WithBoundsCheck(0, 0, False);
        testFloat32ToUInt64WithBoundsCheck(100, 100, False);

        testFloat32ToUInt128(0, 0);
        testFloat32ToUInt128(100, 100);
        testFloat32ToUInt128Rounding(10.5, 10, TowardZero);
        testFloat32ToUInt128Rounding(10.5, 10, TiesToEven);
        testFloat32ToUInt128Rounding(10.5, 11, TiesToAway);
        testFloat32ToUInt128Rounding(10.5, 11, TowardPositive);
        testFloat32ToUInt128Rounding(10.5, 10, TowardNegative);
        testFloat32ToUInt128WithBoundsCheck(-1, 0, True);
        testFloat32ToUInt128WithBoundsCheck(0, 0, False);
        testFloat32ToUInt128WithBoundsCheck(100, 100, False);

    }

    void testFloat32ToFloat32(Float32 a, Float32 expected){
        Float32 b = a.toFloat32();
        assert b == expected;
    }

    void testFloat32ToFloat64(Float32 a, Float64 expected){
        Float64 b = a.toFloat64();
        assert b == expected;
        assert b.negative == a.negative;
    }

    void testFloat32ToDec32(Float32 a, Dec32 expected){
        Dec32 b = a.toDec32();
        assert b == expected;
    }

    void testFloat32ToDec64(Float32 a, Dec64 expected){
        Dec64 b = a.toDec64();
        assert b == expected;
    }

    void testFloat32ToDec128(Float32 a, Dec128 expected){
        Dec128 b = a.toDec128();
        assert b == expected;
    }

    void testFloat32ToInt8(Float32 a, Int8 expected){
        Int8 b = a.toInt8();
        assert b == expected;
    }

    void testFloat32ToInt8Rounding(Float32 a, Int8 expected, Rounding direction){
        Int8 b = a.toInt8(False, direction);
        assert b == expected;
    }

    void testFloat32ToInt8WithBoundsCheck(Float32 a, Int8 expected, Boolean oob){
        if (oob) {
            try {
                a.toInt8(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            Int8 b = a.toInt8(True);
            assert b == expected;
        }
    }

    void testFloat32ToInt16(Float32 a, Int16 expected){
        Int16 b = a.toInt16();
        assert b == expected;
    }

    void testFloat32ToInt16Rounding(Float32 a, Int16 expected, Rounding direction){
        Int16 b = a.toInt16(False, direction);
        assert b == expected;
    }

    void testFloat32ToInt16WithBoundsCheck(Float32 a, Int16 expected, Boolean oob){
        if (oob) {
            try {
                a.toInt16(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            Int16 b = a.toInt16(True);
            assert b == expected;
        }
    }

    void testFloat32ToInt32(Float32 a, Int32 expected){
        Int32 b = a.toInt32();
        assert b == expected;
    }

    void testFloat32ToInt32Rounding(Float32 a, Int32 expected, Rounding direction){
        Int32 b = a.toInt32(False, direction);
        assert b == expected;
    }

    void testFloat32ToInt32WithBoundsCheck(Float32 a, Int32 expected, Boolean oob){
        if (oob) {
            try {
                a.toInt32(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            Int32 b = a.toInt32(True);
            assert b == expected;
        }
    }

    void testFloat32ToInt64(Float32 a, Int64 expected){
        Int64 b = a.toInt64();
        assert b == expected;
    }

    void testFloat32ToInt64Rounding(Float32 a, Int64 expected, Rounding direction){
        Int64 b = a.toInt64(False, direction);
        assert b == expected;
    }

    void testFloat32ToInt64WithBoundsCheck(Float32 a, Int64 expected, Boolean oob){
        if (oob) {
            try {
                a.toInt64(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            Int64 b = a.toInt64(True);
            assert b == expected;
        }
    }

    void testFloat32ToInt128(Float32 a, Int128 expected){
        Int128 b = a.toInt128();
        assert b == expected;
    }

    void testFloat32ToInt128Rounding(Float32 a, Int128 expected, Rounding direction){
        Int128 b = a.toInt128(False, direction);
        assert b == expected;
    }

    void testFloat32ToInt128WithBoundsCheck(Float32 a, Int128 expected, Boolean oob){
        if (oob) {
            try {
                a.toInt128(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            Int128 b = a.toInt128(True);
            assert b == expected;
        }
    }

    void testFloat32ToUInt8(Float32 a, UInt8 expected){
        UInt8 b = a.toUInt8();
        assert b == expected;
    }

    void testFloat32ToUInt8Rounding(Float32 a, UInt8 expected, Rounding direction){
        UInt8 b = a.toUInt8(False, direction);
        assert b == expected;
    }

    void testFloat32ToUInt8WithBoundsCheck(Float32 a, UInt8 expected, Boolean oob){
        if (oob) {
            try {
                a.toUInt8(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            UInt8 b = a.toUInt8(True);
            assert b == expected;
        }
    }

    void testFloat32ToUInt16(Float32 a, UInt16 expected){
        UInt16 b = a.toUInt16();
        assert b == expected;
    }

    void testFloat32ToUInt16Rounding(Float32 a, UInt16 expected, Rounding direction){
        UInt16 b = a.toUInt16(False, direction);
        assert b == expected;
    }

    void testFloat32ToUInt16WithBoundsCheck(Float32 a, UInt16 expected, Boolean oob){
        if (oob) {
            try {
                a.toUInt16(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            UInt16 b = a.toUInt16(True);
            assert b == expected;
        }
    }

    void testFloat32ToUInt32(Float32 a, UInt32 expected){
        UInt32 b = a.toUInt32();
        assert b == expected;
    }

    void testFloat32ToUInt32Rounding(Float32 a, UInt32 expected, Rounding direction){
        UInt32 b = a.toUInt32(False, direction);
        assert b == expected;
    }

    void testFloat32ToUInt32WithBoundsCheck(Float32 a, UInt32 expected, Boolean oob){
        if (oob) {
            try {
                a.toUInt32(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            UInt32 b = a.toUInt32(True);
            assert b == expected;
        }
    }

    void testFloat32ToUInt64(Float32 a, UInt64 expected){
        UInt64 b = a.toUInt64();
        assert b == expected;
    }

    void testFloat32ToUInt64Rounding(Float32 a, UInt64 expected, Rounding direction){
        UInt64 b = a.toUInt64(False, direction);
        assert b == expected;
    }

    void testFloat32ToUInt64WithBoundsCheck(Float32 a, UInt64 expected, Boolean oob){
        if (oob) {
            try {
                a.toUInt64(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            UInt64 b = a.toUInt64(True);
            assert b == expected;
        }
    }

    void testFloat32ToUInt128(Float32 a, UInt128 expected){
        UInt128 b = a.toUInt128();
        assert b == expected;
    }

    void testFloat32ToUInt128Rounding(Float32 a, UInt128 expected, Rounding direction){
        UInt128 b = a.toUInt128(False, direction);
        assert b == expected;
    }

    void testFloat32ToUInt128WithBoundsCheck(Float32 a, UInt128 expected, Boolean oob){
        if (oob) {
            try {
                a.toUInt128(True);
                assert as "Expected OutOfBounds to be thrown";
            } catch (OutOfBounds e) {
                // expected
            }
        } else {
            UInt128 b = a.toUInt128(True);
            assert b == expected;
        }
    }
}
