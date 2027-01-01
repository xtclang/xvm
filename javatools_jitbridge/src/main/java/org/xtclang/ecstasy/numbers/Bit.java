package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.nConst;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

import org.xvm.javajit.builders.NumberBuilder;

import org.xvm.type.Number;

/**
 * Native Bit wrapper.
 */
@JitGenerated
public class Bit extends nConst {
    /**
     * Construct an Ecstasy Bit object.
     *
     * @param value  the 1-bit value (0 or 1)
     */
    private Bit(int value) {
        super(null);
        $value = value;
    }

    private static final Bit[] CACHE = new Bit[2];

    public final int $value;

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public String toString(Ctx ctx) {
        return String.of(ctx, Integer.toString($value));
    }

    /**
     * Native implementation of:
     *     {@code String toString()}
     */
    public static String toString$p(int thi$, Ctx ctx) {
        return String.of(ctx, Integer.toString(thi$));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public static long estimateStringLength$p(int thi$, Ctx ctx) {
        return 1;
    }

    /**
     * The standard native implementation of the "private IntLiteral literal" property getter.
     */
    public IntLiteral literal$get(Ctx ctx) {
        return literal$get$p($value, ctx);
    }

    /**
     * The optimized native implementation of the "private IntLiteral literal" property getter.
     */
    public static IntLiteral literal$get$p(int thi$, Ctx ctx) {
        // TODO: implement the explicit IntLiteral conversion and reflection based access
        return null;
    }

    /**
     * The standard native implementation of "IntLiteral toIntLiteral()".
     */
    public IntLiteral toIntLiteral(Ctx ctx) {
        return literal$get(ctx);
    }

    /**
     * The optimized native implementation of "IntLiteral toIntLiteral()".
     */
    public static IntLiteral toIntLiteral$p(int thi$, Ctx ctx) {
        return literal$get$p(thi$, ctx);
    }

    /**
     * The optimized native implementation of "Boolean toBoolean()".
     */
    public static boolean toBoolean$p(int thi$, Ctx ctx) {
        return thi$ != 0;
    }

    /**
     * The optimized native implementation of "Bit and(Bit! that)".
     */
    @JitName
    public static int and$p(int thi$, Ctx ctx, int that) {
        return thi$ & that;
    }

    /**
     * The optimized native implementation of "Bit or(Bit! that)".
     */
    @JitName
    public static int or$p(int thi$, Ctx ctx, int that) {
        return thi$ | that;
    }

    /**
     * The optimized native implementation of "Bit xor(Bit! that)".
     */
    @JitName
    public static int xor$p(int thi$, Ctx ctx, int that) {
        return thi$ ^ that;
    }

    /**
     * The optimized native implementation of "Bit not()".
     */
    @JitName
    public static int not$p(int thi$, Ctx ctx) {
        return thi$ == 0 ? 1 : 0;
    }

    /**
     * The optimized native implementation of {@code Appender<Char> appendTo(Appender<Char> buf)}.
     */
    public static AppenderᐸCharᐳ appendTo$p(int thi$, Ctx ctx, AppenderᐸCharᐳ appender) {
        char c = thi$ == 0 ? '0' : '1';
        return appender.add$p(ctx, c);
    }

    /**
     * Obtain a Bit for a 1-bit "primitive" int (a Java "int" value).
     */
    public static Bit $box(int value) {
        Bit ref = CACHE[value = value & 0x1];
        if (ref == null) {
            CACHE[value] = ref = new Bit(value);
        }
        return ref;
    }

    /**
     * Native implementation of:
     *     {@code construct(String text)}
     */
    @JitGenerated(NumberBuilder.StringConstructor.class)
    public static Bit $new(Ctx ctx, String text) {
        throw new AssertionError("replaced by the JIT");
    }

    // ----- conversion ----------------------------------------------------------------------------

    /**
     * The primitive implementation of Bit toBit()
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this Bit value as a Java {@code int}
     */
    public static int toBit$p(int thi$, Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return thi$;
    }

    /**
     * Native implementation of:
     *     {@code Nibble toNibble()}
     */
    public static int toNibble$p(int thi$, Ctx ctx) {
        return Number.convU1toU4(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Int8 toInt8()}
     */
    public static int toInt8$p(int thi$, Ctx ctx) {
        return Number.convU1toI8(thi$);
    }

    /**
     * Native implementation of:
     *     {@code UInt8 toUInt8()}
     */
    public static int toUInt8$p(int thi$, Ctx ctx) {
        return Number.convU1toU8(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Int16 toInt16()}
     */
    public static int toInt16$p(int thi$, Ctx ctx) {
        return Number.convU1toI16(thi$);
    }

    /**
     * Native implementation of:
     *     {@code UInt16 toUInt16()}
     */
    public static int toUInt16$p(int thi$, Ctx ctx) {
        return Number.convU1toU16(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Int32 toInt32()}
     */
    public static int toInt32$p(int thi$, Ctx ctx) {
        return Number.convU1toI32(thi$);
    }

    /**
     * Native implementation of:
     *     {@code UInt32 toUInt32()}
     */
    public static int toUInt32$p(int thi$, Ctx ctx) {
        return Number.convU1toU32(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Int64 toInt64()}
     */
    public static long toInt64$p(int thi$, Ctx ctx) {
        return Number.convU1toI64(thi$);
    }

    /**
     * Native implementation of:
     *     {@code UInt64 toUInt64()}
     */
    public static long toUInt64$p(int thi$, Ctx ctx) {
        return Number.convU1toU64(thi$);
    }

    /**
     * Native implementation of:
     *     {@code Int128 toInt128()}
     */
    public static long toInt128$p(int thi$, Ctx ctx) {
        return Number.convU1toI128(thi$, ctx);
    }

    /**
     * Native implementation of:
     *     {@code UInt128 toUInt128()}
     */
    public static long toUInt128$p(int thi$, Ctx ctx) {
        return Number.convU1toU128(thi$, ctx);
    }

    /**
     * Native implementation of:
     *     {@code IntN toIntN()}
     */
    public static IntN toIntN$p(int thi$, Ctx ctx) {
        return IntN.$box(Number.convU1toIN(thi$));
    }

    /**
     * Native implementation of:
     *     {@code UIntN toUIntN()}
     */
    public static UIntN toUIntN$p(int thi$, Ctx ctx) {
        return UIntN.$box(Number.convU1toUN(thi$));
    }

    /**
     * The primitive implementation of Byte toByte()
     *
     * @param ctx  the build context
     *
     * @return this Bit value as a Byte (a Java {@code int})
     */
    public static int toByte$p(int thi$, Ctx ctx) {
        return Number.convU1toU8(thi$);
    }

    // ----- debugging support ---------------------------------------------------------------------

    @Override public java.lang.String toString() {
        return "Bit:" + $value;
    }
}
