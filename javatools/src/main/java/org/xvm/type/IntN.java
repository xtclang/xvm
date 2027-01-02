package org.xvm.type;

import java.util.Arrays;

/**
 * Static helpers for the Ecstasy IntN and UIntN types.
 * <p/>
 * Values are represented as arrays of 64-bit words in two's-complement form, least significant
 * word first. A positive value whose most significant bit would be set has an additional zero
 * word.
 */
public final class IntN {
    private IntN() {}

    /**
     * Append a digit to a private, mutable magnitude, extending it only when necessary.
     */
    public static long[] multiplyAdd(long[] words, int radix, long carry) {
        for (int i = 0; i < words.length; ++i) {
            long word = words[i];
            long sum  = word * radix + carry;
            words[i] = sum;
            carry = Math.unsignedMultiplyHigh(word, radix)
                    + (Long.compareUnsigned(sum, carry) < 0 ? 1 : 0);
        }
        if (carry != 0) {
            words = Arrays.copyOf(words, words.length + 1);
            words[words.length - 1] = carry;
        }
        return words;
    }

    public static long[] trim(long[] x) {
        int n = x.length;
        while (n > 1 && x[n - 1] == x[n - 2] >> 63) {
            --n;
        }
        return n == x.length ? x : Arrays.copyOf(x, n);
    }

    public static boolean negative(long[] x) {
        return x[x.length - 1] < 0;
    }

    public static boolean zero(long[] x) {
        return x.length == 1 && x[0] == 0;
    }

    public static int compare(long[] x, long[] y) {
        if (negative(x) != negative(y)) {
            return negative(x) ? -1 : 1;
        }
        if (x.length != y.length) {
            return negative(x) ? y.length - x.length : x.length - y.length;
        }
        for (int i = x.length - 1; i >= 0; --i) {
            int cmp = Long.compareUnsigned(x[i], y[i]);
            if (cmp != 0) {
                return cmp;
            }
        }
        return 0;
    }

    public static long word(long[] x, int i) {
        return i < 0 ? 0 : i < x.length ? x[i] : x[x.length - 1] >> 63;
    }

    public static int bits(long[] x) {
        long sign = x[x.length - 1] >> 63;
        int n = x.length;
        while (n > 0 && x[n - 1] == sign) {
            --n;
        }
        return n == 0 ? 0 : 64 * n - Long.numberOfLeadingZeros(x[n - 1] ^ sign);
    }

    public static int lowest(long[] x) {
        for (int i = 0; i < x.length; ++i) {
            if (x[i] != 0) {
                return 64 * i + Long.numberOfTrailingZeros(x[i]);
            }
        }
        return -1;
    }

    public static int count(long[] x) {
        long sign = x[x.length - 1] >> 63;
        int count = 0;
        for (long v : x) {
            count += Long.bitCount(v ^ sign);
        }
        return count;
    }

    public static long[] add(long[] x, long[] y, boolean subtract) {
        long[] z = new long[Math.max(x.length, y.length) + 1];
        long carry = subtract ? 1 : 0;
        for (int i = 0; i < z.length; ++i) {
            long a = word(x, i);
            long b = subtract ? ~word(y, i) : word(y, i);
            long sum = a + b + carry;
            carry = Long.compareUnsigned(sum, a) < 0 || sum == a && carry != 0 ? 1 : 0;
            z[i] = sum;
        }
        return trim(z);
    }

    public static long[] negate(long[] x) {
        return add(new long[] {0}, x, true);
    }

    public static long[] abs(long[] x) {
        return negative(x) ? negate(x) : x;
    }

    public static long[] multiply(long[] x, long[] y) {
        boolean neg = negative(x) != negative(y);
        x = abs(x);
        y = abs(y);
        long[] z = new long[x.length + y.length];
        for (int i = 0; i < x.length; ++i) {
            long carry = 0;
            for (int j = 0; j < y.length; ++j) {
                long lo = x[i] * y[j];
                long hi = Math.unsignedMultiplyHigh(x[i], y[j]);
                long sum = lo + carry;
                if (Long.compareUnsigned(sum, lo) < 0) {
                    ++hi;
                }
                z[i + j] += sum;
                carry = hi + (Long.compareUnsigned(z[i + j], sum) < 0 ? 1 : 0);
            }
            z[i + y.length] = carry;
        }
        return neg ? negate(z) : trim(z);
    }

    public static long[] pow(long[] x, int n) {
        if (n < 0) {
            throw new ArithmeticException("Negative exponent");
        }
        long[] result = {1};
        while (n != 0) {
            if ((n & 1) != 0) {
                result = multiply(result, x);
            }
            n >>>= 1;
            if (n != 0) {
                x = multiply(x, x);
            }
        }
        return result;
    }

