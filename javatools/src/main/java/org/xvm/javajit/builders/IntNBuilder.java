package org.xvm.javajit.builders;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import java.util.List;

import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.TypeSystem;

import org.xvm.javajit.builders.AnnotationHelper.AnnotationConstructor;

import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;

/**
 * The builder for IntN and UIntN types.
 */
public class IntNBuilder extends IntNumberBuilder {

    public IntNBuilder(TypeSystem typeSystem, TypeSystem.Artifact art, ClassModel model) {
        super(typeSystem, art, model);
    }

    @Override
    public boolean shouldGenerate(IdentityConstant id) {
        return id instanceof MethodConstant && isPendingConversion(id.getName())
                || super.shouldGenerate(id);
    }

    @Override
    protected void assembleMethod(ClassBuilder classBuilder, MethodInfo method,
                                  String jitName, JitMethodDesc jmd) {
        // IntN is not a JIT primitive, so NumberBuilder.assembleMethod would hand it straight on;
        // take the generated path regardless
        assembleGeneratedOrInherited(classBuilder, method, jitName, jmd);
    }

    @Override
    protected void assembleNew(ClassBuilder classBuilder, MethodInfo constructor, String jitName,
                               JitMethodDesc jmd, List<AnnotationConstructor> annoConstructors) {

        TypeConstant[] paramTypes = constructor.getSignature().getRawParams();
        if (paramTypes.length != 1) {
            // all other constructors require native new functions
            return;
        }

        ConstantPool pool        = pool();
        ClassDesc    thisCD      = art.CD();
        String       thisName    = thisType.getSingleUnderlyingClass(false).getName();
        TypeConstant paramType   = paramTypes[0];
        int          flags       = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC;
        boolean      isBitArray  = paramType.isA(pool.typeBitArray());
        boolean      isByteArray = paramType.isA(pool.typeByteArray());

        if (isBitArray || isByteArray) {
            classBuilder.withMethodBody(jitName, jmd.standardMD, flags, code -> {
                MethodTypeDesc mdToWords = mdx(CD_long.arrayType(), CD_int);
                MethodTypeDesc mdBox     = md(thisCD, CD_long.arrayType());
                ClassDesc      arrayCD   = jmd.standardParams[0].cd;
                int            ctxSlot   = code.parameterSlot(jmd.standardCtx());
                int            arraySlot = code.parameterSlot(jmd.getImplicitParamCount());
                boolean        unsigned  = thisName.equals("UIntN");

                code.aload(arraySlot)
                    .aload(ctxSlot)
                    .loadConstant(unsigned ? 0 : 1)
                    .invokevirtual(arrayCD, "$toWords", mdToWords)
                    .invokestatic(thisCD, "$box", mdBox)
                    .areturn();
            });
        }
    }
}
