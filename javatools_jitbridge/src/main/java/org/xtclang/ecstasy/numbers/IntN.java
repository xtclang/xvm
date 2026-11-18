package org.xtclang.ecstasy.numbers;

import java.math.BigInteger;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.Boolean;
import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.Ordered;
import org.xtclang.ecstasy.OutOfBounds;
import org.xtclang.ecstasy.nType;

import org.xtclang.ecstasy.collections.ArrayᐸBitᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Native shell for "ecstasy.numbers.IntN".
 */
@JitGenerated
public class IntN extends IntNumber {

    /**
     * Static constant Zero IntN value.
     */
    private static final IntN ZERO = new IntN(BigInteger.ZERO);

    /**
     * Static constant One IntN value.
     */
    private static final IntN ONE = new IntN(BigInteger.ONE);

    /**
     * The value of this IntN.
     */
    public final BigInteger $value;

    /**
     * Construct an {@link IntN} wrapping a {@link BigInteger}.
     *
     * @param value  the {@link BigInteger} to wrap
     */
    private IntN(BigInteger value) {
        this.$value = value;
    }

    /**
     * Box a {@link BigInteger} into an {@link IntN}.
     */
    public static IntN $box(BigInteger value) {
        return new IntN(value);
    }

    /**
     * Box a Java {@code long} into an {@link IntN}.
     */
    public static IntN $box(long value) {
        return new IntN(BigInteger.valueOf(value));
    }

    /**
     * Return this IntN as an array of long values suitable for creating an {@link ArrayᐸBitᐳ}
     *
     * <p>The bit length the long values represent is returned in {@link Ctx#i0}.
     */
    protected long[] $longValues(Ctx ctx) {
        byte[] ab = $value.toByteArray();
        int    cb = ab.length;
        int    cl = (cb + 7) / 8;
        long[] al = new long[cl];
        for (int i = 0; i < cb; ++i) {
            al[i / 8] |= (long) (ab[i] & 0xFF) << (56 - (i % 8) * 8);
        }
        ctx.i0 = (long) cb * 8;
        return al;
    }

    // ----- Numeric -------------------------------------------------------------------------------

    /**
     * The native implementation of;
     *     static Numeric zero();
     */
    public static IntN zero(Ctx ctx, boolean async) {
        return ZERO;
    }

    /**
     * The native implementation of;
     *     static Numeric one();
     */
    public static IntN one(Ctx ctx, boolean async) {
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
    public static Boolean range(Ctx ctx, boolean async) {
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
    public static boolean range$p(Ctx ctx, boolean async) {
        return false;
    }

    // ----- Number --------------------------------------------------------------------------------

    /**
     * The native implementation of:
     *     Bit[] bits.get()
     */
    protected ArrayᐸBitᐳ bits$get(Ctx ctx, boolean async) {
        long[] longs = $longValues(ctx);
        return ArrayᐸBitᐳ.$fromLongs(ctx, false, ctx.i0, longs);
    }

    /**
     * The primitive implementation of:
     *     Int bitLength.get()
     */
    public long bitLength$get$p(Ctx ctx, boolean async) {
        int bitLength = $value.bitLength();
        return bitLength == 0 ? 8 : ((bitLength + 7L) / 8L) * 8L;
    }

    /**
     * The primitive implementation of:
     *     Int byteLength.get()
     */
    protected long byteLength$get$p(Ctx ctx, boolean async) {
        return ($value.bitLength() + 7) / 8;
    }

    /**
     * The native implementation of:
     *    Number neg();
     */
    @JitName
    public IntN neg(Ctx ctx, boolean async) {
        return new IntN($value.negate());
    }

    /**
     * The native implementation of:
     *    IntN add(IntN n);
     */
    @JitName
    public IntN add(Ctx ctx, boolean async, IntN n) {
        return new IntN($value.add(n.$value));
    }

    /**
     * The native implementation of:
     *    IntN sub(IntN n);
     */
    @JitName
    public IntN sub(Ctx ctx, boolean async, IntN n) {
        return new IntN($value.subtract(n.$value));
    }

    /**
     * The native implementation of:
     *    IntN mul(IntN n);
     */
    @JitName
    public IntN mul(Ctx ctx, boolean async, IntN n) {
        return new IntN($value.multiply(n.$value));
    }

    /**
     * The native implementation of:
     *    IntN div(IntN n);
     */
    @JitName
    public IntN div(Ctx ctx, boolean async, IntN n) {
        return new IntN($value.divide(n.$value));
    }

    /**
     * The native implementation of:
     *    IntN mod(IntN n);
     */
    @JitName
    public IntN mod(Ctx ctx, boolean async, IntN n) {
        return new IntN($value.mod(n.$value));
    }

    /**
     * The native implementation of:
     *    IntN divrem(IntN n);
     */
    @JitName
    public IntN divrem(Ctx ctx, boolean async, IntN n) {
        BigInteger[] results = $value.divideAndRemainder(n.$value);
        ctx.o0 = new IntN(results[1]);
        return new IntN(results[0]);
    }

    /**
     * The native implementation of:
     *    IntN remainder(IntN n);
     */
    @JitName
    public IntN remainder(Ctx ctx, boolean async, IntN n) {
        return new IntN($value.remainder(n.$value));
    }

    /**
     * The native implementation of:
     *    IntN abs();
     */
    @JitName
    public IntN abs(Ctx ctx, boolean async) {
        if ($value.signum() >= 0) {
            return this;
        }
        return new IntN($value.abs());
    }

    /**
     * The native implementation of:
     *    IntN pow(IntN n);
     */
    @JitName
    public IntN pow(Ctx ctx, boolean async, IntN n) {
        if (n.$value.bitLength() > 32) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, "");
        }
        try {
            return new IntN($value.pow(n.$value.intValue()));
        } catch (ArithmeticException e) {
            OutOfBounds oob = new OutOfBounds(ctx);
            throw oob.$init(ctx, false, e.getMessage());
        }
    }

