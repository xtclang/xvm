package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.text.String;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.VersionTree;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the interface {@link ModuleTemplate}
 */
public class nModuleTemplate
        extends nClassTemplate
        implements ModuleTemplate {

    protected nModuleTemplate(Ctx ctx, ModuleStructure module) {
        super(ctx, module);
    }

    /**
     * The {@link TypeConstant type} for {@link nModuleTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nModuleTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.ModuleTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The native getter method for the property:
     * {@code @RO FileTemplate parent}.
     */
    @Override
    public FileTemplate parent$get(Ctx ctx) {
        return (FileTemplate) super.parent$get(ctx);
    }

    /**
     * The native getter method for the property:
     * {@code @RO String qualifiedName}.
     */
    public String qualifiedName$get(Ctx ctx) {
        ModuleStructure module = (ModuleStructure) $component;
        return String.of(ctx, module.getIdentityConstant().getName());
    }

    /**
     * The native getter method for the property:
     * {@code @RO Version? version}.
     */
    public Object version$get(Ctx ctx) {
        ModuleStructure module = (ModuleStructure) $component;
        if (module.isFingerprint()) {
            VersionTree<Boolean> vTree = module.getFingerprintVersions();
            if (!vTree.isEmpty()) {
                return Version.$new(ctx, String.of(ctx, vTree.findLowestVersion().toString()));
            }
        }
        return Nullable.Null.$INSTANCE;
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean resolved}.
     */
    public boolean resolved$get$p(Ctx ctx) {
        return $component.getFileStructure().isLinked();
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean fingerprint}.
     */
    public boolean fingerprint$get$p(Ctx ctx) {
        return ((ModuleStructure) $component).isFingerprint();
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    @Override
    protected TypeConstant $getChildType(Ctx ctx) {
        return nComponentTemplate.$xvmType;
    }

    /**
     * Create a {@link nModuleTemplate} from the specified {@link ModuleStructure}.
     */
    public static nModuleTemplate $create(Ctx ctx, ModuleStructure component) {
        // TODO cache templates?
        return new nModuleTemplate(ctx, component);
    }
}
