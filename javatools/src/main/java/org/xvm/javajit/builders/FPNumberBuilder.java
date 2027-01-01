package org.xvm.javajit.builders;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import java.util.Collection;

import java.util.function.BiConsumer;

import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.PropertyInfo;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.JitTypeDesc;
import org.xvm.javajit.NumberSupport;
import org.xvm.javajit.TypeSystem;

import org.xvm.javajit.annotations.JitGenerated;

import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_double;
import static java.lang.constant.ConstantDescs.CD_float;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;

/**
 * The builder for FPNumber types.
 */
public class FPNumberBuilder extends NumberBuilder {

    public FPNumberBuilder(TypeSystem typeSystem, TypeSystem.Artifact art, ClassModel model) {
        super(typeSystem, art, model);
    }

    /**
     * Give the native FloatN and DecN parsers a stable entry point to the virtual Bit[] constructor.
     */
    public static class BitArrayConstructor implements JitGenerated.Generator<MethodModel> {
        @Override
        public void generate(AugmentingBuilder builder, MethodModel method, ClassBuilder cb) {
            TypeConstant   type = builder.getThisType();
            MethodConstant ctor = type.ensureTypeInfo().findConstructor(builder.pool().typeBitArray());
            cb.withMethodBody(method.methodName().stringValue(), method.methodTypeSymbol(),
                    method.flags().flagsMask(), code -> {
                builder.callNew(null, code, type, ctor, _ -> code.aload(1), 0);
                code.areturn();
            });
        }
    }

    @Override
    protected Collection<PropertyInfo> getProperties() {
        return pool().typeFPNumber().ensureTypeInfo().getProperties().values();
    }

    @Override
    protected BiConsumer<CodeBuilder, JitMethodDesc> getPropertyCodeGenerator(String jitName) {
        if (art.CD().equals(CD_Float128)) {
            switch (jitName) {
            case "exponent", "significand", "finite":
                return fpCall(jitName, Context.None);
            case "infinity":
                return fpCall("infinite", Context.None);
            case "NaN":
                return fpCall("nan", Context.None);
            }
        }
        if (thisType.isA(pool().typeDecFPNumber())) {
            // Decimal values have a combination field and a densely packed significand.
            switch (jitName) {
            case "precision", "exponent", "significand", "significandBitLength":
                return fpCall(jitName, Context.AfterReceiver);
            }
        }
        return switch (jitName) {
            case "finite"   -> (code, jmd) -> loadPredicate(code, "$finite", "isFinite").ireturn();
            case "infinity" -> (code, jmd) -> loadPredicate(code, "$infinity", "isInfinite").ireturn();
            case "NaN"      -> (code, jmd) -> loadPredicate(code, "$NaN", "isNaN").ireturn();

            case "exponent"             -> this::generateExponentGet;
            case "exponentBitLength"    -> this::generateExponentBitLengthGet;
            case "precision"            -> this::generatePrecisionGet;
            case "radix"                -> this::generateRadixGet;
            case "significand"          -> this::generateSignificandGet;
            case "significandBitLength" -> this::generateSignificandBitLengthGet;
            default -> super.getPropertyCodeGenerator(jitName);
        };
    }

    @Override
    protected BiConsumer<CodeBuilder, JitMethodDesc> getMethodCodeGenerator(String jitName) {
        if (jitName.equals("abs")) {
            return this::generateMagnitudeGet;
        }

        if (art.CD().equals(CD_Float128)) {
            return switch (jitName) {
                case "add", "sub", "mul", "div", "mod" -> fpCall(jitName, Context.First);
                case "neg", "split", "remainder", "divrem", "round", "floor", "ceil", "scaleByPow",
                     "nextUp", "nextDown", "sqrt", "cbrt" ->
                    fpCall(jitName, Context.AfterReceiver);
                default -> super.getMethodCodeGenerator(jitName);
            };
        }

        boolean fp8     = art.CD().equals(CD_Float8e4) || art.CD().equals(CD_Float8e5);
        boolean decimal = thisType.isA(pool().typeDecFPNumber());
        if (fp8 || decimal) {
            boolean wide = art.CD().equals(CD_Dec128);
            // FP8 and decimal arithmetic operate directly on the encoded values. Dec128 needs
            // Ctx to return its high word. The arithmetic opcodes take that argument first.
            return switch (jitName) {
                case "add", "sub", "mul", "div", "mod", "neg" ->
                    fpCall(jitName, wide ? Context.First : Context.None);

                case "remainder", "pow", "floor", "ceil", "scaleByPow", "nextUp", "nextDown",
                     "sqrt", "cbrt", "exp", "log", "log2", "log10", "sin", "cos", "tan", "asin",
                     "acos", "atan", "atan2", "sinh", "cosh", "tanh", "asinh", "acosh", "atanh",
                     "deg2rad", "rad2deg" ->
                    fpCall(jitName, wide ? Context.AfterReceiver : Context.None);

                case "round", "split", "divrem" ->
                    fpCall(jitName, Context.AfterReceiver);

                case "equals" -> fpCall(jitName, Context.None);

                default -> super.getMethodCodeGenerator(jitName);
            };
        }

        return switch (jitName) {
            case "round" -> this::generateRound;
            case "floor" -> this::generateFloor;
            case "ceil"  -> this::generateCeil;
            default      -> super.getMethodCodeGenerator(jitName);
        };
    }

