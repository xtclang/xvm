package org.xvm.javajit;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import java.util.stream.IntStream;

import org.xvm.asm.Component.Format;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.constants.TypeConstant;

import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_void;

import static org.xvm.javajit.Builder.CD_Ctx;
import static org.xvm.javajit.Builder.CD_nObject;
import static org.xvm.javajit.Builder.md;

import static org.xvm.javajit.JitFlavor.NullablePrimitiveWithDefault;
import static org.xvm.javajit.JitFlavor.NullableXvmPrimitive;
import static org.xvm.javajit.JitFlavor.NullableXvmPrimitiveWithDefault;
import static org.xvm.javajit.JitFlavor.XvmPrimitive;
import static org.xvm.javajit.JitFlavor.NullablePrimitive;
import static org.xvm.javajit.JitFlavor.Primitive;
import static org.xvm.javajit.JitFlavor.PrimitiveWithDefault;
import static org.xvm.javajit.JitFlavor.Specific;
import static org.xvm.javajit.JitFlavor.SpecificWithDefault;
import static org.xvm.javajit.JitFlavor.Widened;
import static org.xvm.javajit.JitFlavor.WidenedWithDefault;
import static org.xvm.javajit.JitFlavor.XvmPrimitiveWithDefault;

/**
 * JIT specific information for a method.
 */
public class JitMethodDesc {
    public JitMethodDesc(
            TypeConstant   typeTarget,
            JitParamDesc[] standardReturns,
            JitParamDesc[] standardParams,
            JitParamDesc[] optimizedReturns,
            JitParamDesc[] optimizedParams,
            boolean        isStatic) {
        this.typeTarget        = typeTarget;
        this.standardReturns   = standardReturns;
        this.standardParams    = standardParams;
        this.optimizedReturns  = optimizedReturns;
        this.optimizedParams   = optimizedParams;
        this.isOptimized       = optimizedParams != null && optimizedReturns != null;
        this.isStandardStatic  = isStatic;
        this.isOptimizedStatic = isOptimized &&
                (isStatic || typeTarget != null && typeTarget.isJitPrimitive());
        this.standardMD        = computeMethodDesc(standardReturns, standardParams);
        this.optimizedMD       = isOptimized
                ? computeMethodDesc(optimizedReturns, optimizedParams)
                : null;
    }

    public final TypeConstant   typeTarget;
    public final JitParamDesc[] standardReturns;
    public final JitParamDesc[] standardParams;
    public final JitParamDesc[] optimizedReturns;
    public final JitParamDesc[] optimizedParams;

    public final boolean isOptimized;
    public final boolean isStandardStatic;
    public final boolean isOptimizedStatic;
    public final MethodTypeDesc standardMD;  // the generic "xObj" flavor
    public final MethodTypeDesc optimizedMD; // (optional) optimized primitive

    public static final int JMD_VIRTUAL     = 0x00;
    public static final int JMD_STATIC      = 0x01;
    public static final int JMD_CONSTRUCTOR = 0x03; // includes validators and JMD_STATIC
    public static final int JMD_FINALIZER   = 0x04; // adds CtorCtx to a constructor signature

    /**
     * @return true if this an XvmPrimitive type method.
     */
    public boolean isPrimitivized() {
        return !isStandardStatic && isOptimizedStatic;
    }

    /**
     * @return the index of the Ctx in the JVM parameters for the non-optimized signature; currently
     *         the index is always 0
     */
    public int standardCtx() {
        return 0;
    }

    /**
     * @return the index of the Ctx in the JVM parameters for the optimized signature; the index is
     *         non-zero for "primitivized" methods, i.e. for all methods on "JitPrimitive" classes
     */
    public int optimizedCtx() {
        if (!isOptimized || !isPrimitivized()) {
            return 0;
        }

        // skip over the primitive thi$
        var params = optimizedParams;
        int ix     = 0;
        int cx     = params.length;
        while (ix < cx && params[ix].index < 0) {
            ++ix;
        }
        return ix;
    }

