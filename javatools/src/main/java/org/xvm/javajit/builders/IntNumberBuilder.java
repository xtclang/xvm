package org.xvm.javajit.builders;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;

import java.lang.constant.ClassDesc;

import java.util.Collection;

import java.util.function.BiConsumer;

import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.PropertyInfo;

import org.xvm.javajit.Builder;
import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.JitTypeDesc;
import org.xvm.javajit.TypeSystem;

import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;

/**
 * The builder for IntNumber types.
 */
public class IntNumberBuilder extends NumberBuilder {

    public IntNumberBuilder(TypeSystem typeSystem, TypeSystem.Artifact art, ClassModel model) {
        super(typeSystem, art, model);
    }

    @Override
    protected Collection<PropertyInfo> getProperties() {
        return pool().typeIntNumber().ensureTypeInfo().getProperties().values();
    }

    @Override
    protected BiConsumer<CodeBuilder, JitMethodDesc> getPropertyCodeGenerator(String jitName) {
        return switch (jitName) {
            case "leftmostBit"             -> this::generateLeftmostBitGet;
            case "rightmostBit"            -> this::generateRightmostBitGet;
            case "leadingZeroCount"        -> this::generateLeadingZeroCountGet;
            case "trailingZeroCount"       -> this::generateTrailingZeroCountGet;
            default -> super.getPropertyCodeGenerator(jitName);
        };
    }

    @Override
    protected BiConsumer<CodeBuilder, JitMethodDesc> getMethodCodeGenerator(String jitName) {
        return switch (jitName) {
            case "and", "or", "xor" ->
                    (code, jmd) -> generateBinaryBitwise(code, jmd, jitName);

            case "not" ->
                    this::generateNot;

            default ->
                    super.getMethodCodeGenerator(jitName);
        };
    }

    @Override
    protected boolean useNaturalImplementation(MethodInfo method) {
        String name = method.getJitIdentity().getName();

        // toString() intentionally uses the native primitive implementations; the natural
        // Stringable method allocates a StringBuffer and formats the value through appendTo()

        // TODO: remove the native UInt* estimateStringLength() implementations once the generic
        //       calculateStringSize() preserves its specialized IntType[] instead of Object[]
        return name.equals("add")                  ||
               name.equals("appendTo")             ||
               name.equals("estimateStringLength") ||
               name.equals("mul")                  ||
               name.equals("neg")                  ||
               name.equals("pow")                  ||
               name.equals("toChar")               ||
               super.useNaturalImplementation(method);
    }

    // ----- properties ----------------------------------------------------------------------------

    /**
     * Assemble an optimized static implementation of "leftmostBit$get$p()".
     *
     * <p>{@code return Integer.highestOneBit(value);}
     */
    protected void generateLeftmostBitGet(CodeBuilder code, JitMethodDesc jmd) {
        if (thisType.isJavaPrimitive()) {
            ClassDesc cd   = JitTypeDesc.requireJavaPrimitive(thisType);
            int       slot = code.parameterSlot(0);

            switch (cd.descriptorString()) {
                case "I", "S", "B", "Z":
                    code.iload(slot);
                    switch (thisType.getSingleUnderlyingClass(false).getName()) {
                        case "Nibble"          -> code.ldc(0x0F).iand();
                        case "Int8", "UInt8"   -> code.ldc(0xFF).iand();
                        case "Int16", "UInt16" -> code.ldc(0xFFFF).iand();
                    }
                    code.invokestatic(CD_JavaInteger, "highestOneBit", md(CD_int, CD_int));
                    Builder.adjustIntValue(code, thisType);
                    break;
                case "J":
                    code.lload(slot)
                        .invokestatic(CD_JavaLong, "highestOneBit", md(CD_long, CD_long));
                    break;
                default:
                    throw new IllegalStateException();
            }
            addPrimitiveReturn(code, jmd);
        } else if (thisType.isXvmPrimitive()) {
            String name = thisType.getSingleUnderlyingClass(false).getName();
            switch (name) {
                case "Int128", "UInt128":
                    int   slotLow  = code.parameterSlot(0);
                    int   slotHigh = code.parameterSlot(1);
                    Label labelLow = code.newLabel();

                    // get the high bits first
                    code.lconst_0()
                        .lload(slotHigh)
                        .dup2()
                        .lconst_0()
                        .lcmp()
                        .ifeq(labelLow)
                        .invokestatic(CD_JavaLong, "highestOneBit", md(CD_long, CD_long));
                    addPrimitiveReturn(code, jmd);

                    // high value is zero, check the low value
                    code.labelBinding(labelLow)
                        // the long zero and duplicated high bits will be on the stack, pop them
                        .pop2()
                        .pop2()
                        // get and return the highestOneBit for the low value
                        .lload(slotLow)
                        .invokestatic(CD_JavaLong, "highestOneBit", md(CD_long, CD_long))
                        .lconst_0();
                    addPrimitiveReturn(code, jmd);
                    break;
                default:
                    throw unsupportedXvmPrimitive();
            }
        } else {
            throw unsupportedNumber();
        }
    }

