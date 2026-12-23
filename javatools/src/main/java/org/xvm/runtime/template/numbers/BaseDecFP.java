package org.xvm.runtime.template.numbers;

import java.math.BigDecimal;
import java.math.BigInteger;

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

        markNativeMethod("toInt64",   null, null);
        markNativeMethod("toFloat32", null, null);
        markNativeMethod("toFloat64", null, null);
        markNativeMethod("toDec32",   null, null);
        markNativeMethod("toDec64",   null, null);
        markNativeMethod("toDec128",  null, null);
        markNativeMethod("toIntN",    null, null);
        markNativeMethod("toUIntN",   null, null);
        markNativeMethod("toFloatN",  null, null);
        markNativeMethod("toDecN",    null, null);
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
                xArray.makeBitArrayHandle(dec.toByteArray(), f_cBits, Mutability.Constant));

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
            return convertToIntN(frame, ((DecimalHandle) hTarget).getValue(), hArg, iReturn);

        case "toUIntN":
            return convertToUIntN(frame, ((DecimalHandle) hTarget).getValue(), hArg, iReturn);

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
                        ? 0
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

        case "toFloat64":
            return dec.isFinite()
                ? frame.assignValue(iReturn, xFloat64.INSTANCE.makeHandle(dec.toBigDecimal().doubleValue()))
                : overflow(frame);

        case "toDec32":
            return frame.assignValue(iReturn, xDec32.INSTANCE.makeHandle(toDec32(dec)));

        case "toDec64":
            return frame.assignValue(iReturn, xDec64.INSTANCE.makeHandle(toDec64(dec)));

        case "toDec128":
            return frame.assignValue(iReturn, xDec128.INSTANCE.makeHandle(toDec128(dec)));

        case "toInt64": {
            boolean      fCheckBounds = ahArg[0] == xBoolean.TRUE;
            ObjectHandle hRound       = ahArg[1];

            if (dec.isFinite()) {
                BigInteger n = roundedInteger(dec, hRound);
                if (!fCheckBounds ||
                        n.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) >= 0 &&
                        n.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) <= 0) {
                    return frame.assignValue(iReturn, xInt64.makeHandle(n.longValue()));
                }
            }

            return frame.raiseException(xException.outOfBounds(frame,
                    "Decimal value out of Int range: " + dec));
        }

        case "toIntN":
        case "toUIntN":
            return method.getName().equals("toIntN")
                    ? convertToIntN(frame, dec, ObjectHandle.DEFAULT, iReturn)
                    : convertToUIntN(frame, dec, ObjectHandle.DEFAULT, iReturn);

        case "toFloatN":
        case "toDecN":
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
                case 128:
                    iExp      = ((Decimal128) dec).getExponent();
                    lMantissa = ((Decimal128) dec).getSignificand().longValue();
                    break;
                default:
                    // TODO other bit sizes not supported yet
                    iExp      = 0;
                    lMantissa = 0;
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

        if (dec2.getSignum() == 0) {
            return overflow(frame);
        }

        return frame.assignValue(iReturn, makeHandle(dec1.divide(dec2)));
    }

    @Override
    public int invokeMod(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Decimal dec1 = ((DecimalHandle) hTarget).getValue();
        Decimal dec2 = ((DecimalHandle) hArg).getValue();

        if (dec2.getSignum() <= 0) {
            return dec2.getSignum() == 0
                ? overflow(frame)
                : frame.raiseException("Modulus is negative: " + dec2);
        }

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
        return frame.assignValue(iReturn, makeHandle((double) lValue));
    }

    /**
     * Convert a signed or unsigned integer, preserving all digits until decimal rounding.
     */
    protected int convertInteger(Frame frame, long lValue, int iReturn, boolean fSigned) {
        if (!fSigned && lValue < 0) {
            BigDecimal dec = new BigDecimal(LongLong.toUnsignedBigInteger(lValue));
            return convertInteger(frame, dec, iReturn);
        }

        // double represents every integer from -2^53 through 2^53 exactly
        return lValue >= -(1L << 53) && lValue <= (1L << 53)
                ? convertLong(frame, lValue, iReturn)
                : convertInteger(frame, BigDecimal.valueOf(lValue), iReturn);
    }

    /**
     * Round the exact integer value to the target decimal precision.
     */
    protected int convertInteger(Frame frame, BigDecimal dec, int iReturn) {
        return frame.assignValue(iReturn, makeHandle(switch (f_cBits) {
            case 32  -> new Decimal32(dec);
            case 64  -> new Decimal64(dec);
            case 128 -> new Decimal128(dec);
            default  -> throw new IllegalStateException();
        }));
    }

    protected int convertToIntN(Frame frame, Decimal dec, ObjectHandle hRound, int iReturn) {
        if (!dec.isFinite()) {
            return overflow(frame);
        }

        return frame.assignValue(iReturn,
                xIntN.INSTANCE.makeInt(new PackedInteger(roundedInteger(dec, hRound))));
    }

    protected int convertToUIntN(Frame frame, Decimal dec, ObjectHandle hRound, int iReturn) {
        if (!dec.isFinite()) {
            return overflow(frame);
        }

        BigInteger n = roundedInteger(dec, hRound);
        if (n.signum() < 0) {
            return overflow(frame);
        }

        return frame.assignValue(iReturn, xUIntN.INSTANCE.makeInt(new PackedInteger(n)));
    }

    protected BigInteger roundedInteger(Decimal dec, ObjectHandle hRound) {
        int iMode = hRound == ObjectHandle.DEFAULT
                ? 3
                : ((EnumHandle) hRound).getOrdinal();
        return dec.round(Rounding.values()[iMode].getMode()).toBigDecimal().toBigInteger();
    }

    protected Decimal32 toDec32(Decimal dec) {
        if (!dec.isFinite()) {
            return dec.isNaN()
                    ? Decimal32.NaN
                    : dec.isSigned() ? Decimal32.NEG_INFINITY : Decimal32.POS_INFINITY;
        }

        try {
            return new Decimal32(dec.toBigDecimal());
        } catch (Decimal.RangeException e) {
            return (Decimal32) e.getDecimal();
        }
    }

    protected Decimal64 toDec64(Decimal dec) {
        if (!dec.isFinite()) {
            return dec.isNaN()
                    ? Decimal64.NaN
                    : dec.isSigned() ? Decimal64.NEG_INFINITY : Decimal64.POS_INFINITY;
        }

        try {
            return new Decimal64(dec.toBigDecimal());
        } catch (Decimal.RangeException e) {
            return (Decimal64) e.getDecimal();
        }
    }

    protected Decimal128 toDec128(Decimal dec) {
        if (!dec.isFinite()) {
            return dec.isNaN()
                    ? Decimal128.NaN
                    : dec.isSigned() ? Decimal128.NEG_INFINITY : Decimal128.POS_INFINITY;
        }

        try {
            return new Decimal128(dec.toBigDecimal());
        } catch (Decimal.RangeException e) {
            return (Decimal128) e.getDecimal();
        }
    }

    /**
     * @return a decimal value for the specified double
     */
    protected abstract Decimal fromDouble(double d);

    // ----- handle --------------------------------------------------------------------------------

    @Override
    public DecimalHandle makeHandle(double d) {
        return makeHandle(fromDouble(d));
    }

    /**
     * @return an ObjectHandle based on the specified Decimal value
     */
    public DecimalHandle makeHandle(Decimal decValue) {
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
            // compareForObjectOrder ignores scale and treats all NaNs as equal
            return f_decValue.isFinite()
                ? f_decValue.toBigDecimal().stripTrailingZeros().hashCode()
                : f_decValue.isNaN() ? -2 : f_decValue.isSigned() ? -1 : 1;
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
