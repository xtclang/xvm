/**
 * Exercise the JIT's primitive FP8 operations with dynamic operands.
 */
class Float8Tests {
    void run() {
        testArithmeticE4(1.0, 2.0, -5.0);
        testArithmeticE5(1.0, 2.0, -5.0);
        testRoundingE4(1.25, 2.5);
        testRoundingE5(1.25, 2.5);
        testFunctionsE4(1.0, 2.0);
        testFunctionsE5(1.0, 2.0);
        testSpecialE4(0.0, 1.0);
        testSpecialE5(0.0, 1.0);
        testSplitE4(-3.5);
        testSplitE5(-3.5);
        testConversionsE4(-3.5);
        testConversionsE5(-3.5);
        testNarrowing(1.0625000001, 1.1250000001);
        testStorage(-3.5, -3.5);
        testNarrowedOperands();
        testFunctionCalls(3.5, 3.5);
        testByteRegisters();
        testFilledArrays(-3.5, -3.5, -1);
        testIndexedValues(-3.5, -3.5);
    }

    void testArithmeticE4(Float8e4 one, Float8e4 two, Float8e4 n) {
        assert n.add(two) == -3.0;
        assert n.sub(two) == -7.0;
        assert n.mul(two) == -10.0;
        assert n.div(two) == -2.5;
        assert n.neg() == 5.0;
        assert one / (one + two) == 0.34375;
        assert n.mod(two) == one;
        assert n % two == one;
        assert one % (-two) == -one;
        assert n.remainder(two) == -one;
        (Float8e4 quotient, Float8e4 remainder) = n /% two;
        assert quotient == -two;
        assert remainder == -one;
    }

    void testArithmeticE5(Float8e5 one, Float8e5 two, Float8e5 n) {
        assert n.add(two) == -3.0;
        assert n.sub(two) == -7.0;
        assert n.mul(two) == -10.0;
        assert n.div(two) == -2.5;
        assert n.neg() == 5.0;
        assert one / (one + two) == 0.3125;
        assert n.mod(two) == one;
        assert n % two == one;
        assert one % (-two) == -one;
        assert n.remainder(two) == -one;
        (Float8e5 quotient, Float8e5 remainder) = n /% two;
        assert quotient == -two;
        assert remainder == -one;
    }

    void testRoundingE4(Float8e4 belowHalf, Float8e4 tie) {
        assert belowHalf.round() == 1.0;
        assert tie.round() == 3.0;
        assert (-tie).round(TiesToAway) == -3.0;
        assert tie.round(TiesToEven) == 2.0;
        assert (-belowHalf).floor() == -2.0;
        assert (-belowHalf).ceil() == -1.0;
    }

    void testRoundingE5(Float8e5 belowHalf, Float8e5 tie) {
        assert belowHalf.round() == 1.0;
        assert tie.round() == 3.0;
        assert (-tie).round(TiesToAway) == -3.0;
        assert tie.round(TiesToEven) == 2.0;
        assert (-belowHalf).floor() == -2.0;
        assert (-belowHalf).ceil() == -1.0;
    }

    void testFunctionsE4(Float8e4 one, Float8e4 two) {
        assert one.nextUp() == 1.125;
        assert one.nextDown() == 0.9375;
        assert two.scaleByPow(-3) == 0.25;
        assert two.sqrt() == 1.375;
        assert two.cbrt() == 1.25;
        assert two.pow(two) == 4.0;
        assert two.log2() == one;
        assert one.log().exp() == one;
        assert one.atan2(one - one) == 0.0;
        assert one.sin() == 0.8125;
        assert one.atan2(one) == 0.8125;
        assert one.deg2rad() == 0.017578125;
    }

    void testFunctionsE5(Float8e5 one, Float8e5 two) {
        assert one.nextUp() == 1.25;
        assert one.nextDown() == 0.875;
        assert two.scaleByPow(-3) == 0.25;
        assert two.sqrt() == 1.5;
        assert two.cbrt() == 1.25;
        assert two.pow(two) == 4.0;
        assert two.log2() == one;
        assert one.log().exp() == one;
        assert one.atan2(one - one) == 0.0;
        assert one.sin() == 0.875;
        assert one.atan2(one) == 0.75;
        assert one.deg2rad() == 0.015625;
    }