    /**
     * Placement of Ctx in the static helper's parameter list.
     */
    private enum Context {
        None, First, AfterReceiver
    }

    /**
     * Call the primitive implementation by its Ecstasy name, independent of the generated
     * overload suffix.
     */
    private BiConsumer<CodeBuilder, JitMethodDesc> fpCall(String name, Context context) {
        return (code, jmd) -> {
            MethodTypeDesc md  = jmd.optimizedMD;
            int            ctx = jmd.optimizedCtx();
            if (context == Context.First) {
                code.aload(code.parameterSlot(ctx));
            }
            for (int i = 0; i < md.parameterCount(); ++i) {
                if (context == Context.AfterReceiver || i != ctx) {
                    load(code, md.parameterType(i), code.parameterSlot(i));
                }
            }
            if (context != Context.AfterReceiver) {
                md = md.dropParameterTypes(ctx, ctx + 1);
                if (context == Context.First) {
                    md = md.insertParameterTypes(0, CD_Ctx);
                }
            }
            code.invokestatic(art.CD(), "$" + name, md);
            addReturn(code, md.returnType());
        };
    }

    @Override
    protected void throwInvalidArraySize(CodeBuilder code, int ctxSlot) {
        throwOutOfBounds(code, "", ctxSlot);
    }

    @Override
    protected void convertConstructorBits(CodeBuilder code) {
        String name = thisType.getSingleUnderlyingClass(false).getName();
        switch (name) {
        case "Float8e4", "Float8e5" -> code.l2i().i2b();
        case "Float16", "BFloat16" -> code.l2i().i2s();
        case "Float32" -> code.l2i()
                .invokestatic(CD_JavaFloat, "intBitsToFloat", md(CD_float, CD_int));
        case "Float64" -> code.invokestatic(CD_JavaDouble, "longBitsToDouble", md(CD_double, CD_long));
        case "Dec32"   -> code.l2i();
        case "Dec64"   -> {}
        default -> throw new UnsupportedOperationException("Unsupported FP type " + name);
        }
    }

    @Override
    protected void loadRawBits(CodeBuilder code, JitMethodDesc jmd, int index) {
        int slot = code.parameterSlot(index);
        switch (thisType.getSingleUnderlyingClass(false).getName()) {
        case "Float32" -> code.fload(slot)
                .invokestatic(CD_JavaFloat, "floatToRawIntBits", MD_F2I).i2l();
        case "Float64" -> code.dload(slot)
                .invokestatic(CD_JavaDouble, "doubleToRawLongBits", MD_D2L);
        default -> super.loadRawBits(code, jmd, index); // FP8 and decimals already hold the bits
        }
    }

    // ----- properties ----------------------------------------------------------------------------

    @Override
    protected void generateNegativeGet(CodeBuilder code, JitMethodDesc jmd) {
        loadSignBit(code, jmd);
        code.ireturn();
    }

    /**
     * Load the sign bit even for negative zero and NaNs. The most significant word of the
     * receiver is the last parameter before Ctx.
     */
    private void loadSignBit(CodeBuilder code, JitMethodDesc jmd) {
        int index = jmd.optimizedCtx() - 1;
        int slot  = code.parameterSlot(index);
        switch (jmd.optimizedMD.parameterType(index).descriptorString()) {
        case "I" -> code.iload(slot).bipush(31).iushr();
        case "J" -> code.lload(slot).bipush(63).lushr().l2i();
        case "F" -> code.fload(slot).invokestatic(CD_JavaFloat, "floatToRawIntBits", MD_F2I)
                .bipush(31).iushr();
        case "D" -> code.dload(slot).invokestatic(CD_JavaDouble, "doubleToRawLongBits", MD_D2L)
                .bipush(63).lushr().l2i();
        default -> throw new IllegalStateException("Unsupported FP type " + thisType);
        }
    }

