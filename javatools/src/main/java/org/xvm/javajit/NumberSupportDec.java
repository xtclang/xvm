package org.xvm.javajit;

import java.lang.classfile.CodeBuilder;

import java.lang.constant.MethodTypeDesc;

import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;

import static org.xvm.javajit.Builder.CD_Dec128;
import static org.xvm.javajit.Builder.md;
import static org.xvm.javajit.Builder.mdx;

/**
 * Generate arithmetic on the raw IEEE 754 decimal encodings. Only Dec128 needs a context,
 * to return the high word alongside the low word returned by the Java method.
 */
public interface NumberSupportDec {
    MethodTypeDesc MD_BinaryOp_Dec32  = md(CD_int, CD_int, CD_int);
    MethodTypeDesc MD_BinaryOp_Dec64  = md(CD_long, CD_long, CD_long);
    MethodTypeDesc MD_BinaryOp_Dec128 = mdx(CD_long, CD_long, CD_long, CD_long, CD_long);

    /**
     * Load both operands and leave the result on the stack, low word first.
     */
    default void buildDecimalBinary(BuildContext bctx, CodeBuilder code, RegisterInfo target,
                                    int argId, String method) {
        bctx.loadCtx(code);
        Builder.unboxIfNeeded(code, target.load(code), target.type());
        Builder.unboxIfNeeded(code, bctx.loadArgument(code, argId), target.type());
        code.invokestatic(CD_Dec128, method, MD_BinaryOp_Dec128);
        bctx.loadFromContext(code, CD_long, 0);
    }

    /**
     * Dec128 leaves the high word on top of the stack, so negation is the same single sign
     * bit flip as for Dec64. The low word is untouched.
     */
    default void buildDecimalNeg(CodeBuilder code, RegisterInfo target) {
        Builder.unboxIfNeeded(code, target.load(code), target.type());
        code.loadConstant(Long.MIN_VALUE).lxor();
    }
}
