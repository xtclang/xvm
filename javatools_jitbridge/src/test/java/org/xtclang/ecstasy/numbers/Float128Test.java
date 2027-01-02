package org.xtclang.ecstasy.numbers;

import org.junit.jupiter.api.Test;

import org.xtclang.ecstasy.numbers.FPNumber.Rounding;

import org.xvm.javajit.Ctx;

import org.xvm.type.Number;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Float128Test {
    private static final long ONE = 0x3FFF_0000_0000_0000L;
    private static final long MIN_NORMAL = 1L << 48;
    private static final long INF = 0x7FFF_0000_0000_0000L;
    private static final long SIGN = Long.MIN_VALUE;

    private final Ctx ctx = new Ctx(null, null);

    private void check(long hi, long lo, long actual) {
        assertEquals(hi, ctx.i0, "high word");
        assertEquals(lo, actual, "low word");
    }

    @Test
    void finiteComponents() {
        for (long hi : new long[] {0, MIN_NORMAL - 1, MIN_NORMAL, ONE, INF - 1}) {
            for (long lo : new long[] {0, 1, -1}) {
                for (long sign : new long[] {0, SIGN}) {
                    long h = hi | sign;
                    check(h, lo, Number.toQuad(ctx, h < 0, lo, Number.quadSignificand(h),
                            Number.quadScale(h)));
                }
            }
        }
    }

    @Test
    void roundOnceAtDestination() {
        // half the least subnormal, and just above it
        check(SIGN, 0, Number.toQuad(ctx, true, 1, 0, -16495));
        check(0, 1, Number.toQuad(ctx, false, 5, 0, -16497));

        // ties round to the even neighbor, including a carry into the exponent
        check(ONE, 0, Number.toQuad(ctx, false, 1, 2L << 48, -113));
        check(ONE, 2, Number.toQuad(ctx, false, 3, 2L << 48, -113));
        check(INF, 0, Number.toQuad(ctx, false, -1, (4L << 48) - 1, 16383 - 113));
    }

    @Test
    void alignedSum() {
        long halfUlp = ONE - (113L << 48);
        check(ONE, 0, Float128.$add(ctx, 0, ONE, 0, halfUlp));
        check(ONE, 1, Float128.$add(ctx, 1, halfUlp, 0, ONE));
        check(ONE, 2, Float128.$add(ctx, 1, ONE, 0, halfUlp));
        check(halfUlp + MIN_NORMAL, 0, Float128.$sub(ctx, 1, ONE, 0, ONE));
        check(MIN_NORMAL, 0, Float128.$add(ctx, -1, MIN_NORMAL - 1, 1, 0));
        check(0, 1, Float128.$sub(ctx, 0, MIN_NORMAL, -1, MIN_NORMAL - 1));
        check(0, 0, Float128.$sub(ctx, 1, SIGN | ONE, 1, SIGN | ONE));
        check(SIGN, 0, Float128.$add(ctx, 0, SIGN, 0, SIGN));
        check(0, 0, Float128.$add(ctx, 0, SIGN, 0, 0));
        check(SIGN, 1, Float128.$add(ctx, 1, SIGN, 0, 0));
        check(SIGN, 1, Float128.$sub(ctx, 0, 0, 1, 0));
    }

    @Test
    void productAndQuotient() {
        long three = 0x4000_8000_0000_0000L;
        check(ONE, 2, Float128.$mul(ctx, 1, ONE, 1, ONE));
        check(ONE, 0, Float128.$mul(ctx, 1, ONE, -2, ONE - 1));
        check(INF, 0, Float128.$mul(ctx, -1, INF - 1, 0, ONE + MIN_NORMAL));
        check(0, 0, Float128.$mul(ctx, 1, 0, 0, ONE - MIN_NORMAL));
        check(0, 1, Float128.$mul(ctx, 1, 0, 1, ONE - MIN_NORMAL));
        check(0x3FFD_5555_5555_5555L, 0x5555_5555_5555_5555L, Float128.$div(ctx, 0, ONE, 0, three));
        check(ONE, 0, Float128.$div(ctx, 1, 0, 1, 0));
        check(SIGN | INF, 0, Float128.$div(ctx, 0, ONE, 0, SIGN));
        check(SIGN, 0, Float128.$div(ctx, 0, ONE, 0, SIGN | INF));
        check(Long.MAX_VALUE, -1, Float128.$mul(ctx, 0, INF, 0, 0));
        check(Long.MAX_VALUE, -1, Float128.$div(ctx, 0, 0, 0, 0));
        check(Long.MAX_VALUE, -1, Float128.$sub(ctx, 0, INF, 0, INF));
        check(SIGN | INF | (1L << 47), 5, Float128.$add(ctx, 0, ONE, 5, SIGN | INF));
    }

    @Test
    void integralDivision() {
        long two   = ONE + MIN_NORMAL;
        long three = 0x4000_8000_0000_0000L;
        long seven = 0x4001_C000_0000_0000L;
        check(SIGN | two, 0, Float128.$divrem(0, SIGN | seven, ctx, 0, three));
        assertEquals(0, ctx.i1);
        assertEquals(SIGN | ONE, ctx.i2);
        check(two, 0, Float128.$mod(ctx, 0, SIGN | seven, 0, three));
        check(SIGN, 0, Float128.$remainder(0, SIGN | three, ctx, 0, three));
        check(ONE - 1, -1, Float128.$mod(ctx, 1, SIGN, 0, ONE));
        check(two, 0, Float128.$remainder(0, INF - MIN_NORMAL, ctx, 0, three));
    }

    @Test
    void roundToInteger() {
        long half = ONE - MIN_NORMAL;
        check(ONE, 0, Float128.$round(0, half, ctx, null));
        check(SIGN, 0, Float128.$round(0, SIGN | half, ctx, Rounding.TiesToEven.$INSTANCE));
        check(ONE, 0, Float128.$round(1, half, ctx, Rounding.TiesToEven.$INSTANCE));
        check(SIGN | ONE, 0, Float128.$floor(1, SIGN, ctx));
        check(SIGN, 0, Float128.$ceil(1, SIGN, ctx));
        check(ONE, 0, Float128.$ceil(1, 0, ctx));
        check(INF, 0, Float128.$floor(0, INF, ctx));
        check(ONE + (112L << 48), 0, Float128.$ceil(-1, ONE + (112L << 48) - 1, ctx));
    }

    @Test
    void scaleAndAdjacentValues() {
        check(0, 1, Float128.$scaleByPow(0, ONE, ctx, -16494));
        check(0, 0, Float128.$scaleByPow(0, ONE, ctx, -16495));
        check(0, 1, Float128.$scaleByPow(1, ONE, ctx, -16495));
        check(SIGN, 0, Float128.$scaleByPow(-1, SIGN | (INF - 1), ctx, Long.MIN_VALUE));
        check(INF, 0, Float128.$scaleByPow(1, 0, ctx, Long.MAX_VALUE));
        check(0, 1, Float128.$nextUp(0, SIGN, ctx));
        check(SIGN, 1, Float128.$nextDown(0, 0, ctx));
        check(SIGN, 0, Float128.$nextUp(1, SIGN, ctx));
        check(MIN_NORMAL - 1, -1, Float128.$nextDown(0, MIN_NORMAL, ctx));
        check(INF, 0, Float128.$nextUp(-1, INF - 1, ctx));
        check(INF, 0, Float128.$nextUp(0, INF, ctx));
        check(INF - 1, -1, Float128.$nextDown(0, INF, ctx));
    }

    @Test
    void roots() {
        long two = ONE + MIN_NORMAL;
        check(0x3FFF_6A09_E667_F3BCL, 0xC908_B2FB_1366_EA95L, Float128.$sqrt(0, two, ctx));
        check(0x3FFF_428A_2F98_D728L, 0xAE22_3DDA_B715_BE25L, Float128.$cbrt(0, two, ctx));
        check(ONE - (8247L << 48), 0, Float128.$sqrt(1, 0, ctx));
        check(ONE - (5498L << 48), 0, Float128.$cbrt(1, 0, ctx));
        check(SIGN, 0, Float128.$sqrt(0, SIGN, ctx));
        check(SIGN, 0, Float128.$cbrt(0, SIGN, ctx));
        check(Long.MAX_VALUE, -1, Float128.$sqrt(0, SIGN | INF, ctx));
        check(SIGN | INF, 0, Float128.$cbrt(0, SIGN | INF, ctx));
    }
}