    /**
     * Decimal predicates have native accessors. For binary values call the classifier for the
     * encoded byte or the corresponding java.lang.Float or java.lang.Double method.
     */
    private CodeBuilder loadPredicate(CodeBuilder code, String fp8Name, String javaName) {
        ClassDesc cd = JitTypeDesc.requireJavaPrimitive(thisType);
        load(code, cd, code.parameterSlot(0));
        if (getBitLength() == 8) {
            return code.invokestatic(art.CD(), fp8Name, MD_FP8Predicate);
        }
        if (getBitLength() == 16) {
            NumberSupport.widenFloat16(code, thisType);
            cd = CD_float;
        }
        return code.invokestatic(cd.equals(CD_float) ? CD_JavaFloat : CD_JavaDouble,
                javaName, md(CD_boolean, cd));
    }

    @Override
    protected void generateMagnitudeGet(CodeBuilder code, JitMethodDesc jmd) {
        int slot = code.parameterSlot(0);
        switch (thisType.getSingleUnderlyingClass(false).getName()) {
        case "Float8e4", "Float8e5" -> code.iload(slot).bipush(0x7F).iand();
        case "BFloat16", "Float16" -> code.iload(slot).loadConstant(0x7FFF).iand();
        case "Float32" ->
            code.fload(slot).invokestatic(CD_JavaMath, "abs", md(CD_float, CD_float));
        case "Float64" ->
            code.dload(slot).invokestatic(CD_JavaMath, "abs", md(CD_double, CD_double));
        case "Dec32" -> code.iload(slot).loadConstant(Integer.MAX_VALUE).iand();
        case "Dec64" -> code.lload(slot).loadConstant(Long.MAX_VALUE).land();
        case "Float128", "Dec128" -> code.lload(slot)
                .lload(code.parameterSlot(1))
                .loadConstant(Long.MAX_VALUE)
                .land();
        default -> throw new UnsupportedOperationException("Unsupported FP type " + thisType);
        }
        generateMagnitudeReturn(code, jmd);
    }

    /**
     * Assemble an optimized static implementation of "exponentBitLength$get$p()".
     */
    protected void generateExponentBitLengthGet(CodeBuilder code, JitMethodDesc jmd) {
        long exp = getExponentLength();
        code.loadConstant(exp)
            .lreturn();
    }

    /**
     * Assemble an optimized static implementation of "precision$get$p()".
     */
    protected void generatePrecisionGet(CodeBuilder code, JitMethodDesc jmd) {
        long p = getSignificandLength() + 1;
        code.loadConstant(p)
            .lreturn();
    }

    /**
     * Assemble an optimized static implementation of "significandBitLength$get$p()".
     */
    protected void generateSignificandBitLengthGet(CodeBuilder code, JitMethodDesc jmd) {
        long p = getSignificandLength();
        code.loadConstant(p)
            .lreturn();
    }

    /**
     * Assemble an optimized static implementation of "exponent$get$p()".
     *
     * <p>{@code return Int64.valueOf((rawBits & exponentMask) >>> significandBitLength);}
     */
    protected void generateExponentGet(CodeBuilder code, JitMethodDesc jmd) {
        loadRawBits(code, jmd, 0);
        code.loadConstant(getSignificandLength())
            .lushr()
            .loadConstant((1L << getExponentLength()) - 1)
            .land();
        box(code, pool().typeInt64());
        code.areturn();
    }

    /**
     * Assemble an optimized static implementation of "significand$get$p()".
     *
     * <p>{@code return Int64.valueOf(rawBits & significandMask);}
     */
    protected void generateSignificandGet(CodeBuilder code, JitMethodDesc jmd) {
        loadRawBits(code, jmd, 0);
        code.loadConstant((1L << getSignificandLength()) - 1)
            .land();
        box(code, pool().typeInt64());
        code.areturn();
    }

    /**
     * @return the IEEE 754-2008 significand length for this type
     */
    protected int getSignificandLength() {
        return getBitLength() - getExponentLength() - 1;
    }

    /**
     * @return the IEEE 754-2008 exponent length for this type
     */
    protected int getExponentLength() {
        // IEEE 754 tables 3.5 and 3.6. Decimal properties count the exponent continuation bits.
        String name = thisType.getSingleUnderlyingClass(false).getName();
        return switch (name) {
            case "Float8e4"                     -> 4;
            case "Float8e5", "Float16"          -> 5;
            case "Dec32"                        -> 6;
            case "BFloat16", "Float32", "Dec64" -> 8;
            case "Float64"                      -> 11;
            case "Dec128"                       -> 12;
            case "Float128"                     -> 15;
            default -> throw new UnsupportedOperationException("Unsupported FP type " + name);
        };
    }