    /**
     * Assemble an optimized static implementation of "rightmostBit$get$p()".
     *
     * <p>{@code return Integer.lowestOneBit(value);}
     */
    protected void generateRightmostBitGet(CodeBuilder code, JitMethodDesc jmd) {
        if (thisType.isJavaPrimitive()) {
            ClassDesc cd   = JitTypeDesc.requireJavaPrimitive(thisType);
            int       slot = code.parameterSlot(0);

            switch (cd.descriptorString()) {
                case "I", "S", "B", "Z":
                    code.iload(slot)
                        .invokestatic(CD_JavaInteger, "lowestOneBit", md(CD_int, CD_int));
                    Builder.adjustIntValue(code, thisType);
                    break;
                case "J":
                    code.lload(slot)
                        .invokestatic(CD_JavaLong, "lowestOneBit", md(CD_long, CD_long));
                    break;
                default:
                    throw new IllegalStateException();
            }
            addPrimitiveReturn(code, jmd);
        } else if (thisType.isXvmPrimitive()) {
            String name = thisType.getSingleUnderlyingClass(false).getName();
            switch (name) {
                case "Int128", "UInt128":
                    int   slotLow   = code.parameterSlot(0);
                    int   slotHigh  = code.parameterSlot(1);
                    Label labelHigh = code.newLabel();

                    // get the low bits first
                    code.lload(slotLow)
                        .invokestatic(CD_JavaLong, "lowestOneBit", md(CD_long, CD_long))
                        .dup2()           // duplicate the low result
                        .lconst_0()       // load zero
                        .lcmp()           // compare result to zero
                        .ifeq(labelHigh); // if zero, do the high value

                        code.lconst_0();
                        addPrimitiveReturn(code, jmd);

                    // duplicated low result on the stack is zero, check the high value
                    code.labelBinding(labelHigh)
                        .lload(slotHigh)
                        .invokestatic(CD_JavaLong, "lowestOneBit", md(CD_long, CD_long));
                    addPrimitiveReturn(code, jmd);
                    break;
                default:
                    throw unsupportedXvmPrimitive();
            }
        } else {
            throw unsupportedNumber();
        }
    }

    /**
     * Count the zero bits of a 128-bit value, which is carried as two longs. The count comes from
     * the word the bits are counted from first; only if that word contributes a full 64 does the
     * other word need to be looked at, and then the two counts add.
     *
     * @param sMethod    the {@code java.lang.Long} counting method
     * @param slotFirst  the slot of the word the count starts from
     * @param slotSecond the slot of the word that only matters when the first is all zeroes
     */
    private void generate128ZeroCount(CodeBuilder code, String sMethod,
                                      int slotFirst, int slotSecond) {
        Label second = code.newLabel();
        code.lload(slotFirst)
            .invokestatic(CD_JavaLong, sMethod, md(CD_int, CD_long))
            .dup()                  // keep the count, it is the addend if the word was all zeroes
            .loadConstant(64)
            .if_icmpeq(second)
            .i2l()                  // the bits are in this word, so this count is the answer
            .lreturn()
            .labelBinding(second)
            .lload(slotSecond)
            .invokestatic(CD_JavaLong, sMethod, md(CD_int, CD_long))
            .iadd()                 // the duplicated 64 plus this word's count
            .i2l()
            .lreturn();
    }

    /**
     * Assemble an optimized static implementation of "leadingZeroCount$get$p()".
     *
     * <p>{@code return Integer.numberOfLeadingZeros(value, bitLength);}
     */
    protected void generateLeadingZeroCountGet(CodeBuilder code, JitMethodDesc jmd) {
        if (thisType.isJavaPrimitive()) {
            ClassDesc cd = JitTypeDesc.requireJavaPrimitive(thisType);

            int slot      = code.parameterSlot(0);
            int bitLength = getBitLength();

            switch (cd.descriptorString()) {
                case "I", "S", "B", "Z":
                    Label labelEnd = code.newLabel();
                    int   adjust   = 32 - bitLength;
                    code.iload(slot)
                        .invokestatic(CD_JavaInteger, "numberOfLeadingZeros", md(CD_int, CD_int))
                        .dup()
                        .ifeq(labelEnd)
                        .loadConstant(adjust)
                        .isub()
                        .labelBinding(labelEnd)
                        .i2l()
                        .lreturn();
                    break;
                case "J":
                    code.lload(slot)
                        .invokestatic(CD_JavaLong, "numberOfLeadingZeros", md(CD_int, CD_long))
                        .i2l()
                        .lreturn();
                    break;
                default:
                    throw new IllegalStateException();
            }
        } else if (thisType.isXvmPrimitive()) {
            String name = thisType.getSingleUnderlyingClass(false).getName();
            switch (name) {
                case "Int128", "UInt128":
                    // leading zeroes are in the high word unless it is entirely zero
                    generate128ZeroCount(code, "numberOfLeadingZeros",
                            code.parameterSlot(1), code.parameterSlot(0));
                    break;
                default:
                    throw unsupportedXvmPrimitive();
            }
        } else {
            throw unsupportedNumber();
        }
    }