    // ----- IntNumber -----------------------------------------------------------------------------

    /**
     * The native implementation of:
     *     UIntN magnitude.get()
     */
    public Number magnitude$get(Ctx ctx, boolean async) {
        return UIntN.$box($value.abs());
    }

    /**
     * The native implementation of:
     *     IntNumber leftmostBit.get()
     */
    public IntN leftmostBit$get(Ctx ctx, boolean async) {
        if ($value.bitCount() == 0) {
            return this;
        }
        int len = $value.bitLength() - 1;
        for (int i = len; i >= 0; i--) {
            if ($value.testBit(1)) {
                return new IntN(BigInteger.ZERO.setBit(i));
            }
        }
        return this;
    }

    /**
     * The native implementation of:
     *     IntNumber rightmostBit.get()
     */
    public IntN rightmostBit$get(Ctx ctx, boolean async) {
        int lowest = $value.getLowestSetBit();
        if (lowest < 0) {
            return this;
        }
        return new IntN(BigInteger.ZERO.setBit(lowest));
    }

    /**
     * The native implementation of:
     *     IntNumber leadingZeroCount.get()
     */
    public int leadingZeroCount$get$p(Ctx ctx, boolean async) {
        byte[] bytes = $value.toByteArray();
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] != 0) {
                return i * 8 - Integer.numberOfLeadingZeros(bytes[i]);
            }
        }
        return bytes.length * 8;
    }

    /**
     * The native implementation of:
     *     IntNumber trailingZeroCount.get()
     */
    public int trailingZeroCount$get$p(Ctx ctx, boolean async) {
        byte[] bytes = $value.toByteArray();
        for (int i = bytes.length - 1; i >= 0; i--) {
            if (bytes[i] != 0) {
                return (bytes.length - i - 1) * 8 - Integer.numberOfTrailingZeros(bytes[i]);
            }
        }
        return bytes.length * 8;
    }

    /**
     * The native implementation of:
     *     IntNumber bitCount.get()
     */
    public int bitCount$get$p(Ctx ctx, boolean async) {
        return $value.bitCount();
    }

    /**
     * The native implementation of:
     *    IntNumber and(IntN n);
     */
    @JitName
    @Override
    public IntNumber and(Ctx ctx, boolean async, IntNumber that) {
        return new IntN($value.and(((IntN) that).$value));
    }

    /**
     * The native implementation of:
     *    IntNumber or(IntN n);
     */
    @JitName
    @Override
    public IntNumber or(Ctx ctx, boolean async, IntNumber that) {
        return new IntN($value.or(((IntN) that).$value));
    }

    /**
     * The native implementation of:
     *    IntNumber xor(IntN n);
     */
    @JitName
    @Override
    public IntNumber xor(Ctx ctx, boolean async, IntNumber that) {
        return new IntN($value.xor(((IntN) that).$value));
    }

    /**
     * The native implementation of:
     *    IntNumber not();
     */
    @JitName
    @Override
    public IntNumber not(Ctx ctx, boolean async) {
        return new IntN($value.not());
    }

    /**
     * The primitive implementation of:
     *    IntNumber shiftLeft(Int n);
     */
    @JitName
    public IntNumber shiftLeft$p(Ctx ctx, boolean async, long n) {
        if (n == 0) {
            return this;
        }
        return new IntN($value.shiftLeft((int) n));
    }

    /**
     * The primitive implementation of:
     *    IntNumber shiftRight(Int n);
     */
    @JitName
    public IntNumber shiftRight$p(Ctx ctx, boolean async, long n) {
        if (n == 0) {
            return this;
        }
        return new IntN($value.shiftRight((int) n));
    }

    /**
     * The primitive implementation of:
     *    IntNumber shiftAllRight(Int n);
     */
    @JitName
    public IntNumber shiftAllRight$p(Ctx ctx, boolean async, long n) {
        if (n == 0) {
            return this;
        }
        return switch ($value.signum()) {
            case 0 -> this;
            case 1 -> new IntN($value.shiftRight((int) n));
            default -> new IntN(new BigInteger(1, $value.toByteArray()).shiftRight((int) n));
        };
    }

    /**
     * The primitive implementation of:
     *    IntNumber rotateLeft(Int n);
     */
    @JitName
    public IntNumber rotateLeft$p(Ctx ctx, boolean async, long n) {
        // Handle distances larger than bitLength
        int bitLength = $value.bitLength();
        if (bitLength == 0) {
            return this;
        }
        int distance = (int) (n % bitLength);
        if (distance == 0) {
            return this;
        }
        // Shift left and shift right to capture overflow
        BigInteger leftShift = $value.shiftLeft(distance);
        BigInteger rightShift = $value.shiftRight(bitLength - distance);

        // Combine and mask to the specified bitLength
        BigInteger mask   = BigInteger.ONE.shiftLeft(bitLength).subtract(BigInteger.ONE);
        BigInteger result = leftShift.or(rightShift).and(mask);

        return new IntN(result);
    }

    /**
     * The primitive implementation of:
     *    IntNumber rotateRight(Int n);
     */
    @JitName
    public IntNumber rotateRight$p(Ctx ctx, boolean async, long n) {
        // Handle distances larger than bitLength
        int bitLength = $value.bitLength();
        if (bitLength == 0) {
            return this;
        }
        int distance = (int) (n % bitLength);
        if (distance == 0) {
            return this;
        }
        // Ensure the value fits the width before right shifting
        BigInteger mask = BigInteger.ONE.shiftLeft(bitLength).subtract(BigInteger.ONE);
        BigInteger cleanVal = $value.and(mask);

        BigInteger rightShift = cleanVal.shiftRight(distance);
        BigInteger leftShift = cleanVal.shiftLeft(bitLength - distance);

        // Combine and mask
        BigInteger result = rightShift.or(leftShift).and(mask);

        return new IntN(result);
    }

    /**
     * The primitive implementation of:
     *    IntNumber retainLSBits(Int count)
     */
    @JitName
    public IntNumber retainLSBits$p(Ctx ctx, boolean async, long count) {
        // Handle edge cases for zero or negative boundaries
        if ($value.signum() == 0 || count <= 0) {
            return ZERO;
        }

        long bits = $value.bitLength();
        if (count >= bits) {
            return this;
        }
        BigInteger mask   = BigInteger.ONE.shiftLeft((int) count).subtract(BigInteger.ONE);
        BigInteger result = $value.and(mask);
        return new IntN(result);
    }

    /**
     * The primitive implementation of:
     *    IntNumber retainMSBits(Int count)
     */
    @JitName
    public IntNumber retainMSBits$p(Ctx ctx, boolean async, long count) {
        // Handle edge cases for zero or negative boundaries
        if ($value.signum() == 0 || count <= 0) {
            return ZERO;
        }

        int totalBits = $value.bitLength();
        // If the number has fewer bits than requested, return the number itself
        if (totalBits <= count) {
            return this;
        }
        // Shift right to discard the unwanted lower bits, then shift back
        int shift = totalBits - (int) count;
        BigInteger result = $value.shiftRight(shift).shiftLeft(shift);
        return new IntN(result);
    }

    // ----- Sequential interface ------------------------------------------------------------------

    /**
     * The native implementation of:
     *     (Boolean, IntN) next()
     */
    @JitName
    public boolean next$p(Ctx ctx, boolean async) {
        ctx.o0 = new IntN($value.add(BigInteger.ONE));
        return true;
    }

    /**
     * The native implementation of:
     *     IntN nextValue()
     */
    @JitName
    @Override
    public IntN nextValue(Ctx ctx, boolean async) {
        return new IntN($value.add(BigInteger.ONE));
    }

    /**
     * The native implementation of:
     *     (Boolean, IntN) prev()
     */
    @JitName
    public boolean prev$p(Ctx ctx, boolean async) {
        ctx.o0 = new IntN($value.subtract(BigInteger.ONE));
        return true;
    }

    /**
     * The native implementation of:
     *     IntN prevValue()
     */
    @JitName
    @Override
    public IntN prevValue(Ctx ctx, boolean async) {
        return new IntN($value.subtract(BigInteger.ONE));
    }

    /**
     * The primitive implementation of:
     *     Int stepsTo(IntNumber that)
     */
    @JitName
    public long stepsTo$p(Ctx ctx, boolean async, IntNumber that) {
        return ((IntN) that).$value.subtract(this.$value).longValue();
    }

    /**
     * The primitive implementation of:
     *     IntNumber skip(Int steps)
     */
    @JitName
    @Override
    public IntNumber skip$p(Ctx ctx, boolean async, long steps) {
        return steps == 0 ? this : new IntN($value.add(BigInteger.valueOf(steps)));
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
    public int toInt8$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, Byte.SIZE, true)) {
            return $value.byteValue();
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid Int8 value");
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
    public int toInt16$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, Short.SIZE, true)) {
            return $value.shortValue();
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid Int16 value");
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
    public int toInt32$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, Integer.SIZE, true)) {
            return $value.intValue();
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid Int32 value");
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
    public long toInt$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        return toInt64$p(ctx, false, checkBounds, dfltCheckBounds);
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
    public long toInt64$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, Long.SIZE, true)) {
            return $value.longValue();
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid Int64 value");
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
    public long toInt128$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, 128, true)) {
            return Int128.$fromBigInteger(ctx, $value);
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid Int128 value");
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
    public int toNibble$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, 4, false)) {
            return $value.byteValue() & 0x0F;
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid Nibble value");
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
    public int toUInt8$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, Byte.SIZE, false)) {
            return $value.byteValue() & 0xFF;
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid UInt8 value");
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
    public int toUInt16$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, Short.SIZE, false)) {
            return $value.shortValue() & 0xFFFF;
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid UInt16 value");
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
    public int toUInt32$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, Integer.SIZE, false)) {
            return $value.intValue();
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid UInt32 value");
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
    public long toUInt$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        return toUInt64$p(ctx, false, checkBounds, dfltCheckBounds);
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
    public long toUInt64$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, Long.SIZE, false)) {
            return $value.longValue();
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid UInt64 value");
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
    public long toUInt128$p(Ctx ctx, boolean async, boolean checkBounds, boolean dfltCheckBounds) {
        if ($checkBounds(checkBounds, dfltCheckBounds, 128, false)) {
            long[] longs = $longValues(ctx);
            ctx.i0 = longs.length > 1 ? longs[1] : 0;
            return longs.length > 0 ? longs[0] : 0;
        }
        throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid UInt128 value");
    }

    /**
     * The native implementation of:
     *     IntN toIntN()
     */
    public IntN toIntN(Ctx ctx, boolean async) {
        return this;
    }

    /**
     * The native implementation of:
     *     IntN toIntN()
     */
    public UIntN toUIntN(Ctx ctx, boolean async) {
        if ($value.signum() < 0) {
            throw Exception.$oob(ctx, "IntN value " + $value + " is not a valid UIntN value");
        }
        return UIntN.$box($value);
    }

    /**
     * Determine whether this IntN fits within the bounds of a given bit length.
     */
    public boolean $checkBounds(boolean checkBounds, boolean dfltCheckBounds,
                                       int bitLength, boolean signed) {
        return $checkBounds($value, checkBounds, dfltCheckBounds, bitLength, signed);
    }

    /**
     * Determine whether this IntN fits within the bounds of a given bit length.
     */
    public static boolean $checkBounds(BigInteger thi$, boolean checkBounds,
                                       boolean dfltCheckBounds, int bitLength, boolean signed) {
        if (!dfltCheckBounds && checkBounds) {
            int signum = thi$.signum();
            int bits   = signum >= 0 ? thi$.bitLength() : thi$.bitLength() + 1;
            return (signed || signum >= 0) && bits <= bitLength;
        }
        return true;
    }

    // ----- Orderable interface -------------------------------------------------------------------

    public static Ordered compare(Ctx ctx, boolean async, nType type, IntN value1, IntN value2) {
        int r = value1.$value.compareTo(value2.$value);
        return r < 0 ? Ordered.Lesser.$INSTANCE
                : r == 0 ? Ordered.Equal.$INSTANCE
                  : Ordered.Greater.$INSTANCE;
    }

    public static boolean equals$p(Ctx ctx, boolean async, nType type, IntN value1, IntN value2) {
        return value1.$value.equals(value2.$value);
    }

    // ----- Stringable interface ------------------------------------------------------------------

    @Override
    public String toString(Ctx ctx, boolean async) {
        return String.of(ctx, false, $value.toString());
    }

    public long estimateStringLength$p(Ctx ctx, boolean async) {
        return $value.toString().length();
    }

    public AppenderᐸCharᐳ appendTo(Ctx ctx, boolean async, AppenderᐸCharᐳ appender) {
        for (char c : $value.toString().toCharArray()) {
            appender = appender.add$p(ctx, false, c);
        }
        return appender;
    }

    @Override
    public java.lang.String toString() {
        return $value.toString();
    }
}