    /**
     * Assemble an optimized static implementation of "radix$get$p()".
     */
    protected void generateRadixGet(CodeBuilder code, JitMethodDesc jmd) {
        long radix = thisType.isA(pool().typeBinFPNumber()) ? 2L : 10L;
        code.loadConstant(radix)
            .lreturn();
    }

    // ----- methods -------------------------------------------------------------------------------

    @Override
    protected void generatePrimitiveCompare(CodeBuilder code, MethodTypeDesc md) {
        switch (thisType.getSingleUnderlyingClass(false).getName()) {
        case "Float16", "BFloat16" -> NumberSupport.widenFloat16Pair(code, thisType)
                .invokestatic(CD_JavaFloat, "compare", md(CD_int, CD_float, CD_float));
        case "Float32" -> code.invokestatic(CD_JavaFloat, "compare", md);
        case "Float64" -> code.invokestatic(CD_JavaDouble, "compare", md);
        default  -> code.invokestatic(art.CD(), XVM_PRIMITIVE_COMPARE, md);
        }
    }

    /**
     * Assemble an optimized static implementation of "round$p()".
     */
    protected void generateRound(CodeBuilder code, JitMethodDesc jmd) {
        generateBinaryRounding(code, jmd, null);
    }

    /**
     * Assemble an optimized static implementation of "floor$p()".
     */
    protected void generateFloor(CodeBuilder code, JitMethodDesc jmd) {
        generateBinaryRounding(code, jmd, "FLOOR");
    }

    /**
     * Assemble an optimized static implementation of "ceil$p()".
     */
    protected void generateCeil(CodeBuilder code, JitMethodDesc jmd) {
        generateBinaryRounding(code, jmd, "CEILING");
    }

    /**
     * Generate a rounding operation for a binary floating point type.
     */
    protected void generateBinaryRounding(CodeBuilder code, JitMethodDesc jmd, String mode) {
        ClassDesc valueCD = JitTypeDesc.requireJavaPrimitive(thisType);

        if (mode != null) {
            loadBinaryValueAsDouble(code, valueCD)
                .invokestatic(CD_JavaMath, mode.equals("FLOOR") ? "floor" : "ceil",
                    md(CD_double, CD_double));
            narrowDoubleToCarrier(code, valueCD);
            addPrimitiveReturn(code, jmd);
            return;
        }

        Label finite = code.newLabel();
        loadPredicate(code, "$finite", "isFinite").ifne(finite);
        load(code, valueCD, code.parameterSlot(0));
        addPrimitiveReturn(code, jmd);

        int param = jmd.getImplicitParamCount() + jmd.getOptimizedParamIndex(0);
        code.labelBinding(finite);
        loadBinaryValueAsDouble(code, valueCD)
            .aload(code.parameterSlot(param))
            .invokestatic(art.CD(), "$roundBinary", md(CD_double, CD_double, CD_Rounding));
        narrowDoubleToCarrier(code, valueCD);
        addPrimitiveReturn(code, jmd);
    }

    /**
     * Convert the double on the stack back to this type's primitive carrier.
     */
    protected CodeBuilder narrowDoubleToCarrier(CodeBuilder code, ClassDesc valueCD) {
        if (getBitLength() == 16) {
            return NumberSupport.narrowFloat16(code.d2f(), thisType);
        }
        if (valueCD.equals(CD_float)) {
            return code.d2f();
        }
        assert valueCD.equals(CD_double) : "unsupported \"double\" conversion: " + valueCD;
        return code;
    }

    /**
     * Load the primitive binary value as a double.
     */
    protected CodeBuilder loadBinaryValueAsDouble(CodeBuilder code, ClassDesc valueCD) {
        load(code, valueCD, code.parameterSlot(0));

        if (valueCD.equals(CD_double)) {
            return code;
        }
        if (getBitLength() == 16) {
            return NumberSupport.widenFloat16(code, thisType).f2d();
        }
        if (valueCD.equals(CD_float)) {
            return code.f2d();
        }
        throw new IllegalStateException("Unsupported binary FPNumber type " + thisType);
    }

    private static final ClassDesc CD_Rounding =
            ClassDesc.of("org.xtclang.ecstasy.numbers.FPNumber$Rounding");
}
