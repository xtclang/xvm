package org.xtclang.ecstasy.temporal;

import java.math.BigInteger;

import org.xtclang.ecstasy.nConst;

import org.xtclang.ecstasy.numbers.Int128;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native representation of {@code ecstasy.temporal.Time}.
 */
@JitGenerated
public class Time extends nConst {

    private Time() {
        super(null);
    }

    @JitName
    @JitGenerated
    public static Time $new$p(Ctx ctx, long lowEpochPicos, long highEpochPicos, TimeZone epoch) {
        return null;
    }

    @JitName
    @JitGenerated
    public static void construct$p(Ctx ctx, Time thi$, long lowEpochPicos, long highEpochPicos, TimeZone epoch) {
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    private static final BigInteger ONE_BILLION = BigInteger.valueOf(1_000_000_000);

    /**
     * @return a {@link Time} instance created from the specified epoch millis.
     */
    public static Time $fromMillis(Ctx ctx, long millis) {
        BigInteger picos    = BigInteger.valueOf(millis).multiply(ONE_BILLION);
        long       lowPicos = Int128.$fromBigInteger(ctx, picos);
        return $new$p(ctx, lowPicos, ctx.i0, null);
    }
}
