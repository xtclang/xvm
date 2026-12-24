class Dec128Tests {

    void run() {
        // Comparison tests
        testDec128CompareEq();
        testDec128CompareGe();
        testDec128CompareGt(1234, 1234.0);
        testDec128CompareLe();
        testDec128CompareLt();

        // Field tests
        testDec128AsField();
        testDec128AsNullableField();
        testDec128AsNullableFieldNull();

        // Constant field and constructor tests
        testDec128AsConstField();
        testNullableDecAsConstField();
        testNullableDecAsConstFieldNull();

        // Method parameter tests
        testDec128AsParam();
        testDec128AsNullableParam();
        testDec128AsNullableParamNull();
        testDec128AsMultiParams();
        testDec128AsMultiNullableParams();

        // Method return tests
        testDec128Return();
        testDec128ConditionalReturn();
        testDec128ReturnStringDec128();
        testDec128ReturnDec128Dec();
        testDec128ReturnTwoDec128();
        testNullableDecReturn();
        testNullableDecAsDecReturn();
        testDecAsNullableDecReturn();
        testNullableDecConditionalReturn();

        // Number tests
        testDec128Arithmetic(1, 3, -1234567890123456789012345678901234);
        new DivRemTarget().test(13.50000000000000000000000000000001, 5);
        testDec128Rounding(2.1, 2.5);
        testDec128Functions(1, 2);
        testDec128Split(-98.76543210987654321098765432109876);
        testDec128SpecialValues(1, 0);

        // Stringable
        testAppendTo();
        testEstimateStringLength();

    }

    // ----- comparison tests ----------------------------------------------------------------------

    void testDec128CompareEq() {
        Dec128 n = 1234;
        assert n == 1234;
    }

    void testDec128CompareGe() {
        Dec128 n = 1234;
        assert n >= 1000;
        assert n >= 1234;
    }

    void testDec128CompareGt(Dec128 n, Dec128 equal) {
        assert n > 1233;
        Boolean greater = n > equal;
        assert !greater && n >= equal;
        if (n > equal) {
            assert as "Equal decimals must not compare greater";
        }
    }

    void testDec128CompareLe() {
        Dec128 n = 1234;
        assert n <= 1235;
        assert n <= 1234;
    }

    void testDec128CompareLt() {
        Dec128 n = 1234;
        assert n < 1235;
    }

    // ----- field tests ---------------------------------------------------------------------------

    void testDec128AsField() {
        Dec128AsField n = new Dec128AsField();
        assert n.Field == 1234;
    }

    static class Dec128AsField {
        Dec128 Field = 1234;
    }

    void testDec128AsNullableField() {
        Dec128AsNullableField n = new Dec128AsNullableField();
        assert n.field == 9876;
    }

    static class Dec128AsNullableField {
        Dec128? field = 9876;
    }

    void testDec128AsNullableFieldNull() {
        Dec128NullField n = new Dec128NullField();
        assert n.field == Null;
    }

    static class Dec128NullField {
        Dec128? field = Null;
    }

    void testDec128AsConstField() {
        Dec128       n = 1234;
        NumberHolder h = new NumberHolder(n);
        assert h.n == 1234;
    }

    static const NumberHolder(Dec128 n) {
    }

    void testNullableDecAsConstField() {
        Dec128                  n = 9876543;
        NullableNumberHolder h = new NullableNumberHolder(n);
        assert h.n == n;
    }

    void testNullableDecAsConstFieldNull() {
        NullableNumberHolder h = new NullableNumberHolder(Null);
        assert h.n == Null;
    }

    static const NullableNumberHolder(Dec128? n) {
    }

    // ----- parameter tests -----------------------------------------------------------------------

    void testDec128AsParam() {
        Dec128 n = 1234;
        Dec128Param(n);
    }

    void Dec128Param(Dec128 n) {
        assert n == 1234;
    }

    void testDec128AsNullableParam() {
        Dec128 n = 1234;
        Boolean isNull = Dec128NullableParam(n);
        assert isNull == False;
    }

    void testDec128AsNullableParamNull() {
        Boolean isNull = Dec128NullableParam(Null);
        assert isNull == True;
    }

    Boolean Dec128NullableParam(Dec128? n) {
        if (n.is(Dec128)) {
            assert n == 1234;
            return False;
        }
        return True;
    }

    void testDec128AsMultiParams() {
        Dec128MultiParams(1234, 98765432);
    }

    void Dec128MultiParams(Dec128 n1, Dec128 n2) {
        assert n1 == 1234;
        assert n2 == 98765432;
    }

    void testDec128AsMultiNullableParams() {
        Boolean b1;
        Boolean b2;
        (b1, b2) = Dec128MultiNullableParams(1234, 12349876);
        assert b1 == True;
        assert b2 == True;
        (b1, b2) = Dec128MultiNullableParams(1234, Null);
        assert b1 == True;
        assert b2 == False;
        (b1, b2) = Dec128MultiNullableParams(Null, 12349876);
        assert b1 == False;
        assert b2 == True;
        (b1, b2) = Dec128MultiNullableParams(Null, Null);
        assert b1 == False;
        assert b2 == False;
    }

    (Boolean, Boolean) Dec128MultiNullableParams(Dec128? n1, Dec128? n2) {
        Boolean b1 = False;
        Boolean b2 = False;
        if (n1.is(Dec128)) {
            assert n1 == 1234;
            b1 = True;
        }
        if (n2.is(Dec128)) {
            assert n2 == 12349876;
            b2 = True;
        }
        return b1, b2;
    }

    // ----- return tests --------------------------------------------------------------------------

    void testDec128Return() {
        Dec128 n = returnDec128();
        assert n == 1234;
    }

    Dec128 returnDec128() {
        Dec128 n = 1234;
        return n;
    }

    void testDec128ConditionalReturn() {
        assert Dec128 n := returnConditionalDec128();
        assert n == 1234;
    }

    conditional Dec128 returnConditionalDec128() {
        Dec128 n = 1234;
        return True, n;
    }

    void testDec128ReturnStringDec128() {
        (String s, Dec128 n) = returnStringDec128();
        assert s == "Foo";
        assert n == 9876;
    }

    (String, Dec128) returnStringDec128() {
        Dec128 n = 9876;
        return "Foo", n;
    }

    void testDec128ReturnDec128Dec() {
        (Dec128 n, Dec128 i) = returnDec128Dec();
        assert n == 9999;
        assert i == 19;
    }

    (Dec128, Dec128) returnDec128Dec() {
        Dec128 n = 9999;
        return n, 19;
    }

    void testDec128ReturnTwoDec128() {
        (Dec128 n1, Dec128 n2) = returnTwoDec128();
        assert n1 == 4567;
        assert n2 == 1290;
    }

    (Dec128, Dec128) returnTwoDec128() {
        Dec128 n1 = 4567;
        Dec128 n2 = 1290;
        return n1, n2;
    }

    void testNullableDecReturn() {
        Dec128? n = returnNullableDec(True);
        assert n == 987654321;
        n = returnNullableDec(False);
        assert n == Null;
    }

    Dec128? returnNullableDec(Boolean b) {
        Dec128 n = 987654321;
        if (b) {
            return n;
        }
        return Null;
    }

    void testNullableDecAsDecReturn() {
        Dec128 n = returnNullableDecAsDec();
        assert n == 98987676;
    }

    Dec128 returnNullableDecAsDec() {
        Dec128? n = 98987676;
        return n;
    }

    void testDecAsNullableDecReturn() {
        Dec128? n = returnDecAsNullableDec();
        assert n == 98987676;
    }

    Dec128? returnDecAsNullableDec() {
        Dec128 n = 98987676;
        return n;
    }

    void testNullableDecConditionalReturn() {
        assert Dec128? n := returnConditionalNullableDec(0);
        assert n == 191919;
        assert n := returnConditionalNullableDec(1);
        assert n == Null;
        assert returnConditionalNullableDec(2) == False;
    }

    conditional Dec128? returnConditionalNullableDec(Dec128 i) {
        Dec128? n = 191919;
        if (i == 0) {
            return True, n;
        }
        if (i == 1) {
            return True, Null;
        }
        return False;
    }

    // ----- Number tests --------------------------------------------------------------------------

    void testDec128Arithmetic(Dec128 one, Dec128 three, Dec128 dividend) {
        assert one + 0.1 == 1.1;
        assert one - 0.9 == 0.1;
        assert one / three == 0.3333333333333333333333333333333333;
        assert one / three * three == 0.9999999999999999999999999999999999;
        assert dividend % three == 2;
        assert one % (-three) == -2;
        assert dividend.remainder(three) == -one;
        (Dec128 quotient, Dec128 remainder) = dividend /% three;
        assert quotient == -411522630041152263004115226300411;
        assert remainder == -one;
        assert quotient * three + remainder == dividend;

        (quotient, _) = (-dividend) /% three;
        assert quotient == 411522630041152263004115226300411;
        (_, remainder) = (-dividend) /% three;
        assert remainder == one;
    }

    class DivRemTarget {
        Dec128 seen = 0;

        Dec128 quotient {
            @Override
            void set(Dec128 value) {
                // A second /% reuses the return slots that held the outer remainder.
                (Dec128 q, Dec128 r) = value /% 2;
                seen = q * 2 + r;
            }
        }

        void test(Dec128 dividend, Dec128 divisor) {
            Dec128 remainder;
            (quotient, remainder) = dividend /% divisor;
            assert seen == 2;
            assert remainder == 3.50000000000000000000000000000001;
        }
    }

    void testDec128Rounding(Dec128 belowHalf, Dec128 tie) {
        Dec128 three = 3;
        Dec128 four  = 4;

        assert belowHalf.round() == 2;
        assert tie.round() == three;
        assert (-tie).round(TiesToAway) == -three;
        assert tie.round(TiesToEven) == 2;

        Dec128 positive = 3.8;
        assert positive.round() == four;
        assert positive.floor() == three;
        assert positive.ceil() == four;
        assert positive.round(TowardZero) == three;

        Dec128 negative = -3.8;
        assert negative.round() == -four;
        assert negative.floor() == -four;
        assert negative.ceil() == -three;
        assert negative.round(TowardZero) == -three;
    }

    void testDec128Functions(Dec128 one, Dec128 two) {
        assert two.sqrt() == 1.414213562373095048801688724209698;
        assert two.cbrt() == 1.259921049894873164767210607278228;
        assert two.pow(two) == 4;
        assert two.log2() == one;
        assert one.log().exp() == one;
        assert one.deg2rad() == 0.01745329251994329576923690768488613;
        assert one.atan2(one) == 0.7853981633974483096156608458198757;
        assert two.scaleByPow(-2) == 0.02;
        assert one.nextUp() == 1.000000000000000000000000000000001;
        assert one.nextDown() == 0.9999999999999999999999999999999999;
    }

    void testDec128Split(Dec128 value) {
        (Boolean negative, Int128 coefficient, Int exponent) = value.split();
        assert negative;
        assert coefficient == 9_876_543_210_987_654_321_098_765_432_109_876;
        assert exponent == -32;
        assert value.significand.toInt128() == coefficient;
        assert value.exponent.toInt() == exponent;
    }

    void testDec128SpecialValues(Dec128 one, Dec128 zero) {
        Dec128 negativeZero = -zero;
        assert negativeZero == zero;
        assert negativeZero.negative;
        assert negativeZero.toDec32().negative;
        assert negativeZero.toDec64().negative;
        assert negativeZero.toFloat32().negative;
        assert negativeZero.toFloat64().negative;
        assert one / zero == Dec128.PositiveInfinity;
        assert one / negativeZero == Dec128.NegativeInfinity;
        assert (zero / zero).NaN;
        assert (zero * Dec128.PositiveInfinity).NaN;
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

    String callAppendTo(Dec128 n) {
        StringBuffer buf = new StringBuffer();
        n.appendTo(buf);
        return buf.toString();
    }

    void testEstimateStringLength() {
        Dec128 n = 0;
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
