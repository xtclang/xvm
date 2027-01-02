package org.xvm.type;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;

import java.util.Arrays;

/**
 * A variable-width IEEE decimal. The interchange bits are stored most significant word first,
 * left aligned, as in an Ecstasy Bit[]. Temporary coefficients use least significant digit first.
 */
public final class DecimalN extends Decimal {
    private static final int MAX_BITS = 16384 * 8;

    private final int    width;
    private final long[] words;

    public DecimalN(byte[] bytes) {
        this(bytes.length * 8, new long[(bytes.length + 7) / 8]);
        for (int i = 0; i < bytes.length; ++i) {
            words[i >>> 3] |= (bytes[i] & 255L) << (56 - 8 * i);
        }
    }

    private DecimalN(int width, long[] words) {
        if (width < 32 || width > MAX_BITS || Integer.bitCount(width) != 1) {
            throw new IllegalArgumentException("Invalid decimal width: " + width);
        }
        this.width = width;
        this.words = words;
    }

    public static DecimalN of(Decimal value) {
        return value instanceof DecimalN n ? n : new DecimalN(value.toByteArray());
    }

    public long[] toLongArray() {
        return words.clone();
    }

    @Override
    public int getByteLength() {
        return width / 8;
    }

    @Override
    public int getByte(int index) {
        if (index < 0 || index >= getByteLength()) {
            throw new IndexOutOfBoundsException(index);
        }
        return (int) (words[index >>> 3] >>> (56 - index * 8)) & 255;
    }

    @Override
    public byte[] toByteArray() {
        byte[] bytes = new byte[getByteLength()];
        for (int i = 0; i < bytes.length; ++i) {
            bytes[i] = (byte) getByte(i);
        }
        return bytes;
    }

    @Override
    public MathContext getMathContext() {
        return new MathContext(precision(width), RoundingMode.HALF_EVEN);
    }

    private static int precision(int width) {
        return 9 * width / 32 - 2;
    }

    private int field(int bit, int count) {
        int index = words.length - 1 - (bit >>> 6);
        int shift = (bit & 63) + (width == 32 ? 32 : 0);
        long bits = words[index] >>> shift;
        if (shift + count > 64) {
            bits |= words[index - 1] << -shift;
        }
        return (int) bits & (-1 >>> (32 - count));
    }

    private void put(int bit, int value) {
        int index = words.length - 1 - (bit >>> 6);
        int shift = (bit & 63) + (width == 32 ? 32 : 0);
        words[index] |= (value & 0xFFFF_FFFFL) << shift;
        if (shift > 32 && index > 0) {
            words[index - 1] |= (value & 0xFFFF_FFFFL) >>> -shift;
        }
    }

    private int trailingBits() {
        return width - 6 - (width / 16 + 4);
    }

    private boolean steered() {
        return field(width - 3, 2) == 3;
    }

    private int coefficientBits() {
        return trailingBits() + (steered() ? 1 : 3);
    }

    public int getExponent() {
        int start = coefficientBits();
        int w = width / 16 + 4;
        int high = field(start + w, 2);
        // subtract the bias 3 * 2^(w-1) + precision - 2 as the bits are read
        int q = 2 * high + field(start + w - 1, 1) - 3;
        for (int i = w - 2; i >= 0; --i) {
            q = Math.addExact(Math.multiplyExact(q, 2), field(start + i, 1));
        }
        return Math.subtractExact(q, precision(width) - 2);
    }

    private byte[] coefficient() {
        return binaryDigits(false);
    }

    private byte[] binaryDigits(boolean payload) {
        int bits = payload ? trailingBits() : coefficientBits();
        int p = precision(width) - (payload ? 1 : 0);
        // the steering form supplies the two implicit bits 10 above the stored high bit
        byte[] digits = new byte[bits / 3 + 3];
        if (!payload && steered()) {
            digits[0] = 4;
        }
        int count = 1;
        while (bits > 0) {
            int take = Math.min(bits, 32);
            bits -= take;
            count = append(digits, count, 1L << take, field(bits, take) & 0xFFFF_FFFFL);
        }
        return count > p ? new byte[1] : Arrays.copyOf(digits, count);
    }

    private byte[] dpdDigits(boolean payload) {
        int g = field(width - 6, 5);
        byte[] digits = new byte[precision(width)];
        if (!payload) {
            digits[digits.length - 1] = (byte) (g < 24 ? g & 7 : 8 | (g & 1));
        }
        for (int i = 0, bit = 0; i < digits.length - 1; i += 3, bit += 10) {
            int group = DECODE[field(bit, 10)];
            digits[i]     = (byte) (group % 10);
            digits[i + 1] = (byte) (group / 10 % 10);
            digits[i + 2] = (byte) (group / 100);
        }
        return trim(digits);
    }

    @Override
    public boolean isZero() {
        return isFinite() && zero(coefficient());
    }

    private static boolean zero(byte[] a) {
        return a.length == 1 && a[0] == 0;
    }

    private static byte[] trim(byte[] a) {
        int n = a.length;
        while (n > 1 && a[n - 1] == 0) {
            --n;
        }
        return n == a.length ? a : Arrays.copyOf(a, n);
    }

