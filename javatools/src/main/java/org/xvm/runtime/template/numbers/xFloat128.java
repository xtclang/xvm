package org.xvm.runtime.template.numbers;

import java.math.RoundingMode;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Constant;
import org.xvm.asm.MethodStructure;

import org.xvm.asm.constants.Float128Constant;

import org.xvm.runtime.ClassTemplate;
import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xException;
import org.xvm.runtime.template.xOrdered;

import org.xvm.runtime.template.collections.xArray;
import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.type.Decimal;
import org.xvm.type.Decimal32;
import org.xvm.type.Decimal64;
import org.xvm.type.Decimal128;
import org.xvm.type.DecimalN;
import org.xvm.type.Float128;
import org.xvm.type.Number;

import org.xvm.util.PackedInteger;

/**
 * Native binary128 support. Keep both raw words, even for signed zeros and NaNs.
 */
public class xFloat128
        extends BaseFP {
    public static xFloat128 INSTANCE;

    public xFloat128(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, 128);
        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void initNative() {
        super.initNative();

        for (String name : new String[] {
                "Int8", "Int16", "Int32", "Int64", "Int128", "IntN", "Nibble",
                "UInt8", "UInt16", "UInt32", "UInt64", "UInt128", "UIntN",
                "Float8e4", "Float8e5", "Float16", "BFloat16", "Float32", "Float64",
                "Dec32", "Dec64", "Dec128"}) {
            markNativeMethod("to" + name, null, null);
        }
        markNativeMethod("remainder", THIS, THIS);
        markNativeMethod("divrem", THIS, null);
        invalidateTypeInfo();
    }

    @Override
    public int createConstHandle(Frame frame, Constant constant) {
        Float128Constant value = (Float128Constant) constant;
        return frame.pushStack(makeHandle(value.getLowBits(), value.getHighBits()));
    }

    @Override
    public int invokeNativeGet(Frame frame, String name, ObjectHandle hTarget, int iReturn) {
        Quad x = (Quad) hTarget;
        switch (name) {
        case "bits": {
            byte[] bytes = new byte[16];
            xConstrainedInteger.copyAsBytes(x.hi, bytes, 0);
            xConstrainedInteger.copyAsBytes(x.lo, bytes, 8);
            return frame.assignValue(iReturn,
                    xArray.makeBitArrayHandle(bytes, 128, Mutability.Constant));
        }
        case "infinity":
            return frame.assignValue(iReturn, xBoolean.makeHandle(Float128.infinite(x.lo, x.hi)));
        case "NaN":
            return frame.assignValue(iReturn, xBoolean.makeHandle(Float128.nan(x.lo, x.hi)));
        }
        return super.invokeNativeGet(frame, name, hTarget, iReturn);
    }

    @Override
    public int invokeNative1(Frame frame, MethodStructure method, ObjectHandle hTarget,
                             ObjectHandle hArg, int iReturn) {
        Quad x = (Quad) hTarget;
        Result out = new Result();
        long lo;
        switch (method.getName()) {
        case "add":
            return invokeAdd(frame, x, hArg, iReturn);
        case "sub":
            return invokeSub(frame, x, hArg, iReturn);
        case "mul":
            return invokeMul(frame, x, hArg, iReturn);
        case "div":
            return invokeDiv(frame, x, hArg, iReturn);
        case "mod":
            return invokeMod(frame, x, hArg, iReturn);
        case "remainder": {
            Quad y = (Quad) hArg;
            lo = Float128.remainder(x.lo, x.hi, out, y.lo, y.hi);
            break;
        }
        case "round":
            lo = Float128.round(x.lo, x.hi, out, mode(hArg));
            break;
        case "scaleByPow":
            lo = Float128.scaleByPow(x.lo, x.hi, out, ((JavaLong) hArg).getValue());
            break;
        case "toIntN":
        case "toUIntN":
            return toInteger(frame, method, x, false, mode(hArg), iReturn);
        default:
            return super.invokeNative1(frame, method, hTarget, hArg, iReturn);
        }
        return frame.assignValue(iReturn, makeHandle(lo, out.high));
    }

    @Override
    public int invokeNativeN(Frame frame, MethodStructure method, ObjectHandle hTarget,
                             ObjectHandle[] args, int iReturn) {
        Quad x = (Quad) hTarget;
        Result out = new Result();
        long lo;
        switch (method.getName()) {
        case "abs":
            return frame.assignValue(iReturn, x.hi < 0 ? makeHandle(x.lo, x.hi & Long.MAX_VALUE) : x);
        case "neg":
            return invokeNeg(frame, x, iReturn);
        case "round":
            lo = Float128.round(x.lo, x.hi, out, null);
            break;
        case "floor":
            lo = Float128.floor(x.lo, x.hi, out);
            break;
        case "ceil":
            lo = Float128.ceil(x.lo, x.hi, out);
            break;
        case "sqrt":
            lo = Float128.sqrt(x.lo, x.hi, out);
            break;
        case "cbrt":
            lo = Float128.cbrt(x.lo, x.hi, out);
            break;
        case "nextUp":
            lo = Float128.nextUp(x.lo, x.hi, out);
            break;
        case "nextDown":
            lo = Float128.nextDown(x.lo, x.hi, out);
            break;
        case "toDec32":
            return frame.assignValue(iReturn, xDec32.INSTANCE.makeHandle(
                    new Decimal32(Number.convB128toD32(x.lo, x.hi))));
        case "toDec64":
            return frame.assignValue(iReturn, xDec64.INSTANCE.makeHandle(
                    new Decimal64(Number.convB128toD64(x.lo, x.hi))));
        case "toDec128":
            lo = Number.convB128toD128(x.lo, x.hi, out);
            return frame.assignValue(iReturn, xDec128.INSTANCE.makeHandle(new Decimal128(out.high, lo)));
        case "toFloat32":
            return frame.assignValue(iReturn, xFloat32.INSTANCE.makeHandle(
                    Number.convB128toB32(x.lo, x.hi)));
        case "toFloat64":
            return frame.assignValue(iReturn, xFloat64.INSTANCE.makeHandle(
                    Number.convB128toB64(x.lo, x.hi)));
        case "toFloat8e4":
        case "toFloat8e5":
        case "toFloat16":
        case "toBFloat16": {
            BaseBinaryFP type = (BaseBinaryFP) f_container.getTemplate(method.getReturn(0).getType());
            int bits = switch (method.getName()) {
                case "toFloat8e4" -> Number.convB128toB8e4(x.lo, x.hi);
                case "toFloat8e5" -> Number.convB128toB8e5(x.lo, x.hi);
                case "toFloat16"  -> Number.convB128toB16(x.lo, x.hi);
                default           -> Number.convB128toB16bf(x.lo, x.hi);
            };
            return frame.assignValue(iReturn, type.makeHandle(type.fromLong(bits)));
        }
        default:
            if (method.getName().startsWith("toInt") || method.getName().startsWith("toUInt")
                    || method.getName().equals("toNibble")) {
                return toInteger(frame, method, x, args.length > 0 && args[0] == xBoolean.TRUE,
                        args.length > 1 ? mode(args[1]) : null, iReturn);
            }
            return super.invokeNativeN(frame, method, hTarget, args, iReturn);
        }
        return frame.assignValue(iReturn, makeHandle(lo, out.high));
    }

    @Override
    public int invokeNativeNN(Frame frame, MethodStructure method, ObjectHandle hTarget,
                              ObjectHandle[] args, int[] returns) {
        Quad x = (Quad) hTarget;
        switch (method.getName()) {
        case "split":
            return frame.assignValues(returns, xBoolean.makeHandle(x.hi < 0),
                    xInt128.INSTANCE.makeHandle(new LongLong(x.lo, Float128.fractionHigh(x.hi))),
                    xInt64.makeHandle(Float128.exponent(x.hi)));
        case "divrem":
            return invokeDivRem(frame, x, args[0], returns);
        }
        return super.invokeNativeNN(frame, method, hTarget, args, returns);
    }

    @Override
    public int invokeAdd(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Quad x = (Quad) hTarget;
        Quad y = (Quad) hArg;
        Result out = new Result();
        long lo = Float128.add(out, x.lo, x.hi, y.lo, y.hi);
        return frame.assignValue(iReturn, makeHandle(lo, out.high));
    }

    @Override
    public int invokeSub(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Quad x = (Quad) hTarget;
        Quad y = (Quad) hArg;
        Result out = new Result();
        long lo = Float128.sub(out, x.lo, x.hi, y.lo, y.hi);
        return frame.assignValue(iReturn, makeHandle(lo, out.high));
    }

    @Override
    public int invokeMul(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Quad x = (Quad) hTarget;
        Quad y = (Quad) hArg;
        Result out = new Result();
        long lo = Float128.mul(out, x.lo, x.hi, y.lo, y.hi);
        return frame.assignValue(iReturn, makeHandle(lo, out.high));
    }

    @Override
    public int invokeDiv(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Quad x = (Quad) hTarget;
        Quad y = (Quad) hArg;
        Result out = new Result();
        long lo = Float128.div(out, x.lo, x.hi, y.lo, y.hi);
        return frame.assignValue(iReturn, makeHandle(lo, out.high));
    }

    @Override
    public int invokeMod(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        Quad x = (Quad) hTarget;
        Quad y = (Quad) hArg;
        Result out = new Result();
        long lo = Float128.mod(out, x.lo, x.hi, y.lo, y.hi);
        return frame.assignValue(iReturn, makeHandle(lo, out.high));
    }

    @Override
    public int invokeDivRem(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int[] returns) {
        Quad x = (Quad) hTarget;
        Quad y = (Quad) hArg;
        Result out = new Result();
        long lo = Float128.divrem(x.lo, x.hi, out, y.lo, y.hi);
        return frame.assignValues(returns, makeHandle(lo, out.high), makeHandle(out.remLo, out.remHi));
    }

    @Override
    public int invokeNeg(Frame frame, ObjectHandle hTarget, int iReturn) {
        Quad x = (Quad) hTarget;
        return frame.assignValue(iReturn, makeHandle(x.lo, x.hi ^ Long.MIN_VALUE));
    }

    @Override
    public int callCompare(Frame frame, TypeComposition clazz,
                           ObjectHandle hValue1, ObjectHandle hValue2, int iReturn) {
        Quad x = (Quad) hValue1;
        Quad y = (Quad) hValue2;
        return frame.assignValue(iReturn, xOrdered.makeHandle(Float128.compare(x.lo, x.hi, y.lo, y.hi)));
    }

    @Override
    public boolean compareIdentity(ObjectHandle hValue1, ObjectHandle hValue2) {
        Quad x = (Quad) hValue1;
        Quad y = (Quad) hValue2;
        return Float128.equals(x.lo, x.hi, y.lo, y.hi);
    }

    @Override
    protected int buildHashCode(Frame frame, TypeComposition clazz, ObjectHandle target, int iReturn) {
        Quad x = (Quad) target;
        return frame.assignValue(iReturn, xInt64.makeHandle(x.lo ^ x.hi));
    }

    private int toInteger(Frame frame, MethodStructure method, Quad x, boolean checked,
                          RoundingMode mode, int iReturn) {
        ClassTemplate type = f_container.getTemplate(method.getReturn(0).getType());
        try {
            if (type instanceof xConstrainedInteger small) {
                long n = Number.binaryInteger(x.lo, x.hi, null, small.getNumBits(),
                        small.isSigned(), checked, mode);
                return frame.assignValue(iReturn, small.makeJavaLong(n));
            }
            if (type instanceof BaseInt128 wide) {
                Result out = new Result();
                long lo = Number.binaryInteger(x.lo, x.hi, out, 128, wide.f_fSigned, checked, mode);
                return frame.assignValue(iReturn, wide.makeHandle(new LongLong(lo, out.high)));
            }
            xUnconstrainedInteger large = (xUnconstrainedInteger) type;
            long[] words = Number.binaryWords(x.lo, x.hi, large.f_fSigned, mode);
            return frame.assignValue(iReturn, large.makeInt(words));
        } catch (ArithmeticException e) {
            return frame.raiseException(xException.outOfBounds(frame, e.getMessage()));
        }
    }

    @Override
    protected ObjectHandle makeHandle(byte[] bytes, int count) {
        return makeHandle(xConstrainedInteger.fromByteArray(bytes, 8, 8, false),
                          xConstrainedInteger.fromByteArray(bytes, 0, 8, false));
    }

    @Override
    protected ObjectHandle makeHandle(double n) {
        Result out = new Result();
        return makeHandle(Number.convB64toB128(n, out), out.high);
    }

    ObjectHandle makeHandle(long n, boolean signed) {
        Result out = new Result();
        long lo = signed ? Number.convI64toB128(n, out) : Number.convU64toB128(n, out);
        return makeHandle(lo, out.high);
    }

    ObjectHandle makeHandle(LongLong n, boolean signed) {
        Result out = new Result();
        long lo = signed ? Number.convI128toB128(n.getLowValue(), n.getHighValue(), out)
                         : Number.convU128toB128(n.getLowValue(), n.getHighValue(), out);
        return makeHandle(lo, out.high);
    }

    ObjectHandle makeHandle(PackedInteger n, boolean signed) {
        if (!n.isBig()) {
            return makeHandle(n.getLong(), signed);
        }

        long[] words = new long[(n.getSignedByteSize() + 7) / 8];
        for (int i = 0; i < words.length; ++i) {
            words[i] = n.and(PackedInteger.UINT64_MAX).getLong();
            n = n.shr(64);
        }
        Result out = new Result();
        long lo = signed ? Number.convINtoB128(words, out) : Number.convUNtoB128(words, out);
        return makeHandle(lo, out.high);
    }

    ObjectHandle makeHandle(Decimal n) {
        Result out = new Result();
        long lo = switch (n) {
            case Decimal32  d -> Number.convD32toB128(d.toIntBits(), out);
            case Decimal64  d -> Number.convD64toB128(d.toLongBits(), out);
            case Decimal128 d -> Number.convD128toB128(d.getLowBits(), d.getHighBits(), out);
            case DecimalN   d -> d.toFloat128(out);
            default -> throw new IllegalArgumentException("Unknown decimal format");
        };
        return makeHandle(lo, out.high);
    }

    private Quad makeHandle(long lo, long hi) {
        return new Quad(getCanonicalClass(), lo, hi);
    }

    private static class Quad extends ObjectHandle {
        private Quad(TypeComposition clazz, long lo, long hi) {
            super(clazz);
            this.lo = lo;
            this.hi = hi;
        }

        private final long lo;
        private final long hi;
    }

    private static class Result implements Float128.Result {
        @Override
        public long getHigh() {
            return high;
        }

        @Override
        public void setHigh(long high) {
            this.high = high;
        }

        @Override
        public void setRemainder(long lo, long hi) {
            remLo = lo;
            remHi = hi;
        }

        private long high;
        private long remLo;
        private long remHi;
    }
}
