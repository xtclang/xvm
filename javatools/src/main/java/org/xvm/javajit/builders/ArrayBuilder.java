package org.xvm.javajit.builders;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import java.util.List;

import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.TypeInfo;

import org.xvm.javajit.BuildContext;
import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.JitParamDesc;
import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.TypeSystem.Artifact;

import org.xvm.javajit.builders.AnnotationHelper.AnnotationConstructor;

import static java.lang.constant.ConstantDescs.CD_void;
import static java.lang.constant.ConstantDescs.INIT_NAME;

/**
 * The builder for Array types.
 */
public class ArrayBuilder extends AugmentingBuilder {

    public ArrayBuilder(TypeSystem typeSystem, Artifact art, ClassModel model) {
        super(typeSystem, art, model);

        isObjectBased = model.thisClass().asSymbol().equals(CD_ObjectBasedArray);
        DELEGATE_TYPE = pool().ensureEcstasyTypeConstant("collections.Array.ArrayDelegate");
    }

    protected final TypeConstant DELEGATE_TYPE;
    private   final boolean      isObjectBased;

    public static final ClassDesc CD_ObjectBasedArray =
            ClassDesc.of("org.xtclang.ecstasy.collections.nObjectBasedArray");

    @Override
    public ClassDesc getSuperCD() {
        return isObjectBased ? CD_ObjectBasedArray : super.getSuperCD();
    }

    @Override
    public void buildFunkyInterface(ClassBuilder classBuilder) {
        super.buildFunkyInterface(classBuilder);
        classBuilder.withInterfaceSymbols(ClassDesc.of(N_Array + "$nInstantiator"));
    }

    @Override
    public boolean assembleClass(ClassBuilder classBuilder) {
        if (isObjectBased) {
            classBuilder.withSuperclass(CD_ObjectBasedArray)
                    .withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_SUPER);
            classBuilder.withMethodBody(INIT_NAME, MD_xvmInitType, ClassFile.ACC_PUBLIC, code ->
                    code.aload(0).aload(1).aload(2)
                        .invokespecial(CD_ObjectBasedArray, INIT_NAME, MD_xvmInitType).return_());
            assembleInterfaces(classBuilder);
            return true;
        }
        return super.assembleClass(classBuilder);
    }

    @Override
    protected void prependCLInit(CodeBuilder code) {
        // generated subclasses inherit the initialized storage class
        if (!isObjectBased) {
            super.prependCLInit(code);
        }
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
        if (!isSpecialized) {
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
        if (jitName.equals("getElement") && jmd.isOptimized &&
                isNativeMethod("getElement$pi", jmd.optimizedMD)) {
            // Java source cannot overload getElement$p(Ctx, long) by return type alone
            MethodTypeDesc md = jmd.optimizedMD;
            classBuilder.withMethodBody(jitName + OPT, md, ClassFile.ACC_PUBLIC, code -> {
                code.aload(0).aload(1).lload(2)
                    .invokevirtual(art.CD(), "getElement$pi", md);
                addReturn(code, md.returnType());
            });
            return;
        }
        super.assembleMethod(classBuilder, method, jitName, jmd);
    }

    @Override
    protected void doAssembleMethod(ClassBuilder classBuilder, BuildContext bctx, MethodInfo method,
                                    String jitName, MethodTypeDesc md, int flags) {
        if (isSpecialized && md.returnType().equals(art.CD()) && !bctx.methodStruct.isFunction()) {
            // nLongBasedArray.add$p returns its erased storage class, while the caller
            // expects Array<Int>. The native freeze$p returns the central Array.
            MethodTypeDesc nativeMD = md.changeReturnType(getSuperCD());
            if (!isNativeMethod(jitName, nativeMD)) {
                nativeMD = md.changeReturnType(CD_Array);
            }
            if (isNativeMethod(jitName, nativeMD)) {
                MethodTypeDesc target = nativeMD;
                classBuilder.withMethodBody(jitName, md, flags, code -> {
                    code.aload(0);
                    for (int i = 0; i < md.parameterCount(); i++) {
                        load(code, md.parameterType(i), code.parameterSlot(i));
                    }
                    code.invokespecial(getSuperCD(), jitName, target)
                        .checkcast(art.CD()).areturn();
                });
                return;
            }
        }
        if (isSpecialized) {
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
        TypeConstant      baseArrayType = classStruct.getFormalType();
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

        if (!isStatic) {
            code.aload(0); // load this
        }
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
                if (stdPd.type.isNullable()) {
                    boxNullable(code, stdPd.type);
                } else {
                    box(code, stdPd.type);
                }
            }
        }

        // invoke the super method
        if (isStatic) {
            code.invokestatic(CD_Array, jitName, mdBase);
        } else {
            code.invokespecial(getSuperCD(), jitName, mdBase);
        }
        // handle any return value
        if (hasReturns) {
            ClassDesc cd = md.returnType();
            if (!cd.isPrimitive()) {
                code.checkcast(cd);
            }
            addReturn(code, cd);
        } else {
            code.return_();
        }
    }

    @Override
    protected void assembleNew(ClassBuilder classBuilder, MethodInfo constructor, String jitName,
                               JitMethodDesc jmd, List<AnnotationConstructor> annoConstructors) {
        // all constructors are native
        MethodTypeDesc md   = jmd.isOptimized ? jmd.optimizedMD : jmd.standardMD;
        String         name = jmd.isOptimized ? jitName + OPT : jitName;
        if (!isNativeMethod(name, md)) {
            // a native constructor may take the central parameter, e.g. Iterable instead of
            // Iterable<Int>, while the specialized factory must expose the exact descriptor
            JitMethodDesc  base     = getSpecializationConstructorDesc(classStruct, constructor);
            MethodTypeDesc baseMD   = jmd.isOptimized ? base.optimizedMD : base.standardMD;
            MethodTypeDesc nativeMD = isObjectBased
                    ? baseMD.dropParameterTypes(1, 2).changeReturnType(CD_void)
                    : baseMD.changeReturnType(art.CD());
            classBuilder.withMethodBody(name, md, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
                if (!isNativeMethod(isObjectBased ? "$init" : name, nativeMD)) {
                    code.aload(0).loadConstant("Array constructor " + name)
                        .invokestatic(CD_Exception, "$unsupported", mdx(CD_nException, CD_JavaString))
                        .athrow();
                    return;
                }
                if (isObjectBased) {
                    code.new_(art.CD()).dup().aload(0).aload(1)
                        .invokespecial(art.CD(), INIT_NAME, MD_xvmInitType)
                        .dup().aload(0);
                }
                for (int i = isObjectBased ? 2 : 0; i < md.parameterCount(); i++) {
                    load(code, md.parameterType(i), code.parameterSlot(i));
                }
                if (isObjectBased) {
                    code.invokevirtual(CD_ObjectBasedArray, "$init", nativeMD);
                } else {
                    code.invokestatic(art.CD(), name, nativeMD);
                }
                code.areturn();
            });
        }
        if (jmd.isOptimized && !isNativeMethod(jitName, jmd.standardMD)) {
            assembleMethodWrapper(classBuilder, jitName, jmd);
        }
    }

    @Override
    protected void assembleXvmType(ClassBuilder classBuilder) {
        // Array.java implements "$xvmType(Ctx ctx)"
    }
}