    void testSpecialE4(Float8e4 zero, Float8e4 one) {
        Float8e4 negativeZero = -zero;
        assert zero.sign == Zero && !zero.negative;
        assert negativeZero.sign == Zero && negativeZero.negative;
        assert negativeZero.toByteArray()[0] == 0x80;
        assert negativeZero.toFloat32().negative;
        assert negativeZero.toDec32().negative;
        assert negativeZero.nextUp().toByteArray()[0] == 0x01;
        assert zero.nextDown().toByteArray()[0] == 0x81;
        assert (-one).remainder(one).negative;
        assert one.remainder(zero).NaN;
        assert (zero / zero).NaN;

        // E4M3FN saturates because there are no infinity encodings.
        assert one / zero == 448.0;
        assert one / negativeZero == -448.0;
        assert !(one / zero).infinity;
        assert (Float8e4.NegativeNaN + one).NaN;
    }

    void testSpecialE5(Float8e5 zero, Float8e5 one) {
        Float8e5 negativeZero = -zero;
        assert zero.sign == Zero && !zero.negative;
        assert negativeZero.sign == Zero && negativeZero.negative;
        assert negativeZero.toByteArray()[0] == 0x80;
        assert negativeZero.toFloat64().negative;
        assert negativeZero.toDec64().negative;
        assert negativeZero.nextUp().toByteArray()[0] == 0x01;
        assert zero.nextDown().toByteArray()[0] == 0x81;
        assert (-one).remainder(one).negative;
        assert one.remainder(zero).NaN;
        assert (zero / zero).NaN;

        Float8e5 infinity = one / zero;
        assert infinity == Float8e5.PositiveInfinity;
        assert one / negativeZero == Float8e5.NegativeInfinity;
        assert infinity.nextDown() == 57344.0;
        assert (infinity * zero).NaN;

        Byte[]   bytes = [0x7D];
        Float8e5 sNaN  = new Float8e5(bytes);
        assert sNaN.NaN && sNaN.toByteArray()[0] == 0x7D;
        assert ((sNaN + one).toByteArray()[0] & 0x7E) == 0x7E;
    }

    void testSplitE4(Float8e4 n) {
        assert n.sign == Negative && n.negative;
        assert n.radix == 2 && n.bias == 7 && n.emin == -6 && n.emax == 8;
        assert n.precision == 4 && n.significandBitLength == 3 && n.exponentBitLength == 4;
        (Boolean negative, Int fraction, Int exponent) = n.split();
        assert negative && fraction == 6 && exponent == 8;
        assert n.significand.toInt() == fraction && n.exponent.toInt() == exponent;
    }

    void testSplitE5(Float8e5 n) {
        assert n.sign == Negative && n.negative;
        assert n.radix == 2 && n.bias == 15 && n.emin == -14 && n.emax == 15;
        assert n.precision == 3 && n.significandBitLength == 2 && n.exponentBitLength == 5;
        (Boolean negative, Int fraction, Int exponent) = n.split();
        assert negative && fraction == 3 && exponent == 16;
        assert n.significand.toInt() == fraction && n.exponent.toInt() == exponent;
    }

    void testConversionsE4(Float8e4 n) {
        assert n.toInt8(False, TiesToEven) == -4;
        assert n.toInt64() == -3;
        assert n.toInt() == -3;
        assert n.toIntN().toInt64() == -3;
        assert (-n).toNibble() == 3;
        assert (-n).toByte() == 3;
        assert (-n).toUInt() == 3;
        assert (-n).toUIntN().toUInt64() == 3;
        assert (-n).toUInt128() == 3;
        assert n.toInt128() == -3;
        assert (-n).toUInt8() == 3;
        assert n.toFloat8e5() == -3.5;
        assert n.toFloat16().toFloat8e4() == n;
        assert n.toBFloat16().toFloat8e4() == n;
        assert n.toFloat32().toFloat8e4() == n;
        assert n.toFloat64().toFloat8e4() == n;
        assert n.toDec32().toFloat8e4() == n;
        assert n.toDec64().toFloat8e4() == n;
        assert n.toDec128().toFloat8e4() == n;
    }

    void testConversionsE5(Float8e5 n) {
        assert n.toInt8(False, TiesToEven) == -4;
        assert n.toInt64() == -3;
        assert n.toInt() == -3;
        assert n.toIntN().toInt64() == -3;
        assert (-n).toNibble() == 3;
        assert (-n).toByte() == 3;
        assert (-n).toUInt() == 3;
        assert (-n).toUIntN().toUInt64() == 3;
        assert (-n).toUInt128() == 3;
        assert n.toInt128() == -3;
        assert (-n).toUInt8() == 3;
        assert n.toFloat8e4() == -3.5;
        assert n.toFloat16().toFloat8e5() == n;
        assert n.toBFloat16().toFloat8e5() == n;
        assert n.toFloat32().toFloat8e5() == n;
        assert n.toFloat64().toFloat8e5() == n;
        assert n.toDec32().toFloat8e5() == n;
        assert n.toDec64().toFloat8e5() == n;
        assert n.toDec128().toFloat8e5() == n;
    }

