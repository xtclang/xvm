class Float128Tests {
    void run() {
        Byte[] a = #3FFF_0123_4567_89AB_CDEF_0123_4567_89AB;
        Byte[] b = #C001_FEDC_BA98_7654_3210_FEDC_BA98_7654;
        Float128 x = new Float128(a);
        Float128 y = new Float128(b);
        checkBytes(x.toByteArray(), a);
        checkBytes(y.toByteArray(), b);
        assert new Float128(x.bits) == x;

        (Float128 first, Float128 second) = swap(x, y);
        assert first == y && second == x;
        checkBytes(identity(x).toByteArray(), a);
        checkBytes(unbox(box(y)).toByteArray(), b);
        assert new Holder(x).value == x;
        assert maybe(x) == x;
        assert maybe(Null) == Null;

        assert x.finite && !x.negative && y.negative;
        assert x.precision == 113 && x.exponentBitLength == 15;
        assert x.significandBitLength == 112;
        assert y < x && -y == y.abs();
        assert x.toFloat128() == x;
        checkConversions();
        checkRoundingAndRoots(1);
        checkArithmetic(1, 3);
        assert x < new Float128(#3FFF_0123_4567_89AB_CDEF_0123_4567_89AC);

        (Boolean negative, Int128 fraction, Int exponent) = x.split();
        assert !negative && exponent == 0x3FFF;
        assert fraction == 0x0123_4567_89AB_CDEF_0123_4567_89AB;
        assert x.significand.toInt128() == fraction;
        assert x.exponent.toInt() == exponent;

        Float128 zero = 0;
        assert Float128.zero() == zero;
        assert Float128.one() == new Float128(#3FFF_0000_0000_0000_0000_0000_0000_0000);
        assert !zero.negative && (-zero).negative;
        assert zero.sign == Zero && (-zero).sign == Zero;
        assert Float128.PositiveInfinity.infinity;
        assert Float128.NegativeNaN.NaN;
        Float128 subnormal = new Float128(#0000_0000_0000_0000_0000_0000_0000_0001);
        assert subnormal.sign == Positive && (-subnormal).sign == Negative;
        (negative, fraction, exponent) = (-subnormal).split();
        assert negative && fraction == 1 && exponent == 0;
        (negative, fraction, exponent) = Float128.one().split();
        assert !negative && fraction == 0 && exponent == 0x3FFF;
        assert new Float128(#7FFF_0000_0000_0000_0000_0000_0000_0001).NaN;
    }

    void checkConversions() {
        // The low bit of this value cannot survive an intermediate Float64.
        Int128 wide = 0x1_0000_0000_0000_0000_0000_0000_0001;
        Float128 q = wide.toFloat128();
        assert q == new Float128(#406F_0000_0000_0000_0000_0000_0000_0001);
        assert q.toInt128(True) == wide;
        assert q.toDec128().toFloat128() == q;
        assert q.toIntN().toFloat128() == q;
        assert q.toUIntN().toFloat128() == q;

        Float128 aboveHalf = new Float128(#3FFF_0000_0000_0000_0800_0000_0000_0001);
        assert aboveHalf.toFloat64() > 1.0;
        assert (-Float128.zero()).toFloat32().negative;
    }

    void checkArithmetic(Float128 one, Float128 three) {
        Float128 two   = one + one;
        Float128 seven = two * three + one;
        assert three - one == two;
        assert one / three == new Float128(#3FFD_5555_5555_5555_5555_5555_5555_5555);
        assert (-seven) % three == two;
        assert (-seven).remainder(three) == -one;
        (Float128 q, Float128 r) = (-seven) /% three;
        assert q == -two && r == -one;
        (q, _) = seven /% three;
        (_, r) = seven /% three;
        assert q * three + r == seven;

        Float128 above = new Float128(#3FFF_0000_0000_0000_0000_0000_0000_0001);
        assert above - one == new Float128(#3F8F_0000_0000_0000_0000_0000_0000_0000);
        assert above.mul(above) == new Float128(#3FFF_0000_0000_0000_0000_0000_0000_0002);
        (q, r) = three /% above;
        assert q == two && r == new Float128(#3FFE_FFFF_FFFF_FFFF_FFFF_FFFF_FFFF_FFFC);
        assert one / (-Float128.zero()) == Float128.NegativeInfinity;
        assert (Float128.zero() * Float128.PositiveInfinity).NaN;
    }

    void checkRoundingAndRoots(Float128 one) {
        Float128 two  = one + one;
        Float128 half = one.scaleByPow(-1);
        Float128 tie  = two + half;
        assert tie.round() == two + one;
        assert tie.round(TiesToEven) == two;
        assert (-tie).round(TiesToAway) == -two - one;
        assert tie.round(TowardZero) == two;
        assert (-tie).floor() == -two - one;
        assert (-tie).ceil() == -two;
        assert (-half).ceil().negative;

        Float128 tiny = one.scaleByPow(-16494);
        assert tiny == Float128.zero().nextUp();
        assert -tiny == Float128.zero().nextDown();
        assert Float128.zero() - tiny == -tiny;
        assert (-tiny) + Float128.zero() == -tiny;
        assert (-tiny).nextUp().negative;
        assert one.nextUp() - one == one.scaleByPow(-112);
        assert one.nextDown() + one.scaleByPow(-113) == one;
        assert one.scaleByPow(16384).infinity;
        assert tiny.scaleByPow(16494) == one;

        assert two.sqrt() == new Float128(#3FFF_6A09_E667_F3BC_C908_B2FB_1366_EA95);
        assert two.cbrt() == new Float128(#3FFF_428A_2F98_D728_AE22_3DDA_B715_BE25);
        assert (-one).sqrt().NaN;
        assert (-one).scaleByPow(3).cbrt() == -two;
        assert tiny.sqrt() == one.scaleByPow(-8247);
    }

    void checkBytes(Byte[] actual, Byte[] expected) {
        assert actual.size == 16;
        for (Int i : 0..<16) {
            assert actual[i] == expected[i];
        }
    }

    Float128? maybe(Float128? x) = x;

    Float128 identity(Float128 x) = x;

    (Float128, Float128) swap(Float128 x, Float128 y) {
        return y, x;
    }

    Object box(Float128 x) = x;

    Float128 unbox(Object x) = x.as(Float128);

    static const Holder(Float128 value) {}
}
