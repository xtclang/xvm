class Dec32Tests {

    void run() {
        // Comparison tests
        testDec32CompareEq();
        testDec32CompareGe();
        testDec32CompareGt(1234, 1234.0);
        testDec32CompareLe();
        testDec32CompareLt();

        // Field tests
        testDec32AsField();
        testDec32AsNullableField();
        testDec32AsNullableFieldNull();

        // Constant field and constructor tests
        testDec32AsConstField();
        testNullableDecAsConstField();
        testNullableDecAsConstFieldNull();

        // Method parameter tests
        testDec32AsParam();
        testDec32AsNullableParam();
        testDec32AsNullableParamNull();
        testDec32AsMultiParams();
        testDec32AsMultiNullableParams();

        // Method return tests
        testDec32Return();
        testDec32ConditionalReturn();
        testDec32ReturnStringDec32();
        testDec32ReturnDec32Dec();
        testDec32ReturnTwoDec32();
        testNullableDecReturn();
        testNullableDecAsDecReturn();
        testDecAsNullableDecReturn();
        testNullableDecConditionalReturn();

        // Number tests
        testDec32Rounding(2.1, 2.5);
        testDec32Functions(1, 2);
        testDec32Split(-89.12345);

        // Stringable
        testAppendTo();
        testEstimateStringLength();

        // Op tests
        testDec32Arithmetic(1, 3);
        testDec32SpecialValues(1, 0);
    }

    // ----- comparison tests ----------------------------------------------------------------------

    void testDec32CompareEq() {
        Dec32 n = 1234;
        assert n == 1234;
    }

    void testDec32CompareGe() {
        Dec32 n = 1234;
        assert n >= 1000;
        assert n >= 1234;
    }

    void testDec32CompareGt(Dec32 n, Dec32 equal) {
        assert n > 1233;
        Boolean greater = n > equal;
        assert !greater && n >= equal;
        if (n > equal) {
            assert as "Equal decimals must not compare greater";
        }
    }

    void testDec32CompareLe() {
        Dec32 n = 1234;
        assert n <= 1235;
        assert n <= 1234;
    }

    void testDec32CompareLt() {
        Dec32 n = 1234;
        assert n < 1235;
    }

    // ----- field tests ---------------------------------------------------------------------------

    void testDec32AsField() {
        Dec32AsField n = new Dec32AsField();
        assert n.Field == 1234;
    }

    static class Dec32AsField {
        Dec32 Field = 1234;
    }

    void testDec32AsNullableField() {
        Dec32AsNullableField n = new Dec32AsNullableField();
        assert n.field == 9876;
    }

    static class Dec32AsNullableField {
        Dec32? field = 9876;
    }

    void testDec32AsNullableFieldNull() {
        Dec32NullField n = new Dec32NullField();
        assert n.field == Null;
    }

    static class Dec32NullField {
        Dec32? field = Null;
    }

    void testDec32AsConstField() {
        Dec32       n = 1234;
        NumberHolder h = new NumberHolder(n);
        assert h.n == 1234;
    }

    static const NumberHolder(Dec32 n) {
    }

    void testNullableDecAsConstField() {
        Dec32                  n = 9876543;
        NullableNumberHolder h = new NullableNumberHolder(n);
        assert h.n == n;
    }

    void testNullableDecAsConstFieldNull() {
        NullableNumberHolder h = new NullableNumberHolder(Null);
        assert h.n == Null;
    }

    static const NullableNumberHolder(Dec32? n) {
    }

    // ----- parameter tests -----------------------------------------------------------------------

    void testDec32AsParam() {
        Dec32 n = 1234;
        Dec32Param(n);
    }

    void Dec32Param(Dec32 n) {
        assert n == 1234;
    }

    void testDec32AsNullableParam() {
        Dec32 n = 1234;
        Boolean isNull = Dec32NullableParam(n);
        assert isNull == False;
    }

    void testDec32AsNullableParamNull() {
        Boolean isNull = Dec32NullableParam(Null);
        assert isNull == True;
    }

    Boolean Dec32NullableParam(Dec32? n) {
        if (n.is(Dec32)) {
            assert n == 1234;
            return False;
        }
        return True;
    }

    void testDec32AsMultiParams() {
        Dec32MultiParams(1234, 98765432);
    }

    void Dec32MultiParams(Dec32 n1, Dec32 n2) {
        assert n1 == 1234;
        assert n2 == 98765432;
    }

    void testDec32AsMultiNullableParams() {
        Boolean b1;
        Boolean b2;
        (b1, b2) = Dec32MultiNullableParams(1234, 12349876);
        assert b1 == True;
        assert b2 == True;
        (b1, b2) = Dec32MultiNullableParams(1234, Null);
        assert b1 == True;
        assert b2 == False;
        (b1, b2) = Dec32MultiNullableParams(Null, 12349876);
        assert b1 == False;
        assert b2 == True;
        (b1, b2) = Dec32MultiNullableParams(Null, Null);
        assert b1 == False;
        assert b2 == False;
    }

    (Boolean, Boolean) Dec32MultiNullableParams(Dec32? n1, Dec32? n2) {
        Boolean b1 = False;
        Boolean b2 = False;
        if (n1.is(Dec32)) {
            assert n1 == 1234;
            b1 = True;
        }
        if (n2.is(Dec32)) {
            assert n2 == 12349876;
            b2 = True;
        }
        return b1, b2;
    }

    // ----- return tests --------------------------------------------------------------------------

    void testDec32Return() {
        Dec32 n = returnDec32();
        assert n == 1234;
    }

    Dec32 returnDec32() {
        Dec32 n = 1234;
        return n;
    }

    void testDec32ConditionalReturn() {
        assert Dec32 n := returnConditionalDec32();
        assert n == 1234;
    }

    conditional Dec32 returnConditionalDec32() {
        Dec32 n = 1234;
        return True, n;
    }

    void testDec32ReturnStringDec32() {
        (String s, Dec32 n) = returnStringDec32();
        assert s == "Foo";
        assert n == 9876;
    }

    (String, Dec32) returnStringDec32() {
        Dec32 n = 9876;
        return "Foo", n;
    }

    void testDec32ReturnDec32Dec() {
        (Dec32 n, Dec32 i) = returnDec32Dec();
        assert n == 9999;
        assert i == 19;
    }

    (Dec32, Dec32) returnDec32Dec() {
        Dec32 n = 9999;
        return n, 19;
    }

    void testDec32ReturnTwoDec32() {
        (Dec32 n1, Dec32 n2) = returnTwoDec32();
        assert n1 == 4567;
        assert n2 == 1290;
    }

    (Dec32, Dec32) returnTwoDec32() {
        Dec32 n1 = 4567;
        Dec32 n2 = 1290;
        return n1, n2;
    }

    void testNullableDecReturn() {
        Dec32? n = returnNullableDec(True);
        assert n == 987654321;
        n = returnNullableDec(False);
        assert n == Null;
    }

    Dec32? returnNullableDec(Boolean b) {
        Dec32 n = 987654321;
        if (b) {
            return n;
        }
        return Null;
    }

    void testNullableDecAsDecReturn() {
        Dec32 n = returnNullableDecAsDec();
        assert n == 98987676;
    }

    Dec32 returnNullableDecAsDec() {
        Dec32? n = 98987676;
        return n;
    }

    void testDecAsNullableDecReturn() {
        Dec32? n = returnDecAsNullableDec();
        assert n == 98987676;
    }

    Dec32? returnDecAsNullableDec() {
        Dec32 n = 98987676;
        return n;
    }

    void testNullableDecConditionalReturn() {
        assert Dec32? n := returnConditionalNullableDec(0);
        assert n == 191919;
        assert n := returnConditionalNullableDec(1);
        assert n == Null;
        assert returnConditionalNullableDec(2) == False;
    }

    conditional Dec32? returnConditionalNullableDec(Dec32 i) {
        Dec32? n = 191919;
        if (i == 0) {
            return True, n;
        }
        if (i == 1) {
            return True, Null;
        }
        return False;
    }

    // ----- Number tests --------------------------------------------------------------------------

    void testDec32Rounding(Dec32 belowHalf, Dec32 tie) {
        Dec32 three = 3;
        Dec32 four  = 4;

        assert belowHalf.round() == 2;
        assert tie.round() == three;
        assert (-tie).round(TiesToAway) == -three;
        assert tie.round(TiesToEven) == 2;

        Dec32 positive = 3.8;
        assert positive.round() == four;
        assert positive.floor() == three;
        assert positive.ceil() == four;
        assert positive.round(TowardZero) == three;

        Dec32 negative = -3.8;
        assert negative.round() == -four;
        assert negative.floor() == -four;
        assert negative.ceil() == -three;
        assert negative.round(TowardZero) == -three;
    }

    void testDec32Functions(Dec32 one, Dec32 two) {
        assert two.sqrt() == 1.414214;
        assert two.cbrt() == 1.259921;
        assert two.pow(two) == 4;
        assert two.log2() == one;
        assert one.log().exp() == one;
        assert one.deg2rad() == 0.01745329;
        assert one.atan2(one) == 0.7853982;
        assert two.scaleByPow(-2) == 0.02;
        assert one.nextUp() == 1.000001;
        assert one.nextDown() == 0.9999999;
    }

    void testDec32Split(Dec32 value) {
        (Boolean negative, Int coefficient, Int exponent) = value.split();
        assert negative;
        assert coefficient == 8912345;
        assert exponent == -5;
        assert value.significand.toInt() == coefficient;
        assert value.exponent.toInt() == exponent;
    }

    void testDec32Arithmetic(Dec32 one, Dec32 three) {
        assert one + 0.1 == 1.1;
        assert one - 0.9 == 0.1;
        assert one / three == 0.3333333;
        assert one / three * three == 0.9999999;
        assert (-one) % three == 2;
        assert one % (-three) == -2;
        assert (-one).remainder(three) == -one;
        (Dec32 quotient, Dec32 remainder) = (-one) /% three;
        assert quotient == 0;
        assert remainder == -one;
    }

    void testDec32SpecialValues(Dec32 one, Dec32 zero) {
        Dec32 negativeZero = -zero;
        assert negativeZero == zero;
        assert negativeZero.negative;
        assert negativeZero.toDec64().negative;
        assert negativeZero.toDec128().negative;
        assert negativeZero.toFloat32().negative;
        assert negativeZero.toFloat64().negative;
        assert one / zero == Dec32.PositiveInfinity;
        assert one / negativeZero == Dec32.NegativeInfinity;
        assert (zero / zero).NaN;
        assert (zero * Dec32.PositiveInfinity).NaN;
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
    }

    String callAppendTo(Dec32 n) {
        StringBuffer buf = new StringBuffer();
        n.appendTo(buf);
        return buf.toString();
    }

    void testEstimateStringLength() {
        Dec32 n = 0;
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
    }
}
