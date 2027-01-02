package org.xtclang.ecstasy.numbers;

import java.util.Arrays;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.Boolean;
import org.xtclang.ecstasy.Ordered;
import org.xtclang.ecstasy.OutOfBounds;
import org.xtclang.ecstasy.nType;

import org.xtclang.ecstasy.collections.Array;
import org.xtclang.ecstasy.collections.ArrayᐸBitᐳ;
import org.xtclang.ecstasy.collections.ArrayᐸUInt8ᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

import org.xvm.javajit.builders.NumberBuilder;

/**
 * Native shell for "ecstasy.numbers.UIntN".
 */
@JitGenerated
public class UIntN extends UIntNumber {

    /**
     * Static constant Zero UIntN value.
     */
    private static final UIntN ZERO = new UIntN(new long[] {0});

    /**
     * Static constant One UIntN value.
     */
    private static final UIntN ONE = new UIntN(new long[] {1});

    private final long[] $value;

    private UIntN(long[] words) {
        $value = org.xvm.type.IntN.trim(words);
    }

    /**
     * Box an immutable, low-word-first unsigned magnitude.
     */
    public static UIntN $box(long[] words) {
        return new UIntN(org.xvm.type.Number.signed(words));
    }

    /**
     * Native implementation of:
     *     {@code construct(String text)}
     */
    @JitGenerated(NumberBuilder.StringConstructor.class)
    public static UIntN $new(Ctx ctx, String text) {
        throw new AssertionError("replaced by the JIT");
    }

    public static UIntN $box(long value) {
        return $box(new long[] {value});
    }

    protected long[] $longValues(Ctx ctx) {
        long bits = bitLength$get$p(ctx);
        ctx.i0 = bits;
        return org.xvm.type.IntN.packed($value, (int) (bits >>> 3));
    }

