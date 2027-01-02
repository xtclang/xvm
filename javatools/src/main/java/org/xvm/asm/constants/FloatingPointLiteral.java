package org.xvm.asm.constants;

import org.xvm.asm.Constant.Format;

import org.xvm.type.Decimal;
import org.xvm.type.Decimal128;
import org.xvm.type.Decimal32;
import org.xvm.type.Decimal64;
import org.xvm.type.DecimalN;

import org.xvm.util.PackedInteger;

import static org.xvm.util.PackedInteger.ONE;
import static org.xvm.util.PackedInteger.ZERO;

/**
 * Exact magnitude of a finite literal: significand times 10^decimal times 2^binary. Keep the sign
 * separately so that a literal zero can be negative. Round only when the target format is known.
 */
record FloatingPointLiteral(boolean negative, PackedInteger significand, int decimal, int binary) {
    static FloatingPointLiteral integer(PackedInteger n) {
        return new FloatingPointLiteral(n.isNegative(), n.isNegative() ? n.negate() : n, 0, 0);
    }

    /**
     * Parse a radix-prefixed literal or a literal whose original token is no longer available.
     */
    static FloatingPointLiteral parse(String text) {
        String s = text.replace("_", "");
        boolean negative = s.startsWith("-");
        int start = negative || s.startsWith("+") ? 1 : 0;
        int radix = 10;
        if (s.length() > start + 2 && s.charAt(start) == '0') {
            radix = switch (s.charAt(start + 1)) {
                case 'x', 'X' -> 16;
                case 'o', 'O' -> 8;
                case 'b', 'B' -> 2;
                default       -> 10;
            };
            if (radix != 10) {
                start += 2;
            }
        }

        PackedInteger n = ZERO;
        int point = -1;
        int i = start;
        for (; i < s.length(); ++i) {
            char ch = s.charAt(i);
            if (ch == '.' && point < 0) {
                point = i;
                continue;
            }
            int digit = Character.digit(ch, radix);
            if (digit < 0) {
                break;
            }
            n = n.mul(PackedInteger.valueOf(radix)).add(PackedInteger.valueOf(digit));
        }
        if (i == start) {
            throw new NumberFormatException(text);
        }

        int fraction = point < 0 ? 0 : i - point - 1;
        int decimal  = radix == 10 ? -fraction : 0;
        int binary   = radix == 10 ? 0 : -fraction * Integer.numberOfTrailingZeros(radix);
        if (i < s.length()) {
            int exp = DecimalN.parseExponent(s, i + 1);
            switch (s.charAt(i)) {
                case 'p', 'P' -> binary += exp;
                case 'e', 'E' -> decimal += exp;
                default       -> throw new NumberFormatException(text);
            }
        }
        return new FloatingPointLiteral(negative, n, decimal, binary);
    }

    private static PackedInteger power(int radix, int exp) {
        PackedInteger base = PackedInteger.valueOf(radix);
        PackedInteger n = ONE;
        while (exp > 0) {
            if ((exp & 1) != 0) {
                n = n.mul(base);
            }
            exp >>>= 1;
            if (exp > 0) {
                base = base.mul(base);
            }
        }
        return n;
    }

    private static PackedInteger round(PackedInteger n, PackedInteger d) {
        PackedInteger[] qr = n.divrem(d);
        int cmp = qr[1].shl(1).cmp(d);
        return cmp > 0 || cmp == 0 && qr[0].and(ONE).equals(ONE) ? qr[0].next() : qr[0];
    }

    PackedInteger binaryBits(int exponentBits, int fractionBits) {
        PackedInteger n = significand;
        PackedInteger d = ONE;
        if (decimal > 0) {
            n = n.mul(power(5, decimal));
        } else if (decimal < 0) {
            d = power(5, -decimal);
        }
        PackedInteger bits = magnitude(n, d, decimal + binary, exponentBits, fractionBits);
        return negative ? bits.or(ONE.shl(exponentBits + fractionBits)) : bits;
    }

