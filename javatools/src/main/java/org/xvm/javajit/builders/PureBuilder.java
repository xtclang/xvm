package org.xvm.javajit.builders;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.attribute.SourceFileAttribute;
import java.lang.constant.ClassDesc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.xvm.asm.constants.MethodBody;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.PropertyInfo;

import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.TypeSystem.Artifact;
import org.xvm.javajit.TypeSystem.ClassfileShape;

/**
 * Creates the Pure shape of an Ecstasy class: a Java interface declaring its virtual instance
 * methods and property accessors without their implementations or backing fields. Subclasses can
 * augment the interface hierarchy and instance contracts required by a particular representation.
 */
public class PureBuilder extends CommonBuilder {
    public PureBuilder(TypeSystem typeSystem, Artifact art, boolean assembleFunctions) {
        assert art.shape() == ClassfileShape.Pure || isEmbedded(art.clz().getFormat());
        super(typeSystem, art);

        this.assembleFunctions = assembleFunctions;
    }

    /**
     * Indicates whether to assemble static function bodies for embedded types.
     */
    private final boolean assembleFunctions;

    @Override
    public void build(ClassBuilder classBuilder) {
        classBuilder.with(SourceFileAttribute.of(classStruct.getSourceFileName()));
        classBuilder.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_INTERFACE | ClassFile.ACC_ABSTRACT);

        assembleInterfaces(classBuilder);
        assembleMethods(classBuilder);
        assembleProperties(classBuilder);
    }

    @Override
    protected boolean isCentralInterface() {
        return isCentralColumn();
    }

    @Override
    protected boolean isCentralClass() {
        return false;
    }

    @Override
    protected boolean isShoulderClass() {
        return false;
    }

    @Override
    protected boolean isLongArmClass() {
        return false;
    }

    @Override
    protected boolean isSpecializedInterface() {
        return thisType.jitHasCenterColumn(typeSystem) && !isCentralColumn();
    }

    @Override
    protected void assembleInterfaces(ClassBuilder classBuilder) {
        List<ClassDesc> interfaces = new ArrayList<>();

        if (art.shape() == ClassfileShape.Pure && isSpecializedInterface()) {
            // both iHBag<Object> and iHBag<Int> extend iHBag
            interfaces.add(getCentralInterfaceDesc(thisType));
        }

        addContributionInterfaces(typeInfo, interfaces, true);

        if (interfaces.isEmpty()) {
            interfaces.add(CD_Object);
        }

        classBuilder.withInterfaceSymbols(interfaces);
    }

    @Override
    protected void assembleMethods(ClassBuilder classBuilder) {
        for (Map.Entry<MethodConstant, MethodInfo> entry : typeInfo.getMethods().entrySet()) {
            // property methods (not at the top level) are assembled at the implementing class
            if (entry.getKey().isTopLevel()) {
                assembleMethod(classBuilder, entry.getValue());
            }
        }
    }

    @Override
    protected void assembleMethod(ClassBuilder classBuilder, MethodInfo method) {
        if (method.isFunction()) {
            if (assembleFunctions && shouldGenerate(method.getIdentity())) {
                super.assembleMethod(classBuilder, method);
            }
            return;
        }

        // omit abstract declarations for:
        // - functions, which are handled above and may be emitted as static methods
        // - constructors and validators, which run during construction
        // - non-virtual methods, such as private methods, which have no virtual dispatch contract
        // - capped methods, which forward calls to a narrowing method
        // - inherited defaults, whose superinterface implementations would be hidden
        if (!method.isCtorOrValidator() && method.isVirtual() && !method.isCapped()
                && (method.getHead().getImplementation() != MethodBody.Implementation.Default
                    || shouldGenerate(method.getIdentity()))) {
            addAbstractMethod(classBuilder, method.ensureJitMethodName(typeSystem),
                    method.getJitDesc(this));
        }
    }

    @Override
    protected void assembleProperties(ClassBuilder classBuilder) {
        for (Map.Entry<PropertyConstant, PropertyInfo> entry : typeInfo.getProperties().entrySet()) {
            PropertyInfo prop = entry.getValue();

            // omit abstract accessors for:
            // - nested properties, which belong to their enclosing member
            // - constant properties, which are static
            // - formal type properties, which represent type parameters
            // - inherited accessors, since redeclaring e.g. List.indexed on iArray would
            //   hide the inherited default getter
            if (entry.getKey().isTopLevel() && !prop.isConstant() && !prop.isFormalType()
                    && shouldGenerate(prop.getIdentity())) {
                addAbstractMethod(classBuilder, prop.ensureGetterJitMethodName(typeSystem),
                        prop.getGetterJitDesc(this, thisType));
                if (prop.isVar()) {
                    addAbstractMethod(classBuilder, prop.ensureSetterJitMethodName(typeSystem),
                            prop.getSetterJitDesc(this, thisType));
                }
            }
        }
    }
}
