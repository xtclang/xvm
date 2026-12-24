package org.xvm.javajit.builders;

import java.lang.classfile.CodeBuilder;

import java.lang.constant.ClassDesc;

import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.TypeSystem.Artifact;

import static java.lang.constant.ConstantDescs.INIT_NAME;

/**
 * The builder for Package types.
 */
public class PackageBuilder
        extends CommonBuilder {

    public PackageBuilder(TypeSystem typeSystem, Artifact art) {
        super(typeSystem, art);
    }

    @Override
    public ClassDesc getSuperCD() {
        return CD_nPackage;
    }

    @Override
    protected void callSuperInitializer(CodeBuilder code) {
        // super($ctx, type);
        code.aload(0)
            .aload(code.parameterSlot(0));
        loadPoolConstant(code, thisType);
        code.invokespecial(getSuperCD(), INIT_NAME, MD_xvmInitType);
    }
}