    /**
     * @return a JitParamDesc for the specified standard argument index
     */
    public JitParamDesc getParam(int argIndex) {
        return isOptimized ? getOptimizedParam(argIndex) : standardParams[argIndex];
    }

    /**
     * @return an optimized JitParamDesc for the specified standard argument index
     */
    public JitParamDesc getOptimizedParam(int argIndex) {
        return optimizedParams[getOptimizedParamIndex(argIndex)];
    }

    /**
     * @return all the indexes of the optimized JitParamDesc for the specified standard argument
     *         index
     */
    public int[] getAllOptimizedParamIndexes(int argIndex) {
        return allIndexesOf(optimizedParams, argIndex, "param");
    }

    /**
     * @return all the optimized JitParamDesc for the specified standard argument index
     */
    public JitParamDesc[] getAllOptimizedParams(int argIndex) {
        return select(optimizedParams, getAllOptimizedParamIndexes(argIndex));
    }

    /**
     * @return an index of the optimized JitParamDesc for the specified standard argument index
     */
    public int getOptimizedParamIndex(int argIndex) {
        return firstIndexOf(optimizedParams, argIndex, "arg");
    }

    /**
     * @return a JitParamDesc for the specified standard return index
     */
    public JitParamDesc getReturn(int retIndex) {
        return isOptimized ? getOptimizedReturn(retIndex) : standardReturns[retIndex];
    }

    /**
     * @return an optimized JitParamDesc for the specified standard return index
     */
    public JitParamDesc getOptimizedReturn(int retIndex) {
        return optimizedReturns[getOptimizedReturnIndex(retIndex)];
    }

    /**
     * @return an index of the optimized JitParamDesc for the specified standard return index
     */
    public int getOptimizedReturnIndex(int retIndex) {
        return firstIndexOf(optimizedReturns, retIndex, "return");
    }

    /**
     * @return all the indexes of the optimized JitParamDesc for the specified standard return
     *         index
     */
    public int[] getAllOptimizedReturnIndexes(int retIndex) {
        return allIndexesOf(optimizedReturns, retIndex, "return");
    }

    /**
     * @return all the optimized JitParamDesc for the specified standard return index
     */
    public JitParamDesc[] getAllOptimizedReturns(int retIndex) {
        return select(optimizedReturns, getAllOptimizedReturnIndexes(retIndex));
    }

    /**
     * @return the first index into the specified descriptors that carries the standard index
     *
     * @throws IllegalArgumentException  if no descriptor carries it
     */
    private static int firstIndexOf(JitParamDesc[] descs, int index, String what) {
        for (int i = 0, c = descs.length; i < c; i++) {
            if (descs[i].index == index) {
                return i;
            }
        }
        throw new IllegalArgumentException("Invalid " + what + " index");
    }

    /**
     * @return every index into the specified descriptors that carries the standard index; an
     *         optimized value can occupy more than one Java position
     *
     * @throws IllegalArgumentException  if no descriptor carries it
     */
    private static int[] allIndexesOf(JitParamDesc[] descs, int index, String what) {
        int[] indexes = IntStream.range(0, descs.length)
                                 .filter(i -> descs[i].index == index)
                                 .toArray();
        if (indexes.length == 0) {
            throw new IllegalArgumentException("Invalid " + what + " index");
        }
        return indexes;
    }

    /**
     * @return the descriptors at the specified indexes
     */
    private static JitParamDesc[] select(JitParamDesc[] descs, int[] indexes) {
        return Arrays.stream(indexes).mapToObj(i -> descs[i]).toArray(JitParamDesc[]::new);
    }

    /**
     * Obtain a descriptor that uses only the standard calling convention.
     */
    public JitMethodDesc asStandardOnly() {
        return isOptimized
                ? new JitMethodDesc(typeTarget, standardReturns, standardParams,
                        null, null, isStandardStatic)
                : this;
    }

    /**
     * Obtain a detached-body descriptor with the specified explicit receiver.
     */
    public JitDetachedBodyDesc asDetached(ClassDesc receiverCD) {
        return new JitDetachedBodyDesc(this, receiverCD, false);
    }

