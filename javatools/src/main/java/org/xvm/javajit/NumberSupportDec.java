package org.xvm.javajit;

import java.lang.classfile.CodeBuilder;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import org.xvm.type.Decimal32;
import org.xvm.type.Decimal64;
import org.xvm.type.Decimal128;

import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;

import static org.xvm.javajit.Builder.CD_Float128;
import static org.xvm.javajit.Builder.md;
import static org.xvm.javajit.Builder.mdx;

/**
 * Generate arithmetic on raw IEEE 754 decimal and binary128 encodings. Both 128-bit formats
 * return the high word in the context alongside the low word returned by the Java method.
 */
public interface NumberSupportDec {
    ClassDesc CD_Decimal32  = ClassDesc.of(Decimal32.class.getName());
    ClassDesc CD_Decimal64  = ClassDesc.of(Decimal64.class.getName());
    ClassDesc CD_Decimal128 = ClassDesc.of(Decimal128.class.getName());
    ClassDesc CD_HighWord   = ClassDesc.of(Decimal128.HighWord.class.getName());

    MethodTypeDesc MD_BinaryOp_Dec128 = md(CD_long, CD_HighWord, CD_long, CD_long, CD_long, CD_long);
    MethodTypeDesc MD_BinaryOp_Dec32  = md(CD_int, CD_int, CD_int);
    MethodTypeDesc MD_BinaryOp_Dec64  = md(CD_long, CD_long, CD_long);
    MethodTypeDesc MD_BinaryOp_FP128  = mdx(CD_long, CD_long, CD_long, CD_long, CD_long);

    /**
     * Load both operands and leave the result on the stack, low word first.
     */
    default void buildFP128Binary(BuildContext bctx, CodeBuilder code, RegisterInfo target,
                                  int argId, String method) {
        bctx.loadCtx(code);
        Builder.unboxIfNeeded(code, target.load(code), target.type());
        Builder.unboxIfNeeded(code, bctx.loadArgument(code, argId), target.type());
        if (target.getSingleUnderlyingName().equals("Dec128")) {
            code.invokestatic(CD_Decimal128, method, MD_BinaryOp_Dec128);
        } else {
            code.invokestatic(CD_Float128, "$" + method, MD_BinaryOp_FP128);
        }
        bctx.loadFromContext(code, CD_long, 0);
    }

    /**
     * Dec128 and Float128 leave the high word on top of the stack, so negation only needs to
     * flip its sign bit. The low word is untouched.
     */
    default void buildFP128Neg(CodeBuilder code, RegisterInfo target) {
        Builder.unboxIfNeeded(code, target.load(code), target.type());
        code.loadConstant(Long.MIN_VALUE).lxor();
    }
}
