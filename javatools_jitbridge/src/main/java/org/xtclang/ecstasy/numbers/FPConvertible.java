package org.xtclang.ecstasy.numbers;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;

/**
 * Native FPConvertible wrapper.
 */
@JitGenerated
public interface FPConvertible {
    /**
     * @return true iff the value is neither an infinity nor a NaN
     */
    default boolean $isInfinite() {
        return false;
    }

    /**
     * @return true iff the value is a NaN value, regardless of sign
     */
    default boolean $isNaN() {
        return false;
    }

    /**
     * @return true iff the sign bit is set
     */
    default boolean $isSigned() {
        return false;
    }

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    @JitGenerated
    int toDec32$p(Ctx ctx);

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    @JitGenerated
    long toDec64$p(Ctx ctx);

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     *
     * @return the low word, with the high word in {@link Ctx#i0}
     */
    @JitGenerated
    long toDec128$p(Ctx ctx);

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    @JitGenerated
    float toFloat32$p(Ctx ctx);

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    @JitGenerated
    double toFloat64$p(Ctx ctx);
}