    protected MethodTypeDesc computeMethodDesc(JitParamDesc[] returns, JitParamDesc[] params) {
        int         extraCount = getImplicitParamCount();
        int         paramCount = params.length;
        ClassDesc[] paramCDs   = new ClassDesc[extraCount + paramCount];

        int ix     = 0;
        int iFirst = 0;
        while (iFirst < paramCount && params[iFirst].index < 0) {
            paramCDs[ix++] = params[iFirst++].cd;
        }

        ix = fillExtraClassDesc(paramCDs, ix);

        for (int i = iFirst; i < paramCount; i++) {
            paramCDs[ix++] = params[i].cd;
        }

        return md(returns.length == 0 ? CD_void : returns[0].cd, paramCDs);
    }

    /**
     * @return the number of extra parameters
     */
    public int getImplicitParamCount() {
        return 1; // Ctx
    }

    /**
     * @param ix  the index to place the next argument
     * @return the number of added arguments
     */
    protected int fillExtraClassDesc(ClassDesc[] paramCDs, int ix) {
        paramCDs[ix++] = CD_Ctx;
        return ix;
    }

    /**
     * Compute the JIT descriptor flags for the specified method structure.
     */
    public static int flagsFor(MethodStructure method) {
        if ((method.isConstructor() || method.isValidator()) && !method.isPropertyInitializer()) {
            int flags = JMD_CONSTRUCTOR;
            if (method.isConstructor() && method.hasConstructorFinalizers()) {
                flags |= JMD_FINALIZER;
            }
            return flags;
        }
        return method.isStatic() ? JMD_STATIC : JMD_VIRTUAL;
    }

    /**
     *
     * @param builder        the Builder that is creating a call to the specified target
     * @param targetType     the target type on which the method if located (may be null in the case
     *                       of a function that exists only at runtime)
     * @param flags          JMD_VIRTUAL or a mask of JMD_STATIC, JMD_CONSTRUCTOR, and JMD_FINALIZER
     *
     * @return the JitMethodDesc for the method associated with this signature for the specified
     *         container
     */
    public static JitMethodDesc of(
            Builder        builder,
            TypeConstant   targetType,
            int            flags,
            TypeConstant[] paramTypes,
            TypeConstant[] returnTypes,
            int            reqParamCount) {
        return JitMethodDesc.of(builder, builder.typeSystem, targetType, flags, paramTypes,
                returnTypes, reqParamCount);
    }

    /**
     *
     * @param typeSystem  the TypeSystem that is creating a call to the specified target
     * @param targetType  the target type on which the method if located (may be null in the case
     *                    of a function that exists only at runtime)
     * @param flags       JMD_VIRTUAL or a mask of JMD_STATIC, JMD_CONSTRUCTOR, and JMD_FINALIZER
     *
     * @return the JitMethodDesc for the method associated with this signature for the specified
     *         container
     */
    public static JitMethodDesc of(
            TypeSystem     typeSystem,
            TypeConstant   targetType,
            int            flags,
            TypeConstant[] paramTypes,
            TypeConstant[] returnTypes,
            int            reqParamCount) {
        return JitMethodDesc.of(null, typeSystem, targetType, flags, paramTypes, returnTypes,
                reqParamCount);
    }

