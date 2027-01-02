package org.xvm.asm.op;

import java.io.DataInput;
import java.io.IOException;

import java.lang.classfile.CodeBuilder;

import org.xvm.asm.Argument;
import org.xvm.asm.Constant;
import org.xvm.asm.Op;
import org.xvm.asm.OpMove;
import org.xvm.asm.Register;

import org.xvm.asm.constants.CastTypeConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.BuildContext;

import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.ExceptionHandle;

/**
 * MOV rvalue-src, lvalue-dest
 */
public class Move
        extends OpMove {
    /**
     * Construct a MOV op for the passed arguments.
     *
     * @param argFrom  the Argument to move from
     * @param argTo    the Argument to move to
     */
    public Move(Argument argFrom, Argument argTo) {
        super(argFrom, argTo);
    }

    /**
     * Deserialization constructor.
     *
     * @param in      the DataInput to read from
     * @param aconst  an array of constants used within the method
     */
    public Move(DataInput in, Constant[] aconst)
            throws IOException {
        super(in, aconst);
    }

    @Override
    public int getOpCode() {
        return OP_MOV;
    }

    @Override
    public int process(Frame frame, int iPC) {
        try {
            int nFrom = m_nFromValue;
            int nTo   = m_nToValue;

            ObjectHandle hValue = frame.getArgument(nFrom);

            if (frame.isNextRegister(nTo)) {
                frame.introduceVarCopy(nTo, nFrom);
            }

            return frame.assignDeferredValue(nTo, hValue);
        } catch (ExceptionHandle.WrapperException e) {
            return frame.raiseException(e);
        }
    }

    @Override
    public boolean checkRedundant(Op[] aop) {
        if (m_argFrom instanceof Register && m_argFrom.equals(m_argTo)) {
            markRedundant();
            return true;
        }
        return false;
    }

    // ----- JIT support ---------------------------------------------------------------------------

    @Override
    public void computeTypes(BuildContext bctx) {
        TypeConstant typeFrom = bctx.getArgumentType(m_nFromValue);
        TypeConstant typeTo   = bctx.getArgumentType(m_nToValue);
        TypeConstant type;

        if (typeTo == null) {
            type = typeFrom;
        } else if (typeTo instanceof CastTypeConstant typeInferred) {
            // assignment replaces any narrowing inferred for the destination's previous value
            assert typeFrom.isA(typeInferred.getBaseType());
            type = typeFrom;
        } else if (!typeTo.isJitPrimitive() && typeFrom.isJitPrimitive() && typeFrom.isA(typeTo)) {
            // VAR followed by MOV can box a primitive just like a VAR_I initializer
            type = typeFrom;
        } else {
            // this can happen inside an unreachable code
            //  (e.g.: "String s := value.is(String)" where "value" is known to be an "Int")
            // or Trace for asserts and assignment of narrowed properties
            type = typeTo;
        }
        bctx.typeMatrix.assign(getAddress(), m_nToValue, type);
    }

    @Override
    public int build(BuildContext bctx, CodeBuilder code) {
        bctx.moveRegister(code, m_nFromValue, m_nToValue);
        return -1;
    }
}
