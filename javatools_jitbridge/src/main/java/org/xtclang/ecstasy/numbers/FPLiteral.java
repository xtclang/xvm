package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.nConst;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

/**
 * Preserve the original text and round the literal only when its destination is known.
 */
public class FPLiteral extends nConst {
    private final String    text;
    private final nFloating value;

    private FPLiteral(Ctx ctx, String text) {
        super(ctx);
        this.text = text;
        value     = nFloating.parse(ctx, text);
    }

    /**
     * Native implementation of:
     *     {@code construct(String text)}
     */
    public static FPLiteral $new(Ctx ctx, String text) {
        return new FPLiteral(ctx, text);
    }

    /**
     * Native implementation of:
     *     {@code Float8e4 toFloat8e4()}
     */
    public int toFloat8e4$p(Ctx ctx) {
        return (int) value.fixedBinary(ctx, 4, 3);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 toFloat8e5()}
     */
    public int toFloat8e5$p(Ctx ctx) {
        return (int) value.fixedBinary(ctx, 5, 2);
    }

    /**
     * Native implementation of:
     *     {@code BFloat16 toBFloat16()}
     */
    public int toBFloat16$p(Ctx ctx) {
        return (int) value.fixedBinary(ctx, 8, 7);
    }

    /**
     * Native implementation of:
     *     {@code Float16 toFloat16()}
     */
    public int toFloat16$p(Ctx ctx) {
        return (int) value.fixedBinary(ctx, 5, 10);
    }

    /**
     * Native implementation of:
     *     {@code Float32 toFloat32()}
     */
    public float toFloat32$p(Ctx ctx) {
        return Float.intBitsToFloat((int) value.fixedBinary(ctx, 8, 23));
    }

    /**
     * Native implementation of:
     *     {@code Float64 toFloat64()}
     */
    public double toFloat64$p(Ctx ctx) {
        return Double.longBitsToDouble(value.fixedBinary(ctx, 11, 52));
    }

    /**
     * Native implementation of:
     *     {@code Float128 toFloat128()}
     */
    public long toFloat128$p(Ctx ctx) {
        return value.fixedBinary(ctx, 15, 112);
    }

    /**
     * Native implementation of:
     *     {@code Dec32 toDec32()}
     */
    public int toDec32$p(Ctx ctx) {
        return (int) value.fixedDecimal(ctx, 32);
    }

    /**
     * Native implementation of:
     *     {@code Dec64 toDec64()}
     */
    public long toDec64$p(Ctx ctx) {
        return value.fixedDecimal(ctx, 64);
    }

    /**
     * Native implementation of:
     *     {@code Dec128 toDec128()}
     */
    public long toDec128$p(Ctx ctx) {
        return value.fixedDecimal(ctx, 128);
    }

    /**
     * Native implementation of:
     *     {@code FloatN toFloatN()}
     */
    public FloatN toFloatN(Ctx ctx) {
        return FloatN.$new(ctx, value.binaryBits(ctx));
    }

    /**
     * Native implementation of:
     *     {@code DecN toDecN()}
     */
    public DecN toDecN(Ctx ctx) {
        return DecN.$new(ctx, value.decimalBits(ctx));
    }
}
