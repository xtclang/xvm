/**
 * An FPLiteral is a constant type that is able to convert any text string containing a
 * legal representation of an FPNumber into any of the built-in FPNumber implementations.
 */
const FPLiteral(String text)
        implements Orderable
        implements FPConvertible
        implements Destringable
        default(0.0) {
    /**
     * The literal text.
     */
    private String text;

    // ----- parsing -------------------------------------------------------------------------------

    /**
     * @return True iff the text represents a valid FPLiteral
     * @return the parsed FPLiteral, or zero on failure
     * @return the reason for failure, or None on success
     * @return the zero-based error offset, or the length of the text on success
     */
    static (Boolean success, FPLiteral value, Number.ParseFailure failure, Int offset)
            parse(String text) {
        try {
            return True, new FPLiteral(text), None, text.size;
        } catch (IllegalArgument e) {
        } catch (OutOfBounds e) {
        }
        return diagnose(text);
    }

    /**
     * Locate the error only when the native literal constructor rejects the text.
     */
    private static (Boolean, FPLiteral, Number.ParseFailure, Int) diagnose(String text) {
        Int end = text.size;
        Int i   = end > 0 && (text[0] == '-' || text[0] == '+') ? 1 : 0;
        Int base = 10;
        if (i + 2 <= end && text[i] == '0') {
            base = switch (text[i+1]) {
                case 'b', 'B': 2;
                case 'o'     : 8;
                case 'x', 'X': 16;
                default      : 10;
            };
            if (base != 10) {
                i += 2;
            }
        }

        Boolean point = False;
        Boolean digit = False;
        while (i < end) {
            Char ch = text[i];
            if (ch == '.' && !point) {
                point = True;
                digit = False;
            } else if (UInt8 d := ch.asciiHexit(), d < base) {
                digit = True;
            } else if (ch != '_' || !digit) {
                break;
            }
            ++i;
        }
        if (!digit || i == end) {
            return False, 0e0, InvalidFormat, i;
        }

        Char marker = text[i];
        if (marker != 'e' && marker != 'E' && marker != 'p' && marker != 'P') {
            return False, 0e0, InvalidDigit, i;
        }
        ++i;
        if (i < end && (text[i] == '+' || text[i] == '-')) {
            ++i;
        }
        Int start    = i;
        Int exp      = 0;
        Int overflow = -1;
        for (; i < end; ++i) {
            Char ch = text[i];
            if (ch == '_' && i > start) {
                continue;
            }
            if (ch < '0' || ch > '9') {
                return False, 0e0, InvalidDigit, i;
            }
            if (overflow < 0) {
                exp = exp * 10 + (ch - '0');
                if (exp > 65536) {
                    overflow = i;
                }
            }
        }
        if (overflow >= 0) {
            return False, 0e0, OutOfRange, overflow;
        }
        return False, 0e0, InvalidFormat, end;
    }

    @Auto
    @Override
    Dec32 toDec32() {
        return toDecN().toDec32();
    }

    @Auto
    @Override
    Dec64 toDec64() {
        return toDecN().toDec64();
    }

    @Auto
    @Override
    Dec128 toDec128() {
        return toDecN().toDec128();
    }

    @Auto
    @Override
    DecN toDecN() {
        TODO
    }

    @Auto
    @Override
    Float8e4 toFloat8e4() {
        return toFloatN().toFloat8e4();
    }

    @Auto
    @Override
    Float8e5 toFloat8e5() {
        return toFloatN().toFloat8e5();
    }

    @Auto
    @Override
    BFloat16 toBFloat16() {
        return toFloatN().toBFloat16();
    }

    @Auto
    @Override
    Float16 toFloat16() {
        return toFloatN().toFloat16();
    }

    @Auto
    @Override
    Float32 toFloat32() {
        return toFloatN().toFloat32();
    }

    @Auto
    @Override
    Float64 toFloat64() {
        return toFloatN().toFloat64();
    }

    @Auto
    @Override
    Float128 toFloat128() {
        return toFloatN().toFloat128();
    }

    @Auto
    @Override
    FloatN toFloatN() {
        TODO
    }

    @Override
    FPLiteral toFPLiteral() {
        return this;
    }

    @Override
    String toString() {
        return text;
    }

    // ----- Stringable implementation -------------------------------------------------------------

    @Override
    Int estimateStringLength() {
        return text.size;
    }

    @Override
    Appender<Char> appendTo(Appender<Char> buf) {
        return text.appendTo(buf);
    }
}
