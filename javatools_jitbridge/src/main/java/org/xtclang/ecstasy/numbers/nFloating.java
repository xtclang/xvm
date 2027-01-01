package org.xtclang.ecstasy.numbers;

import org.xtclang.ecstasy.Exception;

import org.xtclang.ecstasy.collections.ArrayᐸBitᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.type.DecimalN;

import org.xvm.type.IntWords;
import org.xvm.type.Number;

/**
 * Exact value of a floating-point token, before rounding to the destination format.
 * A finite magnitude is coefficient * 10^decimal * 2^binary.
 */
final class nFloating {
    private boolean negative;
    private long[]  coefficient = {0};
    private int     decimal;
    private int     binary;
    private int     digits;
    private boolean infinity;
    private boolean nan;

    private nFloating() {}

    static boolean sameBits(Ctx ctx, ArrayᐸBitᐳ a, ArrayᐸBitᐳ b) {
        long bits = a.size$get$p(ctx);
        if (bits != b.size$get$p(ctx)) {
            return false;
        }
        for (int i = 0; i < (bits + 63) / 64; ++i) {
            if (a.$toLong(ctx, i) != b.$toLong(ctx, i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(Ctx ctx, String text, long start, java.lang.String name) {
        if (text.size$get$p(ctx) - start != name.length()) {
            return false;
        }
        for (int i = 0; i < name.length(); ++i) {
            if ((text.getElement$p(ctx, start + i) | 0x20) != name.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    static nFloating parse(Ctx ctx, String text) {
        nFloating n = new nFloating();
        long end = text.size$get$p(ctx);
        if (end == 0) {
            throw Exception.$illegalArg(ctx, "Missing floating-point value");
        }

        int first = text.getElement$p(ctx, 0);
        n.negative = first == '-';
        long i = n.negative || first == '+' ? 1 : 0;
        if (i < end) {
            switch (text.getElement$p(ctx, i)) {
            case 'i', 'I', 'n', 'N':
                n.infinity = matches(ctx, text, i, "infinity") || matches(ctx, text, i, "inf");
                n.nan      = matches(ctx, text, i, "nan");
                if (!n.infinity && !n.nan) {
                    throw Exception.$illegalArg(ctx, "Invalid floating-point value");
                }
                return n;
            }
        }

        int radix = 10;
        if (i + 2 <= end && text.getElement$p(ctx, i) == '0') {
            radix = switch (text.getElement$p(ctx, i + 1)) {
                case 'b', 'B' -> 2;
                case 'o'      -> 8;
                case 'x', 'X' -> 16;
                default       -> 10;
            };
            if (radix != 10) {
                i += 2;
            }
        }

        boolean point  = false;
        boolean digit  = false;
        int     places = 0;
        int     zeros  = 0;
        for (; i < end; ++i) {
            int ch = text.getElement$p(ctx, i);
            if (ch == '.' && !point) {
                point = true;
                continue;
            }
            if (ch == '_' && digit && (!point || places != 0)) {
                continue;
            }
            int d = ch >= '0' && ch <= '9' ? ch - '0'
                  : ch >= 'A' && ch <= 'F' ? ch - 'A' + 10
                  : ch >= 'a' && ch <= 'f' ? ch - 'a' + 10 : -1;
            if (d < 0 || d >= radix) {
                break;
            }
            digit = true;
            if (point) {
                ++places;
            }
            if (n.digits != 0 || d != 0) {
                ++n.digits;
                zeros = d == 0 ? zeros + 1 : 0;
            }
            n.coefficient = IntWords.multiplyAdd(n.coefficient, radix, d);
        }
        if (!digit || point && places == 0) {
            throw Exception.$illegalArg(ctx, "Missing significand digits");
        }
        n.coefficient = Number.signed(n.coefficient);
        if (radix == 10) {
            n.decimal = -places;
            n.digits -= zeros;
        } else {
            n.binary = -places * Integer.numberOfTrailingZeros(radix);
            n.digits = 0;
        }

        if (i < end) {
            int marker = text.getElement$p(ctx, i++);
            if (marker != 'e' && marker != 'E' && marker != 'p' && marker != 'P') {
                throw Exception.$illegalArg(ctx, "Invalid exponent marker");
            }
            boolean minus = i < end && text.getElement$p(ctx, i) == '-';
            if (minus || i < end && text.getElement$p(ctx, i) == '+') {
                ++i;
            }
            long start = i;
            int exp = 0;
            for (; i < end; ++i) {
                int ch = text.getElement$p(ctx, i);
                if (ch == '_' && i > start) {
                    continue;
                }
                if (ch < '0' || ch > '9') {
                    throw Exception.$illegalArg(ctx, "Invalid exponent");
                }
                if (exp <= 65536) {
                    exp = exp * 10 + ch - '0';
                }
            }
            if (i == start) {
                throw Exception.$illegalArg(ctx, "Missing exponent digits");
            }
            if (exp > 65536) {
                throw Exception.$oob(ctx, "Exponent out of range");
            }
            if (marker == 'e' || marker == 'E') {
                n.decimal += minus ? -exp : exp;
            } else {
                n.binary += minus ? -exp : exp;
            }
        }
        if (IntWords.zero(n.coefficient)) {
            n.binary = 0;
        } else if (n.binary < 0) {
            // cancel powers of two before converting a binary fraction to decimal
            int cancel = Math.min(-n.binary, IntWords.lowest(n.coefficient));
            if (cancel > 0) {
                n.coefficient = IntWords.shift(n.coefficient, -cancel);
                n.binary += cancel;
            }
        }
        return n;
    }

    // ----- binary formats ------------------------------------------------------------------------

    private static final long[] ONE = {1};

    long fixedBinary(Ctx ctx, int exponentBits, int fractionBits) {
        long[] words = encodeBinary(exponentBits, fractionBits, ratio());
        if (fractionBits > 63) {
            ctx.i0 = words[1];
            return words[0];
        }
        int shift = 63 - exponentBits - fractionBits;
        return words[0] << shift >> shift;
    }

    /**
     * The exact fraction is numerator / denominator times 2^(decimal + binary).
     * Its denominator is odd, so only a zero remainder has a finite binary expansion.
     */
    private record Ratio(long[] numerator, long[] denominator, int exponent) {}

    private Ratio ratio() {
        long[] n = coefficient;
        long[] d = ONE;
        if (IntWords.zero(n)) {
            return new Ratio(n, d, 0);
        }
        if (decimal > 0) {
            n = IntWords.multiply(n, IntWords.pow(new long[] {5}, decimal));
        } else if (decimal < 0) {
            d = IntWords.pow(new long[] {5}, -decimal);
        }

        int log = IntWords.bits(n) - IntWords.bits(d);
        if (IntWords.compare(IntWords.shift(n, Math.max(0, -log)),
                             IntWords.shift(d, Math.max(0, log))) < 0) {
            --log;
        }
        return new Ratio(n, d, log + decimal + binary);
    }

    ArrayᐸBitᐳ binaryBits(Ctx ctx) {
        Ratio   ratio = ratio();
        long[]  n     = ratio.numerator;
        boolean exact = true;
        if (ratio.denominator != ONE) {
            long[][] qr = IntWords.divide(n, ratio.denominator);
            exact = IntWords.zero(qr[1]);
            n = qr[0];
        }

        // for repeating fractions, retain the supplied significant digits at binary64 or wider
        int precision = exact ? IntWords.bits(n) - IntWords.lowest(n)
                              : 1 + (int) Math.ceil(digits / Math.log10(2));
        int width = exact ? 16 : 64;
        while (true) {
            int eb = switch (width) {
                case 16 -> 5;
                case 32 -> 8;
                case 64 -> 11;
                default -> 4 * Integer.numberOfTrailingZeros(width) - 13;
            };
            int fb = width - eb - 1;
            int bias = bias(eb);
            if (precision <= fb + 1 && ratio.exponent <= bias
                    && ratio.exponent >= 1L - bias - (exact ? fb + 1 - precision : 0)) {
                long[] words = encodeBinary(eb, fb, ratio);
                return ArrayᐸBitᐳ.$fromLongs(ctx, width, IntWords.packed(words, width / 8));
            }
            width *= 2;
        }
    }

    private static int bias(int eb) {
        return eb >= 32 ? Integer.MAX_VALUE : (1 << (eb - 1)) - 1;
    }

    /**
     * Round the exact fraction once, at the requested precision.
     */
    private long[] encodeBinary(int eb, int fb, Ratio ratio) {
        int width = eb + fb + 1;
        long[] result = new long[(width + 63) / 64];
        if (negative) {
            result[result.length - 1] = 1L << (width - 1);
        }
        if (nan || infinity) {
            if (eb == 4) {
                result[0] |= nan ? 0x7F : 0x7E;
            } else {
                put(result, fb, (1L << eb) - 1);
                if (nan) {
                    put(result, fb - 1, 1);
                }
            }
            return result;
        }
        if (IntWords.zero(coefficient)) {
            return result;
        }

        int bias = bias(eb);
        int exp  = Math.max(1 - bias, ratio.exponent);
        if (exp <= bias + (eb == 4 ? 1 : 0)) {
            int shift = fb + decimal + binary - exp;
            long[] d = IntWords.shift(ratio.denominator, Math.max(0, -shift));
            long[][] qr = IntWords.divide(IntWords.shift(ratio.numerator, Math.max(0, shift)), d);
            long[] m = qr[0];
            if (!IntWords.zero(qr[1])) {
                int cmp = IntWords.compare(IntWords.shift(qr[1], 1), d);
                if (cmp > 0 || cmp == 0 && (m[0] & 1) != 0) {
                    m = IntWords.add(m, ONE, false);
                }
            }

            if (IntWords.bits(m) > fb + 1) {
                m = IntWords.shift(m, -1);
                ++exp;
            }
            if (exp <= bias + (eb == 4 ? 1 : 0)) {
                for (int i = 0; i < fb / 64; ++i) {
                    result[i] = IntWords.word(m, i);
                }
                result[fb / 64] |= IntWords.word(m, fb / 64) & ((1L << fb) - 1);
                if (IntWords.bits(m) > fb) {
                    putExponent(result, fb, eb, exp - 1);
                }
                if (eb == 4 && (result[0] & 0x7F) == 0x7F) {
                    --result[0];
                }
                return result;
            }
        }
        if (eb == 4) {
            result[0] |= 0x7E;
        } else {
            put(result, fb, (1L << eb) - 1);
        }
        return result;
    }

    /**
     * Encode 2^(size-1) plus a signed offset, even when the exponent spans multiple words.
     */
    private static void putExponent(long[] words, int start, int size, int offset) {
        if (size < 64) {
            put(words, start, ((1L << (size - 1)) + offset) & ((1L << size) - 1));
            return;
        }
        for (int i = 0; i < size - 1; ++i) {
            if ((offset & 1) != 0) {
                put(words, start + i, 1);
            }
            offset >>= 1;
        }
        if ((offset & 1) == 0) {
            put(words, start + size - 1, 1);
        }
    }

    private static void put(long[] words, int bit, long value) {
        int index = bit >>> 6;
        int shift = bit & 63;
        words[index] |= value << shift;
        if (shift != 0 && index + 1 < words.length) {
            words[index + 1] |= value >>> (64 - shift);
        }
    }

    // ----- decimal formats -----------------------------------------------------------------------

    long fixedDecimal(Ctx ctx, int width) {
        if (nan || infinity) {
            long header = (negative ? Long.MIN_VALUE : 0)
                    | (nan ? Dec128.$NaN_HIGH : Dec128.$POS_INFINITY_HIGH);
            if (width == 128) {
                ctx.i0 = header;
                return 0;
            }
            return width == 32 ? header >>> 32 : header;
        }
        return Number.decimalDigits(ctx, width, negative, decimalCoefficient(),
                decimal + Math.min(binary, 0));
    }

    private long[] decimalCoefficient() {
        if (binary == 0 || IntWords.zero(coefficient)) {
            return coefficient.clone();
        }
        return binary > 0 ? IntWords.shift(coefficient, binary)
                : IntWords.multiply(coefficient, IntWords.pow(new long[] {5}, -binary));
    }

    ArrayᐸBitᐳ decimalBits(Ctx ctx) {
        if (nan || infinity) {
            return ArrayᐸBitᐳ.$fromLongs(ctx, 32, fixedDecimal(ctx, 32) << 32);
        }

        DecimalN value = DecimalN.fromMagnitude(negative, decimalCoefficient(),
                decimal + Math.min(0, binary));
        return ArrayᐸBitᐳ.$fromLongs(ctx, value.getBitLength(), value.toLongArray());
    }
}
