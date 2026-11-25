package org.xvm.javajit.builders;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;

import java.util.Collection;

import org.xvm.asm.ClassStructure;

import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.PropertyInfo;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.TypeInfo;

import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.TypeSystem.Artifact;

import static java.lang.constant.ConstantDescs.CD_void;

/**
 * Augments a pure interface with virtual-child inheritance and raw backing-field access contracts.
 */
public class PureVirtualChildBuilder extends PureBuilder {
    public PureVirtualChildBuilder(TypeSystem typeSystem, Artifact art) {
        super(typeSystem, art, false);

        assert thisType.isVirtualChild();
    }

    @Override
    protected void addContributionInterfaces(TypeInfo typeInfo, Collection<ClassDesc> interfaces,
                                             boolean isInterface) {
        // passing "false" skips the "Extends" contribution; the class-chain traversal below
        // supplies the inherited child interfaces
        super.addContributionInterfaces(typeInfo, interfaces, false);

        // a phantom has no local declaration, so its underlying identity also counts as inherited
        boolean isPhantom = thisType.isPhantom();
        for (IdentityConstant id : typeInfo.getClassChain().keySet()) {
            if ((isPhantom || !id.equals(thisId)) &&
                    id.getComponent() instanceof ClassStructure clz && clz.isVirtualChildClass()) {
                TypeConstant type = id.getFormalType().resolveGenerics(pool(), thisType);
                interfaces.add(isCentralInterface() && type.jitHasCenterColumn(typeSystem)
                        ? getCentralInterfaceDesc(type)
                        : getPureImplDesc(type));
            }
        }
    }

    @Override
    protected void assembleProperties(ClassBuilder classBuilder) {
        super.assembleProperties(classBuilder);

        VirtualChildBuilder.forEachRawField(this, (name, cd) -> {
            int flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT;
            classBuilder.withMethod(FieldGet + name, md(cd), flags, _ -> {});
            classBuilder.withMethod(FieldSet + name, md(CD_void, cd), flags, _ -> {});
        });

        for (PropertyInfo prop : structInfo.getProperties().values()) {
            if (prop.isJitPotentiallyUnassigned()) {
                classBuilder.withMethod(prop.ensureJitName(typeSystem) + AssignedGet,
                        MD_xvmBoolean, ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT, _ -> {});
            }
        }
    }
}
