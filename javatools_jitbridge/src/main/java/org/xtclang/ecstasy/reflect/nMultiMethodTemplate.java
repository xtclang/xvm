package org.xtclang.ecstasy.reflect;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.MultiMethodStructure;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the interface {@link MultiMethodTemplate}
 */
public class nMultiMethodTemplate
        extends nComponentTemplate
        implements MultiMethodTemplate {

    public nMultiMethodTemplate(Ctx ctx, MultiMethodStructure structure) {
        super(ctx, structure);
    }

    /**
     * The {@link TypeConstant type} for {@link nMultiMethodTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nMultiMethodTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.MultiMethodTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    @Override
    protected TypeConstant $getChildType(Ctx ctx) {
        return nMethodTemplate.$xvmType;
    }

    /**
     * Create a {@link nMultiMethodTemplate} from the specified {@link MultiMethodStructure}.
     */
    public static nMultiMethodTemplate $create(Ctx ctx, MultiMethodStructure structure) {
        // TODO cache templates?
        return new nMultiMethodTemplate(ctx, structure);
    }
}
