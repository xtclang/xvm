package org.xtclang.ecstasy.numbers;

import java.util.Arrays;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.Boolean;
import org.xtclang.ecstasy.Ordered;
import org.xtclang.ecstasy.OutOfBounds;
import org.xtclang.ecstasy.nType;

import org.xtclang.ecstasy.collections.ArrayᐸBitᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

import org.xvm.javajit.builders.NumberBuilder;

/**
 * Native shell for "ecstasy.numbers.IntN".
 */
@JitGenerated
public class IntN extends IntNumber {

    /**
     * Static constant Zero IntN value.
     */
    private static final IntN ZERO = new IntN(new long[] {0});

    /**
     * Static constant One IntN value.
     */
    private static final IntN ONE = new IntN(new long[] {1});

    private final long[] $value;

    private IntN(long[] words) {
        $value = org.xvm.type.IntN.trim(words);
    }

    /**
     * Box an immutable, low-word-first two's-complement value.
     */
    public static IntN $box(long[] words) {
        return new IntN(words);
    }

    /**
     * Native implementation of:
     *     {@code construct(String text)}
     */
    @JitGenerated(NumberBuilder.StringConstructor.class)
    public static IntN $new(Ctx ctx, String text) {
        throw new AssertionError("replaced by the JIT");
    }

    public static IntN $box(long value) {
        return $box(new long[] {value});
    }

    protected long[] $longValues(Ctx ctx) {
        int bytes = (org.xvm.type.IntN.bits($value) >>> 3) + 1;
        ctx.i0 = (long) bytes * 8;
        return org.xvm.type.IntN.packed($value, bytes);
    }

