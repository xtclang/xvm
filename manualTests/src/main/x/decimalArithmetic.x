module TestDecimalArithmetic {
    void run() {
        testFixed();
        testVariable();
    }

    void testFixed() {
        Dec32 z32 = new Dec32("-0");
        Dec32 one32 = new Dec32("1");
        assert (z32 + z32).negative;
        assert (z32 * Dec32.PositiveInfinity).NaN;
        assert one32 / z32 == Dec32.NegativeInfinity;
        assert new Dec32("10.1").round() == 10;
        assert new Dec32("10.5").round() == 11;
        assert new Dec32("-10.5").round() == -11;

        Dec64 z64 = new Dec64("-0");
        Dec64 one64 = new Dec64("1");
        assert (z64 + z64).negative;
        assert (z64 * Dec64.PositiveInfinity).NaN;
        assert one64 / z64 == Dec64.NegativeInfinity;
        assert new Dec64("10.1").round() == 10;
        assert new Dec64("10.5").round() == 11;
        assert new Dec64("-10.5").round() == -11;

        Dec128 z128 = new Dec128("-0");
        Dec128 one128 = new Dec128("1");
        assert (z128 + z128).negative;
        assert (z128 * Dec128.PositiveInfinity).NaN;
        assert one128 / z128 == Dec128.NegativeInfinity;
        assert new Dec128("10.1").round() == 10;
        assert new Dec128("10.5").round() == 11;
        assert new Dec128("-10.5").round() == -11;
    }

    void testVariable() {
        DecN a = new DecN("1.5");
        DecN b = new DecN("2.5");
        assert a + b == new DecN("4");
        assert b - a == new DecN("1");
        assert a * b == new DecN("3.75");
        assert b / new DecN("2") == new DecN("1.25");
        (Boolean negative, IntN sig, IntN exp) = a.split();
        assert !negative && sig == 15 && exp == -1;

        // Even when the exponent is too wide for an Int, the coefficient determines zero.
        assert new DecN(new Byte[128](0)).sign == Zero;
        assert new DecN(new Byte[128](i -> i == 127 ? 1 : 0)).sign == Positive;
        assert new DecN(#ECB89680).sign == Zero;

        assert new DecN("10.1").round() == new DecN("10");
        assert new DecN("10.5").round() == new DecN("11");
        assert new DecN("-10.5").round() == new DecN("-11");
        assert new DecN("1e400").toDec128() == new Dec128("1e400");
        assert new DecN("1.25").toDec64() == new Dec64("1.25");
        assert new DecN("1.25").toDec32() == new Dec32("1.25");
        assert new DecN(a.toBitArray()) == a;
        assert new DecN(a.toByteArray()) == a;
        assert new DecN("1") / new DecN("3") == new DecN("0.3333333333333333");
        assert a.bitLength == 32 && a.precision == 7;
        assert a.emax == 96 && a.bias == 101;
        assert DecN.zero() + DecN.one() == new DecN("1");
        assert new DecN("-0").negative;
        assert new DecN("-0").toFloat64().negative;
        assert new Dec32("-0").toFloat32().negative;
        assert new Float64("-0").toDec128().negative;
        assert new DecN("1.25").toFloat32() == Float32:1.25;
        assert new FPLiteral("-0").toDecN().negative;
        assert DecN n := DecN.parse("12345678901234567890123456789012345");
        assert n.bitLength == 256;
        assert n + new DecN("1") == new DecN("12345678901234567890123456789012346");
        assert !DecN.parse("xyz");
        DecN c = 1.25;
        assert b / new DecN("2") == c;

        DecN folded = DecN:1.25 + DecN:2.75;
        assert folded == new DecN("4");
        assert new Int64("999").toDecN() == new DecN("999");
        assert new IntN("12345678901234567890123456789012345").toDecN() == n;
        assert new Dec64("-0").toDecN().negative;
        assert new DecN("-0").toDec32().negative;
        DecN wide = new DecN(
                "12345678901234567890123456789012345678901234567890123456789012345678901");
        assert wide.bitLength == 512 && wide.precision == 142;
        assert wide + new DecN("1") - wide == new DecN("1");
        assert new DecN("12.3").toString() == "12.3";
        assert new DecN("0") / new DecN("1") == new DecN("0");
        assert (a / new DecN("0")).infinity;
        assert (new DecN("0") / new DecN("0")).NaN;

        assert new DecN("1e96").bitLength == 32;
        assert new DecN("1e97").bitLength == 64;
        assert new DecN("1e400").bitLength == 128;
        DecN large = new DecN("1e6200");
        assert large.bitLength == 256;
        assert large.nextUp().bitLength == 256 && large.nextUp().finite;
        assert large.nextDown() < large && large.nextUp() > large;
        assert large.nextUp().nextDown() == large;
        assert large.nextDown().nextUp() == large;
        assert new DecN("1e6200") - new DecN("1e6200") == new DecN("0");
    }
}