    /**
     * Encode (n / d) * 2^scale, rounding to nearest with ties to even. Clamp the exponent before
     * dividing to round subnormals directly, including the transition to the least normal.
     */
    static PackedInteger magnitude(PackedInteger n, PackedInteger d, int scale,
                                   int exponentBits, int fractionBits) {
        if (n.equals(ZERO)) {
            return ZERO;
        }

        int bias = (1 << (exponentBits - 1)) - 1;
        int exp  = n.getBigInteger().bitLength() - d.getBigInteger().bitLength();
        if (n.shl(Math.max(0, -exp)).cmp(d.shl(Math.max(0, exp))) < 0) {
            --exp;
        }
        exp = Math.max(1 - bias, exp + scale);
        int shift = fractionBits + scale - exp;
        PackedInteger fraction = round(n.shl(Math.max(shift, 0)), d.shl(Math.max(-shift, 0)));
        PackedInteger bits = PackedInteger.valueOf(exp + bias - 1).shl(fractionBits).add(fraction);

        // E4M3 has no infinity and saturates at its largest finite value
        PackedInteger limit = exponentBits == 4 ? PackedInteger.valueOf(0x7E)
                : PackedInteger.valueOf(2 * bias + 1).shl(fractionBits);
        return bits.cmp(limit) > 0 ? limit : bits;
    }

    Decimal toDecimal(Format format) {
        return switch (format) {
            case Dec32  -> new Decimal32((int) decimalBits(7, 6, 101).getLong());
            case Dec64  -> new Decimal64(decimalBits(16, 8, 398).getLong());
            case Dec128 -> {
                PackedInteger bits = decimalBits(34, 12, 6176);
                yield new Decimal128(bits.shr(64).getLong(),
                        bits.and(PackedInteger.UINT64_MAX).getLong());
            }
            default -> throw new IllegalArgumentException(format.name());
        };
    }

    private PackedInteger decimalBits(int precision, int exponentBits, int bias) {
        PackedInteger n = significand;
        int q = decimal;
        if (binary > 0) {
            n = n.shl(binary);
        } else if (binary < 0 && !n.equals(ZERO)) {
            // cancel powers of two before converting the remaining denominator to base ten
            int cancel = Math.min(-binary, n.getBigInteger().getLowestSetBit());
            int places = -binary - cancel;
            n = n.shr(cancel).mul(power(5, places));
            q -= places;
        }

        int max = (3 << exponentBits) - 1 - bias;
        PackedInteger limit = power(10, precision);
        if (!n.equals(ZERO)) {
            // estimate the number of decimal digits and correct the estimate exactly
            int digits = (int) ((n.getBigInteger().bitLength() - 1) * Math.log10(2)) + 1;
            if (n.cmp(power(10, digits)) >= 0) {
                ++digits;
            }
            int drop = Math.max(digits - precision, -bias - q);
            if (drop > 0) {
                n = round(n, power(10, drop));
                q += drop;
                if (n.equals(limit)) {
                    n = n.div(PackedInteger.valueOf(10));
                    ++q;
                }
            }
            if (q > max) {
                if (q - max >= precision || (n = n.mul(power(10, q - max))).cmp(limit) >= 0) {
                    throw new ArithmeticException("Decimal exponent out of range");
                }
                q = max;
            }
        }

        int exp = bias + (n.equals(ZERO) ? 0 : q);
        int shift = 0;
        PackedInteger bits = ZERO;
        for (int i = 1; i < precision; i += 3) {
            PackedInteger[] qr = n.divrem(PackedInteger.valueOf(1000));
            int declet = Decimal.intToDeclet(qr[1].getInt());
            bits = bits.or(PackedInteger.valueOf(declet).shl(shift));
            shift += 10;
            n = qr[0];
        }

        int leading = n.getInt();
        int top = exp >>> exponentBits;
        int combo = leading < 8 ? top << 3 | leading : 0b11000 | top << 1 | (leading & 1);
        int header = ((negative ? 32 : 0) | combo) << exponentBits
                | (exp & ((1 << exponentBits) - 1));
        return bits.or(PackedInteger.valueOf(header).shl(shift));
    }
}
