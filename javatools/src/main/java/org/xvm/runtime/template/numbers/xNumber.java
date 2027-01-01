package org.xvm.runtime.template.numbers;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.ExceptionHandle;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xConst;
import org.xvm.runtime.template.xException;
import org.xvm.runtime.template.xNullable;

import org.xvm.runtime.template.collections.xArray.ArrayHandle;
import org.xvm.runtime.template.collections.xBitArray;
import org.xvm.runtime.template.collections.xByteArray;

import org.xvm.runtime.template.text.xString.StringHandle;

/**
 * Native Number support.
 */
public abstract class xNumber
        extends xConst {
    public xNumber(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);
    }

    @Override
    public void initNative() {
        markNativeProperty("bits");

        // numeric hashCode calls can resolve to the abstract Number implementation
        ClassStructure structure = f_container.getClassStructure("numbers.Number");
        structure.findMethod("equals",   3).markNative();
        structure.findMethod("compare",  3).markNative();
        structure.findMethod("hashCode", 2).markNative();

        structure = getStructure(); // the actual structure, e.g. Float64
        structure.findMethodDeep("equals",   m -> m.getParamCount() == 3).markNative();
        structure.findMethodDeep("compare",  m -> m.getParamCount() == 3).markNative();
        structure.findMethodDeep("hashCode", m -> m.getParamCount() == 2).markNative();
    }

    @Override
    public int construct(Frame frame, MethodStructure constructor, TypeComposition clazz,
                         ObjectHandle hParent, ObjectHandle[] ahVar, int iReturn) {
        SignatureConstant sig = constructor.getIdentityConstant().getSignature();
        if (sig.getParamCount() == 1) {
            TypeConstant typeParam = sig.getRawParams()[0];
            if (typeParam.equals(pool().typeString())) {
                return constructFromString(frame, (StringHandle) ahVar[0], iReturn);
            }

            TypeConstant typeElement = typeParam.getParamType(0);
            if (typeElement.equals(pool().typeByte())) {
                // construct(Byte[] bytes)
                ArrayHandle hArray = (ArrayHandle) ahVar[0];
                byte[]      abVal  = xByteArray.getBytes(hArray);
                int         cBytes = (int) hArray.m_hDelegate.getSize();

                return constructFromBytes(frame, abVal, cBytes, iReturn);
            }

            if (typeElement.equals(pool().typeBit())) {
                // construct(Bit[] bits)
                ArrayHandle hArray = (ArrayHandle) ahVar[0];
                byte[]      abBits = xBitArray.getBits(hArray);
                int         cBits  = (int) hArray.m_hDelegate.getSize();

                return constructFromBits(frame, abBits, cBits, iReturn);
            }
        }
        return frame.raiseException(xException.unsupported(frame));
    }

    /**
     * Construct a number from the specified string and place it into the specified register.
     */
    protected int constructFromString(Frame frame, StringHandle hText, int iReturn) {
        return frame.callInitialized(parse(frame, getStructure(), hText, iReturn));
    }

    /**
     * Share the Ecstasy parser and its failure-to-exception mapping with the String constructor.
     */
    static Frame parse(Frame frame, ClassStructure type, StringHandle hText, int iReturn) {
        MethodStructure parse = type.findMethod("parse", 1);
        ObjectHandle[]  args  = new ObjectHandle[parse.getMaxVars()];
        args[0] = hText;
        if (parse.getParamCount() == 2) {
            args[1] = xNullable.NULL; // default radix
        }

        Frame next = frame.createFrameN(parse, null, args,
                new int[] {Op.A_STACK, Op.A_STACK, Op.A_STACK, Op.A_STACK});
        next.addContinuation(caller -> {
            ObjectHandle offset  = caller.popStack();
            ObjectHandle failure = caller.popStack();
            ObjectHandle value   = caller.popStack();
            if (caller.popStack() == xBoolean.TRUE) {
                return caller.assignValue(iReturn, value);
            }

            MethodStructure exception = parse.getReturn(2).getType().getSingleUnderlyingClass(true)
                    .getClassStructure().findMethod("exception", 2);
            ObjectHandle[] params = new ObjectHandle[exception.getMaxVars()];
            params[0] = hText;
            params[1] = offset;
            Frame error = caller.createFrame1(exception, failure, params, Op.A_STACK);
            error.addContinuation(f -> f.raiseException((ExceptionHandle) f.popStack()));
            return caller.callInitialized(error);
        });
        return next;
    }

    /**
     * Construct a number from the specified byte array and place it into the specified register.
     */
    protected abstract int constructFromBytes(Frame frame, byte[] ab, int cBytes, int iReturn);

    /**
     * Construct a number from the specified bit array and place it into the specified register.
     */
    protected abstract int constructFromBits(Frame frame, byte[] ab, int cBits, int iReturn);

    @Override
    public int callEquals(Frame frame, TypeComposition clazz,
                          ObjectHandle hValue1, ObjectHandle hValue2, int iReturn) {
        // all numbers are consts with identity being the value
        return frame.assignValue(iReturn,
                xBoolean.makeHandle(compareIdentity(hValue1, hValue2)));
    }

    @Override
    public abstract boolean compareIdentity(ObjectHandle hValue1, ObjectHandle hValue2);
}
