package org.xvm.javajit.builders;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import java.util.List;

import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.CastTypeConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.TypeInfo;

import org.xvm.javajit.BuildContext;
import org.xvm.javajit.Builder;
import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.JitParamDesc;
import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.TypeSystem.Artifact;

import org.xvm.javajit.builders.AnnotationHelper.AnnotationConstructor;

/**
 * The builder for Array types.
 */
public class ArrayBuilder extends AugmentingBuilder {

    public ArrayBuilder(TypeSystem typeSystem, Artifact art, ClassModel model) {
        super(typeSystem, art, model);

        DELEGATE_TYPE = pool().ensureEcstasyTypeConstant("collections.Array.ArrayDelegate");
        isObjectArray = art.type().getParamType(0).equals(typeSystem.pool().typeObject());

        // until Array has a central column, identify its native specializations here
        isSpecializedArray = !isBaseArrayType(thisType);
    }

    protected final TypeConstant DELEGATE_TYPE;

    protected final boolean isObjectArray;
    private   final boolean isSpecializedArray;

    @Override
    public ClassDesc getCCDesc(TypeConstant type) {
        // TODO get rid of this override
        if (isBaseArrayType(type)) {
            return CD_Array;
        }
        return super.getCCDesc(type);
    }

    @Override
    public String getCCName(TypeConstant type) {
        if (isBaseArrayType(type)) {
            return N_Array;
        }
        return super.getCCName(type);
    }

    @Override
    public ClassDesc getICDesc(TypeConstant type) {
        if (isBaseArrayType(type)) {
            return CD_Array;
        }
        return super.getICDesc(type);
    }

    protected boolean isBaseArrayType(TypeConstant type) {
        if (!type.isArray()) {
            // not an array
            return false;
        }

        if (type instanceof CastTypeConstant) {
            // use the explicit cast target to select the array representation
            type = type.getUnderlyingType2();
        }

        if (!type.isParamsSpecified()) {
            // no parameter type specified, type is base array
            return true;
        }

        TypeConstant paramType = type.getParamType(0);
        if (paramType.isJitPrimitive()) {
            // parameter type is a JIT primitive, sp array is specialized
            return false;
        }

        if (isObjectArray &&
                type.removeAutoNarrowing().removeAccess().equals(thisType.removeAccess())) {
            // this builder is for Array<Object> and the type matches, so not base array
            return false;
        }
        // type is a base array
        return true;
    }

    @Override
    protected boolean isNativeField(String jitName) {
        return jitName.equals("$type") || super.isNativeField(jitName);
    }

    @Override
    protected boolean shouldAddInterface(TypeConstant type) {
        if (type.isA(DELEGATE_TYPE)) {
            // skip the ArrayDelegate
            return false;
        }
        return super.shouldAddInterface(type);
    }

    @Override
    protected void assembleProperties(ClassBuilder classBuilder) {
        // don't create any properties for array specializations
        if (!isSpecializedArray) {
            super.assembleProperties(classBuilder);
        }
    }

    @Override
    protected void assembleMethod(
            ClassBuilder classBuilder, MethodInfo method,
            String jitName, JitMethodDesc jmd) {
        if (method.isCtorOrValidator()) {
            // all constructors are native
            return;
        }
        super.assembleMethod(classBuilder, method, jitName, jmd);
    }

    @Override
    protected void doAssembleMethod(ClassBuilder classBuilder, BuildContext bctx, MethodInfo method,
                                    String jitName, MethodTypeDesc md, int flags) {
        if (isSpecializedArray) {
            // generating code for a specialized array so generate a wrapper that calls the
            // method on the base array
            classBuilder.withMethod(jitName, md, flags, methodBuilder -> {
                if (!method.isAbstract()) {
                    methodBuilder.withCode(code -> generateSuperWrapper(md, bctx, code));
                }
            });
        } else {
            // generate the actual code for the base Array
            super.doAssembleMethod(classBuilder, bctx, method, jitName, md, flags);
        }
    }