    private static byte[] shift(byte[] a, int n) {
        if (n == 0 || zero(a)) {
            return a;
        }
        if (n > precision(MAX_BITS)) {
            throw new ArithmeticException("Decimal coefficient too large");
        }
        byte[] digits = new byte[a.length + n];
        System.arraycopy(a, 0, digits, n, a.length);
        return digits;
    }

    private static DecimalN encode(boolean negative, byte[] digits, int q) {
        return encode(negative, digits, q, 32);
    }

    private static DecimalN encode(boolean negative, byte[] digits, int q, int minWidth) {
        int trailing = 0;
        while (trailing < digits.length - 1 && digits[trailing] == 0) {
            ++trailing;
        }
        for (int width = minWidth; width <= MAX_BITS; width *= 2) {
            int p = precision(width);
            int w = width / 16 + 4;
            long max = 3L << Math.min(w - 1, 31);
            long min = 2 - p - max;
            if (zero(digits)) {
                q = (int) Math.clamp(q, min, max + 1 - p);
            }
            long drop = Math.max(0, Math.max(digits.length - p, min - q));
            if (drop > trailing || (long) q + digits.length - 1 > max) {
                continue;
            }
            if (drop > 0) {
                digits = Arrays.copyOfRange(digits, (int) drop, digits.length);
                q += (int) drop;
            } else if (q > max + 1 - p) {
                int pad = (int) (q - (max + 1 - p));
                digits = shift(digits, pad);
                q -= pad;
            }
            return pack(width, negative, digits, q);
        }
        throw new ArithmeticException("Decimal coefficient too large");
    }

    private static DecimalN pack(int width, boolean negative, byte[] digits, int q) {
        DecimalN n = new DecimalN(width, new long[(width + 63) / 64]);
        int p = precision(width);
        int w = width / 16 + 4;
        long delta = (long) q + p - 2;
        int high = w >= 34 ? 1 : (int) (((3L << (w - 1)) + delta) >>> w);
        n.putCoefficient(negative, digits, high);
        for (int i = 0; i < w; ++i) {
            n.put(n.coefficientBits() + i, (int) (delta & 1) ^ (i == w - 1 ? 1 : 0));
            delta >>= 1;
        }
        return n;
    }

    private void putCoefficient(boolean negative, byte[] digits, int high) {
        int t = trailingBits();
        long[] words = new long[(t + 4 + 63) >>> 6];
        for (int i = digits.length; i > 0;) {
            int group = 0;
            int scale = 1;
            for (int j = 0; j < 9 && i > 0; ++j) {
                group = group * 10 + digits[--i];
                scale *= 10;
            }
            IntN.multiplyAdd(words, scale, group);
        }

        boolean steer = width <= 64 && words[0] >= 1L << (t + 3);
        int bits = t + (steer ? 1 : 3);
        for (int i = 0; i < bits; i += 32) {
            int take = Math.min(bits - i, 32);
            int value = (int) (words[i >>> 6] >>> (i & 63));
            put(i, value & (-1 >>> (32 - take)));
        }
        put(width - 3, (negative ? 4 : 0) | (steer ? 3 : high));
        if (steer) {
            put(width - 5, high);
        }
    }

    private void putDPD(boolean negative, byte[] digits, int high) {
        int p = precision(width);
        int leading = digits.length == p ? digits[p - 1] : 0;
        int g = leading < 8 ? high << 3 | leading : 24 | high << 1 | (leading & 1);
        put(width - 6, (negative ? 32 : 0) | g);
        for (int i = 0, bit = 0; i < Math.min(p - 1, digits.length); i += 3, bit += 10) {
            int group = digits[i];
            if (i + 1 < digits.length) {
                group += 10 * digits[i + 1];
            }
            if (i + 2 < digits.length) {
                group += 100 * digits[i + 2];
            }
            put(bit, ENCODE[group]);
        }
    }

    static long[] transcode(long[] words, boolean toDPD) {
        DecimalN source = new DecimalN(words.length * 64, words);
        int width = source.width;
        DecimalN result = new DecimalN(width, new long[words.length]);
        int g = source.field(width - 6, 5);
        if (g == 30) {
            result.words[0] = words[0] & 0xFC00_0000_0000_0000L;
            return result.words;
        }

        boolean payload = g == 31;
        int high = g < 24 ? g >>> 3 : (g >>> 1) & 3;
        if (toDPD) {
            result.putDPD(source.isSigned(), source.binaryDigits(payload), high);
        } else {
            result.putCoefficient(source.isSigned(), source.dpdDigits(payload), high);
        }

        if (payload) {
            result.put(width - 6, 31);
        } else {
            // retain the biased exponent bit for bit, even when wider than a long
            int from = toDPD ? source.coefficientBits() : source.trailingBits();
            int to   = toDPD ? result.trailingBits() : result.coefficientBits();
            for (int i = 0; i < width / 16 + 4; ++i) {
                result.put(to + i, source.field(from + i, 1));
            }
        }
        return result.words;
    }

