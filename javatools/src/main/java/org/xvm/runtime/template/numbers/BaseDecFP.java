package org.xvm.runtime.template.numbers;

import java.math.BigInteger;
import java.math.RoundingMode;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Constant;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.DecimalAutoConstant;
import org.xvm.asm.constants.DecimalConstant;

import org.xvm.runtime.ClassComposition;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;
import org.xvm.runtime.Container;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xEnum.EnumHandle;
import org.xvm.runtime.template.xException;
import org.xvm.runtime.template.xOrdered;

import org.xvm.runtime.template.collections.xArray;
import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template.text.xString;

import org.xvm.type.Decimal;
import org.xvm.type.Decimal32;
import org.xvm.type.Decimal64;
import org.xvm.type.Decimal128;
import org.xvm.type.DecimalN;
import org.xvm.type.Number;

import org.xvm.util.PackedInteger;

/**
 * Base class for native DecimalFPNumber (Dec*) support.
 */
public abstract class BaseDecFP
        extends BaseFP {
    public BaseDecFP(Container container, ClassStructure structure, int cBits) {
        super(container, structure, cBits);
    }

    @Override
    public void initNative() {
        super.initNative();

        markNativeMethod("toInt64",    null, null);
        markNativeMethod("toFloat32",  null, null);
        markNativeMethod("toFloat64",  null, null);
        markNativeMethod("toFloat128", null, null);
        markNativeMethod("toDec32",    null, null);
        markNativeMethod("toDec64",    null, null);
        markNativeMethod("toDec128",   null, null);
        markNativeMethod("toIntN",     null, null);
        markNativeMethod("toUIntN",    null, null);
        markNativeMethod("toFloatN",   null, null);
        markNativeMethod("toDecN",     null, null);
    }

    @Override
    public int createConstHandle(Frame frame, Constant constant) {
        if (constant instanceof DecimalConstant constDec) {
            return frame.pushStack(makeHandle(constDec.getValue()));
        }

        if (constant instanceof DecimalAutoConstant constDec) {
            // TODO GG: this is not right
            return frame.pushStack(makeHandle(constDec.getValue()));
        }

        return super.createConstHandle(frame, constant);
    }

    @Override
    public int invokeNativeGet(Frame frame, String sPropName, ObjectHandle hTarget, int iReturn) {
        Decimal dec = ((DecimalHandle) hTarget).getValue();

        switch (sPropName) {
        case "bits":
            return frame.assignValue(iReturn,
                xArray.makeBitArrayHandle(dec.toByteArray(), dec.getBitLength(), Mutability.Constant));

        case "infinity":
            return frame.assignValue(iReturn, xBoolean.makeHandle(dec.isInfinite()));

        case "NaN":
            return frame.assignValue(iReturn, xBoolean.makeHandle(dec.isNaN()));
        }

        return super.invokeNativeGet(frame, sPropName, hTarget, iReturn);
    }

    @Override
    public int invokeNative1(Frame frame, MethodStructure method, ObjectHandle hTarget,
                             ObjectHandle hArg, int iReturn) {
        switch (method.getName()) {
        case "toIntN":
        case "toUIntN":
            return convertToIntN(frame, ((DecimalHandle) hTarget).getValue(), hArg,
                    method.getName().equals("toIntN"), iReturn);

        case "add":
            return invokeAdd(frame, hTarget, hArg, iReturn);

        case "sub":
            return invokeSub(frame, hTarget, hArg, iReturn);

        case "mul":
            return invokeMul(frame, hTarget, hArg, iReturn);

        case "div":
            return invokeDiv(frame, hTarget, hArg, iReturn);

        case "mod":
            return invokeMod(frame, hTarget, hArg, iReturn);

        case "pow": {
            Decimal dec1 = ((DecimalHandle) hTarget).getValue();
            Decimal dec2 = ((DecimalHandle) hArg).getValue();

            return frame.assignValue(iReturn, makeHandle(dec1.pow(dec2)));
        }

        case "round": {
            Decimal dec   = ((DecimalHandle) hTarget).getValue();
            int     iMode = hArg == ObjectHandle.DEFAULT
                        ? Rounding.TiesToAway.ordinal()
                        : ((EnumHandle) hArg).getOrdinal();

            return frame.assignValue(iReturn,
                makeHandle(dec.round(Rounding.values()[iMode].getMode())));
        }

        case "scaleByPow": {
            Decimal dec  = ((DecimalHandle) hTarget).getValue();
            long    lPow = ((JavaLong) hArg).getValue();

            // scale by 10^n, the radix raised to the requested power
            return frame.assignValue(iReturn, makeHandle(
                    dec.scaleByPow(Math.clamp(lPow, Integer.MIN_VALUE, Integer.MAX_VALUE))));
        }

        case "atan2": {
            Decimal dec1 = ((DecimalHandle) hTarget).getValue();
            Decimal dec2 = ((DecimalHandle) hArg).getValue();

            return frame.assignValue(iReturn, makeHandle(dec1.atan2(dec2)));
        }
        }

        return super.invokeNative1(frame, method, hTarget, hArg, iReturn);
    }

    @Override
    public int invokeNativeN(Frame frame, MethodStructure method, ObjectHandle hTarget,
                             ObjectHandle[] ahArg, int iReturn) {
        // hTarget could be null for a native function call
        Decimal dec = hTarget == null ? null : ((DecimalHandle) hTarget).getValue();
        switch (method.getName()) {
        case "abs":
            return frame.assignValue(iReturn, makeHandle(dec.abs()));

        case "toFloat32": {
            float value = switch (dec) {
                case Decimal32  d -> Number.convD32toB32(d.toIntBits());
                case Decimal64  d -> Number.convD64toB32(d.toLongBits());
                case Decimal128 d -> Number.convD128toB32(d.getLowBits(), d.getHighBits());
                default           -> DecimalN.of(dec).toFloat();
            };
            return frame.assignValue(iReturn, xFloat32.INSTANCE.makeHandle(value));
        }

        case "toFloat128":
            return frame.assignValue(iReturn, xFloat128.INSTANCE.makeHandle(dec));

        case "toFloat64": {
            double value = switch (dec) {
                case Decimal32  d -> Number.convD32toB64(d.toIntBits());
                case Decimal64  d -> Number.convD64toB64(d.toLongBits());
                case Decimal128 d -> Number.convD128toB64(d.getLowBits(), d.getHighBits());
                default           -> DecimalN.of(dec).toDouble();
            };
            return frame.assignValue(iReturn, xFloat64.INSTANCE.makeHandle(value));
        }

        case "toDec32":
            return frame.assignValue(iReturn, xDec32.INSTANCE.makeHandle(toDec32(dec)));

        case "toDec64":
            return frame.assignValue(iReturn, xDec64.INSTANCE.makeHandle(toDec64(dec)));

        case "toDec128":
            return frame.assignValue(iReturn, xDec128.INSTANCE.makeHandle(toDec128(dec)));

        case "toInt64": {
            if (!dec.isFinite()) {
                return overflow(frame);
            }
            boolean check = ahArg[0] == xBoolean.TRUE;
            RoundingMode direction = mode(ahArg[1]);
            try {
                long n = switch (dec) {
                    case Decimal32 d -> Number.convD32toI64(d.toIntBits(), check, direction);
                    case Decimal64 d -> Number.convD64toI64(d.toLongBits(), check, direction);
                    case Decimal128 d -> Number.convD128toI64(
                            d.getLowBits(), d.getHighBits(), check, direction);
                    default -> {
                        BigInteger value = roundForInteger(dec, direction).toBigInteger();
                        yield check ? value.longValueExact() : value.longValue();
                    }
                };
                return frame.assignValue(iReturn, xInt64.makeHandle(n));
            } catch (ArithmeticException e) {
                return frame.raiseException(xException.outOfBounds(frame, e.getMessage()));
            }
        }

        case "toIntN":
        case "toUIntN":
            return convertToIntN(frame, dec, ObjectHandle.DEFAULT,
                    method.getName().equals("toIntN"), iReturn);

        case "toDecN":
            return frame.assignValue(iReturn, xDecN.INSTANCE.makeHandle(DecimalN.of(dec)));

        case "toFloatN":
            throw new UnsupportedOperationException(); // TODO

        case "neg":
            // same as invokeNeg()
            return frame.assignValue(iReturn, makeHandle(dec.neg()));

        case "floor":
            return frame.assignValue(iReturn, makeHandle(dec.floor()));

        case "ceil":
            return frame.assignValue(iReturn, makeHandle(dec.ceil()));

        case "exp":
            return frame.assignValue(iReturn, makeHandle(dec.exp()));

        case "log":
            return frame.assignValue(iReturn, makeHandle(dec.log()));

        case "log2":
            return frame.assignValue(iReturn, makeHandle(dec.log2()));

        case "log10":
            return frame.assignValue(iReturn, makeHandle(dec.log10()));

        case "sqrt":
            return frame.assignValue(iReturn, makeHandle(dec.sqrt()));

        case "cbrt":
            return frame.assignValue(iReturn, makeHandle(dec.cbrt()));

        case "sin":
            return frame.assignValue(iReturn, makeHandle(dec.sin()));

        case "cos":
            return frame.assignValue(iReturn, makeHandle(dec.cos()));

        case "tan":
            return frame.assignValue(iReturn, makeHandle(dec.tan()));

        case "asin":
            return frame.assignValue(iReturn, makeHandle(dec.asin()));

        case "acos":
            return frame.assignValue(iReturn, makeHandle(dec.acos()));

        case "atan":
            return frame.assignValue(iReturn, makeHandle(dec.atan()));

        case "sinh":
            return frame.assignValue(iReturn, makeHandle(dec.sinh()));

        case "cosh":
            return frame.assignValue(iReturn, makeHandle(dec.cosh()));

        case "tanh":
            return frame.assignValue(iReturn, makeHandle(dec.tanh()));

        case "asinh":
            return frame.assignValue(iReturn, makeHandle(dec.asinh()));

        case "acosh":
            return frame.assignValue(iReturn, makeHandle(dec.acosh()));

        case "atanh":
            return frame.assignValue(iReturn, makeHandle(dec.atanh()));

        case "deg2rad":
            return frame.assignValue(iReturn, makeHandle(dec.deg2rad()));

        case "rad2deg":
            return frame.assignValue(iReturn, makeHandle(dec.rad2deg()));

        case "nextUp":
            return frame.assignValue(iReturn, makeHandle(dec.nextUp()));

        case "nextDown":
            return frame.assignValue(iReturn, makeHandle(dec.nextDown()));
        }

        return super.invokeNativeN(frame, method, hTarget, ahArg, iReturn);
    }

    @Override
    public int invokeNativeNN(Frame frame, MethodStructure method, ObjectHandle hTarget, ObjectHandle[] ahArg, int[] aiReturn) {
        switch (method.getName()) {
        case "split": {
            Decimal dec   = ((DecimalHandle) hTarget).getValue();
            boolean fSign = dec.isSigned();
            int     iExp;
            long    lMantissa;

            switch (f_cBits) {
                case 32:
                    iExp      = ((Decimal32) dec).getExponent();
                    lMantissa = ((Decimal32) dec).getSignificand();
                    break;
                case 64:
                    iExp      = ((Decimal64) dec).getExponent();
                    lMantissa = ((Decimal64) dec).getSignificand();
                    break;
                case 128: {
                    Decimal128 d = (Decimal128) dec;
                    LongLong n = LongLong.fromBigInteger(d.getSignificand());
                    return frame.assignValues(aiReturn, xBoolean.makeHandle(fSign),
                            xInt128.INSTANCE.makeHandle(n), xInt64.makeHandle(d.getExponent()));
                }
                case 0: {
                    DecimalN d = (DecimalN) dec;
                    return frame.assignValues(aiReturn, xBoolean.makeHandle(fSign),
                            xIntN.INSTANCE.makeInt(new PackedInteger(d.getSignificand())),
                            xIntN.INSTANCE.makeInt(PackedInteger.valueOf(d.getExponent())));
                }
                default:
                    throw new IllegalStateException("Invalid decimal width: " + f_cBits);
            }
            return frame.assignValues(aiReturn, xBoolean.makeHandle(fSign),
                                      xInt64.makeHandle(lMantissa), xInt64.makeHandle(iExp));
        }
        }

        return super.invokeNativeNN(frame, method, hTarget, ahArg, aiReturn);
    }

    @Override
    public int invokeAdd(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Decimal dec1 = ((DecimalHandle) hTarget).getValue();
        Decimal dec2 = ((DecimalHandle) hArg).getValue();

        return frame.assignValue(iReturn, makeHandle(dec1.add(dec2)));
    }

    @Override
    public int invokeSub(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Decimal dec1 = ((DecimalHandle) hTarget).getValue();
        Decimal dec2 = ((DecimalHandle) hArg).getValue();

        return frame.assignValue(iReturn, makeHandle(dec1.subtract(dec2)));
    }

    @Override
    public int invokeMul(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Decimal dec1 = ((DecimalHandle) hTarget).getValue();
        Decimal dec2 = ((DecimalHandle) hArg).getValue();

        return frame.assignValue(iReturn, makeHandle(dec1.multiply(dec2)));
    }

    @Override
    public int invokeDiv(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Decimal dec1 = ((DecimalHandle) hTarget).getValue();
        Decimal dec2 = ((DecimalHandle) hArg).getValue();

        return frame.assignValue(iReturn, makeHandle(dec1.divide(dec2)));
    }

    @Override
    public int invokeMod(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Decimal dec1 = ((DecimalHandle) hTarget).getValue();
        Decimal dec2 = ((DecimalHandle) hArg).getValue();

        return frame.assignValue(iReturn, makeHandle(dec1.mod(dec2)));
    }

    @Override
    public int invokeNeg(Frame frame, ObjectHandle hTarget, int iReturn) {
        Decimal dec = ((DecimalHandle) hTarget).getValue();

        return frame.assignValue(iReturn, makeHandle(dec.neg()));
    }

    // ----- comparison support --------------------------------------------------------------------

    @Override
    public int callCompare(Frame frame, TypeComposition clazz,
                           ObjectHandle hValue1, ObjectHandle hValue2, int iReturn) {
        DecimalHandle h1 = (DecimalHandle) hValue1;
        DecimalHandle h2 = (DecimalHandle) hValue2;

        return frame.assignValue(iReturn,
            xOrdered.makeHandle(h1.getValue().compareForObjectOrder(h2.getValue())));
    }

    @Override
    public boolean compareIdentity(ObjectHandle hValue1, ObjectHandle hValue2) {
        DecimalHandle h1 = (DecimalHandle) hValue1;
        DecimalHandle h2 = (DecimalHandle) hValue2;

        return h1.getValue().compareForObjectOrder(h2.getValue()) == 0;
    }

    @Override
    protected int buildHashCode(Frame frame, TypeComposition clazz, ObjectHandle hTarget, int iReturn) {
        return frame.assignValue(iReturn, xInt64.makeHandle(hTarget.hashCode()));
    }

    @Override
    protected int callEstimateLength(Frame frame, ObjectHandle hTarget, int iReturn) {
        Decimal dec = ((DecimalHandle) hTarget).getValue();

        return frame.assignValue(iReturn, xInt64.makeHandle(dec.toString().length()));
    }

    @Override
    protected int callAppendTo(Frame frame, ObjectHandle hTarget, ObjectHandle hAppender, int iReturn) {
        Decimal dec = ((DecimalHandle) hTarget).getValue();

        return xString.callAppendTo(frame, xString.makeHandle(dec.toString()), hAppender, iReturn);
    }

    @Override
    protected int buildStringValue(Frame frame, ObjectHandle hTarget, int iReturn) {
        Decimal dec = ((DecimalHandle) hTarget).getValue();

        return frame.assignValue(iReturn, xString.makeHandle(dec.toString()));
    }

    // ----- helpers -------------------------------------------------------------------------------

    /**
     * Convert a long value into a handle for the type represented by this template.
     *
     * @return one of the {@link Op#R_NEXT} or {@link Op#R_EXCEPTION} values
     */
    public int convertLong(Frame frame, long lValue, int iReturn) {
        return convertInteger(frame, lValue, iReturn, true);
    }

    /**
     * Convert a signed or unsigned integer, preserving all digits until decimal rounding.
     */
    protected int convertInteger(Frame frame, long lValue, int iReturn, boolean fSigned) {
        Decimal value = switch (f_cBits) {
            case 32 -> new Decimal32(fSigned ? Number.convI64toD32(lValue)
                                             : Number.convU64toD32(lValue));
            case 64 -> new Decimal64(fSigned ? Number.convI64toD64(lValue)
                                             : Number.convU64toD64(lValue));
            case 128 -> {
                Decimal128.Result out = new Decimal128.Result();
                yield out.value(fSigned ? Number.convI64toD128(lValue, out)
                                        : Number.convU64toD128(lValue, out));
            }
            default -> {
                boolean negative = fSigned && lValue < 0;
                yield DecimalN.fromMagnitude(negative, new long[] {negative ? -lValue : lValue}, 0);
            }
        };
        return frame.assignValue(iReturn, makeHandle(value));
    }

    private int convertToIntN(Frame frame, Decimal dec, ObjectHandle hRound, boolean signed,
                              int iReturn) {
        if (!dec.isFinite()) {
            return overflow(frame);
        }
        xUnconstrainedInteger type = signed ? xIntN.INSTANCE : xUIntN.INSTANCE;
        RoundingMode direction = mode(hRound);
        try {
            long[] words;
            switch (dec) {
            case Decimal32 d:
                words = Number.decimalWords(d.toIntBits(), signed, direction);
                break;
            case Decimal64 d:
                words = Number.decimalWords(d.toLongBits(), signed, direction);
                break;
            case Decimal128 d:
                words = Number.decimalWords(d.getLowBits(), d.getHighBits(), signed, direction);
                break;
            default:
                PackedInteger n = roundForInteger(dec, direction).toPackedInteger();
                return !signed && n.isNegative() ? overflow(frame)
                        : frame.assignValue(iReturn, type.makeInt(n));
            }
            return frame.assignValue(iReturn, type.makeInt(words));
        } catch (ArithmeticException e) {
            return overflow(frame);
        }
    }

    private static Decimal roundForInteger(Decimal dec, RoundingMode direction) {
        return direction == null || direction == RoundingMode.DOWN ? dec : dec.round(direction);
    }

    protected Decimal32 toDec32(Decimal dec) {
        return switch (dec) {
            case Decimal32 d -> d;
            case Decimal64 d -> new Decimal32(Number.convD64toD32(d.toLongBits()));
            case Decimal128 d -> new Decimal32(Number.convD128toD32(d.getLowBits(), d.getHighBits()));
            default -> (Decimal32) DecimalN.of(dec).toFixed(32);
        };
    }

    protected Decimal64 toDec64(Decimal dec) {
        return switch (dec) {
            case Decimal32 d -> new Decimal64(Number.convD32toD64(d.toIntBits()));
            case Decimal64 d -> d;
            case Decimal128 d -> new Decimal64(Number.convD128toD64(d.getLowBits(), d.getHighBits()));
            default -> (Decimal64) DecimalN.of(dec).toFixed(64);
        };
    }

    protected Decimal128 toDec128(Decimal dec) {
        if (dec instanceof Decimal128 d) {
            return d;
        }
        Decimal128.Result out = new Decimal128.Result();
        return switch (dec) {
            case Decimal32 d -> out.value(Number.convD32toD128(d.toIntBits(), out));
            case Decimal64 d -> out.value(Number.convD64toD128(d.toLongBits(), out));
            default -> (Decimal128) DecimalN.of(dec).toFixed(128);
        };
    }

    // ----- handle --------------------------------------------------------------------------------

    @Override
    public DecimalHandle makeHandle(double d) {
        return makeHandle(switch (f_cBits) {
            case 32 -> new Decimal32(Number.convB64toD32(d));
            case 64 -> new Decimal64(Number.convB64toD64(d));
            case 128 -> {
                Decimal128.Result out = new Decimal128.Result();
                yield out.value(Number.convB64toD128(d, out));
            }
            default -> DecimalN.fromDouble(d);
        });
    }

    /**
     * @return an ObjectHandle based on the specified Decimal value
     */
    public DecimalHandle makeHandle(Decimal decValue) {
        if (decValue instanceof DecimalN n && f_cBits != 0) {
            decValue = n.toFixed(f_cBits);
        }
        return new DecimalHandle(getCanonicalClass(), decValue);
    }

    public static class DecimalHandle
            extends ObjectHandle {
        protected DecimalHandle(ClassComposition clz, Decimal decValue) {
            super(clz);

            f_decValue = decValue;
        }

        public Decimal getValue() {
            return f_decValue;
        }

        @Override
        public int hashCode() {
            return f_decValue.numericHashCode();
        }

        @Override
        public int compareTo(ObjectHandle that) {
            return f_decValue.compareForObjectOrder(((DecimalHandle) that).f_decValue);
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof DecimalHandle that &&
                    f_decValue.compareForObjectOrder(that.f_decValue) == 0;
        }

        @Override
        public String toString() {
            return super.toString() + f_decValue;
        }

        private final Decimal f_decValue;
    }
}
