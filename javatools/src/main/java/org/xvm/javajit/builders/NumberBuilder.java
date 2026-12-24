package org.xvm.javajit.builders;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.PropertyInfo;
import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.JitTypeDesc;
import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.TypeSystem.Artifact;

import org.xvm.javajit.builders.AnnotationHelper.AnnotationConstructor;

import static java.lang.constant.ConstantDescs.CD_Double;
import static java.lang.constant.ConstantDescs.CD_Float;
import static java.lang.constant.ConstantDescs.CD_Integer;
import static java.lang.constant.ConstantDescs.CD_Long;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_double;
import static java.lang.constant.ConstantDescs.CD_float;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;
import static java.lang.constant.ConstantDescs.CD_short;

/**
 * The builder for Number types.
 */
public class NumberBuilder extends AugmentingBuilder {

    /**
     * The properties that this builder has generated code for.
     */
    protected final Set<String> generatedProperties = new HashSet<>();

    public NumberBuilder(TypeSystem typeSystem, Artifact art, ClassModel model) {
        super(typeSystem, art, model);
    }

    public static NumberBuilder builderFor(TypeSystem typeSystem, Artifact art, ClassModel model) {

        ConstantPool pool = typeSystem.pool();
        TypeConstant type = art.type();

        if (type.isA(pool.typeFPNumber())) {
            return new FPNumberBuilder(typeSystem, art, model);
        }

        if (type.isA(pool.typeIntNumber())) {
            if (type.isA(pool.typeIntN()) || type.isA(pool.typeUIntN())) {
                return new IntNBuilder(typeSystem, art, model);
            }
            return new IntNumberBuilder(typeSystem, art, model);
        }

        return new NumberBuilder(typeSystem, art, model);
    }

    @Override
    protected void assembleMethods(ClassBuilder classBuilder) {
        super.assembleMethods(classBuilder);
        if (thisType.isJitPrimitive()) {
            generateEquals(classBuilder);
            generateCompare(classBuilder);
        }
    }

    @Override
    protected void assembleProperties(ClassBuilder classBuilder) {
        if (thisType.isJitPrimitive()) {
            // for JIT primitives, we generate code for static primitive property accessor
            // methods and optional wrapper instance methods that call them
            for (PropertyInfo prop : getProperties()) {
                if (prop.isFormalType()) {
                    continue;
                }
                PropertyInfo actualProp = typeInfo.findProperty(prop.getName());
                assert actualProp != null;

                String jitName   = actualProp.ensureJitName(typeSystem);
                var    generator = getPropertyCodeGenerator(jitName);

                if (generator == null) {
                    TypeConstant  baseType = prop.getIdentity().getClassIdentity().getType();
                    JitMethodDesc jmd      = actualProp.getGetterJitDesc(typeSystem, thisType);
                    JitMethodDesc baseJmd  = prop.getGetterJitDesc(typeSystem, baseType);
                    if (!jmd.standardMD.equals(baseJmd.standardMD)) {
                        // naturally compiled covariant getters still need the base signature;
                        // e.g. Dec32.emax returns Int, while FPNumber.emax returns IntNumber
                        generatePrimitiveGetterWrapper(classBuilder, prop,
                                actualProp.ensureGetterJitMethodName(typeSystem), jmd);
                    }
                } else if (generatedProperties.add(jitName)) {
                    assemblePrimitivePropertyAccessor(classBuilder, actualProp, prop, generator);
                }
            }
        }
        super.assembleProperties(classBuilder);
    }

    @Override
    protected void assemblePropertyAccessor(ClassBuilder classBuilder, PropertyInfo prop,
                                            String jitName, JitMethodDesc jmd, boolean isGetter) {
        // do not generate code on JIT primitives for optimized property accessor methods
        // that this builder has already generated
        if (thisType.isJitPrimitive() && generatedProperties.contains(prop.getName())) {
            return;
        }
        super.assemblePropertyAccessor(classBuilder, prop, jitName, jmd, isGetter);
    }

    /**
     * @return the collection of "base" properties; overridden by subclasses
     */
    protected Collection<PropertyInfo> getProperties() {
        return pool().typeNumber().ensureTypeInfo().getProperties().values();
    }

    protected BiConsumer<CodeBuilder, JitMethodDesc> getPropertyCodeGenerator(String jitName) {
        return switch (jitName) {
            case "bitLength"  -> this::generateBitLengthGet;
            case "bits"       -> this::generateBitsGet;
            case "byteLength" -> this::generateByteLengthGet;
            case "finite"     -> this::generateFiniteGet;
            case "infinity"   -> this::generateInfinityGet;
            case "magnitude"  -> this::generateMagnitudeGet;
            case "NaN"        -> this::generateNaNGet;
            case "negative"   -> this::generateNegativeGet;
            case "sign"       -> this::generateSignGet;
            case "signed"     -> this::generateSignedGet;
            default           -> null;
        };
    }

    protected BiConsumer<CodeBuilder, JitMethodDesc> getMethodCodeGenerator(String jitName) {
        return switch (jitName) {
            case "abs" -> this::generateAbs;
            case "toBitArray",
                 "toByteArray",
                 "toNibbleArray" -> (code, jmd) -> generateToArray(code, jmd, jitName);
            default -> null;
        };
    }

    /**
     * Determine whether the specified primitive method is known to compile correctly from its
     * natural Ecstasy implementation. All Number methods that are not on this list need to
     * be automatically generated for every concrete Number class.
     */
    protected boolean useNaturalImplementation(MethodInfo method) {
        String name = method.getJitIdentity().getName();
        return name.equals("converterTo")    ||
               name.equals("fixedBitLength") ||
               name.equals("range")          ||
               name.equals("one")            ||
               name.equals("zero");
    }