    /**
     * Convert an unsigned, low-word-first binary coefficient times 10^q to its smallest width.
     */
    public static DecimalN fromMagnitude(boolean negative, long[] magnitude, int q) {
        byte[] digits = new byte[1 + 20 * magnitude.length];
        int count = 1;
        for (int i = magnitude.length - 1; i >= 0; --i) {
            count = append(digits, count, 1L << 32, magnitude[i] >>> 32);
            count = append(digits, count, 1L << 32, magnitude[i] & 0xFFFF_FFFFL);
        }
        return encode(negative, Arrays.copyOf(digits, count), q);
    }

    private static int append(byte[] digits, int count, long base, long carry) {
        for (int i = 0; i < count; ++i) {
            carry += digits[i] * base;
            digits[i] = (byte) (carry % 10);
            carry /= 10;
        }
        while (carry != 0) {
            digits[count++] = (byte) (carry % 10);
            carry /= 10;
        }
        return count;
    }

    public static DecimalN parse(String text) {
        return parse(text, 32);
    }

    public static DecimalN parse(String text, int minWidth) {
        if (minWidth < 32 || minWidth > MAX_BITS || Integer.bitCount(minWidth) != 1) {
            throw new IllegalArgumentException("Invalid decimal width: " + minWidth);
        }
        boolean negative = text.startsWith("-");
        int i = negative || text.startsWith("+") ? 1 : 0;
        int end = text.length();
        if (i < end && Character.isLetter(text.charAt(i))) {
            return of(new Decimal32(Decimal32.parse(text)));
        }

        int radix = radix(text, i);
        if (radix != 10) {
            i += 2;
        }

        int point = -1;
        int count = 0;
        byte[] digits = new byte[2 * end];
        int length = 1;
        for (; i < end; ++i) {
            char ch = text.charAt(i);
            if (ch == '.' && point < 0) {
                point = count;
                continue;
            }
            if (ch == '_' && count > 0 && point != count) {
                continue;
            }
            int d = Character.digit(ch, radix);
            if (d < 0 || ch > 127) {
                break;
            }
            if (radix == 10) {
                digits[count] = (byte) d;
            } else {
                length = append(digits, length, radix, d);
            }
            ++count;
        }
        if (count == 0 || point == count) {
            throw new NumberFormatException(text);
        }
        int places = point < 0 ? 0 : count - point;
        int q = radix == 10 ? -places : 0;
        int binary = radix == 10 ? 0 : -places * Integer.numberOfTrailingZeros(radix);
        if (i < end) {
            switch (text.charAt(i)) {
            case 'e', 'E':
                q += parseExponent(text, i + 1);
                break;
            case 'p', 'P':
                binary += parseExponent(text, i + 1);
                break;
            default:
                throw new NumberFormatException(text);
            }
        }
        if (radix == 10) {
            length = count;
            for (int j = 0; j < count / 2; ++j) {
                byte d = digits[j];
                digits[j] = digits[count - 1 - j];
                digits[count - 1 - j] = d;
            }
        }
        return scaled(negative, trim(Arrays.copyOf(digits, length)), q, binary, minWidth);
    }

    private static int radix(String text, int i) {
        if (i + 2 >= text.length() || text.charAt(i) != '0') {
            return 10;
        }
        return switch (text.charAt(i + 1)) {
            case 'b', 'B' -> 2;
            case 'o'      -> 8;
            case 'x', 'X' -> 16;
            default       -> 10;
        };
    }

    /**
     * Parse the signed integer following an exponent marker. Its radix is independent of the
     * significand's radix.
     */
    public static int parseExponent(String text, int i) {
        int end = text.length();
        boolean minus = i < end && text.charAt(i) == '-';
        if (minus || i < end && text.charAt(i) == '+') {
            ++i;
        }
        int radix = radix(text, i);
        if (radix != 10) {
            i += 2;
        }
        if (i == end) {
            throw new NumberFormatException(text);
        }
        int exp = 0;
        for (int start = i; i < end; ++i) {
            char ch = text.charAt(i);
            if (ch == '_' && i > start) {
                continue;
            }
            int digit = Character.digit(ch, radix);
            if (digit < 0 || ch > 127) {
                throw new NumberFormatException(text);
            }
            if (exp <= 65536) {
                exp = exp * radix + digit;
            }
        }
        if (exp > 65536) {
            throw new ArithmeticException("Exponent out of range");
        }
        return minus ? -exp : exp;
    }

    private static DecimalN scaled(boolean negative, byte[] digits, int q, int binary,
                                   int minWidth) {
        if (zero(digits) || binary == 0) {
            return encode(negative, digits, q, minWidth);
        }
        int length = digits.length;
        while (binary < 0 && (digits[0] & 1) == 0) {
            length = divideExact(digits, length, 2);
            ++binary;
        }
        digits = Arrays.copyOf(digits, length + Math.abs(binary));
        int factor = binary < 0 ? 5 : 2;
        q += Math.min(binary, 0);
        for (int i = Math.abs(binary); i > 0;) {
            int chunk = Math.min(i, factor == 5 ? 12 : 30);
            long scale = 1;
            for (int j = 0; j < chunk; ++j) {
                scale *= factor;
            }
            length = append(digits, length, scale, 0);
            i -= chunk;
        }
        return encode(negative, Arrays.copyOf(digits, length), q, minWidth);
    }