    void testNarrowing(Float64 aboveE4Tie, Float64 aboveE5Tie) {
        // Narrowing through Float32 would round both inputs to an exact halfway value.
        assert aboveE4Tie.toFloat8e4() == 1.125;
        assert aboveE5Tie.toFloat8e5() == 1.25;
    }

    void testStorage(Float8e4 x, Float8e5 y) {
        Float8Pair pair = new Float8Pair(x, y);
        Float8e4[] a = [pair.x, -pair.x];
        Float8e5[] b = [pair.y, -pair.y];
        assert a[0] < a[1] && b[0] < b[1];
        testBoxed(a[0], b[0]);
    }

    static const Float8Pair(Float8e4 x, Float8e5 y) {
    }

    void testBoxed(Object x, Object y) {
        assert x.as(Float8e4).toByteArray()[0] == 0xC6;
        assert y.as(Float8e5).toByteArray()[0] == 0xC3;
    }

    void testNarrowedOperands() {
        Object a = Float8e4:-3.5;
        Object b = Float8e5:-3.5;
        assert a + a == -7.0 && b + b == -7.0;
        assert -a == 3.5 && -b == 3.5;
        (Float8e4 q4, Float8e4 r4) = a /% Float8e4:2.0;
        (Float8e5 q5, Float8e5 r5) = b /% Float8e5:2.0;
        assert q4 == -1.0 && r4 == -1.5;
        assert q5 == -1.0 && r5 == -1.5;
    }

    void testFunctionCalls(Float8e4 x, Float8e5 y) {
        function Float8e4(Float8e4) negateE4 = n -> -n;
        function Float8e5(Float8e5) negateE5 = n -> -n;

        Float8e4 a = negateE4(x);
        Float8e5 b = negateE5(y);
        assert a.sign == Negative && a < x && negateE4(a) == x;
        assert b.sign == Negative && b < y && negateE5(b) == y;
        assert a.toByteArray()[0] == 0xC6;
        assert b.toByteArray()[0] == 0xC3;
    }

    void testByteRegisters() {
        // Exercise both return slots with every encoding, including NaN payloads.
        for (Int i : 0..0xFF) {
            Byte[] x = [i.toUInt8()];
            Byte[] y = [(i ^ 0x7F).toUInt8()];
            (Float8e4 a, Float8e5 b) = passThrough(new Float8e4(x), new Float8e5(y));
            assert a.negative == (i >= 0x80) && a.toByteArray()[0] == x[0];
            assert b.negative == (i >= 0x80) && b.toByteArray()[0] == y[0];
            assert a.toBitArray().toFloat8e4().toByteArray()[0] == x[0];
            assert b.toBitArray().toFloat8e5().toByteArray()[0] == y[0];
        }
    }

    static (Float8e4, Float8e5) passThrough(Float8e4 x, Float8e5 y) {
        return x, y;
    }

    void testFilledArrays(Float8e4 x, Float8e5 y, Int invalidSize) {
        Float8e4[] emptyE4 = new Float8e4[0](x);
        Float8e5[] emptyE5 = new Float8e5[0](y);
        assert emptyE4.empty && emptyE4.mutability == Fixed;
        assert emptyE5.empty && emptyE5.mutability == Fixed;

        try {
            Float8e4[] invalid = new Float8e4[invalidSize](x);
            assert as "expected IllegalArgument for negative array size";
        } catch (IllegalArgument e) {
        }

        // Reading the last partial word through the iterator must preserve the sign bit.
        Float8e4[] a = new Float8e4[9](x);
        Float8e5[] b = new Float8e5[9](y);
        Int count = 0;
        for (Float8e4 value : a.iterator()) {
            assert value.negative && value == x;
            ++count;
        }
        assert count == 9;
        count = 0;
        for (Float8e5 value : b.iterator()) {
            assert value.negative && value == y;
            ++count;
        }
        assert count == 9;
    }

    void testIndexedValues(Float8e4 x, Float8e5 y) {
        function Float8e4(Int) initE4 = i -> i == 8 ? x : -x;
        function Float8e5(Int) initE5 = i -> i == 8 ? y : -y;
        Float8e4[] a = new Float8e4[10](initE4);
        Float8e5[] b = new Float8e5[10](initE5);

        // Store across a packed word boundary, then update the first byte of the next word.
        a[7] = a[8];
        b[7] = b[8];
        a[8] += 1.0;
        b[8] += 1.0;
        assert a[7] == x && a[8] == -2.5 && a[9] == -x;
        assert b[7] == y && b[8] == -2.5 && b[9] == -y;
        assert a[7] < a[8] && a[8].negative;
        assert b[7] < b[8] && b[8].negative;
        testStorage(a[7], b[7]);
    }
}