    /**
     * Generate a wrapper method that calls the corresponding method on the base array.
     */
    protected void generateSuperWrapper(MethodTypeDesc md, BuildContext bctx, CodeBuilder code) {
        boolean           hasReturns    = bctx.methodStruct.getReturnCount() > 0;
        boolean           isStatic      = bctx.methodStruct.isFunction();
        ConstantPool      pool          = pool();
        TypeConstant      baseArrayType = pool.typeArray();
        TypeInfo          baseArrayInfo = baseArrayType.ensureTypeInfo();
        SignatureConstant sig           = bctx.methodStruct.resolveJitSignature(pool, typeSystem, baseArrayType);
        MethodInfo        baseMethod    = baseArrayInfo.getMethodBySignature(sig, true);

        if (baseMethod == null) {
            // TODO this is usually because the method is from a mixin
            // this obviously needs to be built somehow, but generation seems to fail if we just
            // call super.generateCode(md, bctx, code); we temporarily generate an
            // unsupported exception instead
            bctx.throwUnsupported(code);
//            super.generateCode(md, bctx, code);
            return;
        }

        JitMethodDesc  jmdBase = baseMethod.getJitDesc(this, baseArrayType);
        JitMethodDesc  jmdThis = bctx.methodDesc;
        String         jitName = bctx.methodJitName;
        MethodTypeDesc mdBase;

        if (jmdBase.isOptimized) {
            jitName += OPT;
            mdBase   = jmdBase.optimizedMD;
        } else {
            mdBase = jmdBase.standardMD;
        }

        code.aload(0); // load this
        bctx.loadCtx(code);

        // load the method call arguments
        int param = 1;
        for (int i = 0; i < jmdThis.standardParams.length; i++) {
            JitParamDesc stdPd = jmdThis.standardParams[i];
            if (jmdThis.isOptimized) {
                for (int index : jmdThis.getAllOptimizedParamIndexes(i)) {
                    JitParamDesc pd = jmdThis.optimizedParams[index];
                    load(code, pd.cd, code.parameterSlot(param++));
                }
            } else {
                load(code, stdPd.cd, code.parameterSlot(param++));
            }
            // we have to box if this method is optimized, the parameter is a JIT
            // primitive, but the base method parameter is not a JIT primitive
            if (jmdThis.isOptimized && stdPd.type.isJitPrimitive()
                && !jmdBase.standardParams[i].type.isJitPrimitive()) {
                box(code, stdPd.type);
            }
        }

        // invoke the super method
        if (isStatic) {
            code.invokestatic(CD_Array, jitName, mdBase);
        } else {
            code.invokevirtual(CD_Array, jitName, mdBase);
        }
        // handle any return value
        if (hasReturns) {
            ClassDesc cd = md.returnType();
            if (!cd.isPrimitive()) {
                code.checkcast(cd);
            }
            addReturn(code, cd);
        }
    }

    @Override
    protected void assembleNew(ClassBuilder classBuilder, MethodInfo constructor, String jitName,
                               JitMethodDesc jmd, List<AnnotationConstructor> annoConstructors) {
        // all constructors are native
    }

    @Override
    protected void assembleXvmType(ClassBuilder classBuilder) {
        // Array.java implements "$xvmType(Ctx ctx)"
    }

    // ----- helper methods-------------------------------------------------------------------------

    /**
     * @return an array class name for the specified element type
     */
    public static String getArrayName(TypeConstant typeEl) {
        IdentityConstant idEl = typeEl.getSingleUnderlyingClass(false);

        return switch (idEl.getName()) {
            case "Bit"      -> Builder.N_ArrayBit;
            case "Boolean"  -> Builder.N_ArrayBoolean;
            case "Char"     -> Builder.N_ArrayChar;
            case "Dec32"    -> Builder.N_ArrayDec32;
            case "Dec64"    -> Builder.N_ArrayDec64;
            case "Dec128"   -> Builder.N_ArrayDec128;
            case "Float8e4" -> Builder.N_ArrayFloat8e4;
            case "Float8e5" -> Builder.N_ArrayFloat8e5;
            case "BFloat16" -> Builder.N_ArrayBFloat16;
            case "Float16"  -> Builder.N_ArrayFloat16;
            case "Float32"  -> Builder.N_ArrayFloat32;
            case "Float64"  -> Builder.N_ArrayFloat64;
            case "Nibble"   -> Builder.N_ArrayNibble;
            case "Int8"     -> Builder.N_ArrayInt8;
            case "Int16"    -> Builder.N_ArrayInt16;
            case "Int32"    -> Builder.N_ArrayInt32;
            case "Int64"    -> Builder.N_ArrayInt64;
            case "Int128"   -> Builder.N_ArrayInt128;
            case "UInt8"    -> Builder.N_ArrayUInt8;
            case "UInt16"   -> Builder.N_ArrayUInt16;
            case "UInt32"   -> Builder.N_ArrayUInt32;
            case "UInt64"   -> Builder.N_ArrayUInt64;
            case "UInt128"  -> Builder.N_ArrayUInt128;
            case "Date"     -> Builder.N_ArrayDate;
            case "Duration" -> Builder.N_ArrayDuration;
            default         -> throw new UnsupportedOperationException();
        };
    }
}