    /**
     * Assemble an optimized static implementation of "trailingZeroCount$get$p()".
     *
     * <p>{@code return Integer.numberOfTrailingZeros(value, bitLength);}
     */
    protected void generateTrailingZeroCountGet(CodeBuilder code, JitMethodDesc jmd) {
        if (thisType.isJavaPrimitive()) {
            ClassDesc cd = JitTypeDesc.requireJavaPrimitive(thisType);

            int bitLength = getBitLength();
            int slot      = code.parameterSlot(0);

            switch (cd.descriptorString()) {
                case "I", "S", "B", "Z":
                    Label labelEnd = code.newLabel();
                    code.iload(slot)
                        .invokestatic(CD_JavaInteger, "numberOfTrailingZeros", md(CD_int, CD_int))
                        .dup()
                        .loadConstant(32)
                        .if_icmpne(labelEnd)
                        .pop()
                        .loadConstant(bitLength)
                        .labelBinding(labelEnd)
                        .i2l()
                        .lreturn();
                    break;
                case "J":
                    code.lload(slot)
                        .invokestatic(CD_JavaLong, "numberOfTrailingZeros", md(CD_int, CD_long))
                        .i2l()
                        .lreturn();
                    break;
                default:
                    throw new IllegalStateException();
            }
        } else if (thisType.isXvmPrimitive()) {
            String name = thisType.getSingleUnderlyingClass(false).getName();
            switch (name) {
                case "Int128", "UInt128":
                    // trailing zeroes are in the low word unless it is entirely zero
                    generate128ZeroCount(code, "numberOfTrailingZeros",
                            code.parameterSlot(0), code.parameterSlot(1));
                    break;
                default:
                    throw unsupportedXvmPrimitive();
            }
        } else {
            throw unsupportedNumber();
        }
    }

    // ----- methods -------------------------------------------------------------------------------

    /**
     * Assemble optimized static implementations of "and$p(IntNumber)", "or$p(IntNumber)", and
     * "xor$p(IntNumber)".
     *
     * <p>{@code and(that) -> value & that;}
     * {@code or(that)  -> value | that;}
     * {@code xor(that) -> value ^ that;}
     */
    protected void generateBinaryBitwise(CodeBuilder code, JitMethodDesc jmd, String jitName) {
        assert jmd.optimizedMD.returnType().isPrimitive();

        int valueCount = jmd.optimizedCtx();
        int thatIndex  = jmd.getOptimizedParamIndex(0);
        for (int i = 0; i < valueCount; i++) {
            ClassDesc valueCD = jmd.optimizedParams[i].cd;
            assert valueCD.equals(jmd.optimizedParams[thatIndex + i].cd);

            load(code, valueCD, code.parameterSlot(i));
            load(code, valueCD,
                    code.parameterSlot(jmd.getImplicitParamCount() + thatIndex + i));

            boolean wide = Builder.toTypeKind(valueCD).slotSize() == 2;
            switch (jitName) {
            case "and":
                if (wide) {
                    code.land();
                } else {
                    code.iand();
                }
                break;

            case "or":
                if (wide) {
                    code.lor();
                } else {
                    code.ior();
                }
                break;

            case "xor":
                if (wide) {
                    code.lxor();
                } else {
                    code.ixor();
                }
                break;

            default:
                throw new IllegalArgumentException(jitName);
            }
        }

        addPrimitiveReturn(code, jmd);
    }

    /**
     * Assemble an optimized static implementation of "not$p()".
     *
     * <p>{@code return ~value;}
     */
    protected void generateNot(CodeBuilder code, JitMethodDesc jmd) {
        assert jmd.optimizedMD.returnType().isPrimitive();

        int valueCount = jmd.optimizedCtx();
        for (int i = 0; i < valueCount; i++) {
            ClassDesc valueCD = jmd.optimizedParams[i].cd;
            load(code, valueCD, code.parameterSlot(i));
            if (Builder.toTypeKind(valueCD).slotSize() == 2) {
                code.ldc(-1L)
                    .lxor();
            } else {
                code.iconst_m1()
                    .ixor();
                Builder.adjustIntValue(code, thisType);
            }
        }

        addPrimitiveReturn(code, jmd);
    }

    /**
     * @return the exception to throw for a multi-slot XVM primitive this builder cannot handle
     */
    private UnsupportedOperationException unsupportedXvmPrimitive() {
        return new UnsupportedOperationException("Unsupported XVM primitive number " + thisType);
    }

    /**
     * @return the exception to throw for a number type this builder cannot handle at all
     */
    private UnsupportedOperationException unsupportedNumber() {
        return new UnsupportedOperationException("Unsupported number type: " + thisType);
    }
}