    /**
     * Return the quotient truncated toward zero and the remainder with the dividend's sign.
     */
    public static long[][] divide(long[] x, long[] y) {
        if (zero(y)) {
            throw new ArithmeticException("Division by zero");
        }
        boolean negX = negative(x);
        boolean negY = negative(y);
        x = abs(x);
        y = abs(y);
        if (x.length == 1 && y.length == 1) {
            long q = x[0] / y[0];
            long r = x[0] % y[0];
            return new long[][] {{negX != negY ? -q : q}, {negX ? -r : r}};
        }
        long[] q = new long[x.length];
        long[] r = new long[y.length];
        for (int bit = bits(x) - 1; bit >= 0; --bit) {
            long carry = (x[bit >>> 6] >>> bit) & 1;
            int cmp = 0;
            for (int j = 0; j < r.length; ++j) {
                long v = r[j];
                r[j] = v << 1 | carry;
                carry = v >>> 63;
                if (r[j] != y[j]) {
                    cmp = Long.compareUnsigned(r[j], y[j]);
                }
            }
            if (cmp >= 0) {
                long borrow = 0;
                for (int j = 0; j < r.length; ++j) {
                    long v = r[j];
                    r[j] -= y[j] + borrow;
                    borrow = Long.compareUnsigned(v, y[j]) < 0 || v == y[j] && borrow != 0 ? 1 : 0;
                }
                q[bit >>> 6] |= 1L << bit;
            }
        }
        return new long[][] {negX != negY ? negate(q) : trim(q), negX ? negate(r) : trim(r)};
    }

    public static long[] bitwise(long[] x, long[] y, char op) {
        long[] z = new long[Math.max(x.length, y.length)];
        for (int i = 0; i < z.length; ++i) {
            long a = word(x, i);
            long b = word(y, i);
            z[i] = switch (op) {
                case '&' -> a & b;
                case '|' -> a | b;
                case '^' -> a ^ b;
                default  -> throw new IllegalArgumentException();
            };
        }
        return trim(z);
    }

    public static long[] shift(long[] x, int distance) {
        if (distance == 0 || zero(x)) {
            return x;
        }
        int offset = distance >> 6;
        int shift  = distance & 63;
        int size   = x.length + offset + (shift == 0 ? 0 : 1);
        if (size <= 0) {
            return new long[] {x[x.length - 1] >> 63};
        }
        long[] z = new long[size];
        for (int i = Math.max(0, offset); i < size; ++i) {
            int j = i - offset;
            z[i] = word(x, j) << shift;
            if (shift != 0) {
                z[i] |= word(x, j - 1) >>> -shift;
            }
        }
        return trim(z);
    }

    public static long[] lowBits(long[] x, int n) {
        long[] z = Arrays.copyOf(x, (n >>> 6) + 1);
        if (negative(x)) {
            Arrays.fill(z, Math.min(z.length, x.length), z.length, -1);
        }
        z[z.length - 1] &= (1L << n) - 1;
        return trim(z);
    }

    public static long[] rotate(long[] x, long distance) {
        int n = bits(x);
        if (n == 0 || distance % n == 0) {
            return x;
        }
        int left = Math.floorMod(distance, n);
        long[] value = lowBits(x, n);
        return lowBits(bitwise(shift(value, left), shift(value, left - n), '|'), n);
    }

    /**
     * Pack the requested bytes most significant first, left aligned for Array<Bit>.
     */
    public static long[] packed(long[] x, int bytes) {
        int n = (bytes + 7) >>> 3;
        long[] packed = new long[n];
        int shift = (-bytes & 7) * 8;
        for (int i = 0; i < n; ++i) {
            packed[n - 1 - i] = x[i] << shift | (shift == 0 || i == 0 ? 0 : x[i - 1] >>> -shift);
        }
        return packed;
    }

    /**
     * Extract base-10^9 groups from the magnitude. Each partial dividend fits in a long.
     */
    public static String text(long[] x) {
        if (x.length == 1) {
            return Long.toString(x[0]);
        }
        boolean neg = negative(x);
        long[] work = neg ? negate(x) : x.clone();
        int n = work.length;
        StringBuilder digits = new StringBuilder(n * 20);
        do {
            long rem = 0;
            for (int i = n - 1; i >= 0; --i) {
                long v = work[i];
                long t = (rem << 32) + (v >>> 32);
                long h = t / 1_000_000_000;
                t = (t % 1_000_000_000 << 32) + (v & 0xFFFF_FFFFL);
                work[i] = h << 32 | t / 1_000_000_000;
                rem = t % 1_000_000_000;
            }
            while (n > 0 && work[n - 1] == 0) {
                --n;
            }
            for (int i = 0; i < 9 && (n > 0 || rem != 0); ++i) {
                digits.append((char) ('0' + rem % 10));
                rem /= 10;
            }
        } while (n > 0);
        if (neg) {
            digits.append('-');
        }
        return digits.reverse().toString();
    }
}
