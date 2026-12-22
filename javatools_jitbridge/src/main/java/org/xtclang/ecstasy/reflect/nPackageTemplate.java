package org.xtclang.ecstasy.reflect;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.PackageStructure;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the interface {@link PackageTemplate}
 */
public class nPackageTemplate
        extends nClassTemplate
        implements PackageTemplate {

    protected nPackageTemplate(Ctx ctx, PackageStructure structure) {
        super(ctx, structure);
    }

    /**
     * The {@link TypeConstant type} for {@link nPackageTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nPackageTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.PackageTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    @Override
    public boolean imported$p(Ctx ctx) {
        PackageStructure pkg = (PackageStructure) $component;
        if (pkg.isModuleImport()) {
            ctx.o0 = nModuleTemplate.$create(ctx, pkg.getImportedModule());
            return true;
        }
        return false;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    /**
     * Create a {@link nPackageTemplate} from the specified {@link PackageStructure}.
     */
    public static nPackageTemplate $create(Ctx ctx, PackageStructure component) {
        // TODO cache templates?
        return new nPackageTemplate(ctx, component);
    }
}