    @Override
    public boolean shouldGenerate(IdentityConstant id) {
        if (thisType.isJitPrimitive() && id instanceof MethodConstant &&
                !(id.getNamespace() instanceof PropertyConstant)) {
            // property accessors are handled by assembleProperties()
            return true;
        }
        return super.shouldGenerate(id);
    }

    @Override
    protected void assembleMethod(ClassBuilder classBuilder, MethodInfo method,
                                  String jitName, JitMethodDesc jmd) {
        if (!thisType.isJitPrimitive()) {
            super.assembleMethod(classBuilder, method, jitName, jmd);
            return;
        }
        assembleGeneratedOrInherited(classBuilder, method, jitName, jmd);
    }

    /**
     * Assemble a method by generating its code, unless it is a case that has to keep the inherited
     * assembly: a property initializer, a natively implemented method, or one the type prefers to
     * implement naturally. A method with no generator gets an "unsupported" body.
     *
     * <p>Shared with {@link IntNBuilder}, which takes this path even though IntN is not a JIT
     * primitive and so would otherwise be turned away by {@link #assembleMethod} above.
     */
    protected void assembleGeneratedOrInherited(ClassBuilder classBuilder, MethodInfo method,
                                                String jitName, JitMethodDesc jmd) {
        if (method.getHead().getMethodStructure().isPropertyInitializer()) {
            super.assembleMethod(classBuilder, method, jitName, jmd);
            return;
        }

        String         methodName = jmd.isOptimized ? jitName + OPT : jitName;
        MethodTypeDesc md         = jmd.isOptimized ? jmd.optimizedMD : jmd.standardMD;
        if (isNativeMethod(methodName, md)) {
            super.assembleMethod(classBuilder, method, jitName, jmd);
            return;
        }

        if (useNaturalImplementation(method)) {
            super.assembleMethod(classBuilder, method, jitName, jmd);
            return;
        }

        BiConsumer<CodeBuilder, JitMethodDesc> generator = jmd.isPrimitivized()
                ? getMethodCodeGenerator(method.getJitIdentity().getName())
                : null;
        if (generator == null) {
            generator = (code, jmd_) -> generateUnsupported(code, jmd_, jitName);
        }
        assembleGeneratedMethod(classBuilder, method, jitName, jmd, generator);
    }

    /**
     * Generate a method for a JIT primitive and any routing methods required to call it.
     */
    protected void assembleGeneratedMethod(ClassBuilder classBuilder, MethodInfo method,
                                           String jitName, JitMethodDesc jmd,
                                           BiConsumer<CodeBuilder, JitMethodDesc> generator) {
        boolean        isOptimized = jmd.isOptimized;
        String         methodName  = isOptimized ? jitName + OPT : jitName;
        MethodTypeDesc md          = isOptimized ? jmd.optimizedMD : jmd.standardMD;
        boolean        isStatic    = isOptimized ? jmd.isOptimizedStatic : jmd.isStandardStatic;
        int            flags       = ClassFile.ACC_PUBLIC |
                (isStatic ? ClassFile.ACC_STATIC : 0);

        classBuilder.withMethodBody(methodName, md, flags,
                code -> generator.accept(code, jmd));

        if (isOptimized && !isNativeMethod(jitName, jmd.standardMD)) {
            assembleMethodWrapper(classBuilder, jitName, jmd);
        }

        if (jmd.isPrimitivized()) {
            TypeConstant  typeDeclared = method.getJitIdentity().getClassIdentity().getType();
            JitMethodDesc jmdDeclared  = method.getJitDesc(typeSystem, typeDeclared);
            if (jmdDeclared.isOptimized && !jmdDeclared.isOptimizedStatic &&
                    !isNativeMethod(jitName + OPT, jmdDeclared.optimizedMD)) {
                assembleOptimizedCap(classBuilder, jitName + OPT, jitName + OPT, jmdDeclared, jmd,
                        method.isConditionalReturn(typeInfo));
            }
        }
    }

    /**
     * Generate a placeholder method that throws Unsupported.
     */
    protected void generateUnsupported(CodeBuilder code, JitMethodDesc jmd, String jitName) {
        code.aload(code.parameterSlot(jmd.optimizedCtx()))
            .ldc(jitName)
            .invokestatic(CD_Exception, "$unsupported", mdx(CD_nException, CD_JavaString))
            .athrow();
    }

    /**
     * Return the primitive value currently on the stack.
     */
    protected void addPrimitiveReturn(CodeBuilder code, JitMethodDesc jmd) {
        int returnCount = jmd.optimizedReturns.length;
        int ctxSlot     = code.parameterSlot(jmd.optimizedCtx());
        for (int i = returnCount - 1; i > 0; i--) {
            storeToContext(code, jmd.optimizedReturns[i].cd,
                    jmd.optimizedReturns[i].altIndex, ctxSlot);
        }
        addReturn(code, jmd.optimizedMD.returnType());
    }

