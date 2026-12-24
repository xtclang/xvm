class Dec64Tests {

    void run() {
        // Comparison tests
        testDec64CompareEq();
        testDec64CompareGe();
        testDec64CompareGt(1234, 1234.0);
        testDec64CompareLe();
        testDec64CompareLt();

        // Field tests
        testDec64AsField();
        testDec64AsNullableField();
        testDec64AsNullableFieldNull();

        // Constant field and constructor tests
        testDec64AsConstField();
        testNullableDecAsConstField();
        testNullableDecAsConstFieldNull();

        // Method parameter tests
        testDec64AsParam();
        testDec64AsNullableParam();
        testDec64AsNullableParamNull();
        testDec64AsMultiParams();
        testDec64AsMultiNullableParams();

        // Method return tests
        testDec64Return();
        testDec64ConditionalReturn();
        testDec64ReturnStringDec64();
        testDec64ReturnDec64Dec();
        testDec64ReturnTwoDec64();
        testNullableDecReturn();
        testNullableDecAsDecReturn();
        testDecAsNullableDecReturn();
        testNullableDecConditionalReturn();

        // Number tests
        testDec64toArray();
        testDec64Arithmetic(4.2, 1, 3);
        new DivRemTarget().test(13, 5);
        testDec64Rounding(2.1, 2.5);
        testDec64Functions(1, 2);
        testDec64Split(-98.76543210987653);
        testDec64SpecialValues(1, 0);

        // Stringable
        testAppendTo();
        testEstimateStringLength();

    }

    // ----- comparison tests ----------------------------------------------------------------------

    void testDec64CompareEq() {
        Dec64 n = 1234;
        assert n == 1234;
    }

    void testDec64CompareGe() {
        Dec64 n = 1234;
        assert n >= 1000;
        assert n >= 1234;
    }

    void testDec64CompareGt(Dec64 n, Dec64 equal) {
        assert n > 1233;
        Boolean greater = n > equal;
        assert !greater && n >= equal;
        if (n > equal) {
            assert as "Equal decimals must not compare greater";
        }
    }

    void testDec64CompareLe() {
        Dec64 n = 1234;
        assert n <= 1235;
        assert n <= 1234;
    }

    void testDec64CompareLt() {
        Dec64 n = 1234;
        assert n < 1235;
    }

    // ----- field tests ---------------------------------------------------------------------------

    void testDec64AsField() {
        Dec64AsField n = new Dec64AsField();
        assert n.Field == 1234;
    }

    static class Dec64AsField {
        Dec64 Field = 1234;
    }

    void testDec64AsNullableField() {
        Dec64AsNullableField n = new Dec64AsNullableField();
        assert n.field == 9876;
    }

    static class Dec64AsNullableField {
        Dec64? field = 9876;
    }

    void testDec64AsNullableFieldNull() {
        Dec64NullField n = new Dec64NullField();
        assert n.field == Null;
    }

    static class Dec64NullField {
        Dec64? field = Null;
    }

    void testDec64AsConstField() {
        Dec64       n = 1234;
        NumberHolder h = new NumberHolder(n);
        assert h.n == 1234;
    }

    static const NumberHolder(Dec64 n) {
    }

    void testNullableDecAsConstField() {
        Dec64                  n = 9876543;
        NullableNumberHolder h = new NullableNumberHolder(n);
        assert h.n == n;
    }

    void testNullableDecAsConstFieldNull() {
        NullableNumberHolder h = new NullableNumberHolder(Null);
        assert h.n == Null;
    }

    static const NullableNumberHolder(Dec64? n) {
    }

    // ----- parameter tests -----------------------------------------------------------------------

    void testDec64AsParam() {
        Dec64 n = 1234;
        Dec64Param(n);
    }

    void Dec64Param(Dec64 n) {
        assert n == 1234;
    }

    void testDec64AsNullableParam() {
        Dec64 n = 1234;
        Boolean isNull = Dec64NullableParam(n);
        assert isNull == False;
    }

    void testDec64AsNullableParamNull() {
        Boolean isNull = Dec64NullableParam(Null);
        assert isNull == True;
    }

    Boolean Dec64NullableParam(Dec64? n) {
        if (n.is(Dec64)) {
            assert n == 1234;
            return False;
        }
        return True;
    }

    void testDec64AsMultiParams() {
        Dec64MultiParams(1234, 98765432);
    }

    void Dec64MultiParams(Dec64 n1, Dec64 n2) {
        assert n1 == 1234;
        assert n2 == 98765432;
    }

    void testDec64AsMultiNullableParams() {
        Boolean b1;
        Boolean b2;
        (b1, b2) = Dec64MultiNullableParams(1234, 12349876);
        assert b1 == True;
        assert b2 == True;
        (b1, b2) = Dec64MultiNullableParams(1234, Null);
        assert b1 == True;
        assert b2 == False;
        (b1, b2) = Dec64MultiNullableParams(Null, 12349876);
        assert b1 == False;
        assert b2 == True;
        (b1, b2) = Dec64MultiNullableParams(Null, Null);
        assert b1 == False;
        assert b2 == False;
    }

    (Boolean, Boolean) Dec64MultiNullableParams(Dec64? n1, Dec64? n2) {
        Boolean b1 = False;
        Boolean b2 = False;
        if (n1.is(Dec64)) {
            assert n1 == 1234;
            b1 = True;
        }
        if (n2.is(Dec64)) {
            assert n2 == 12349876;
            b2 = True;
        }
        return b1, b2;
    }

    // ----- return tests --------------------------------------------------------------------------

    void testDec64Return() {
        Dec64 n = returnDec64();
        assert n == 1234;
    }

    Dec64 returnDec64() {
        Dec64 n = 1234;
        return n;
    }

    void testDec64ConditionalReturn() {
        assert Dec64 n := returnConditionalDec64();
        assert n == 1234;
    }

    conditional Dec64 returnConditionalDec64() {
        Dec64 n = 1234;
        return True, n;
    }

    void testDec64ReturnStringDec64() {
        (String s, Dec64 n) = returnStringDec64();
        assert s == "Foo";
        assert n == 9876;
    }

    (String, Dec64) returnStringDec64() {
        Dec64 n = 9876;
        return "Foo", n;
    }

    void testDec64ReturnDec64Dec() {
        (Dec64 n, Dec64 i) = returnDec64Dec();
        assert n == 9999;
        assert i == 19;
    }

    (Dec64, Dec64) returnDec64Dec() {
        Dec64 n = 9999;
        return n, 19;
    }

    void testDec64ReturnTwoDec64() {
        (Dec64 n1, Dec64 n2) = returnTwoDec64();
        assert n1 == 4567;
        assert n2 == 1290;
    }

    (Dec64, Dec64) returnTwoDec64() {
        Dec64 n1 = 4567;
        Dec64 n2 = 1290;
        return n1, n2;
    }

    void testNullableDecReturn() {
        Dec64? n = returnNullableDec(True);
        assert n == 987654321;
        n = returnNullableDec(False);
        assert n == Null;
    }

    Dec64? returnNullableDec(Boolean b) {
        Dec64 n = 987654321;
        if (b) {
            return n;
        }
        return Null;
    }

    void testNullableDecAsDecReturn() {
        Dec64 n = returnNullableDecAsDec();
        assert n == 98987676;
    }

    Dec64 returnNullableDecAsDec() {
        Dec64? n = 98987676;
        return n;
    }

    void testDecAsNullableDecReturn() {
        Dec64? n = returnDecAsNullableDec();
        assert n == 98987676;
    }

    Dec64? returnDecAsNullableDec() {
        Dec64 n = 98987676;
        return n;
    }

    void testNullableDecConditionalReturn() {
        assert Dec64? n := returnConditionalNullableDec(0);
        assert n == 191919;
        assert n := returnConditionalNullableDec(1);
        assert n == Null;
        assert returnConditionalNullableDec(2) == False;
    }

    conditional Dec64? returnConditionalNullableDec(Dec64 i) {
        Dec64? n = 191919;
        if (i == 0) {
            return True, n;
        }
        if (i == 1) {
            return True, Null;
        }
        return False;
    }

    // ----- Number tests --------------------------------------------------------------------------

    void testDec64toArray() {
        Dec64 value = 4.2;

        assert new Dec64(value.toBitArray()) == value;
        assert new Dec64(value.toByteArray()) == value;
    }

    void testDec64Arithmetic(Dec64 value, Dec64 one, Dec64 three) {
        assert value + 1 == 5.2;
        assert value + 1 - 1 == value;
        assert value * 10 == 42.0;
        assert value * 10 == 42;
        assert value * 10 / 10 == value;
        assert one / three == 0.3333333333333333;
        assert one / three * three == 0.9999999999999999;
        assert (-one) % three == 2;
        assert one % (-three) == -2;
        assert (-one).remainder(three) == -one;
        (Dec64 quotient, Dec64 remainder) = (-one) /% three;
        assert quotient == 0;
        assert remainder == -one;

        (quotient, _) = value /% three;
        assert quotient == one;
        (_, remainder) = value /% three;
        assert remainder == 1.2;
    }

    class DivRemTarget {
        Dec64 seen = 0;

        Dec64 quotient {
            @Override
            void set(Dec64 value) {
                // A second /% reuses the return slots that held the outer remainder.
                (Dec64 q, Dec64 r) = value /% 2;
                seen = q * 2 + r;
            }
        }

        void test(Dec64 dividend, Dec64 divisor) {
            Dec64 remainder;
            (quotient, remainder) = dividend /% divisor;
            assert seen == 2;
            assert remainder == 3;
        }
    }

    void testDec64Rounding(Dec64 belowHalf, Dec64 tie) {
        assert belowHalf.round() == 2;
        assert tie.round() == 3;
        assert (-tie).round(TiesToAway) == -3;
        assert tie.round(TiesToEven) == 2;

        Dec64 positive = 3.8;
        assert positive.round() == 4;
        assert positive.floor() == 3;
        assert positive.ceil() == 4;
        assert positive.round(TowardZero) == 3;

        Dec64 negative = -3.8;
        assert negative.round() == -4;
        assert negative.floor() == -4;
        assert negative.ceil() == -3;
        assert negative.round(TowardZero) == -3;
    }

    void testDec64Functions(Dec64 one, Dec64 two) {
        assert two.sqrt() == 1.414213562373095;
        assert two.cbrt() == 1.259921049894873;
        assert two.pow(two) == 4;
        assert two.log2() == one;
        assert one.log().exp() == one;
        assert one.deg2rad() == 0.01745329251994330;
        assert one.atan2(one) == 0.7853981633974483;
        assert two.scaleByPow(-2) == 0.02;
        assert one.nextUp() == 1.000000000000001;
        assert one.nextDown() == 0.9999999999999999;
    }

    void testDec64Split(Dec64 value) {
        (Boolean negative, Int coefficient, Int exponent) = value.split();
        assert negative;
        assert coefficient == 9_876_543_210_987_653;
        assert exponent == -14;
        assert value.significand.toInt() == coefficient;
        assert value.exponent.toInt() == exponent;
    }

    void testDec64SpecialValues(Dec64 one, Dec64 zero) {
        Dec64 negativeZero = -zero;
        assert negativeZero == zero;
        assert negativeZero.negative;
        assert negativeZero.toDec32().negative;
        assert negativeZero.toDec128().negative;
        assert negativeZero.toFloat32().negative;
        assert negativeZero.toFloat64().negative;
        assert one / zero == Dec64.PositiveInfinity;
        assert one / negativeZero == Dec64.NegativeInfinity;
        assert (zero / zero).NaN;
        assert (zero * Dec64.PositiveInfinity).NaN;
    }

    // ----- Stringable tests ----------------------------------------------------------------------

    void testAppendTo() {
        assert callAppendTo(0) == "0";
        assert callAppendTo(1) == "1";
        assert callAppendTo(-1) == "-1";
        assert callAppendTo(10) == "10";
        assert callAppendTo(-10) == "-10";
        assert callAppendTo(1000) == "1000";
        assert callAppendTo(-1000) == "-1000";
        assert callAppendTo(198765) == "198765";
        assert callAppendTo(-198765) == "-198765";
    }

    String callAppendTo(Dec64 n) {
        StringBuffer buf = new StringBuffer();
        n.appendTo(buf);
        return buf.toString();
    }

    void testEstimateStringLength() {
        Dec64 n = 0;
        assert n.estimateStringLength() == 1;
        n = 1;
        assert n.estimateStringLength() == 1;
        n = -1;
        assert n.estimateStringLength() == 2;
        n = 10;
        assert n.estimateStringLength() == 2;
        n = -10;
        assert n.estimateStringLength() == 3;
        n = 1000;
        assert n.estimateStringLength() == 4;
        n = -1000;
        assert n.estimateStringLength() == 5;
        n = 9876543;
        assert n.estimateStringLength() == 7;
        n = -9876543;
        assert n.estimateStringLength() == 8;
    }
}
