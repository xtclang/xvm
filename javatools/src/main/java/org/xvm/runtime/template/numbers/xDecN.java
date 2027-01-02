package org.xvm.runtime.template.numbers;

import java.util.Arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Constant;

import org.xvm.asm.constants.FPNConstant;

import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;

import org.xvm.runtime.template.xException;

import org.xvm.type.DecimalN;

import org.xvm.util.PackedInteger;

/**
 * Native DecN support. Each value carries its own interchange width.
 */
public class xDecN extends BaseDecFP {
    public static xDecN INSTANCE;

    public xDecN(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, 0);
        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void initNative() {
        super.initNative();
        markNativeProperty("significand");
    }

    @Override
    public int invokeNativeGet(Frame frame, String name, ObjectHandle hTarget, int iReturn) {
        if (name.equals("significand")) {
            // Reading the coefficient must not require the exponent to fit in an int.
            DecimalN value = (DecimalN) ((DecimalHandle) hTarget).getValue();
            return frame.assignValue(iReturn,
                    xIntN.INSTANCE.makeInt(new PackedInteger(value.getSignificand())));
        }
        return super.invokeNativeGet(frame, name, hTarget, iReturn);
    }

    @Override
    public int createConstHandle(Frame frame, Constant constant) {
        if (constant instanceof FPNConstant fp) {
            return frame.pushStack(makeHandle(new DecimalN(fp.getValue())));
        }
        return super.createConstHandle(frame, constant);
    }

    @Override
    protected int constructFromBits(Frame frame, byte[] bytes, int bits, int iReturn) {
        return bits >= 32 && Integer.bitCount(bits) == 1
                ? constructFromBytes(frame, bytes, bits / 8, iReturn)
                : frame.raiseException(xException.illegalArgument(frame, "Invalid width: " + bits));
    }

    @Override
    protected int constructFromBytes(Frame frame, byte[] bytes, int count, int iReturn) {
        return count >= 4 && count <= 16384 && Integer.bitCount(count) == 1
                ? frame.assignValue(iReturn, makeHandle(bytes, count))
                : frame.raiseException(xException.illegalArgument(frame, "Invalid size: " + count));
    }

    @Override
    protected ObjectHandle makeHandle(byte[] bytes, int count) {
        return makeHandle(new DecimalN(bytes.length == count ? bytes : Arrays.copyOf(bytes, count)));
    }
}
