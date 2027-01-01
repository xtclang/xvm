class NumericLiteralTests {
    static Float128 Third = Float128:1 / Float128:3;
    static Float128 Next  = Float128:1 + Float128:0x1p-112;

    void run() {
        checkBinary128(1, 3, 0.1, -0.0);
        assert Float128:+1_234.5625 == Float128:0x4D2.9p0;
        assert -Float128:1Ki == Float128:-1024;
        assert Dec128:+9_223_372_036_854_775_807.0 == Dec128:9_223_372_036_854_775_807;
        assert Float32:1_000.5 == Float32:1000.5;
        assert Float64:1_000.5 == Float64:1000.5;
        checkDecimal128(1e6144, 1e-6176, -0.0);

        // Each is just above a midpoint that would round down if first converted to Float32.
        Float8e4 a = 1.062500000000001;
        Float8e5 b = 1.125000000000001;
        BFloat16 c = 1.003906250000001;
        Float16  d = 1.000488281250001;
        assert a > 1 && b > 1 && c > 1 && d > 1;

        IntN  i = IntN:-3;
        UIntN u = UIntN:0x1_00000000_00000000_00000000_00000000_00000000_00000000_00000000_00000000;
        assert i == -3 && u >> 256 == 1;
    }

    void checkBinary128(Float128 one, Float128 three, Float128 tenth, Float128 negativeZero) {
        assert Third == one / three;
        assert Next == one.nextUp();
        assert tenth == new Float128(#3FFB_9999_9999_9999_9999_9999_9999_999A);
        assert negativeZero.negative && negativeZero == Float128:-0.0;
        assert Float128:0x1p-16494 == Float128.zero().nextUp();
        assert Float128:0x1.0000_0000_0000_0000_0000_0000_0001p0 == one.nextUp();
        assert Float128:1 - Float128:2 == -one;
        assert Float128:1.5 * Float128:2 == three;
        assert Float128:-7 % Float128:3 == one + one;
    }

    void checkDecimal128(Dec128 large, Dec128 tiny, Dec128 negativeZero) {
        assert large.finite && large > 0;
        assert tiny == Dec128.zero().nextUp();
        assert negativeZero.negative && negativeZero == Dec128:-0.0;
        assert -Dec128:1 == Dec128:-1;
        assert Dec128:0x1.8p1 == Dec128:3;
    }
}
