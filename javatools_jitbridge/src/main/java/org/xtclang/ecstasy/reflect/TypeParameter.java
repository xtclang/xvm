package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nConst;

import org.xtclang.ecstasy.text.String;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.TypeParameter}
 */
@JitGenerated
public class TypeParameter extends nConst {

    private TypeParameter() {
        super(null);
    }

    /**
     * The {@link TypeConstant type} for {@link TypeParameter}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) TypeParameter.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.TypeParameter");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    @JitName
    @JitGenerated
    public static TypeParameter $new(Ctx ctx, String name, TypeTemplate type) {
        return null;
    }

    @JitName
    @JitGenerated
    public static void construct(Ctx ctx, TypeParameter thi$, String name, TypeTemplate type) {
    }

    @JitName
    @JitGenerated
    public static TypeParameter $new(Ctx ctx, TypeParameter param, TypeTemplate type) {
        return null;
    }

    @JitName
    @JitGenerated
    public static void construct(Ctx ctx, TypeParameter thi$, TypeParameter param, TypeTemplate type) {
    }
}