    @Override
    protected void assembleNew(ClassBuilder classBuilder, MethodInfo constructor, String jitName,
                               JitMethodDesc jmd, List<AnnotationConstructor> annoConstructors) {
        if (!thisType.isJitPrimitive()) {
            super.assembleNew(classBuilder, constructor, jitName, jmd, annoConstructors);
            return;
        }

        TypeConstant[] paramTypes = constructor.getSignature().getRawParams();
        if (paramTypes.length != 1) {
            // all other constructors require native new functions
            return;
        }

        ConstantPool pool        = pool();
        TypeConstant paramType   = paramTypes[0];
        boolean      isBitArray  = paramType.isA(pool.typeBitArray());
        boolean      isByteArray = paramType.isA(pool.typeByteArray());

        if (!isBitArray && !isByteArray) {
            // all other constructors require native new functions
            return;
        }

        assert !jmd.isOptimized && jmd.standardParams.length == 1;

        int       bitLength    = getBitLength();
        long      expectedSize = isBitArray ? bitLength : (bitLength + 7L) >>> 3;
        ClassDesc arrayCD      = jmd.standardParams[0].cd;

        classBuilder.withMethodBody(jitName, jmd.standardMD,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
            int   ctxSlot   = code.parameterSlot(jmd.standardCtx());
            int   arraySlot = code.parameterSlot(jmd.getImplicitParamCount());
            Label validSize = code.newLabel();

            code.aload(arraySlot)
                .aload(ctxSlot)
                .invokevirtual(CD_Array, "size$get$p", MD_xvmLong)
                .loadConstant(expectedSize)
                .lcmp()
                .ifeq(validSize);
            if (thisType.isA(pool.typeFPNumber())) {
                throwOutOfBounds(code, "", ctxSlot);
            } else {
                throwException(code, ClassDesc.of("org.xtclang.ecstasy.Assertion"), "", ctxSlot);
            }
            code.labelBinding(validSize);

            String name = thisType.getSingleUnderlyingClass(false).getName();
            switch (name) {
            case "Bit", "Nibble", "UInt8", "UInt16", "UInt32", "Dec32", "Int32":
                loadConstructorBits(code, ctxSlot, arraySlot, arrayCD, isBitArray, bitLength).l2i();
                break;

            case "Int8":
                loadConstructorBits(code, ctxSlot, arraySlot, arrayCD, isBitArray, bitLength)
                        .l2i()
                        .i2b();
                break;

            case "Int16":
                loadConstructorBits(code, ctxSlot, arraySlot, arrayCD, isBitArray, bitLength)
                        .l2i()
                        .i2s();
                break;

            case "Dec64", "Int64", "UInt64":
                loadConstructorBits(code, ctxSlot, arraySlot, arrayCD, isBitArray, bitLength);
                break;

            case "Dec128", "Int128", "UInt128":
                // the optimized representation places the low word before the high word
                loadConstructorLong(code, ctxSlot, arraySlot, arrayCD, isBitArray, 1, bitLength);
                loadConstructorLong(code, ctxSlot, arraySlot, arrayCD, isBitArray, 0, bitLength);
                break;

            case "Float8e4", "Float8e5":
                // an FP8 value is carried as its 8-bit encoding; just extract the byte
                loadConstructorBits(code, ctxSlot, arraySlot, arrayCD, isBitArray, bitLength).l2i();
                break;

            case "BFloat16":
                loadConstructorLong(code, ctxSlot, arraySlot, arrayCD, isBitArray, 0, bitLength)
                    .loadConstant(32)
                    .lushr()
                    .l2i()
                    .invokestatic(CD_JavaFloat, "intBitsToFloat", md(CD_float, CD_int));
                break;

            case "Float16":
                loadConstructorBits(code, ctxSlot, arraySlot, arrayCD, isBitArray, bitLength)
                        .l2i()
                        .i2s()
                        .invokestatic(CD_JavaFloat, "float16ToFloat", md(CD_float, CD_short));
                break;

            case "Float32":
                loadConstructorBits(code, ctxSlot, arraySlot, arrayCD, isBitArray, bitLength)
                        .l2i()
                        .invokestatic(CD_JavaFloat, "intBitsToFloat", md(CD_float, CD_int));
                break;

            case "Float64":
                loadConstructorBits(code, ctxSlot, arraySlot, arrayCD, isBitArray, bitLength)
                        .invokestatic(CD_JavaDouble, "longBitsToDouble", md(CD_double, CD_long));
                break;

            default:
                throw new UnsupportedOperationException("Unsupported number type " + name);
            }
            box(code, thisType);
            code.areturn();
        });
    }

    /**
     * Load a primitive Number constructor's representation with the value in the low bits.
     *
     * <p>{@link #loadConstructorLong} leaves the value in the high bits of the long, so a fixed-width
     * type has to shift it down by its own width subtracted from the 64 bits of the long. A 64-bit
     * type needs no shift.
     */
    private CodeBuilder loadConstructorBits(CodeBuilder code, int ctxSlot, int arraySlot,
                                     ClassDesc arrayCD, boolean isBitArray, int bitLength) {
        loadConstructorLong(code, ctxSlot, arraySlot, arrayCD, isBitArray, 0, bitLength);
        return bitLength < 64
                ? code.loadConstant(64 - bitLength).lushr()
                : code;
    }

    /**
     * Load a 64-bit segment of the representation supplied to a primitive Number constructor.
     */
    private CodeBuilder loadConstructorLong(CodeBuilder code, int ctxSlot, int arraySlot,
                                     ClassDesc arrayCD, boolean isBitArray, int index, int bitLength) {
        code.aload(arraySlot)
            .aload(ctxSlot)
            .loadConstant(index);

        MethodTypeDesc md;
        if (isBitArray) {
            md = mdx(CD_long, CD_int);
        } else {
            code.loadConstant(bitLength);
            md = mdx(CD_long, CD_int, CD_int);
        }
        return code.invokevirtual(arrayCD, "$toLong", md);
    }

    /**
     * Generate a static primitive property accessor for a property using the specified generator
     * function. Optionally generate an instance wrapper method that calls the static accessor.
     */
    protected void assemblePrimitivePropertyAccessor(ClassBuilder classBuilder, PropertyInfo prop,
            PropertyInfo declaredProp, BiConsumer<CodeBuilder, JitMethodDesc> generator) {

        JitMethodDesc jmd   = prop.getGetterJitDesc(typeSystem, thisType);
        String        name  = prop.ensureGetterJitMethodName(typeSystem);
        int           flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC;

        // we are dealing with JIT primitives, so we should be generating a static primitive
        // property accessor method
        assert jmd.isOptimized && jmd.isOptimizedStatic;

        generatePrimitiveGetterWrapper(classBuilder, declaredProp, name, jmd);

        if (isNativeMethod(name + OPT, jmd.optimizedMD)) {
            // the method has been manually coded so do not generate anything
            return;
        }
        classBuilder.withMethodBody(name + OPT, jmd.optimizedMD, flags,
                code -> generator.accept(code, jmd));
    }

    /**
     * Generate the primitive property getter wrapper method.
     *
     * <p>The generated method will be an instance method that calls the static primitive property
     * accessor method. The generated method would typically override the same instance method on
     * the superclass that defines the property.
     */
    protected void generatePrimitiveGetterWrapper(ClassBuilder classBuilder,
            PropertyInfo declaredProp, String methodName, JitMethodDesc jmd) {
        TypeConstant   parentType = declaredProp.getIdentity().getParentConstant().getType();
        JitMethodDesc  jmdWrapper = declaredProp.getGetterJitDesc(typeSystem, parentType);
        String         jitName    = jmdWrapper.isOptimized ? methodName + OPT : methodName;
        MethodTypeDesc md         = jmdWrapper.isOptimized
                                        ? jmdWrapper.optimizedMD
                                        : jmdWrapper.standardMD;

        if (isNativeMethod(jitName, md)) {
            // the method has been manually coded
            return;
        }

        ClassDesc CD_this = art.CD();
        ClassDesc cdRet   = md.returnType();
        int       flags   = ClassFile.ACC_PUBLIC;

        classBuilder.withMethodBody(jitName, md, flags, code -> {
            int ctxSlot = code.parameterSlot(jmdWrapper.isOptimized
                    ? jmdWrapper.optimizedCtx()
                    : jmdWrapper.standardCtx());

            code.aload(0);
            unbox(code, thisType);
            code.aload(ctxSlot);
            code.invokestatic(CD_this, methodName + OPT, jmd.optimizedMD);
            ClassDesc cdOptRet = jmd.optimizedMD.returnType();
            if (cdRet.equals(cdOptRet)) {
                addReturn(code, cdRet);
            } else {
                assert !cdRet.isPrimitive() && cdOptRet.isPrimitive();
                loadOptimizedReturnsToStack(code, jmd, ctxSlot);
                box(code, jmd.getOptimizedReturn(0).type);
                code.areturn();
            }
        });
    }

    /**
     * Assemble an optimized static implementation of "bits$get$p()".
     *
     * <p>{@code return ArrayᐸBitᐳ.$fromLongs(ctx, bitLength, rawBits);}
     */
    protected void generateBitsGet(CodeBuilder code, JitMethodDesc jmd) {
        long bitLength = getBitLength();

        // we will create an instance of ArrayᐸBitᐳ by calling the static helper method
        // $fromLongs the signature is ArrayᐸBitᐳ $fromLongs(Ctx ctx, long bitLength, long[] bits)

        // load the Ctx and bitLength parameters
        code.aload(code.parameterSlot(jmd.optimizedCtx()))
            .loadConstant(bitLength);

        // create an array of longs to hold each of the method parameters passed to
        // the bits$get$p method except the last Ctx param
        loadLongValues(code, jmd);

        // the populated long array is on the top of the stack
        // create the ArrayᐸBitᐳ and return it
        MethodTypeDesc mdFromLongs = mdx(CD_ArrayBit, CD_long, CD_long.arrayType());
        code.invokestatic(CD_ArrayBit, "$fromLongs", mdFromLongs)
            .areturn();
    }

    /**
     * Load the primitive Number representation as a Java long array.
     */
    protected void loadLongValues(CodeBuilder code, JitMethodDesc jmd) {
        int    bitLength = getBitLength();
        int    size      = jmd.optimizedCtx();
        String name      = thisType.getSingleUnderlyingClass(false).getName();

        code.loadConstant(size)
            .newarray(TypeKind.LONG);

        // the long[] is duplicated in the top stack slot
        // populate the array with the params converted to longs
        for (int i = 0; i < size; i++) {
            // duplicate the array on the stack and load the index to the stack
            code.dup()
                .loadConstant(i);
            // load the parameter, converting to a primitive long
            // optimized multi-segment values are low-first; array storage is high-first
            int       paramIndex = size == 1 ? i : size - i - 1;
            int       slot       = code.parameterSlot(paramIndex);
            ClassDesc cd         = jmd.optimizedParams[paramIndex].cd;
            switch (cd.descriptorString()) {
            case "I", "S", "B", "Z":
                code.iload(slot)
                    .i2l();
                break;
            case "J":
                code.lload(slot);
                break;
            case "F":
                code.fload(slot);
                if (name.equals("Float16")) {
                    code.invokestatic(CD_JavaFloat, "floatToFloat16", md(CD_short, CD_float))
                        .i2l();
                } else {
                    code.invokestatic(CD_JavaFloat, "floatToRawIntBits", md(CD_int, CD_float));
                    if (name.equals("BFloat16")) {
                        code.loadConstant(16)
                            .iushr();
                    }
                    code.i2l();
                }
                break;
            case "D":
                code.dload(slot)
                    .invokestatic(CD_JavaDouble, "doubleToRawLongBits", md(CD_long, CD_double));
                break;
            default:
                throw new IllegalStateException();
            }

            if (size == 1 && bitLength < Long.SIZE) {
                code.loadConstant(Long.SIZE - bitLength)
                    .lshl();
            }
            // store the long into the array
            code.lastore();
        }
    }

    // ----- properties ----------------------------------------------------------------------------

    /**
     * Assemble an optimized static implementation of "bitLength$get$p()".
     */
    protected void generateBitLengthGet(CodeBuilder code, JitMethodDesc jmd) {
        long bitLength = getBitLength();
        code.loadConstant(bitLength)
            .lreturn();
    }

    /**
     * Assemble an optimized static implementation of "byteLength$get$p()".
     */
    protected void generateByteLengthGet(CodeBuilder code, JitMethodDesc jmd) {
        long bitLength = getBitLength();
        code.loadConstant((bitLength + 7) / 8L)
            .lreturn();
    }

    /**
     * Assemble an optimized static implementation of "signed$get$p()".
     */
    protected void generateSignedGet(CodeBuilder code, JitMethodDesc jmd) {
        boolean signed = !thisType.isA(pool().typeUIntNumber());
        code.loadConstant(signed ? 1 : 0)
            .ireturn();
    }

    /**
     * Assemble an optimized static implementation of "sign$get$p()".
     *
     * <p>{@code return value == 0 ? Zero : value < 0 ? Negative : Positive;}
     */
    protected void generateSignGet(CodeBuilder code, JitMethodDesc jmd) {
        ConstantPool pool         = pool();
        TypeConstant typeSignum   = pool.ensureVirtualChildTypeConstant(pool.typeNumber(), "Signum");
        TypeConstant typePositive = pool.ensureVirtualChildTypeConstant(typeSignum, "Positive");
        TypeConstant typeNegative = pool.ensureVirtualChildTypeConstant(typeSignum, "Negative");
        TypeConstant typeZero     = pool.ensureVirtualChildTypeConstant(typeSignum, "Zero");
        ClassDesc    cdPositive   = JitTypeDesc.getJitClass(typeSystem, typePositive);
        ClassDesc    cdNegative   = JitTypeDesc.getJitClass(typeSystem, typeNegative);
        ClassDesc    cdZero       = JitTypeDesc.getJitClass(typeSystem, typeZero);

        boolean signed        = !thisType.isA(pool().typeUIntNumber());
        Label   labelZero     = code.newLabel();
        Label   labelPositive = code.newLabel();

        // generate ops to compare to zero, leaving the result is on the stack
        generateSignum(code, jmd);

        code.dup()
            .iconst_0()
            .if_icmpeq(labelZero); // the value is zero, jump to labelZero

        if (signed) {
            // type is signed so check for less than zero, else must be positive
            code.iconst_0()
                .if_icmpgt(labelPositive)
                .getstatic(cdNegative, Instance, cdNegative)
                .areturn();
        } else {
            // unsigned so must be positive, pop the dup of the compare result
            code.pop();
        }

        code.labelBinding(labelPositive)
            .getstatic(cdPositive, Instance, cdPositive)
            .areturn()
            .labelBinding(labelZero)
            .pop()
            .getstatic(cdZero, Instance, cdZero)
            .areturn();
    }

    /**
     * Assemble an optimized static implementation of "negative$get$p()".
     *
     * <p>{@code return value < 0;}
     */
    protected void generateNegativeGet(CodeBuilder code, JitMethodDesc jmd) {
        boolean unsigned = thisType.isA(pool().typeUIntNumber());
        Label   labelNeg = code.newLabel();

        if (unsigned) {
            // unsigned, cannot be negative
            code.iconst_0()
                .ireturn();
        }

        // generate ops to compare to zero, leaving the result is on the stack
        generateSignum(code, jmd);

        code.iconst_0()
            .if_icmplt(labelNeg)
            .iconst_0()
            .ireturn()
            .labelBinding(labelNeg)
            .iconst_1()
            .ireturn();
    }

    /**
     * Assemble the body shared by "finite$get$p()", "infinity$get$p()" and "NaN$get$p()". The three
     * differ only in which helper answers the question and in what the answer is for a type that is
     * not a binary FP number.
     *
     * @param sFP8      the predicate on the FP8 jitbridge class, which carries its 8-bit encoding
     * @param sJava     the corresponding java.lang.Float / java.lang.Double method
     * @param fDefault  the answer for a type that is not a binary FP number
     */
    private CodeBuilder generateBinaryFPPredicate(CodeBuilder code, String sFP8, String sJava,
                                                 boolean fDefault) {
        if (!thisType.isA(pool().typeBinFPNumber())) {
            return (fDefault ? code.iconst_1() : code.iconst_0()).ireturn();
        }

        String name      = thisType.getSingleUnderlyingClass(false).getName();
        int    paramSlot = code.parameterSlot(0);

        return switch (name) {
            case "Float8e4" -> code.iload(paramSlot)
                    .invokestatic(CD_Float8e4, sFP8, MD_FP8Predicate)
                    .ireturn();
            case "Float8e5" -> code.iload(paramSlot)
                    .invokestatic(CD_Float8e5, sFP8, MD_FP8Predicate)
                    .ireturn();
            case "BFloat16", "Float16", "Float32" -> code.fload(paramSlot)
                    .invokestatic(CD_Float, sJava, md(CD_boolean, CD_float))
                    .ireturn();
            case "Float64" -> code.dload(paramSlot)
                    .invokestatic(CD_Double, sJava, md(CD_boolean, CD_double))
                    .ireturn();
            default -> throw new UnsupportedOperationException("Unsupported Binary FP type: " + name);
        };
    }

    /**
     * Assemble an optimized static implementation of "finite$get$p()".
     *
     * <p>{@code return !isBinaryFP || Float.isFinite(value);}
     */
    protected void generateFiniteGet(CodeBuilder code, JitMethodDesc jmd) {
        generateBinaryFPPredicate(code, "$finite", "isFinite", true);
    }

    /**
     * Assemble an optimized static implementation of "infinity$get$p()".
     *
     * <p>{@code return isBinaryFP && Float.isInfinite(value);}
     */
    protected void generateInfinityGet(CodeBuilder code, JitMethodDesc jmd) {
        generateBinaryFPPredicate(code, "$infinity", "isInfinite", false);
    }

    /**
     * Assemble an optimized static implementation of "NaN$get$p()".
     *
     * <p>{@code return isBinaryFP && Float.isNaN(value);}
     */
    protected void generateNaNGet(CodeBuilder code, JitMethodDesc jmd) {
        generateBinaryFPPredicate(code, "$NaN", "isNaN", false);
    }

    /**
     * Assemble an optimized static implementation of "abs$p()".
     */
    protected void generateAbs(CodeBuilder code, JitMethodDesc jmd) {
        String name    = thisType.getSingleUnderlyingClass(false).getName();
        int    ctxSlot = code.parameterSlot(jmd.optimizedCtx());

        switch (name) {
        case "Int8":
            guardNotMinValue(code, ctxSlot, Byte.MIN_VALUE);
            break;

        case "Int16":
            guardNotMinValue(code, ctxSlot, Short.MIN_VALUE);
            break;

        case "Int32":
            guardNotMinValue(code, ctxSlot, Integer.MIN_VALUE);
            break;

        case "Int64":
            guardNotMinValue(code, ctxSlot, valid ->
                    code.lload(code.parameterSlot(0))
                        .loadConstant(Long.MIN_VALUE)
                        .lcmp()
                        .ifne(valid));
            break;

        case "Int128":
            // the most negative Int128 is the low word zero under a most negative high word
            guardNotMinValue(code, ctxSlot, valid ->
                    code.lload(code.parameterSlot(1))
                        .loadConstant(Long.MIN_VALUE)
                        .lcmp()
                        .ifne(valid)
                        .lload(code.parameterSlot(0))
                        .lconst_0()
                        .lcmp()
                        .ifne(valid));
            break;
        }

        generateMagnitudeGet(code, jmd);
    }

    /**
     * Guard abs() against a signed type's most negative value, whose absolute value is not
     * representable: throw "out of bounds" for it and fall through for anything else.
     *
     * @param minValue  the most negative value of a type carried in an int
     */
    private void guardNotMinValue(CodeBuilder code, int ctxSlot, int minValue) {
        guardNotMinValue(code, ctxSlot, valid ->
                code.iload(code.parameterSlot(0))
                    .loadConstant(minValue)
                    .if_icmpne(valid));
    }

    /**
     * Guard abs() against a signed type's most negative value.
     *
     * @param emitCompare  emits the comparison, which must jump to the supplied label for every
     *                     value that is not the most negative one
     */
    private void guardNotMinValue(CodeBuilder code, int ctxSlot, Consumer<Label> emitCompare) {
        Label valid = code.newLabel();
        emitCompare.accept(valid);
        throwOutOfBounds(code, "", ctxSlot);
        code.labelBinding(valid);
    }

    /**
     * Assemble an optimized static implementation of "magnitude$get$p()".
     *
     * <p>{@code return isUnsigned ? value : Math.abs(value);}
     */
    protected void generateMagnitudeGet(CodeBuilder code, JitMethodDesc jmd) {
        String    name      = thisType.getSingleUnderlyingClass(false).getName();
        int       paramSlot = code.parameterSlot(0);
        ClassDesc cdMath    = ClassDesc.of(Math.class.getName());

        switch (name) {
        case "Int8", "Int16", "Int32":
            code.iload(paramSlot)
                .invokestatic(cdMath, "abs", md(CD_int, CD_int));
            generateMagnitudeReturn(code, jmd);
            break;

        case "Bit", "Nibble", "UInt8", "UInt16", "UInt32":
            code.iload(paramSlot);
            generateMagnitudeReturn(code, jmd);
            break;

        case "Int64":
            code.lload(paramSlot)
                .invokestatic(cdMath, "abs", md(CD_long, CD_long));
            generateMagnitudeReturn(code, jmd);
            break;

        case "UInt64":
            code.lload(paramSlot);
            generateMagnitudeReturn(code, jmd);
            break;

        case "Float8e4", "Float8e5":
            // clearing the sign bit of an FP8 encoding yields the encoding of its magnitude
            code.iload(paramSlot)
                .loadConstant(0x7F)
                .iand();
            generateMagnitudeReturn(code, jmd);
            break;

        case "BFloat16", "Float16", "Float32":
            code.fload(paramSlot)
                .invokestatic(cdMath, "abs", md(CD_float, CD_float));
            generateMagnitudeReturn(code, jmd);
            break;

        case "Float64":
            code.dload(paramSlot)
                .invokestatic(cdMath, "abs", md(CD_double, CD_double));
            generateMagnitudeReturn(code, jmd);
            break;

        case "Dec32":
            code.iload(paramSlot)
                .loadConstant(Integer.MAX_VALUE)
                .iand();
            generateMagnitudeReturn(code, jmd);
            break;

        case "Dec64":
            code.lload(paramSlot)
                .loadConstant(Long.MAX_VALUE)
                .land();
            generateMagnitudeReturn(code, jmd);
            break;

        case "Dec128":
            code.lload(code.parameterSlot(0))
                .lload(code.parameterSlot(1))
                .loadConstant(Long.MAX_VALUE)
                .land();
            generateLongLongReturn(code, jmd);
            break;

        case "Int128":
            generateInt128Magnitude(code, jmd);
            break;

        case "UInt128":
            code.lload(code.parameterSlot(0))
                .lload(code.parameterSlot(1));
            generateLongLongReturn(code, jmd);
            break;

        default:
            throw new UnsupportedOperationException("Unsupported number type " + name);
        }
    }

    /**
     * Generate the absolute value of an Int128, leaving its low and high words on the stack.
     */
    private void generateInt128Magnitude(CodeBuilder code, JitMethodDesc jmd) {
        int   low      = code.parameterSlot(0);
        int   high     = code.parameterSlot(1);
        Label positive = code.newLabel();
        Label lowSet   = code.newLabel();
        Label done     = code.newLabel();

        code.lload(high)
            .lconst_0()
            .lcmp()
            .ifge(positive)
            .lload(low)
            .lneg()
            .lload(low)
            .lconst_0()
            .lcmp()
            .ifne(lowSet)
            .lload(high)
            .lneg()
            .goto_(done)
            .labelBinding(lowSet)
            .lload(high)
            .loadConstant(-1L)
            .lxor()
            .goto_(done)
            .labelBinding(positive)
            .lload(low)
            .lload(high)
            .labelBinding(done);

        generateLongLongReturn(code, jmd);
    }

    /**
     * Return a two-word primitive value currently on the stack, boxing it when required.
     */
    private void generateLongLongReturn(CodeBuilder code, JitMethodDesc jmd) {
        if (jmd.optimizedMD.returnType().isPrimitive()) {
            addPrimitiveReturn(code, jmd);
        } else {
            box(code, thisType);
            code.areturn();
        }
    }

    /**
     * Return the single primitive value on the stack, boxing it when required by the accessor's
     * declared return type.
     */
    protected void generateMagnitudeReturn(CodeBuilder code, JitMethodDesc jmd) {
        ClassDesc returnCD = jmd.optimizedMD.returnType();
        if (returnCD.isPrimitive()) {
            addReturn(code, returnCD);
        } else {
            box(code, thisType);
            code.areturn();
        }
    }

    /**
     * Generate the byte codes to compare the primitive value(s) for this type to zero,
     * leaving the resulting int on the stack. The result is the normal Java compare result,
     * 0 if the value is zero, -1 if less than zero, and 1 if greater than zero.
     */
    protected void generateSignum(CodeBuilder code, JitMethodDesc jmd) {
        ConstantPool pool = pool();

        if (thisType.isA(pool.typeFPNumber())) {
            // for IEEE 754-2008 zero can be positive or negative, so all we need to do is check
            // the sign bit
            // we call a helper method on FPNumber to obtain the signum for this value
            // the helper signature params are the same as the method we are generating code for
            ClassDesc      cd       = JitTypeDesc.getJitClass(typeSystem, pool.typeFPNumber());
            MethodTypeDesc mdSignum = md(CD_int, jmd.optimizedMD.parameterArray());
            ClassDesc[]    params   = mdSignum.parameterArray();
            for (int i = 0; i < params.length; i++) {
                load(code, params[i], code.parameterSlot(i));
            }
            code.invokestatic(cd, "$signum", mdSignum);
        } else {
            String name      = thisType.getSingleUnderlyingClass(false).getName();
            int    paramSlot = code.parameterSlot(0);

            switch (name) {
            case "Bit", "Nibble", "Int8", "Int16", "Int32":
                // compare the int in the first parameter slot to zero
                // we use lcmp() as there is no int compare op
                code.iload(paramSlot)
                    .i2l()
                    .lconst_0()
                    .lcmp();
                break;

            case "UInt8", "UInt16", "UInt32":
                // compare unsigned int in first parameter slot to zero
                // using Integer.compareUnsigned
                code.iload(paramSlot)
                    .iconst_0()
                    .invokestatic(CD_Integer, "compareUnsigned", md(CD_int, CD_int, CD_int));
                break;

            case "Int64":
                // compare the long in the first parameter slot to zero
                code.lload(paramSlot)
                    .lconst_0()
                    .lcmp();
                break;

            case "UInt64":
                // compare unsigned long in first parameter slot to zero
                // using Long.compareUnsigned
                code.lload(paramSlot)
                    .lconst_0()
                    .invokestatic(CD_Long, "compareUnsigned", md(CD_int, CD_long, CD_long));
                break;

            case "Int128", "UInt128":
                // call the static compare helper method to compare to zero
                code.lload(code.parameterSlot(0))
                    .lload(code.parameterSlot(1))
                    .lconst_0()
                    .lconst_0()
                    .invokestatic(art.CD(), "$compare",
                            md(CD_int, CD_long, CD_long, CD_long, CD_long));
                break;

            default:
                throw new UnsupportedOperationException("Unsupported number type " + name);
            }
        }

    }

    /**
     * @return the bit length of this type
     */
    protected int getBitLength() {
        String name = thisType.getSingleUnderlyingClass(false).getName();

        return switch (name) {
            case "Bit"                                    -> 1;
            case "Nibble"                                 -> 4;
            case "Int8", "UInt8", "Float8e4", "Float8e5"  -> 8;
            case "BFloat16", "Float16", "Int16", "UInt16" -> 16;
            case "Dec32", "Float32", "Int32", "UInt32"    -> 32;
            case "Dec64", "Float64", "Int64", "UInt64"    -> 64;
            case "Dec128", "Int128", "UInt128"            -> 128;
            default -> throw new UnsupportedOperationException("Unsupported number type " + name);
        };
    }

    // ----- methods -------------------------------------------------------------------------------

    /**
     * Assemble optimized static implementations of "toBitArray$p()", "toNibbleArray$p()", and
     * "toByteArray$p()".
     *
     * <p>Call the specialized array's {@code $fromLongs} factory with the size in bits for
     * bit and nibble arrays, or in bytes for byte arrays.
     */
    protected void generateToArray(CodeBuilder code, JitMethodDesc jmd, String jitName) {
        long      bitLength = getBitLength();
        long      size;
        ClassDesc arrayCD;

        size = switch (jitName) {
            case "toBitArray" -> {
                arrayCD = CD_ArrayBit;
                yield bitLength;
            }
            case "toNibbleArray" -> {
                arrayCD = CD_ArrayNibble;
                yield bitLength;
            }
            case "toByteArray" -> {
                arrayCD = CD_ArrayUInt8;
                yield bitLength >>> 3;
            }
            default -> throw new IllegalArgumentException(jitName);
        };

        int       mutabilityIndex = jmd.getOptimizedParamIndex(0);
        int       mutabilitySlot  = code.parameterSlot(jmd.getImplicitParamCount() + mutabilityIndex);
        ClassDesc mutabilityCD    = jmd.optimizedParams[mutabilityIndex].cd;

        code.aload(code.parameterSlot(jmd.optimizedCtx()))
                .aload(mutabilitySlot)
                .loadConstant(size);

        loadLongValues(code, jmd);

        code.invokestatic(arrayCD, "$fromLongs",
                        mdx(arrayCD, mutabilityCD, CD_long, CD_long.arrayType()))
                .areturn();
    }

    /**
     * Generate the equality functions called by the class-of-class routers for a formal type.
     * Use the same primitive comparison as a direct "==" on the concrete type.
     */
    protected void generateEquals(ClassBuilder classBuilder) {
        assembleComparison(classBuilder, pool().sigEquals(), (code, md) -> {
            if (thisType.isXvmPrimitive()) {
                code.invokestatic(art.CD(), XVM_PRIMITIVE_EQUALS, md)
                    .ireturn();
                return;
            }

            Label notEqual = code.newLabel();
            switch (thisType.getSingleUnderlyingClass(false).getName()) {
            case "Float8e4", "Float8e5" ->
                code.invokestatic(art.CD(), XVM_PRIMITIVE_COMPARE, MD_FP8Binary).ifne(notEqual);
            case "BFloat16", "Float16", "Float32" -> code.fcmpl().ifne(notEqual);
            case "Float64"                        -> code.dcmpl().ifne(notEqual);
            case "Int64", "UInt64"                -> code.lcmp().ifne(notEqual);
            default                               -> code.if_icmpne(notEqual);
            }
            code.iconst_1()
                .ireturn()
                .labelBinding(notEqual)
                .iconst_0()
                .ireturn();
        });
    }

    /**
     * Generate the comparison function called by the class-of-class router for a formal type.
     * The standard wrapper unboxes both operands; compare$p converts the comparison result to Ordered.
     */
    protected void generateCompare(ClassBuilder classBuilder) {
        assembleComparison(classBuilder, pool().sigCompare(), (code, md) -> {
            MethodTypeDesc mdCompare = md.changeReturnType(CD_int);
            String         name      = thisType.getSingleUnderlyingClass(false).getName();
            switch (name) {
            case "Bit", "Nibble", "Int8", "Int16", "UInt8", "UInt16" -> code.isub();
            case "Int32"   -> code.invokestatic(CD_Integer, "compare", mdCompare);
            case "UInt32"  -> code.invokestatic(CD_Integer, "compareUnsigned", mdCompare);
            case "Int64"   -> code.lcmp();
            case "UInt64"  -> code.invokestatic(CD_Long, "compareUnsigned", mdCompare);
            case "Float64" -> code.invokestatic(CD_Double, "compare", mdCompare);
            case "Float8e4", "Float8e5", "Dec32", "Dec64", "Dec128", "Int128", "UInt128" ->
                    code.invokestatic(art.CD(), XVM_PRIMITIVE_COMPARE, mdCompare);
            case "BFloat16", "Float16", "Float32" ->
                    code.invokestatic(CD_Float, "compare", mdCompare);
            default -> throw new UnsupportedOperationException("Unsupported number type " + name);
            }
            returnIntToOrdered(code);
        });
    }

    /**
     * Assemble the standard wrapper and the optimized comparison function. The generator receives
     * both unboxed operands on the stack and the method descriptor without Ctx and CompileType.
     */
    private void assembleComparison(ClassBuilder classBuilder, SignatureConstant signature,
                                    BiConsumer<CodeBuilder, MethodTypeDesc> generator) {
        MethodInfo     method  = typeInfo.getMethodBySignature(signature);
        JitMethodDesc  jmd     = method.getJitDesc(this);
        String         jitName = method.ensureJitMethodName(typeSystem);
        MethodTypeDesc md      = jmd.optimizedMD;

        if (!isNativeMethod(jitName, jmd.standardMD)) {
            assembleMethodWrapper(classBuilder, jitName, jmd);
        }
        if (isNativeMethod(jitName + OPT, md)) {
            return;
        }

        int flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC;
        classBuilder.withMethodBody(jitName + OPT, md, flags, code -> {
            // skip Ctx and CompileType; each operand can span multiple parameters
            for (int i = 2, count = md.parameterCount(); i < count; i++) {
                load(code, md.parameterType(i), code.parameterSlot(i));
            }
            generator.accept(code, md.dropParameterTypes(0, 2));
        });
    }
}
