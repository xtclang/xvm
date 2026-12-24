package org.xtclang.ecstasy.reflect;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.TypedefStructure;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the interface {@link TypedefTemplate}
 */
public class nTypedefTemplate
        extends nComponentTemplate
        implements TypedefTemplate {

    public nTypedefTemplate(Ctx ctx, TypedefStructure structure) {
        super(ctx, structure);
    }

    /**
     * The {@link TypeConstant type} for {@link nTypedefTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nTypedefTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.TypedefTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The native getter method for the property:
     * {@code @RO TypeTemplate referredToType}.
     */
    public TypeTemplate referredToType$get(Ctx ctx) {
        return nTypeTemplate.$create(ctx, ((TypedefStructure) $component).getType());
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    @Override
    protected TypeConstant $getChildType(Ctx ctx) {
        return nComponentTemplate.$xvmType;
    }

    public static nTypedefTemplate $create(Ctx ctx, TypedefStructure structure) {
        // TODO cache templates?
        return new nTypedefTemplate(ctx, structure);
    }
}
