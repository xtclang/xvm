package org.xvm.javajit;

import java.lang.classfile.CodeBuilder;

import java.lang.constant.ClassDesc;

import java.util.function.UnaryOperator;

import org.xvm.asm.Op;

import org.xvm.asm.constants.TypeConstant;

import static java.lang.constant.ConstantDescs.CD_Integer;
import static java.lang.constant.ConstantDescs.CD_Long;
import static java.lang.constant.ConstantDescs.CD_float;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;
import static java.lang.constant.ConstantDescs.CD_short;

import static org.xvm.javajit.Builder.CD_Dec32;
import static org.xvm.javajit.Builder.CD_Dec64;
import static org.xvm.javajit.Builder.CD_JavaMath;
import static org.xvm.javajit.Builder.MD_FP8Binary;
import static org.xvm.javajit.Builder.MD_FloorModI;
import static org.xvm.javajit.Builder.MD_FloorModJ;
import static org.xvm.javajit.Builder.MD_UDivInt;
import static org.xvm.javajit.Builder.MD_UDivLong;
import static org.xvm.javajit.Builder.md;

/**
 * A "mixin" interface to generate bytecodes for operations on Ecstasy numeric types.
 */
public interface NumberSupport
        extends NumberSupportInt128, NumberSupportDec {

    /**
     * The 8-bit FP formats are carried as their encoding in an int, so they share the "I" carrier
     * with the small integer types but share none of their arithmetic. Every primitive operation
     * therefore has to ask the Ecstasy type, not the carrier, before dispatching.
     *
     * @return the jitbridge ClassDesc for an FP8 type, or null if this is not one
     */
    static ClassDesc fp8Class(TypeConstant type) {
        return switch (type.getSingleUnderlyingClass(false).getName()) {
            case "Float8e4" -> Builder.CD_Float8e4;
            case "Float8e5" -> Builder.CD_Float8e5;
            default         -> null;
        };
    }

    static boolean isBinFP16(TypeConstant type) {
        String name = type.getSingleUnderlyingClass(false).getName();
        return name.equals("Float16") || name.equals("BFloat16");
    }

    /**
     * Decode a Float16 or BFloat16 operand for a JVM float operation.
     */
    static CodeBuilder widenFloat16(CodeBuilder code, TypeConstant type) {
        return switch (type.getSingleUnderlyingClass(false).getName()) {
            case "Float16"  -> code.invokestatic(Builder.CD_JavaFloat, "float16ToFloat",
                    md(CD_float, CD_short));
            case "BFloat16" -> code.invokestatic(Builder.CD_BFloat16, "$bf16ToFloat",
                    md(CD_float, CD_int));
            default -> throw new IllegalArgumentException(type.getValueString());
        };
    }

    /**
     * Decode the two 16-bit floating-point encodings on the stack, preserving operand order.
     */
    static CodeBuilder widenFloat16Pair(CodeBuilder code, TypeConstant type) {
        widenFloat16(code.swap(), type).swap();
        return widenFloat16(code, type);
    }

    /**
     * Round the result of a JVM float operation back to its 16-bit encoding.
     */
    static CodeBuilder narrowFloat16(CodeBuilder code, TypeConstant type) {
        return switch (type.getSingleUnderlyingClass(false).getName()) {
            case "Float16"  -> code.invokestatic(Builder.CD_JavaFloat, "floatToFloat16",
                    md(CD_short, CD_float));
            case "BFloat16" -> code.invokestatic(Builder.CD_BFloat16, "$floatToBf16",
                    md(CD_int, CD_float));
            default -> throw new IllegalArgumentException(type.getValueString());
        };
    }

    private static boolean buildFPBinary(CodeBuilder code, TypeConstant type,
                                         String method, UnaryOperator<CodeBuilder> op16) {
        switch (type.getSingleUnderlyingClass(false).getName()) {
        case "Float8e4", "Float8e5" -> code.invokestatic(fp8Class(type), method, MD_FP8Binary);
        case "Dec32"                -> code.invokestatic(CD_Dec32, method, MD_BinaryOp_Dec32);
        case "Dec64"                -> code.invokestatic(CD_Dec64, method, MD_BinaryOp_Dec64);
        case "Float16", "BFloat16" -> {
            widenFloat16Pair(code, type);
            narrowFloat16(op16.apply(code), type);
        }
        default -> {
            return false;
        }
        }
        return true;
    }

    /**
     * Build the optimized binary operation that will add two primitive types from the stack
     * (T + T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveAdd(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        if (buildFPBinary(code, regTarget.type(), "$add", CodeBuilder::fadd)) {
            return;
        }
        switch (regTarget.cd().descriptorString()) {
            case "I" -> {
                code.iadd();
                Builder.adjustIntValue(code, regTarget.type());
            }
            case "J" -> code.ladd();
            case "F" -> code.fadd();
            case "D" -> code.dadd();
            default  -> throw new IllegalStateException("Unsupported carrier: " + regTarget.cd().descriptorString());
        }
    }

    /**
     * Build the optimized binary operation that will add two XVM primitive types
     * (T + T -> T).
     *
     * <p>Each type may be represented by one or more Java primitive types.
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the register containing the operation argument
     */
    default void buildXvmPrimitiveAdd(BuildContext bctx,
                                      CodeBuilder  code,
                                      RegisterInfo regTarget,
                                      int          nArgId) {
        // regTarget can be Narrowed; use the underlying class name
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongAdd(bctx, code, regTarget, nArgId);
            case "Dec128"            -> buildDecimalBinary(bctx, code, regTarget, nArgId, "$add");
            default  -> throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will logically AND two primitive types from the
     * stack ({@code T & T -> T}).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveAnd(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        switch (regTarget.cd().descriptorString()) {
            case "I" -> {
                code.iand();
                Builder.adjustIntValue(code, regTarget.type());
            }
            case "J" -> code.land();
            case "Z" -> code.iand();
            default  -> throw new IllegalStateException("Unsupported carrier: " + regTarget.cd().descriptorString());
        }
    }

    /**
     * Build the optimized binary operation that will logically AND two XVM primitive types
     * ({@code T & T -> T}).
     *
     * <p>Each type may be represented by one or more Java primitive types stored on the stack.
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the register containing the operation argument
     */
    default void buildXvmPrimitiveAnd(BuildContext bctx,
                                      CodeBuilder  code,
                                      RegisterInfo regTarget,
                                      int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongAnd(bctx, code, regTarget, nArgId);
            default -> throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized unary operation that will produce the complement of the target value from
     * the top of the stack (~T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveCompl(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        switch (regTarget.cd().descriptorString()) {
            case "I"  -> Builder.adjustIntValue(code.iconst_m1().ixor(), regTarget.type());
            case "Z" -> code.iconst_1().ixor();
            case "J" -> code.ldc(-1L).lxor();
            default  -> throw new IllegalStateException("Unsupported carrier: " + regTarget.cd().descriptorString());
        }
    }

    /**
     * Build the optimized binary operation that will produce the complement of a XVM primitive
     * (~T -> T).
     *
     * <p>The target register should not have been loaded to the stack.
     *
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildXvmPrimitiveCompl(CodeBuilder code, RegisterInfo regTarget) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongCompl(code, regTarget);
            default -> throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will divide two primitive types from the stack
     * (T / T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveDiv(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        if (buildFPBinary(code, regTarget.type(), "$div", CodeBuilder::fdiv)) {
            return;
        }
        TypeConstant typeTarget = regTarget.type();
        switch (regTarget.cd().descriptorString()) {
            case "I" -> {
                boolean fUnsigned = regTarget.getSingleUnderlyingName().charAt(0) == 'U';
                if (fUnsigned) {
                    code.invokestatic(CD_Integer, "divideUnsigned", MD_UDivInt);
                } else {
                    code.idiv();
                }
                Builder.adjustIntValue(code, typeTarget);
            }
            case "J" -> {
                boolean fUnsigned = regTarget.getSingleUnderlyingName().charAt(0) == 'U';
                if (fUnsigned) {
                    code.invokestatic(CD_Long, "divideUnsigned", md(CD_long, CD_long, CD_long));
                } else {
                    code.ldiv();
                }
            }
            case "F" -> code.fdiv();
            case "D" -> code.ddiv();
            default  -> throw new IllegalStateException("Unsupported carrier: " + regTarget.cd().descriptorString());
        }
    }

    /**
     * Build the optimized binary operation that will calculate the remainder from dividing two
     * primitive types.
     * <pre>{@code
     *     remainder = a - (b * quotient)
     * }</pre>
     *
     * <p>Nothing should be on the stack, the remainder result wil be on the stack after execution.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveRemainder(BuildContext bctx, CodeBuilder code,
                                             RegisterInfo regTarget, int nArgId, int nQuotientId) {
        regTarget.load(code);
        bctx.loadArgument(code, nArgId);
        bctx.loadArgument(code, nQuotientId);
        // a, b and quotient will be on the stack in that order
        // perform (b * quotient)
        buildJavaPrimitiveMul(bctx, code, regTarget);
        // stack is now a followed by the result of (b * quotient)
        // perform the subtraction
        buildJavaPrimitiveSub(bctx, code, regTarget);
        // remainder is on the stack
    }

    /**
     * Build the optimized binary operation that will divide two XVM primitive types
     * (T / T -> T).
     *
     * <p>Each type may be represented by one or more Java primitive types stored on the stack.
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the identifier of the register containing the operation argument
     */
    default void buildXvmPrimitiveDiv(BuildContext bctx,
                                      CodeBuilder  code,
                                      RegisterInfo regTarget,
                                      int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongDiv(bctx, code, regTarget, nArgId);
            case "Dec128"            -> buildDecimalBinary(bctx, code, regTarget, nArgId, "$div");
            default                  ->
                    throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will calculate the remainder from dividing two
     * XVM primitive types.
     * <pre>{@code
     *     remainder = a - (b * quotient)
     * }</pre>
     *
     * <p>Nothing should be on the stack, the remainder result wil be on the stack after execution.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildXvmPrimitiveRemainder(BuildContext bctx, CodeBuilder code,
            RegisterInfo regTarget, int nArgId, int nQuotientId) {
        // perform (b * quotient)
        RegisterInfo regArg = bctx.ensureRegister(code, nArgId);
        buildXvmPrimitiveMul(bctx, code, regArg, nQuotientId);
        // multiply result is on the stack
        TypeConstant type = regTarget.type();
        ClassDesc[]  cds  = JitTypeDesc.getXvmPrimitiveClasses(type);
        // store the result in a temporary register (Op.A_STACK)
        RegisterInfo temp = bctx.pushTempMultiRegister(type, cds);
        temp.store(bctx, code, type);
        // perform the subtraction
        buildXvmPrimitiveSub(bctx, code, regTarget, Op.A_STACK);
        // remainder is on the stack
    }

    /**
     * Build the optimized binary operation that will produce the modulo of two primitive types
     * from the stack (T % T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveMod(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        if (buildFPBinary(code, regTarget.type(), "$mod", CodeBuilder::frem)) {
            return;
        }
        ClassDesc cd       = regTarget.cd();
        boolean   unsigned = regTarget.getSingleUnderlyingName().startsWith("UInt");
        switch (cd.descriptorString()) {
            case "I" -> {
                if (unsigned) {
                    code.invokestatic(CD_Integer, "remainderUnsigned", MD_UDivInt);
                } else {
                    code.invokestatic(CD_JavaMath, "floorMod", MD_FloorModI);
                }
                Builder.adjustIntValue(code, regTarget.type());
            }
            case "J" -> {
                if (unsigned) {
                    code.invokestatic(CD_Long, "remainderUnsigned", MD_UDivLong);
                } else {
                    code.invokestatic(CD_JavaMath, "floorMod", MD_FloorModJ);
                }
            }
            case "F" -> code.frem();
            case "D" -> code.drem();
            default  -> throw new IllegalStateException(
                    "Unsupported carrier: " + cd.descriptorString());
        }
    }

    /**
     * Build the optimized binary operation that will produce the modulo of two XVM primitive types
     * (T % T -> T).
     *
     * <p>Each type may be represented by one or more Java primitive types stored on the stack.
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the identifier of the register containing the operation argument
     */
    default void buildXvmPrimitiveMod(BuildContext bctx,
                                      CodeBuilder  code,
                                      RegisterInfo regTarget,
                                      int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongMod(bctx, code, regTarget, nArgId);
            case "Dec128"            -> buildDecimalBinary(bctx, code, regTarget, nArgId, "$mod");
            default ->
                    throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized unary operation that will produce negative of a primitive type (-T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveNeg(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        switch (regTarget.getSingleUnderlyingName()) {
        case "Float8e4", "Float8e5":
            // an FP8 value is carried as its encoding, so negation just flips the sign bit
            code.loadConstant((int) Byte.MIN_VALUE).ixor();
            return;
        case "Float16", "BFloat16":
            // flip the sign bit and its extension into the high 16 bits
            code.loadConstant((int) Short.MIN_VALUE).ixor();
            return;
        case "Dec32":
            code.loadConstant(Integer.MIN_VALUE).ixor();
            return;
        case "Dec64":
            code.loadConstant(Long.MIN_VALUE).lxor();
            return;
        }
        switch (regTarget.cd().descriptorString()) {
            case "I" -> {
                code.ineg();

                switch (regTarget.getSingleUnderlyingName()) {
                    case "Int8"  -> code.i2b();
                    case "Int16" -> code.i2s();
                    case "Int32" -> {}
                    case "UInt8", "UInt16", "UInt32"
                            -> bctx.throwUnsupported(code);
                    default -> throw new IllegalStateException("Unsupported type: "
                                + regTarget.getSingleUnderlyingName());
                }
            }
            case "J" -> code.lneg();
            case "F" -> code.fneg();
            case "D" -> code.dneg();
            default  -> throw new IllegalStateException("Unsupported carrier: " + regTarget.cd().descriptorString());
        }
    }

    /**
     * Build the optimized unary operation that will produce negative of a XVM primitive type
     * (-T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildXvmPrimitiveNeg(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128"       -> buildLongLongNeg(code, regTarget);
            case "UInt128"      -> bctx.throwUnsupported(code);
            case "Dec128"       -> buildDecimalNeg(code, regTarget);
            default             -> throw new IllegalStateException("Unsupported type: "
                                    + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will produce the product of two primitive types
     * from the stack (T * T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveMul(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        if (buildFPBinary(code, regTarget.type(), "$mul", CodeBuilder::fmul)) {
            return;
        }
        switch (regTarget.cd().descriptorString()) {
            case "I" -> Builder.adjustIntValue(code.imul(), regTarget.type());
            case "J" -> code.lmul();
            case "F" -> code.fmul();
            case "D" -> code.dmul();
            default  -> throw new IllegalStateException("Unsupported carrier: " + regTarget.cd().descriptorString());
        }
    }

    /**
     * Build the optimized binary operation that will produce the product of two XVM primitive types
     * (T * T -> T).
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the identifier of the register containing the operation argument
     */
    default void buildXvmPrimitiveMul(BuildContext bctx,
                                      CodeBuilder  code,
                                      RegisterInfo regTarget,
                                      int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongMul(bctx, code, regTarget, nArgId);
            case "Dec128"            -> buildDecimalBinary(bctx, code, regTarget, nArgId, "$mul");
            default                  -> throw new IllegalStateException("Unsupported type: "
                                        + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will logically OR two primitive types from the
     * stack (T | T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveOr(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        switch (regTarget.cd().descriptorString()) {
            case "I" -> {
                code.ior();
                Builder.adjustIntValue(code, regTarget.type());
            }
            case "Z" -> code.ior();
            case "J" -> code.lor();
            default  -> throw new IllegalStateException(
                    "Unsupported carrier: " + regTarget.cd().descriptorString());
        }
    }

    /**
     * Build the optimized binary operation that will logically OR two XVM primitive types
     * (T | T -> T).
     *
     * <p>Each type may be represented by one or more Java primitive types stored on the stack.
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the register containing the operation argument
     */
    default void buildXvmPrimitiveOr(BuildContext bctx,
                                     CodeBuilder  code,
                                     RegisterInfo regTarget,
                                     int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongOr(bctx, code, regTarget, nArgId);
            default -> throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will logically shift left a primitive type
     * ({@code T << T -> T}).
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx      the current build context
     * @param code      the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the identifier of the register containing the operation argument
     *
     * @return the result type
     */
    default TypeConstant buildJavaPrimitiveShl(BuildContext bctx,
                                               CodeBuilder  code,
                                               RegisterInfo regTarget,
                                               int          nArgId) {
        RegisterInfo regLoaded = regTarget.load(code);
        RegisterInfo regArg    = bctx.loadArgument(code, nArgId);
        if (regArg.cd().equals(CD_long)) {
            code.l2i();
        } else if (!regArg.cd().equals(CD_int)) {
            throw new IllegalArgumentException("Expected Int argument for shl operation but is "
                    + regArg.cd().displayName());
        }

        switch (regLoaded.cd().descriptorString()) {
            case "I" -> Builder.adjustIntValue(code.ishl(), regLoaded.type());
            case "J" -> code.lshl();
            default  -> throw new IllegalStateException("Unsupported carrier: " + regLoaded.cd().descriptorString());
        }
        return regLoaded.type();
    }

    /**
     * Build the optimized binary operation that will logically shift left a XVM primitive type
     * ({@code T << T -> T}).
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the identifier of the register containing the operation argument
     */
    default void buildXvmPrimitiveShl(BuildContext bctx,
                                      CodeBuilder  code,
                                      RegisterInfo regTarget,
                                      int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongShl(bctx, code, regTarget, nArgId);
            default -> throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will logically shift right a XVM primitive type
     * (T >> T -> T).
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the identifier of the register containing the operation argument
     */
    default void buildXvmPrimitiveShr(BuildContext bctx,
                                      CodeBuilder  code,
                                      RegisterInfo regTarget,
                                      int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128"  -> buildLongLongShr(bctx, code, regTarget, nArgId, false);
            case "UInt128" -> buildLongLongShr(bctx, code, regTarget, nArgId, true);
            default -> throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will logically unsigned shift right a XVM
     * primitive type (T >>> T -> T).
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the identifier of the register containing the operation argument
     */
    default void buildXvmPrimitiveUnsignedShr(BuildContext bctx,
                                              CodeBuilder  code,
                                              RegisterInfo regTarget,
                                              int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongShr(bctx, code, regTarget, nArgId, true);
            default -> throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will logically shift right a primitive type
     * (T >> T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the identifier of the register containing the operation argument
     *
     * @return the type of the result of the operation
     */
    default TypeConstant buildJavaPrimitiveShr(BuildContext bctx,
                                               CodeBuilder  code,
                                               RegisterInfo regTarget,
                                               int          nArgId) {
        RegisterInfo regLoaded = regTarget.load(code);
        RegisterInfo regArg    = bctx.loadArgument(code, nArgId);
        boolean      fUnsigned = regLoaded.getSingleUnderlyingName().charAt(0) == 'U';
        return buildJavaPrimitiveShr(bctx, code, regLoaded, regArg, fUnsigned);
    }

    /**
     * Build the optimized binary operation that will logically perform an unsigned shift right
     * of a primitive type (T >>> T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the identifier of the register containing the operation argument
     *
     * @return the type of the result of the operation
     */
    default TypeConstant buildJavaPrimitiveUnsignedShr(BuildContext bctx,
                                                       CodeBuilder  code,
                                                       RegisterInfo regTarget,
                                                       int          nArgId) {
        RegisterInfo regLoaded = regTarget.load(code);

        switch (regTarget.getSingleUnderlyingName()) {
            case "Int8", "UInt8"   -> code.sipush(0xFF).iand();
            case "Int16", "UInt16" -> code.ldc(0xFFFF).iand();
        }

        RegisterInfo regArg = bctx.loadArgument(code, nArgId);
        return buildJavaPrimitiveShr(bctx, code, regLoaded, regArg, true);
    }

    /**
     * Build the optimized binary operation that will logically shift right a primitive type
     * either (T >> T -> T) for signed or (T >>> T -> T) for unsigned.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param regArg     the register containing the operation argument
     * @param fUnsigned  true if the operation is unsigned, false if signed
     *
     * @return the type of the result of the operation
     */
    default TypeConstant buildJavaPrimitiveShr(BuildContext bctx,
                                               CodeBuilder  code,
                                               RegisterInfo regTarget,
                                               RegisterInfo regArg,
                                               boolean      fUnsigned) {
        TypeConstant typeTarget = regTarget.type();

        switch (regArg.cd().descriptorString()) {
            case "I" -> {}
            case "J" -> code.l2i();
            default ->
                throw new IllegalArgumentException("Expected int argument for shr operation but is "
                        + regTarget.cd().displayName());
        }

        switch (regTarget.cd().descriptorString()) {
            case "I" -> {
                if (fUnsigned) {
                    code.iushr();
                } else {
                    code.ishr();
                }
                Builder.adjustIntValue(code, typeTarget);
            }
            case "J" -> {
                if (fUnsigned) {
                    code.lushr();
                } else {
                    code.lshr();
                }
            }
            default  -> throw new IllegalStateException("Unsupported carrier: " + regTarget.cd().descriptorString());
        }

        return typeTarget;
    }

    /**
     * Build the optimized binary operation that will take two primitive types from the stack and
     * subtract one from the other (T - T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveSub(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        if (buildFPBinary(code, regTarget.type(), "$sub", CodeBuilder::fsub)) {
            return;
        }
        switch (regTarget.cd().descriptorString()) {
            case "I" -> Builder.adjustIntValue(code.isub(), regTarget.type());
            case "J" -> code.lsub();
            case "F" -> code.fsub();
            case "D" -> code.dsub();
            default  -> throw new IllegalStateException("Unsupported carrier: " + regTarget.cd().descriptorString());
        }
    }

    /**
     * Build the optimized binary operation that will subtract one XVM primitive type from another
     * (T - T -> T).
     *
     * <p>Each type may be represented by one or more Java primitive types.
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the register containing the operation argument
     */
    default void buildXvmPrimitiveSub(BuildContext bctx,
                                      CodeBuilder  code,
                                      RegisterInfo regTarget,
                                      int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongSub(bctx, code, regTarget, nArgId);
            case "Dec128"            -> buildDecimalBinary(bctx, code, regTarget, nArgId, "$sub");
            default -> throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }

    /**
     * Build the optimized binary operation that will take two primitive types from the stack and
     * subtract one from the other (T ^ T -> T).
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     */
    default void buildJavaPrimitiveXor(BuildContext bctx, CodeBuilder code, RegisterInfo regTarget) {
        switch (regTarget.cd().descriptorString()) {
            case "I" -> Builder.adjustIntValue(code.ixor(), regTarget.type());
            case "Z" -> code.ixor();
            case "J" -> code.lxor();
            default  -> throw new IllegalStateException("Unsupported carrier: " + regTarget.cd().descriptorString());
        }
    }

    /**
     * Build the optimized binary operation that will logically XOR two XVM primitive types
     * (T ^ T -> T).
     *
     * <p>Each type may be represented by one or more Java primitive types stored on the stack.
     *
     * <p>Neither the target nor argument should have been loaded to the stack.
     *
     * @param bctx       the current build context
     * @param code       the code builder to add the op codes to
     * @param regTarget  the register containing the target of the operation
     * @param nArgId     the register containing the operation argument
     */
    default void buildXvmPrimitiveXor(BuildContext bctx,
                                      CodeBuilder  code,
                                      RegisterInfo regTarget,
                                      int          nArgId) {
        switch (regTarget.getSingleUnderlyingName()) {
            case "Int128", "UInt128" -> buildLongLongXor(bctx, code, regTarget, nArgId);
            default -> throw new IllegalStateException("Unsupported type: " + regTarget.type().getValueString());
        }
    }
}
