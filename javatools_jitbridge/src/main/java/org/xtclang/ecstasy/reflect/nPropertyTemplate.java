package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;
import org.xtclang.ecstasy.nUtil;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.PropertyStructure;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the interface {@link PropertyTemplate}
 */
public class nPropertyTemplate
        extends nComponentTemplate
        implements PropertyTemplate {

    private nPropertyTemplate(Ctx ctx, PropertyStructure structure) {
        super(ctx, structure);
    }

    /**
     * The {@link TypeConstant type} for {@link nPropertyTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nPropertyTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.PropertyTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The native getter method for the property:
     * {@code @RO TypeTemplate type}.
     */
    public TypeTemplate type$get(Ctx ctx) {
        TypeConstant type = ((PropertyStructure) $component).getType();
        return nTypeTemplate.$create(ctx, type);
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean isConstant}.
     */
    public boolean isConstant$get$p(Ctx ctx) {
        return ((PropertyStructure) $component).isConstant();
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO immutable AnnotationTemplate[] annotations}.
     */
    public ArrayᐸObjectᐳ annotations$get(Ctx ctx) {
        PropertyStructure        struct = (PropertyStructure) $component;
        List<AnnotationTemplate> list   = new ArrayList<>();
        for (org.xvm.asm.Annotation ann : struct.getPropertyAnnotations()) {
            list.add(AnnotationTemplate.$create(ctx, ann));
        }
        return ArrayᐸObjectᐳ.$makeArray(ctx, AnnotationTemplate.$xvmType, list);
    }

    @Override
    public boolean hasInitialValue$p(Ctx ctx) {
        PropertyStructure struct = (PropertyStructure) $component;
        if (struct.hasInitialValue()) {
            ctx.o0 = nUtil.loadConstant(ctx, struct.getInitialValue());
            return true;
        }
        return false;
    }

    @Override
    public boolean hasInitializer$p(Ctx ctx) {
        // TODO - not implemented in the interpreter
        return false;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    @Override
    protected TypeConstant $getChildType(Ctx ctx) {
        return nComponentTemplate.$xvmType;
    }

    /**
     * Create an {@link nPropertyTemplate} for the specified {@link PropertyStructure}.
     */
    public static nPropertyTemplate $create(Ctx ctx, PropertyStructure structure) {
        return new nPropertyTemplate(ctx, structure);
    }
}