    public static DecimalN fromDouble(double value) {
        long bits = Double.doubleToRawLongBits(value);
        if (!Double.isFinite(value)) {
            return of(Double.isNaN(value) ? Decimal64.NaN
                    : bits < 0 ? Decimal64.NEG_INFINITY : Decimal64.POS_INFINITY);
        }
        int exp = (int) (bits >>> 52) & 2047;
        long sig = (bits & ((1L << 52) - 1)) | (exp == 0 ? 0 : 1L << 52);
        return fromBinary(bits < 0, sig, Math.max(1, exp) - 1075);
    }

    private static DecimalN fromBinary(boolean negative, long sig, int exp) {
        byte[] digits = new byte[17];
        int count = append(digits, 1, 1, sig);
        return scaled(negative, Arrays.copyOf(digits, count), 0, exp, 32);
    }

    public float toFloat() {
        return Float.intBitsToFloat((int) binaryBits(23, 127));
    }

    public double toDouble() {
        return Double.longBitsToDouble(binaryBits(52, 1023));
    }

    /**
     * Round the full decimal coefficient directly to binary128, including subnormal ties.
     */
    public long toFloat128(Decimal128.HighWord out) {
        boolean negative = isSigned();
        long    sign     = negative ? Long.MIN_VALUE : 0;
        if (!isFinite()) {
            out.setHigh(sign | (isNaN() ? 0x7FFF_8000_0000_0000L : 0x7FFF_0000_0000_0000L));
            return 0;
        }
        byte[] digits = coefficient();
        int    q      = getExponent();
        long   top    = (long) q + digits.length - 1;
        if (zero(digits) || top < -4966) {
            out.setHigh(sign);
            return 0;
        }
        if (top > 4932) {
            out.setHigh(sign | 0x7FFF_0000_0000_0000L);
            return 0;
        }

        long[] n = {0};
        for (int i = digits.length - 1; i >= 0; --i) {
            n = IntN.multiplyAdd(n, 10, digits[i]);
        }
        n = Number.signed(n);
        if (q == 0) {
            return Number.wordsToQuad(out, n, negative, 0);
        }
        long[] power = IntN.pow(new long[] {5}, Math.abs(q));
        return q > 0
                ? Number.wordsToQuad(out, IntN.multiply(n, power), negative, q)
                : Number.ratioToQuad(out, negative, n, power, q);
    }

    /**
     * Locate the nearest binary value, then compare the full decimal coefficient with the
     * exact midpoint. In particular, do not round through binary64 on the way to binary32.
     */
    public long binaryBits(int fraction, int bias) {
        long sign = isSigned() ? (2L * bias + 2) << fraction : 0;
        // E4M3 saturates at 0x7E and reserves only 0x7F for NaN
        boolean e4    = bias == 7 && fraction == 3;
        long    limit = e4 ? 0x7E : (2L * bias + 1) << fraction;
        if (!isFinite()) {
            return sign | (isNaN() ? (e4 ? 0x7F : limit | 1L << (fraction - 1)) : limit);
        }
        byte[] digits = coefficient();
        long top = (long) getExponent() + digits.length - 1;
        if (zero(digits) || top < -324) {
            return sign;
        }
        if (top > 308) {
            return sign | limit;
        }
        int count = Math.min(17, digits.length);
        long sig = 0;
        for (int i = 0; i < count; ++i) {
            sig = sig * 10 + digits[digits.length - 1 - i];
        }
        int q = (int) top + 1 - count;
        double approx = q < -308 ? sig * Math.pow(10, q + 308) / 1e308 : sig * Math.pow(10, q);
        int exponent = Math.max(1 - bias, Math.getExponent(approx));
        long bits = exponent > bias + (e4 ? 1 : 0) ? limit - 1
                : Math.min(limit - 1, ((long) (exponent + bias - 1) << fraction)
                    + (long) Math.scalb(approx, fraction - exponent));
        DecimalN magnitude = abs();
        long implicit = 1L << fraction;
        int step = 0;
        while (bits >= 0 && bits < limit) {
            int field = (int) (bits >>> fraction);
            long m = (bits & (implicit - 1)) | (field == 0 ? 0 : implicit);
            int e = Math.max(1, field) - bias - fraction;
            int cmp = magnitude.compareForObjectOrder(fromBinary(false, 2 * m + 1, e - 1));
            if (cmp == 0) {
                return sign | (bits + (bits & 1));
            }
            if (cmp != step && step != 0) {
                return sign | (cmp < 0 ? bits : bits + 1);
            }
            step = cmp;
            bits += step;
        }
        return sign | (bits < 0 ? 0 : limit);
    }

    // ----- arithmetic ----------------------------------------------------------------------------