    /**
     * Native implementation of:
     *     {@code Float8e4 toFloat8e4()}
     */
    public int toFloat8e4$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoB8e4($value);
    }

    /**
     * Native implementation of:
     *     {@code Float8e5 toFloat8e5()}
     */
    public int toFloat8e5$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoB8e5($value);
    }

    /**
     * Native implementation of:
     *     {@code Float16 toFloat16()}
     */
    public int toFloat16$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoB16($value);
    }

    /**
     * Native implementation of:
     *     {@code BFloat16 toBFloat16()}
     */
    public int toBFloat16$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoB16bf($value);
    }

    @Override
    public float toFloat32$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoB32($value);
    }

    @Override
    public double toFloat64$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoB64($value);
    }

    /**
     * Native implementation of:
     *     {@code Float128 toFloat128()}
     */
    public long toFloat128$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoB128($value, ctx);
    }

    @Override
    public int toDec32$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoD32($value);
    }

    @Override
    public long toDec64$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoD64($value);
    }

    @Override
    public long toDec128$p(Ctx ctx) {
        return org.xvm.type.Number.convUNtoD128($value, ctx);
    }

    // ----- Numeric -------------------------------------------------------------------------------

    /**
     * The native implementation of;
     *     static Numeric zero();
     */
    public static UIntN zero(Ctx ctx) {
        return ZERO;
    }

    /**
     * The native implementation of;
     *     static Numeric one();
     */
    public static UIntN one(Ctx ctx) {
        return ONE;
    }

    /**
     * The native implementation of:
     *
     * <pre>{@code
     *     static conditional Range<Numeric> range();
     * }</pre>
     */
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
     *    UIntN add(UIntN n);
     */
    @JitName
    public UIntN add(Ctx ctx, UIntN n) {
        return new UIntN(org.xvm.type.IntN.add($value, n.$value, false));
    }

    /**
     * The native implementation of:
     *    UIntN sub(UIntN n);
     */
    @JitName
    public UIntN sub(Ctx ctx, UIntN n) {
        if (org.xvm.type.IntN.compare($value, n.$value) < 0) {
            throw new OutOfBounds(ctx).$init(ctx, "Unsigned subtraction would be negative");
        }
        return new UIntN(org.xvm.type.IntN.add($value, n.$value, true));
    }

    /**
     * The native implementation of:
     *    UIntN mul(UIntN n);
     */
    @JitName
    public UIntN mul(Ctx ctx, UIntN n) {
        return new UIntN(org.xvm.type.IntN.multiply($value, n.$value));
    }

    /**
     * The native implementation of:
     *    UIntN div(UIntN n);
     */
    @JitName
    public UIntN div(Ctx ctx, UIntN n) {
        return new UIntN(org.xvm.type.IntN.divide($value, n.$value)[0]);
    }

    /**
     * The native implementation of:
     *    UIntN mod(UIntN n);
     */
    @JitName
    public UIntN mod(Ctx ctx, UIntN n) {
        return remainder(ctx, n);
    }

    /**
     * The native implementation of:
     *    UIntN divrem(UIntN n);
     */
    @JitName
    public UIntN divrem(Ctx ctx, UIntN n) {
        long[][] results = org.xvm.type.IntN.divide($value, n.$value);
        ctx.o0 = new UIntN(results[1]);
        return new UIntN(results[0]);
    }

    /**
     * The native implementation of:
     *    UIntN remainder(UIntN n);
     */
    @JitName
    public UIntN remainder(Ctx ctx, UIntN n) {
        return new UIntN(org.xvm.type.IntN.divide($value, n.$value)[1]);
    }

    /**
     * The native implementation of:
     *    UIntN abs();
     */
    @JitName
    public UIntN abs(Ctx ctx) {
        return this;
    }

    /**
     * The native implementation of:
     *    UIntN pow(UIntN n);
     */
    @JitName
    public UIntN pow(Ctx ctx, UIntN n) {
        if (org.xvm.type.IntN.negative(n.$value) || org.xvm.type.IntN.bits(n.$value) > 31) {
            throw new OutOfBounds(ctx).$init(ctx, "Exponent out of range");
        }
        return new UIntN(org.xvm.type.IntN.pow($value, (int) n.$value[0]));
    }

    /**
     * Native implementation of:
     *     {@code Byte[] toByteArray(Array.Mutability mutability = Constant)}
     */
    public ArrayᐸUInt8ᐳ toByteArray(Ctx ctx, Array.Mutability mutability) {
        long[] words = $longValues(ctx);
        return ArrayᐸUInt8ᐳ.$fromLongs(ctx, mutability, ctx.i0 >>> 3, words);
    }

    // ----- IntNumber -----------------------------------------------------------------------------

    /**
     * The native implementation of:
     *     UIntN magnitude.get()
     */
    public Number magnitude$get(Ctx ctx) {
        return this;
    }

    /**
     * The native implementation of:
     *     IntNumber leftmostBit.get()
     */
    public UIntN leftmostBit$get(Ctx ctx) {
        int index = org.xvm.type.IntN.bits($value) - 1;
        return index < 0 ? this : new UIntN(org.xvm.type.IntN.shift(ONE.$value, index));
    }

    /**
     * The native implementation of:
     *     IntNumber rightmostBit.get()
     */
    public UIntN rightmostBit$get(Ctx ctx) {
        int index = org.xvm.type.IntN.lowest($value);
        return index < 0 ? this : new UIntN(org.xvm.type.IntN.shift(ONE.$value, index));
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
     *    IntNumber and(UIntN n);
     */
    @JitName
    @Override
    public IntNumber and(Ctx ctx, IntNumber that) {
        return new UIntN(org.xvm.type.IntN.bitwise($value, ((UIntN) that).$value, '&'));
    }

    /**
     * The native implementation of:
     *    IntNumber or(UIntN n);
     */
    @JitName
    @Override
    public IntNumber or(Ctx ctx, IntNumber that) {
        return new UIntN(org.xvm.type.IntN.bitwise($value, ((UIntN) that).$value, '|'));
    }

    /**
     * The native implementation of:
     *    IntNumber xor(UIntN n);
     */
    @JitName
    @Override
    public IntNumber xor(Ctx ctx, IntNumber that) {
        return new UIntN(org.xvm.type.IntN.bitwise($value, ((UIntN) that).$value, '^'));
    }

    /**
     * The native implementation of:
     *    IntNumber not();
     */
    @JitName
    @Override
    public IntNumber not(Ctx ctx) {
        if (org.xvm.type.IntN.zero($value)) {
            return ONE;
        }
        long[] bits = org.xvm.type.IntN.bitwise($value, new long[] {-1}, '^');
        return new UIntN(org.xvm.type.IntN.lowBits(bits, org.xvm.type.IntN.bits($value)));
    }

    /**
     * The primitive implementation of:
     *    IntNumber shiftLeft(Int n);
     */
    @JitName
    public IntNumber shiftLeft$p(Ctx ctx, long n) {
        return new UIntN(org.xvm.type.IntN.shift($value, (int) n));
    }

    /**
     * The primitive implementation of:
     *    IntNumber shiftRight(Int n);
     */
    @JitName
    public IntNumber shiftRight$p(Ctx ctx, long n) {
        return new UIntN(org.xvm.type.IntN.shift($value, (int) -n));
    }

    /**
     * The primitive implementation of:
     *    UIntN shiftAllRight(Int n);
     */
    @JitName
    public IntNumber shiftAllRight$p(Ctx ctx, long n) {
        return shiftRight$p(ctx, n);
    }

    /**
     * The primitive implementation of:
     *    IntNumber rotateLeft(Int n);
     */
    @JitName
    public IntNumber rotateLeft$p(Ctx ctx, long n) {
        return new UIntN(org.xvm.type.IntN.rotate($value, n));
    }

    /**
     * The primitive implementation of:
     *    IntNumber rotateRight(Int n);
     */
    @JitName
    public IntNumber rotateRight$p(Ctx ctx, long n) {
        return new UIntN(org.xvm.type.IntN.rotate($value, -n));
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
                : new UIntN(org.xvm.type.IntN.lowBits($value, (int) count));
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
                : new UIntN(org.xvm.type.IntN.shift(
                        org.xvm.type.IntN.shift($value, -shift), shift));
    }

    // ----- Sequential interface ------------------------------------------------------------------

    /**
     * The native implementation of:
     *     (Boolean, IntN) next()
     */
    @JitName
    public boolean next$p(Ctx ctx) {
        ctx.o0 = new UIntN(org.xvm.type.IntN.add($value, ONE.$value, false));
        return true;
    }

    /**
     * The native implementation of:
     *     IntN nextValue()
     */
    @JitName
    @Override
    public UIntN nextValue(Ctx ctx) {
        return new UIntN(org.xvm.type.IntN.add($value, ONE.$value, false));
    }

    /**
     * The native implementation of:
     *     (Boolean, IntN) prev()
     */
    @JitName
    public boolean prev$p(Ctx ctx) {
        if (org.xvm.type.IntN.zero($value)) {
            return false;
        }
        ctx.o0 = new UIntN(org.xvm.type.IntN.add($value, ONE.$value, true));
        return true;
    }

    /**
     * The native implementation of:
     *     IntN prevValue()
     */
    @JitName
    @Override
    public UIntN prevValue(Ctx ctx) {
        if (org.xvm.type.IntN.zero($value)) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, "Cannot decrement UIntN value zero");
        }
        return new UIntN(org.xvm.type.IntN.add($value, ONE.$value, true));
    }

    /**
     * The primitive implementation of:
     *     Int stepsTo(IntNumber that)
     */
    @JitName
    public long stepsTo$p(Ctx ctx, IntNumber that) {
        return ((UIntN) that).$value[0] - $value[0];
    }

    /**
     * The primitive implementation of:
     *     IntNumber skip(Int steps)
     */
    @JitName
    public IntNumber skip$p(Ctx ctx, long steps) {
        return steps == 0 ? this
                : new UIntN(org.xvm.type.IntN.add($value, new long[] {steps}, false));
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
     * @return this UIntN value as a Java {@code int}
     */
    public int toInt8$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, false, 8, true, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of Int16 toInt16(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this UIntN value as a Java {@code int}
     */
    public int toInt16$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, false, 16, true, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of Int32 toInt32(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this UIntN value as a Java {@code int}
     */
    public int toInt32$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, false, 32, true, checkBounds && !dfltCheckBounds);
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
     * @return this UIntN value as a Java long
     */
    public long toInt64$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return $integer(ctx, $value, false, 64, true, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of Int128 toInt128(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this UIntN value as an Int128
     */
    public long toInt128$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return $integer(ctx, $value, false, 128, true, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of UInt8 toUInt8(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this UIntN value as a Java {@code int}
     */
    public int toUInt8$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, false, 8, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of UInt16 toUInt16(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this UIntN value as a Java {@code int}
     */
    public int toUInt16$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, false, 16, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of UInt32 toUInt8(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this UIntN value as a Java {@code int}
     */
    public int toUInt32$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return (int) $integer(ctx, $value, false, 32, false, checkBounds && !dfltCheckBounds);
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
        return (int) $integer(ctx, $value, false, 4, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * Implementation of UInt toUInt(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this UIntN value as a Java long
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
     * @return this UIntN value as a Java long
     */
    public long toUInt64$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return $integer(ctx, $value, false, 64, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * The primitive implementation of UInt128 toUInt128(Boolean checkBounds = False)
     *
     * @param ctx              the build context
     * @param checkBounds      the check bounds flag
     * @param dfltCheckBounds  if {@code true} ignore the checkBounds parameter and use the
     *                         default value (in this case False)
     *
     * @return this UIntN value as a UInt128
     */
    public long toUInt128$p(Ctx ctx, boolean checkBounds, boolean dfltCheckBounds) {
        return $integer(ctx, $value, false, 128, false, checkBounds && !dfltCheckBounds);
    }

    /**
     * The native implementation of:
     *     IntN toIntN()
     */
    public IntN toIntN(Ctx ctx) {
        return IntN.$box(org.xvm.type.Number.convUNtoIN($value));
    }

    /**
     * The native implementation of:
     *     UIntN toUIntN()
     */
    public UIntN toUIntN(Ctx ctx) {
        return this;
    }

    // ----- Orderable interface -------------------------------------------------------------------

    /**
     * Native implementation of:
     *     {@code static <CompileType extends UIntNumber>
     *             Ordered compare(CompileType value1, CompileType value2)}
     */
    public static Ordered compare(Ctx ctx, nType type, UIntN value1, UIntN value2) {
        int r = org.xvm.type.IntN.compare(value1.$value, value2.$value);
        return r < 0  ? Ordered.Lesser.$INSTANCE :
               r == 0 ? Ordered.Equal.$INSTANCE :
                        Ordered.Greater.$INSTANCE;
    }

    /**
     * Native implementation of:
     *     {@code static <CompileType extends UIntNumber>
     *             Boolean equals(CompileType value1, CompileType value2)}
     */
    public static boolean equals$p(Ctx ctx, nType type, UIntN value1, UIntN value2) {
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
