package org.xvm.runtime.template.numbers;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Constant;
import org.xvm.asm.MethodStructure;

import org.xvm.asm.constants.LiteralConstant;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xConst;
import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.text.xString;
import org.xvm.runtime.template.text.xString.StringHandle;

import org.xvm.type.DecimalN;

/**
 * Native FPLiteral implementation.
 */
public class xFPLiteral
        extends xConst {
    public static xFPLiteral INSTANCE;

    public xFPLiteral(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void initNative() {
        markNativeMethod("construct", STRING, VOID);

        markNativeMethod("toString", VOID, STRING);

        markNativeMethod("toFloat8e4", null, new String[]{"numbers.Float8e4"});
        markNativeMethod("toFloat8e5", null, new String[]{"numbers.Float8e5"});
        markNativeMethod("toBFloat16", null, new String[]{"numbers.BFloat16"});
        markNativeMethod("toFloat16" , null, new String[]{"numbers.Float16"});
        markNativeMethod("toFloat32" , null, new String[]{"numbers.Float32"});
        markNativeMethod("toFloat64" , null, new String[]{"numbers.Float64"});
        markNativeMethod("toFloat128", null, new String[]{"numbers.Float128"});
        markNativeMethod("toFloatN"  , null, new String[]{"numbers.FloatN"});
        markNativeMethod("toDec32"   , null, new String[]{"numbers.Dec32"});
        markNativeMethod("toDec64"   , null, new String[]{"numbers.Dec64"});
        markNativeMethod("toDec128"  , null, new String[]{"numbers.Dec128"});
        markNativeMethod("toDecN"    , null, new String[]{"numbers.DecN"});

        invalidateTypeInfo();
    }

    @Override
    public boolean isGenericHandle() {
        return false;
    }

    @Override
    public int createConstHandle(Frame frame, Constant constant) {
        LiteralConstant constVal = (LiteralConstant) constant;
        StringHandle    hText    = (StringHandle) frame.getConstHandle(constVal.getStringConstant());
        FPNHandle hFPLiteral = new FPNHandle(getCanonicalClass(), null, hText);

        return frame.pushStack(hFPLiteral);
    }

    @Override
    public int construct(Frame frame, MethodStructure constructor, TypeComposition clazz,
                         ObjectHandle hParent, ObjectHandle[] ahVar, int iReturn) {
        StringHandle hText = (StringHandle) ahVar[0];
        try {
            FPNHandle literal = new FPNHandle(getCanonicalClass(), null, hText);
            literal.getDecimal();
            return frame.assignValue(iReturn, literal);
        } catch (ArithmeticException e) {
            return frame.raiseException(xException.outOfBounds(frame, e.getMessage()));
        } catch (IllegalArgumentException e) {
            return frame.raiseException(
                xException.illegalArgument(frame, "Invalid number \"" + hText.getStringValue() + "\""));
        }
    }

    @Override
    public int getFieldValue(Frame frame, ObjectHandle hTarget, PropertyConstant idProp, int iReturn) {
        switch (idProp.getName()) {
        case "text":
            return frame.assignValue(iReturn, ((FPNHandle) hTarget).getText());
        }
        return frame.raiseException("not supported field: " + idProp.getName());
    }

    @Override
    public int invokeAdd(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        DecimalN dec1 = ((FPNHandle) hTarget).getDecimal();
        DecimalN dec2 = ((FPNHandle) hArg).getDecimal();

        return frame.assignValue(iReturn, makeFPLiteral(dec1.add(dec2)));
    }

    @Override
    public int invokeSub(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        DecimalN dec1 = ((FPNHandle) hTarget).getDecimal();
        DecimalN dec2 = ((FPNHandle) hArg).getDecimal();

        return frame.assignValue(iReturn, makeFPLiteral(dec1.subtract(dec2)));
    }

    @Override
    public int invokeMul(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        DecimalN dec1 = ((FPNHandle) hTarget).getDecimal();
        DecimalN dec2 = ((FPNHandle) hArg).getDecimal();

        return frame.assignValue(iReturn, makeFPLiteral(dec1.multiply(dec2)));
    }

    @Override
    public int invokeDiv(Frame frame, ObjectHandle hTarget, ObjectHandle hArg, int iReturn) {
        DecimalN dec1 = ((FPNHandle) hTarget).getDecimal();
        DecimalN dec2 = ((FPNHandle) hArg).getDecimal();

        return frame.assignValue(iReturn, makeFPLiteral(dec1.divide(dec2)));
    }

    @Override
    public int invokeNativeN(Frame frame, MethodStructure method, ObjectHandle hTarget,
                             ObjectHandle[] ahArg, int iReturn) {
        FPNHandle hLiteral = (FPNHandle) hTarget;
        switch (method.getName()) {
        case "toFloat8e4":
        case "toFloat8e5":
        case "toBFloat16":
        case "toFloat16":
        case "toFloat32":
        case "toFloat64": {
            TypeConstant typeRet  = method.getReturn(0).getType();
            BaseBinaryFP template = (BaseBinaryFP) f_container.getTemplate(typeRet);
            DecimalN value = hLiteral.getDecimal();
            double d = switch (method.getName()) {
                case "toFloat8e4" -> template.fromLong(value.binaryBits(3, 7));
                case "toFloat8e5" -> template.fromLong(value.binaryBits(2, 15));
                case "toBFloat16" -> template.fromLong(value.binaryBits(7, 127));
                case "toFloat16"  -> template.fromLong(value.binaryBits(10, 15));
                case "toFloat32"  -> value.toFloat();
                default           -> value.toDouble();
            };
            return frame.assignValue(iReturn, template.makeHandle(d));
        }

        case "toDec32":
        case "toDec64":
        case "toDec128":
        case "toDecN": {
            BaseDecFP template = (BaseDecFP) f_container.getTemplate(method.getReturn(0).getType());
            return frame.assignValue(iReturn, template.makeHandle(hLiteral.getDecimal()));
        }

        case "toFloat128":
            return frame.assignValue(iReturn, xFloat128.INSTANCE.makeHandle(hLiteral.getDecimal()));

        case "toFloatN":
            throw new UnsupportedOperationException(); // TODO
        }
        return super.invokeNativeN(frame, method, hTarget, ahArg, iReturn);
    }

    protected FPNHandle makeFPLiteral(DecimalN decValue) {
        return new FPNHandle(getCanonicalClass(), decValue, null);
    }

    @Override
    public int callEquals(Frame frame, TypeComposition clazz,
                          ObjectHandle hValue1, ObjectHandle hValue2, int iReturn) {
        return frame.assignValue(iReturn, xBoolean.makeHandle(hValue1.equals(hValue2)));
    }

    @Override
    protected int buildHashCode(Frame frame, TypeComposition clazz, ObjectHandle hTarget, int iReturn) {
        FPNHandle hLiteral = (FPNHandle) hTarget;
        return frame.assignValue(iReturn, xInt64.makeHandle(hLiteral.hashCode()));
    }

    @Override
    protected int buildStringValue(Frame frame, ObjectHandle hTarget, int iReturn) {
        FPNHandle hLiteral = (FPNHandle) hTarget;
        return frame.assignValue(iReturn, hLiteral.getText());
    }

    /**
     * Retain the literal spelling until the destination format is known.
     */
    public static class FPNHandle
            extends ObjectHandle {
        public FPNHandle(TypeComposition clazz, DecimalN decValue, StringHandle hText) {
            super(clazz);

            assert decValue != null || hText != null;

            m_decValue = decValue;
            m_hText    = hText;
        }

        public StringHandle getText() {
            StringHandle hText = m_hText;
            if (hText == null) {
                m_hText = hText = xString.makeHandle(m_decValue.toString());
            }
            return hText;
        }

        public DecimalN getDecimal() {
            if (m_decValue == null) {
                m_decValue = DecimalN.parse(m_hText.getStringValue());
            }
            return m_decValue;
        }

        @Override
        public int hashCode() { return getDecimal().numericHashCode(); }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof FPNHandle that && getDecimal().compareForObjectOrder(that.getDecimal()) == 0;
        }

        @Override
        public String toString() {
            return super.toString() + getText().getStringValue();
        }

        private DecimalN     m_decValue;
        private StringHandle m_hText; // (optional) cached text handle
    }
}