    private static int compare(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return Integer.compare(a.length, b.length);
        }
        for (int i = a.length - 1; i >= 0; --i) {
            if (a[i] != b[i]) {
                return Integer.compare(a[i], b[i]);
            }
        }
        return 0;
    }

    private static byte[] sum(byte[] a, byte[] b, boolean subtract) {
        byte[] result = new byte[Math.max(a.length, b.length) + 1];
        int carry = 0;
        for (int i = 0; i < result.length; ++i) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            int digit = x + (subtract ? -y : y) + carry;
            carry = Math.floorDiv(digit, 10);
            result[i] = (byte) (digit - 10 * carry);
        }
        assert carry == 0;
        return trim(result);
    }

    private DecimalN sum(DecimalN that, boolean subtract) {
        if (isNaN() || that.isNaN()) {
            return isNaN() ? this : that;
        }
        boolean x = isSigned();
        boolean y = that.isSigned() ^ subtract;
        if (isInfinite() || that.isInfinite()) {
            return isInfinite() && that.isInfinite() && x != y
                    ? nan() : infinity(isInfinite() ? x : y);
        }
        int qx = getExponent();
        int qy = that.getExponent();
        int q = Math.min(qx, qy);
        byte[] a = shift(coefficient(), Math.subtractExact(qx, q));
        byte[] b = shift(that.coefficient(), Math.subtractExact(qy, q));
        if (x == y) {
            return encode(x, sum(a, b, false), q);
        }
        int cmp = compare(a, b);
        return cmp < 0 ? encode(y, sum(b, a, true), q) : encode(cmp > 0 && x, sum(a, b, true), q);
    }

    @Override
    public DecimalN add(Decimal that) {
        return sum(of(that), false);
    }

    @Override
    public DecimalN subtract(Decimal that) {
        return sum(of(that), true);
    }

    @Override
    public DecimalN multiply(Decimal that) {
        DecimalN other = of(that);
        if (isNaN() || other.isNaN()) {
            return isNaN() ? this : other;
        }
        boolean negative = isSigned() ^ other.isSigned();
        if (isInfinite() || other.isInfinite()) {
            return isZero() || other.isZero() ? nan() : infinity(negative);
        }
        byte[] a = coefficient();
        byte[] b = other.coefficient();
        byte[] digits = new byte[a.length + b.length];
        for (int i = 0; i < a.length; ++i) {
            int carry = 0;
            for (int j = 0; j < b.length; ++j) {
                int v = a[i] * b[j] + carry + digits[i + j];
                digits[i + j] = (byte) (v % 10);
                carry = v / 10;
            }
            digits[i + b.length] = (byte) carry;
        }
        return encode(negative, trim(digits), Math.addExact(getExponent(), other.getExponent()));
    }

    @Override
    public DecimalN divide(Decimal that) {
        DecimalN other = of(that);
        if (isNaN() || other.isNaN()) {
            return isNaN() ? this : other;
        }
        boolean negative = isSigned() ^ other.isSigned();
        if (isInfinite() || other.isZero()) {
            return other.isInfinite() || isZero() ? nan() : infinity(negative);
        }
        if (other.isInfinite() || isZero()) {
            return zero(negative);
        }
        byte[] a = coefficient();
        byte[] b = other.coefficient();
        int adjust = a.length - b.length;
        int exponent = Math.subtractExact(getExponent(), other.getExponent()) + adjust;
        if (adjust > 0) {
            b = shift(b, adjust);
        } else {
            a = shift(a, -adjust);
        }
        if (compare(a, b) < 0) {
            a = shift(a, 1);
            --exponent;
        }

        int p = precision(Math.max(64, Math.max(width, other.width)));
        byte[] digits = new byte[p];
        for (int i = p - 1; ; --i) {
            while (compare(a, b) >= 0) {
                a = sum(a, b, true);
                ++digits[i];
            }
            if (zero(a)) {
                if (i > 0) {
                    digits = Arrays.copyOfRange(digits, i, digits.length);
                }
                return encode(negative, digits, exponent);
            }
            if (i == 0) {
                int extra = terminatingDigits(a, b, p - 1);
                if (extra == 0) {
                    // a repeating tail cannot be exactly halfway
                    if (compare(sum(a, a, false), b) > 0) {
                        digits = sum(digits, new byte[] {1}, false);
                    }
                    return encode(negative, digits, exponent);
                }
                digits = shift(digits, extra);
                i = extra;
            }
            a = shift(a, 1);
            --exponent;
        }
    }

    /**
     * Given a nonzero remainder, return an upper bound on the additional digits needed for
     * an exact quotient, or zero if the quotient repeats.
     */
    private static int terminatingDigits(byte[] rem, byte[] divisor, int places) {
        // remove powers of ten first; only one of 2 or 5 can remain
        int tens = 0;
        while (divisor[tens] == 0) {
            ++tens;
        }
        assert tens <= places;
        int factor = (divisor[tens] & 1) == 0 ? 2 : 5;
        if (divisor[tens] % factor != 0) {
            return 0;
        }

        byte[] reduced = Arrays.copyOfRange(divisor, tens, divisor.length);
        int length = reduced.length;
        int extra = tens - places;
        do {
            length = divideExact(reduced, length, factor);
            ++extra;
        } while (reduced[0] % factor == 0);

        // if we've already produced enough digits to cancel all twos and fives, a
        // nonzero remainder proves repetition; otherwise the remaining factor must divide it
        if (extra <= 0) {
            return 0;
        }
        if (length == 1 && reduced[0] == 1) {
            return extra;
        }
        return zero(remainder(rem, Arrays.copyOf(reduced, length))) ? extra : 0;
    }

    private static int divideExact(byte[] digits, int length, int divisor) {
        int carry = 0;
        for (int i = length - 1; i >= 0; --i) {
            int d = digits[i] + carry;
            digits[i] = (byte) (d / divisor);
            carry = d % divisor * 10;
        }
        assert carry == 0;
        return digits[length - 1] == 0 ? length - 1 : length;
    }

    @Override
    public DecimalN mod(Decimal that) {
        DecimalN other = of(that);
        if (!isFinite() || !other.isFinite() || other.isZero()) {
            return nan();
        }
        int q = Math.min(getExponent(), other.getExponent());
        byte[] a = shift(coefficient(), getExponent() - q);
        byte[] b = shift(other.coefficient(), other.getExponent() - q);
        a = remainder(a, b);
        if (isSigned() != other.isSigned() && !zero(a)) {
            a = sum(b, a, true);
        }
        return encode(other.isSigned(), a, q);
    }

    private static byte[] remainder(byte[] a, byte[] b) {
        for (int i = a.length - b.length; i >= 0; --i) {
            byte[] divisor = shift(b, i);
            while (compare(a, divisor) >= 0) {
                a = sum(a, divisor, true);
            }
        }
        return a;
    }

    @Override
    public DecimalN neg() {
        long[] bits = words.clone();
        bits[0] ^= Long.MIN_VALUE;
        return new DecimalN(width, bits);
    }

    @Override
    public DecimalN abs() {
        return isSigned() ? neg() : this;
    }

    @Override
    public DecimalN infinity(boolean negative) {
        return of(negative ? Decimal32.NEG_INFINITY : Decimal32.POS_INFINITY);
    }

    @Override
    public DecimalN nan() {
        return of(Decimal32.NaN);
    }

    @Override
    public DecimalN zero(boolean negative) {
        return of(negative ? Decimal32.NEG_ZERO : Decimal32.POS_ZERO);
    }

    @Override
    public DecimalN scaleByPow(int n) {
        return isFinite() ? encode(isSigned(), coefficient(), Math.addExact(getExponent(), n))
                          : this;
    }

    @Override
    public DecimalN round(RoundingMode mode) {
        if (!isFinite() || getExponent() >= 0) {
            return this;
        }
        byte[] a = coefficient();
        int drop = Math.negateExact(getExponent());
        int guard = drop > a.length ? 0 : a[drop - 1];
        boolean sticky = false;
        for (int i = 0; i < Math.min(drop - 1, a.length); ++i) {
            sticky |= a[i] != 0;
        }
        byte[] digits = drop >= a.length ? new byte[1] : Arrays.copyOfRange(a, drop, a.length);
        // The guard digit and one sticky bit preserve the comparison with half a unit.
        boolean up = roundUp(mode, isSigned(), digits[0], 2 * guard + (sticky ? 1 : 0), 20);
        return encode(isSigned(), up ? sum(digits, new byte[] {1}, false) : digits, 0);
    }

    @Override
    public DecimalN floor() {
        return round(RoundingMode.FLOOR);
    }

    @Override
    public DecimalN ceil() {
        return round(RoundingMode.CEILING);
    }

    // ----- conversions ---------------------------------------------------------------------------

    /**
     * Round once at the target precision, keeping guard digits and a sticky bit.
     */
    public Decimal toFixed(int bits) {
        if (width == bits) {
            return switch (bits) {
                case 32  -> new Decimal32((int) (words[0] >>> 32));
                case 64  -> new Decimal64(words[0]);
                case 128 -> new Decimal128(words[0], words[1]);
                default  -> throw new IllegalArgumentException("Not a fixed decimal width");
            };
        }
        if (!isFinite()) {
            long header = words[0] & 0xFC00_0000_0000_0000L;
            return switch (bits) {
                case 32  -> new Decimal32((int) (header >>> 32));
                case 64  -> new Decimal64(header);
                case 128 -> new Decimal128(header, 0);
                default  -> throw new IllegalArgumentException("Not a fixed decimal width");
            };
        }
        byte[] digits = coefficient();
        int drop = Math.max(0, digits.length - (bits == 128 ? 36 : 18));
        boolean sticky = false;
        for (int i = 0; i < drop; ++i) {
            sticky |= digits[i] != 0;
        }
        long upper = 0;
        long lower = 0;
        for (int i = digits.length - 1; i >= drop; --i) {
            if (i - drop >= 18) {
                upper = upper * 10 + digits[i];
            } else {
                lower = lower * 10 + digits[i];
            }
        }
        int q = Math.addExact(getExponent(), drop);
        return switch (bits) {
            case 32  -> new Decimal32(Decimal32.finish(isSigned(), lower, q, sticky));
            case 64  -> new Decimal64(Decimal64.finish(isSigned(), lower, q, sticky));
            case 128 -> {
                Decimal128.Result out = new Decimal128.Result();
                yield out.value(Decimal128.reduce(out, isSigned(), upper, lower, q, sticky));
            }
            default -> throw new IllegalArgumentException("Not a fixed decimal width");
        };
    }

    public BigInteger getSignificand() {
        byte[] digits = coefficient();
        BigInteger result = BigInteger.ZERO;
        for (int i = digits.length; i > 0;) {
            int group = 0;
            int factor = 1;
            do {
                group = group * 10 + digits[--i];
                factor *= 10;
            } while (i % 9 != 0);
            result = result.multiply(BigInteger.valueOf(factor)).add(BigInteger.valueOf(group));
        }
        return result;
    }

    @Override
    public BigInteger toBigInteger() {
        return isFinite()
                ? toBigInteger(getSignificand(), getExponent())
                : null;
    }

    @Override
    public BigDecimal toBigDecimal() {
        if (!isFinite()) {
            return null;
        }
        BigInteger n = getSignificand();
        return new BigDecimal(isSigned() ? n.negate() : n, -getExponent());
    }

    @Override
    public DecimalN fromBigDecimal(BigDecimal value) {
        return fromInteger(value.unscaledValue(), -value.scale());
    }

    public static DecimalN fromInteger(BigInteger value, int q) {
        byte[] bytes = value.abs().toByteArray();
        long[] words = new long[(bytes.length + 7) / 8];
        for (int i = 0; i < bytes.length; ++i) {
            words[i >>> 3] |= (bytes[bytes.length - 1 - i] & 255L) << (8 * i);
        }
        return fromMagnitude(value.signum() < 0, words, q);
    }

    boolean sameEncodingValue(DecimalN that) {
        return isSigned() == that.isSigned() && getExponent() == that.getExponent()
                && Arrays.equals(coefficient(), that.coefficient());
    }

    @Override
    public int compareForObjectOrder(Decimal that) {
        if (!isFinite() || !that.isFinite()) {
            return Integer.compare(rank(this), rank(that));
        }
        DecimalN other = of(that);
        int sign = getSignum();
        if (sign == 0 || sign != other.getSignum()) {
            return Integer.compare(sign, other.getSignum());
        }
        byte[] a = coefficient();
        byte[] b = other.coefficient();
        int cmp = Long.compare((long) a.length + getExponent(),
                               (long) b.length + other.getExponent());
        if (cmp == 0) {
            cmp = compare(shift(a, Math.max(0, b.length - a.length)),
                          shift(b, Math.max(0, a.length - b.length)));
        }
        return sign * cmp;
    }

    private static int rank(Decimal n) {
        return n.isNaN() ? -2 : n.isFinite() ? 0 : n.isSigned() ? -1 : 1;
    }

    @Override
    public int numericHashCode() {
        if (!isFinite() || isZero()) {
            return rank(this);
        }
        byte[] digits = coefficient();
        int q = getExponent();
        int i = 0;
        while (digits[i] == 0) {
            ++i;
        }
        int hash = isSigned() ? -1 : 1;
        for (int j = digits.length - 1; j >= i; --j) {
            hash = 31 * hash + digits[j];
        }
        return 31 * hash + q + i;
    }

    @Override
    public String toString() {
        if (isNaN()) {
            return isSigned() ? "-NaN" : "NaN";
        }
        if (isInfinite()) {
            return isSigned() ? "-Infinity" : "Infinity";
        }
        byte[] digits = coefficient();
        if (isSigned() && zero(digits)) {
            return "-0";
        }
        StringBuilder text = new StringBuilder(digits.length + 16);
        if (isSigned()) {
            text.append('-');
        }
        int q = getExponent();
        long top = (long) q + digits.length - 1;
        boolean scientific = q > 0 || top < -6;
        int point = scientific ? digits.length - 1 : -q;
        for (int i = Math.max(point, digits.length - 1); i >= 0; --i) {
            text.append((char) ('0' + (i < digits.length ? digits[i] : 0)));
            if (i == point && i > 0) {
                text.append('.');
            }
        }
        if (scientific) {
            text.append(top >= 0 ? "E+" : "E").append(top);
        }
        return text.toString();
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(words) ^ width;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DecimalN n && width == n.width && Arrays.equals(words, n.words);
    }

    @Override
    public DecimalN pow(int n) {
        DecimalN result = of(Decimal32.POS_ONE);
        DecimalN factor = this;
        for (long k = Math.abs((long) n); k > 0; k >>>= 1) {
            if ((k & 1) != 0) {
                result = result.multiply(factor);
            }
            if (k > 1) {
                factor = factor.multiply(factor);
            }
        }
        return n < 0 ? of(Decimal32.POS_ONE).divide(result) : result;
    }

    @Override
    public DecimalN pow(Decimal that) {
        DecimalN exponent = of(that);
        if (exponent.isFinite() && exponent.getExponent() == 0) {
            byte[] digits = exponent.coefficient();
            if (digits.length <= 9) {
                int n = 0;
                for (int i = digits.length - 1; i >= 0; --i) {
                    n = 10 * n + digits[i];
                }
                return pow(exponent.isSigned() ? -n : n);
            }
        }
        return of(toFixed(128).pow(exponent.toFixed(128)));
    }

    @Override
    public DecimalN atan2(Decimal that) {
        return of(toFixed(128).atan2(of(that).toFixed(128)));
    }

    // ----- elementary functions ------------------------------------------------------------------

    // use the existing fixed-width kernels up to decimal128 precision

    @Override
    public DecimalN exp() {
        return of(toFixed(Math.min(128, width)).exp());
    }

    @Override
    public DecimalN log() {
        return of(toFixed(Math.min(128, width)).log());
    }

    @Override
    public DecimalN log2() {
        return of(toFixed(Math.min(128, width)).log2());
    }

    @Override
    public DecimalN log10() {
        return of(toFixed(Math.min(128, width)).log10());
    }

    @Override
    public DecimalN sqrt() {
        return of(toFixed(Math.min(128, width)).sqrt());
    }

    @Override
    public DecimalN cbrt() {
        return of(toFixed(Math.min(128, width)).cbrt());
    }

    @Override
    public DecimalN sin() {
        return of(toFixed(Math.min(128, width)).sin());
    }

    @Override
    public DecimalN cos() {
        return of(toFixed(Math.min(128, width)).cos());
    }

    @Override
    public DecimalN tan() {
        return of(toFixed(Math.min(128, width)).tan());
    }

    @Override
    public DecimalN asin() {
        return of(toFixed(Math.min(128, width)).asin());
    }

    @Override
    public DecimalN acos() {
        return of(toFixed(Math.min(128, width)).acos());
    }

    @Override
    public DecimalN atan() {
        return of(toFixed(Math.min(128, width)).atan());
    }

    @Override
    public DecimalN sinh() {
        return of(toFixed(Math.min(128, width)).sinh());
    }

    @Override
    public DecimalN cosh() {
        return of(toFixed(Math.min(128, width)).cosh());
    }

    @Override
    public DecimalN tanh() {
        return of(toFixed(Math.min(128, width)).tanh());
    }

    @Override
    public DecimalN asinh() {
        return of(toFixed(Math.min(128, width)).asinh());
    }

    @Override
    public DecimalN acosh() {
        return of(toFixed(Math.min(128, width)).acosh());
    }

    @Override
    public DecimalN atanh() {
        return of(toFixed(Math.min(128, width)).atanh());
    }

    @Override
    public DecimalN deg2rad() {
        return of(toFixed(Math.min(128, width)).deg2rad());
    }

    @Override
    public DecimalN rad2deg() {
        return of(toFixed(Math.min(128, width)).rad2deg());
    }

    @Override
    public DecimalN nextUp() {
        return width <= 128 ? of(toFixed(width).nextUp()) : adjacent(true);
    }

    @Override
    public DecimalN nextDown() {
        return width <= 128 ? of(toFixed(width).nextDown()) : adjacent(false);
    }

    /**
     * Step by one unit in the last place of this format. Keep the biased exponent in its
     * interchange bits; for wide formats even the exponent alone can exceed a Java long.
     */
    private DecimalN adjacent(boolean up) {
        boolean negative = isSigned();
        boolean increase = up != negative;
        if (isNaN() || isInfinite() && increase) {
            return this;
        }
        DecimalN result = new DecimalN(width, new long[words.length]);
        int p = precision(width);
        int w = width / 16 + 4;
        if (isInfinite()) {
            byte[] largest = new byte[p];
            Arrays.fill(largest, (byte) 9);
            result.putCoefficient(negative, largest, 2);
            int start = result.coefficientBits();
            for (int i = 0; i < w; ++i) {
                result.put(start + i, 1);
            }
            return result;
        }
        byte[] digits = coefficient();
        if (zero(digits)) {
            result.putCoefficient(!up, new byte[] {1}, 0);
            return result;
        }

        // Fill the coefficient without reducing the biased exponent below zero.
        int start = coefficientBits();
        int g = field(width - 6, 5);
        int high = g < 24 ? g >>> 3 : (g >>> 1) & 3;
        int available = high;
        for (int i = w - 1; i >= 0 && available < p; --i) {
            available = 2 * available + field(start + i, 1);
        }
        int pad = Math.min(available, p - digits.length);
        int delta = -pad;
        digits = sum(shift(digits, pad), new byte[] {1}, !increase);
        if (digits.length > p) {
            digits = Arrays.copyOfRange(digits, 1, p + 1);
            ++delta;
        } else if (digits.length < p && available > pad) {
            // The predecessor of a power of ten is one digit closer.
            digits = new byte[p];
            Arrays.fill(digits, (byte) 9);
            --delta;
        }

        for (int i = 0; i < w; ++i) {
            delta += field(start + i, 1);
            result.put(start + i, delta & 1);
            delta >>= 1;
        }
        if (high + delta == 3) {
            result = new DecimalN(width, new long[words.length]);
            result.put(width - 6, (negative ? 32 : 0) | 30);
        } else {
            result.putCoefficient(negative, digits, high + delta);
        }
        return result;
    }
}