    /**
     * Native implementation of:
     *     {@code Float8e4 toFloat8e4()}
     */
    public int toFloat8e4$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoB8e4($value);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 toFloat8e5()}
     */
    public int toFloat8e5$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoB8e5($value);
    }

    /**
     * Native implementation of:
     *     {@code Float16 toFloat16()}
     */
    public int toFloat16$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoB16($value);
    }

    /**
     * Native implementation of:
     *     {@code BFloat16 toBFloat16()}
     */
    public int toBFloat16$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoB16bf($value);
    }

    @Override
    public float toFloat32$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoB32($value);
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoB64($value);
    }

    /**
     * Native implementation of:
     *     {@code Float128 toFloat128()}
     */
    public long toFloat128$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoB128($value, ctx);
    }

    @Override
    public int toDec32$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoD32($value);
    }

    @Override
    public long toDec64$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoD64($value);
    }

    @Override
    public long toDec128$p(Ctx ctx) {
        return org.xvm.type.Number.convINtoD128($value, ctx);
    }

    // ----- Numeric -------------------------------------------------------------------------------

    /**
     * The native implementation of;
     *     static Numeric zero();
     */
    public static IntN zero(Ctx ctx) {
        return ZERO;
    }

    /**
     * The native implementation of;
     *     static Numeric one();
     */
    public static IntN one(Ctx ctx) {
        return ONE;
    }

    /**
     * The native implementation of:
     *
     * <pre>{@code
     *     static conditional Range<Numeric> range();
     * }</pre>
     */
    @JitName
    public static Boolean range(Ctx ctx) {
        return Boolean.False.$INSTANCE;
    }

    /**
     * The primitive implementation of:
     *
     * <pre>{@code
     *     static conditional Range<Numeric> range();
     * }</pre>
     */
    @JitName
    public static boolean range$p(Ctx ctx) {
        return false;
    }

    // ----- Number --------------------------------------------------------------------------------

    /**
     * The native implementation of:
     *     Bit[] bits.get()
     */
    protected ArrayᐸBitᐳ bits$get(Ctx ctx) {
        long[] longs = $longValues(ctx);
        return ArrayᐸBitᐳ.$fromLongs(ctx, ctx.i0, longs);
    }

    /**
     * The primitive implementation of:
     *     Int bitLength.get()
     */
    public long bitLength$get$p(Ctx ctx) {
        int bitLength = org.xvm.type.IntN.bits($value);
        return bitLength == 0 ? 8 : ((bitLength + 7L) / 8L) * 8L;
    }

    /**
     * The primitive implementation of:
     *     Int byteLength.get()
     */
    protected long byteLength$get$p(Ctx ctx) {
        return (org.xvm.type.IntN.bits($value) + 7) / 8;
    }

    /**
     * The native implementation of:
     *    Number neg();
     */
    @JitName
    public IntN neg(Ctx ctx) {
        return new IntN(org.xvm.type.IntN.negate($value));
    }

    /**
     * The native implementation of:
     *    IntN add(IntN n);
     */
    @JitName
    public IntN add(Ctx ctx, IntN n) {
        return new IntN(org.xvm.type.IntN.add($value, n.$value, false));
    }

    /**
     * The native implementation of:
     *    IntN sub(IntN n);
     */
    @JitName
    public IntN sub(Ctx ctx, IntN n) {
        return new IntN(org.xvm.type.IntN.add($value, n.$value, true));
    }

    /**
     * The native implementation of:
     *    IntN mul(IntN n);
     */
    @JitName
    public IntN mul(Ctx ctx, IntN n) {
        return new IntN(org.xvm.type.IntN.multiply($value, n.$value));
    }

    /**
     * The native implementation of:
     *    IntN div(IntN n);
     */
    @JitName
    public IntN div(Ctx ctx, IntN n) {
        return new IntN(org.xvm.type.IntN.divide($value, n.$value)[0]);
    }

    /**
     * The native implementation of:
     *    IntN mod(IntN n);
     */
    @JitName
    public IntN mod(Ctx ctx, IntN n) {
        long[] r = org.xvm.type.IntN.divide($value, n.$value)[1];
        if (!org.xvm.type.IntN.zero(r)
                && org.xvm.type.IntN.negative(r) != org.xvm.type.IntN.negative(n.$value)) {
            r = org.xvm.type.IntN.add(r, n.$value, false);
        }
        return new IntN(r);
    }

    /**
     * The native implementation of:
     *    IntN divrem(IntN n);
     */
    @JitName
    public IntN divrem(Ctx ctx, IntN n) {
        long[][] results = org.xvm.type.IntN.divide($value, n.$value);
        ctx.o0 = new IntN(results[1]);
        return new IntN(results[0]);
    }

    /**
     * The native implementation of:
     *    IntN remainder(IntN n);
     */
    @JitName
    public IntN remainder(Ctx ctx, IntN n) {
        return new IntN(org.xvm.type.IntN.divide($value, n.$value)[1]);
    }

    /**
     * The native implementation of:
     *    IntN abs();
     */
    @JitName
    public IntN abs(Ctx ctx) {
        return org.xvm.type.IntN.negative($value) ? neg(ctx) : this;
    }

    /**
     * The native implementation of:
     *    IntN pow(IntN n);
     */
    @JitName
    public IntN pow(Ctx ctx, IntN n) {
        if (org.xvm.type.IntN.negative(n.$value) || org.xvm.type.IntN.bits(n.$value) > 31) {
            throw new OutOfBounds(ctx).$init(ctx, "Exponent out of range");
        }
        return new IntN(org.xvm.type.IntN.pow($value, (int) n.$value[0]));
    }

    // ----- IntNumber -----------------------------------------------------------------------------

    /**
     * The native implementation of:
     *     UIntN magnitude.get()
     */
    public Number magnitude$get(Ctx ctx) {
        return UIntN.$box(org.xvm.type.IntN.abs($value));
    }

    /**
     * The native implementation of:
     *     IntNumber leftmostBit.get()
     */
    public IntN leftmostBit$get(Ctx ctx) {
        int index = org.xvm.type.IntN.bits($value) - 1;
        return index < 0 ? this : new IntN(org.xvm.type.IntN.shift(ONE.$value, index));
    }

    /**
     * The native implementation of:
     *     IntNumber rightmostBit.get()
     */
    public IntN rightmostBit$get(Ctx ctx) {
        int index = org.xvm.type.IntN.lowest($value);
        return index < 0 ? this : new IntN(org.xvm.type.IntN.shift(ONE.$value, index));
    }

    /**
     * The native implementation of:
     *     IntNumber leadingZeroCount.get()
     */
    public int leadingZeroCount$get$p(Ctx ctx) {
        return org.xvm.type.IntN.negative($value) ? 0
                : (int) bitLength$get$p(ctx) - org.xvm.type.IntN.bits($value);
    }

    /**
     * The native implementation of:
     *     IntNumber trailingZeroCount.get()
     */
    public int trailingZeroCount$get$p(Ctx ctx) {
        int bit = org.xvm.type.IntN.lowest($value);
        return bit < 0 ? (int) bitLength$get$p(ctx) : bit;
    }

    /**
     * The native implementation of:
     *     IntNumber bitCount.get()
     */
    public int bitCount$get$p(Ctx ctx) {
        return org.xvm.type.IntN.count($value);
    }

    /**
     * The native implementation of:
     *    IntNumber and(IntN n);
     */
    @JitName
    @Override
    public IntNumber and(Ctx ctx, IntNumber that) {
        return new IntN(org.xvm.type.IntN.bitwise($value, ((IntN) that).$value, '&'));
    }

    /**
     * The native implementation of:
     *    IntNumber or(IntN n);
     */
    @JitName
    @Override
    public IntNumber or(Ctx ctx, IntNumber that) {
        return new IntN(org.xvm.type.IntN.bitwise($value, ((IntN) that).$value, '|'));
    }

    /**
     * The native implementation of:
     *    IntNumber xor(IntN n);
     */
    @JitName
    @Override
    public IntNumber xor(Ctx ctx, IntNumber that) {
        return new IntN(org.xvm.type.IntN.bitwise($value, ((IntN) that).$value, '^'));
    }

    /**
     * The native implementation of:
     *    IntNumber not();
     */
    @JitName
    @Override
    public IntNumber not(Ctx ctx) {
        return new IntN(org.xvm.type.IntN.bitwise($value, new long[] {-1}, '^'));
    }

    /**
     * The primitive implementation of:
     *    IntNumber shiftLeft(Int n);
     */
    @JitName
    public IntNumber shiftLeft$p(Ctx ctx, long n) {
        return new IntN(org.xvm.type.IntN.shift($value, (int) n));
    }

    /**
     * The primitive implementation of:
     *    IntNumber shiftRight(Int n);
     */
    @JitName
    public IntNumber shiftRight$p(Ctx ctx, long n) {
        return new IntN(org.xvm.type.IntN.shift($value, (int) -n));
    }

    /**
     * The primitive implementation of:
     *    IntNumber shiftAllRight(Int n);
     */
    @JitName
    public IntNumber shiftAllRight$p(Ctx ctx, long n) {
        long[] words = org.xvm.type.IntN.negative($value)
                ? org.xvm.type.IntN.lowBits($value, (org.xvm.type.IntN.bits($value) / 8 + 1) * 8)
                : $value;
        return new IntN(org.xvm.type.IntN.shift(words, (int) -n));
    }

    /**
     * The primitive implementation of:
     *    IntNumber rotateLeft(Int n);
     */
    @JitName
    public IntNumber rotateLeft$p(Ctx ctx, long n) {
        return new IntN(org.xvm.type.IntN.rotate($value, n));
    }

    /**
     * The primitive implementation of:
     *    IntNumber rotateRight(Int n);
     */
    @JitName
    public IntNumber rotateRight$p(Ctx ctx, long n) {
        return new IntN(org.xvm.type.IntN.rotate($value, -n));
    }

    /**
     * The primitive implementation of:
     *    IntNumber retainLSBits(Int count)
     */
    @JitName
    public IntNumber retainLSBits$p(Ctx ctx, long count) {
        if (count <= 0) {
            return ZERO;
        }
        return count >= org.xvm.type.IntN.bits($value) ? this
                : new IntN(org.xvm.type.IntN.lowBits($value, (int) count));
    }

    /**
     * The primitive implementation of:
     *    IntNumber retainMSBits(Int count)
     */
    @JitName
    public IntNumber retainMSBits$p(Ctx ctx, long count) {
        if (count <= 0) {
            return ZERO;
        }
        int shift = org.xvm.type.IntN.bits($value) - (int) count;
        return shift <= 0 ? this
                : new IntN(org.xvm.type.IntN.shift(
                        org.xvm.type.IntN.shift($value, -shift), shift));
    }

    // ----- Sequential interface ------------------------------------------------------------------

    /**
     * The native implementation of:
     *     (Boolean, IntN) next()
     */
    @JitName
    public boolean next$p(Ctx ctx) {
        ctx.o0 = new IntN(org.xvm.type.IntN.add($value, ONE.$value, false));
        return true;
    }

    /**
     * The native implementation of:
     *     IntN nextValue()
     */
    @JitName
    @Override
    public IntN nextValue(Ctx ctx) {
        return new IntN(org.xvm.type.IntN.add($value, ONE.$value, false));
    }

    /**
     * The native implementation of:
     *     (Boolean, IntN) prev()
     */
    @JitName
    public boolean prev$p(Ctx ctx) {
        ctx.o0 = new IntN(org.xvm.type.IntN.add($value, ONE.$value, true));
        return true;
    }

    /**
     * The native implementation of:
     *     IntN prevValue()
     */
    @JitName
    @Override
    public IntN prevValue(Ctx ctx) {
        return new IntN(org.xvm.type.IntN.add($value, ONE.$value, true));
    }

    /**
     * The primitive implementation of:
     *     Int stepsTo(IntNumber that)
     */
    @JitName
    public long stepsTo$p(Ctx ctx, IntNumber that) {
        return ((IntN) that).$value[0] - $value[0];
    }

    /**
     * The primitive implementation of:
     *     IntNumber skip(Int steps)
     */
    @JitName
    @Override
    public IntNumber skip$p(Ctx ctx, long steps) {
        return steps == 0 ? this
                : new IntN(org.xvm.type.IntN.add($value, new long[] {steps}, false));
    }

    // ----- conversion ----------------------------------------------------------------------------

    /**
     * Implementation of Int8 toInt8(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java {@code int}
     */
    public int toInt8$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, true, 8, true, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of Int16 toInt16(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java {@code int}
     */
    public int toInt16$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, true, 16, true, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of Int32 toInt32(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java {@code int}
     */
    public int toInt32$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, true, 32, true, checkBounds && !dfltCheckBounds);
    }

    /**
     * Implementation of Int toInt(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java long
     */
    public long toInt$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return toInt64$p(ctx, checkBounds, dfltCheckBounds);
    }

    /**
     * Implementation of Int64 toInt64(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java long
     */
    public long toInt64$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return $integer(ctx, $value, true, 64, true, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of Int128 toInt128(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as an Int128
     */
    public long toInt128$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return $integer(ctx, $value, true, 128, true, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of Nibble toNibble(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java {@code int}
     */
    public int toNibble$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, true, 4, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of UInt8 toUInt8(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java {@code int}
     */
    public int toUInt8$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, true, 8, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of UInt16 toUInt16(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java {@code int}
     */
    public int toUInt16$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, true, 16, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of UInt32 toUInt8(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java {@code int}
     */
    public int toUInt32$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, true, 32, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * Implementation of UInt toUInt(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java long
     */
    public long toUInt$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return toUInt64$p(ctx, checkBounds, dfltCheckBounds);
    }

    /**
     * The primitive implementation of UInt64 toUInt64(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a Java long
     */
    public long toUInt64$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return $integer(ctx, $value, true, 64, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of UInt128 toUInt128(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this IntN value as a UInt128
     */
    public long toUInt128$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return $integer(ctx, $value, true, 128, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * The native implementation of:
     *     IntN toIntN()
     */
    public IntN toIntN(Ctx ctx) {
        return this;
    }

    /**
     * The native implementation of:
     *     IntN toIntN()
     */
    public UIntN toUIntN(Ctx ctx) {
        try {
            return UIntN.$box(org.xvm.type.Number.convINtoUN($value));
        } catch (ArithmeticException e) {
            throw org.xtclang.ecstasy.Exception.$oob(ctx, e.getMessage());
        }
    }

    // ----- Orderable interface -------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code static <CompileType extends IntNumber>
     *             Ordered compare(CompileType value1, CompileType value2)}
     */
    public static Ordered compare(Ctx ctx, nType type, IntN value1, IntN value2) {
        int r = org.xvm.type.IntN.compare(value1.$value, value2.$value);
        return r < 0 ? Ordered.Lesser.$INSTANCE
                : r == 0 ? Ordered.Equal.$INSTANCE
                  : Ordered.Greater.$INSTANCE;
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends IntNumber>
     *             Boolean equals(CompileType value1, CompileType value2)}
     */
    public static boolean equals$p(Ctx ctx, nType type, IntN value1, IntN value2) {
        return Arrays.equals(value1.$value, value2.$value);
    }

    // ----- Stringable interface ------------------------------------------------------------------

    @Override
    public String toString(Ctx ctx) {
        return String.of(ctx, org.xvm.type.IntN.text($value));
    }

    /**
     * Native implementation of:
     *     {@code Int estimateStringLength()}
     */
    public long estimateStringLength$p(Ctx ctx) {
        return org.xvm.type.IntN.text($value).length();
    }

    /**
     * Native implementation of:
     *     {@code Appender<Char> appendTo(Appender<Char> buf)}
     */
    public AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        for (char c : org.xvm.type.IntN.text($value).toCharArray()) {
            appender = appender.add$p(ctx, c);
        }
        return appender;
    }

    @Override
    public java.lang.String toString() {
        return org.xvm.type.IntN.text($value);
    }
}