    // TODO we should be able to change this and not require a Builder parameter once the overrides
    //   for methods like getCCDesc have been removed from ArrayBuilder
    private static JitMethodDesc of(
            Builder          builder,
            TypeSystem       typeSystem,
            TypeConstant     targetType,
            int              flags,
            TypeConstant[]   paramTypes,
            TypeConstant[]   returnTypes,
            int              reqParamCount) {

        boolean isConstructor = (flags & JMD_CONSTRUCTOR) == JMD_CONSTRUCTOR;
        boolean isStatic      = (flags & JMD_STATIC) != 0;
        boolean hasFinalizer  = (flags & JMD_FINALIZER) != 0;

        assert isConstructor || !hasFinalizer;

        // methods and constructors require a target type
        assert (!isConstructor && isStatic) || targetType != null;

        ConstantPool       pool         = typeSystem.pool();
        List<JitParamDesc> stdParamList = new ArrayList<>();
        List<JitParamDesc> optParamList = new ArrayList<>();
        boolean            isPrimitive  = !isStatic && targetType.isJitPrimitive();
        boolean            isOptimized  = isPrimitive;

        for (int iOrig = isPrimitive ? -1 : 0, iStd = 0, iOpt = 0, cOrig = paramTypes.length; iOrig < cOrig; iOrig++) {
            TypeConstant type  = iOrig >= 0 ? paramTypes[iOrig] : targetType.removeAccess();
            boolean      fDflt = iOrig >= reqParamCount;
            ClassDesc    cd;

            if (targetType != null && targetType.isJitPrimitive() && type.isAutoNarrowing()) {
                type = type.resolveAutoNarrowing(pool, false, targetType, null);
            }

            if ((cd = JitTypeDesc.getJavaPrimitive(type)) != null) {
                if (iOrig >= 0) {
                    JitFlavor stdFlavor = fDflt ? SpecificWithDefault : Specific;
                    ClassDesc cdStd     = builder != null ? builder.getCCDesc(type) : type.getJitCCDesc(typeSystem);
                    stdParamList.add(new JitParamDesc(type, stdFlavor, cdStd, iOrig, iStd++, false));
                }

                isOptimized = true;
                if (fDflt) {
                    optParamList.add(
                        new JitParamDesc(type, PrimitiveWithDefault, cd, iOrig, iOpt++, false));
                    optParamList.add(
                        new JitParamDesc(type, PrimitiveWithDefault, CD_boolean, iOrig, iOpt++, true));
                } else {
                    optParamList.add(new JitParamDesc(type, Primitive, cd, iOrig, iOpt++, false));
                }
            } else if ((cd = JitTypeDesc.getNullablePrimitiveClass(type)) != null) {
                assert type.isNullable();

                if (iOrig >= 0) {
                    JitFlavor stdFlavor = fDflt ? WidenedWithDefault : Widened;
                    stdParamList.add(
                            new JitParamDesc(type, stdFlavor, CD_nObject, iOrig, iStd++, false));
                }

                isOptimized = true;
                if (fDflt) {
                    optParamList.add(
                        new JitParamDesc(type, NullablePrimitiveWithDefault, cd, iOrig, iOpt++, false));
                    optParamList.add(
                        new JitParamDesc(type, NullablePrimitiveWithDefault, CD_int, iOrig, iOpt++, true));
                } else {
                    optParamList.add(
                        new JitParamDesc(type, NullablePrimitive, cd, iOrig, iOpt++, false));
                    optParamList.add(
                        new JitParamDesc(type, NullablePrimitive, CD_boolean, iOrig, iOpt++, true));
                }
            } else if ((cd = JitTypeDesc.getXvmPrimitiveClass(type)) != null) {
                if (iOrig >= 0) {
                    JitFlavor stdFlavor = fDflt ? SpecificWithDefault : Specific;
                    stdParamList.add(
                            new JitParamDesc(type, stdFlavor, cd, iOrig, iStd++, false));
                }

                isOptimized = true;
                JitFlavor optFlavor = fDflt ? XvmPrimitiveWithDefault : XvmPrimitive;
                for (ClassDesc cdArg : JitTypeDesc.getXvmPrimitiveClasses(type)) {
                    optParamList.add(new JitParamDesc(type, optFlavor, cdArg, iOrig, iOpt++, false));
                }
                if (fDflt) {
                    optParamList.add(
                            new JitParamDesc(type, optFlavor, CD_boolean, iOrig, iOpt++, true));
                }
            } else if ((JitTypeDesc.getNullableXvmPrimitiveClass(type)) != null) {
                assert type.isNullable();

                if (iOrig >= 0) {
                    JitFlavor stdFlavor = fDflt ? WidenedWithDefault : Widened;
                    stdParamList.add(
                            new JitParamDesc(type, stdFlavor, CD_nObject, iOrig, iStd++, false));
                }

                isOptimized = true;
                JitFlavor optFlavor = fDflt ? NullableXvmPrimitiveWithDefault : NullableXvmPrimitive;
                for (ClassDesc cdArg : JitTypeDesc.getXvmPrimitiveClasses(type.removeNullable())) {
                    optParamList.add(new JitParamDesc(type, optFlavor, cdArg, iOrig, iOpt++, false));
                }
                if (fDflt) {
                    optParamList.add(
                            new JitParamDesc(type, NullableXvmPrimitiveWithDefault, CD_int, iOrig, iOpt++, true));
                } else {
                    optParamList.add(
                            new JitParamDesc(type, NullableXvmPrimitive, CD_boolean, iOrig, iOpt++, true));
                }
            } else if ((cd = JitTypeDesc.getWidenedClass(typeSystem, type)) != null) {
                JitFlavor flavor = fDflt ? WidenedWithDefault : Widened;

                if (iOrig >= 0) {
                    stdParamList.add(new JitParamDesc(type, flavor, cd, iOrig, iStd++, false));
                }

                optParamList.add(new JitParamDesc(type, flavor, cd, iOrig, iOpt++, false));
            } else {
                assert type.isSingleUnderlyingClass(true);

                type = resolveMixinAutoNarrowing(type, targetType, pool);
                cd   = builder == null ? type.getJitCCDesc(typeSystem) : builder.getCCDesc(type);

                JitFlavor flavor = fDflt ? SpecificWithDefault : Specific;

                if (iOrig >= 0) {
                    stdParamList.add(new JitParamDesc(type, flavor, cd, iOrig, iStd++, false));
                }

                optParamList.add(new JitParamDesc(type, flavor, cd, iOrig, iOpt++, false));
            }
        }

        JitParamDesc[] stdParams = stdParamList.toArray(JitParamDesc.NONE);
        JitParamDesc[] optParams = isOptimized
                ? optParamList.toArray(JitParamDesc.NONE)
                : stdParams;

        // reuse the lists for the return values
        stdParamList.clear();
        optParamList.clear();

        int ixLong   = -1; // an index of the long return value in the Ctx (only for optimized)
        int ixOptObj = -1; // an index of the Object return value in the Ctx for optimized
        int ixStdObj = -1; // an index of the Object return value in the Ctx for standard
        for (int iOrig = 0, c = returnTypes.length; iOrig < c; iOrig++) {
            TypeConstant type = returnTypes[iOrig];
            ClassDesc    cd;

            if (targetType != null && targetType.isJitPrimitive() && type.isAutoNarrowing()) {
                type = type.resolveAutoNarrowing(pool, false, targetType, null);
            }

            if ((cd = JitTypeDesc.getJavaPrimitive(type)) != null) {
                ClassDesc cdStd = builder == null ? type.getJitCCDesc(typeSystem) : builder.getCCDesc(type);

                stdParamList.add(new JitParamDesc(type, Specific, cdStd, iOrig, ixStdObj++, false));
                optParamList.add(new JitParamDesc(type, Primitive, cd,   iOrig, ixLong++, false));
                isOptimized = true;
            } else if ((cd = JitTypeDesc.getNullablePrimitiveClass(type)) != null) {
                TypeConstant typePrimitive = type.removeNullable();

                stdParamList.add(new JitParamDesc(type, Widened, CD_nObject, iOrig, ixStdObj++, false));
                optParamList.add(new JitParamDesc(typePrimitive,
                    NullablePrimitive, cd,         iOrig, ixLong++, false));
                optParamList.add(new JitParamDesc(pool.typeBoolean(),
                    NullablePrimitive, CD_boolean, iOrig, ixLong++, true));
                isOptimized = true;
            } else if ((cd = JitTypeDesc.getXvmPrimitiveClass(type)) != null) {
                isOptimized = true;
                stdParamList.add(new JitParamDesc(type, Specific, cd, iOrig, ixStdObj++, false));

                for (ClassDesc cdArg : JitTypeDesc.getXvmPrimitiveClasses(type)) {
                    optParamList.add(new JitParamDesc(type, XvmPrimitive, cdArg, iOrig, ixLong++, false));
                }
            } else if ((JitTypeDesc.getNullableXvmPrimitiveClass(type)) != null) {
                isOptimized = true;
                stdParamList.add(new JitParamDesc(type, Widened, CD_nObject, iOrig, ixStdObj++, false));

                for (ClassDesc cdArg : JitTypeDesc.getXvmPrimitiveClasses(type)) {
                    optParamList.add(new JitParamDesc(type, NullableXvmPrimitive, cdArg, iOrig, ixLong++, false));
                }
                optParamList.add(new JitParamDesc(pool.typeBoolean(),
                        NullableXvmPrimitive, CD_boolean, iOrig, ixLong++, true));
            } else if ((cd = JitTypeDesc.getWidenedClass(typeSystem, type)) != null) {
                stdParamList.add(new JitParamDesc(type, Widened, cd, iOrig, ixStdObj++, false));
                optParamList.add(new JitParamDesc(type, Widened, cd, iOrig, ixOptObj++, false));
            } else {
                assert type.isSingleUnderlyingClass(true);

                type = resolveMixinAutoNarrowing(type, targetType, pool);
                cd   = builder == null ? type.getJitCCDesc(typeSystem) : builder.getCCDesc(type);

                stdParamList.add(new JitParamDesc(type, Specific, cd, iOrig, ixStdObj++, false));
                optParamList.add(new JitParamDesc(type, Specific, cd, iOrig, ixOptObj++, false));
            }

            // prime optimized indexes
            if (ixLong == -1) {
                ixLong = 0;
            }
            if (ixOptObj == -1) {
                ixOptObj = 0;
            }
        }

        JitParamDesc[] stdReturns = stdParamList.toArray(JitParamDesc.NONE);
        JitParamDesc[] optReturns = isOptimized
                ? optParamList.toArray(JitParamDesc.NONE)
                : null;

        if (isConstructor) {
            ClassDesc targetCd;
            // a derived virtual child uses its JCC as the constructor receiver type
            // e.g. D.C0's constructor accepts D.C1 because D.C1 implements D.iC0
            if (!targetType.isAnnotated() && !targetType.isJitDerivedVirtualChild() &&
                    targetType.jitUsesCenterColumn(typeSystem)) {
                // the constructor's implicit receiver is typed as the implementation it
                // initializes; for example, Bag<String> uses the generalized Bag<Object>, but the
                // "central" Bag class for ordinary calls
                targetCd = targetType.getJitImplDesc(typeSystem);
            } else if (builder == null) {
                targetCd = targetType.isAnnotated()
                        ? targetType.getJitICDesc(typeSystem)
                        : targetType.getJitCCDesc(typeSystem);
            } else {
                // TODO: remove after ArrayBuilder removes the override
                targetCd = targetType.isAnnotated()
                        ? builder.getICDesc(targetType)
                        : builder.getCCDesc(targetType);
            }

            return new JitCtorDesc(targetType, targetCd,
                    hasFinalizer, /*fAddType*/ false, /*fAddOuter*/ false,
                    stdReturns, stdParams, optReturns, optParams);
        } else {
            return new JitMethodDesc(targetType, stdReturns, stdParams, optReturns, optParams, isStatic);
        }
    }

    /**
     * Resolve a mixin's auto-narrowing type against the class incorporating the mixin.
     */
    private static TypeConstant resolveMixinAutoNarrowing(TypeConstant type,
                                                          TypeConstant targetType, ConstantPool pool) {
        if (targetType != null) {
            TypeConstant constraintType = type.resolveConstraints();
            if (constraintType.containsAutoNarrowing(false) &&
                    constraintType.getExplicitClassFormat() == Format.MIXIN) {
                return constraintType.resolveAutoNarrowing(pool, false, targetType, null);
            }
        }
        return type;
    }

    @Override
    public String toString() {
        return isOptimized ? optimizedMD.toString() : standardMD.toString();
    }
}
