package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.nType;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the {@link Return} interface.
 */
public class nReturn
        extends nConst
        implements Return {

    /**
     * Create a return value in a method or function signature.
     *
     * @param ctx      the current execution context
     * @param ordinal  the zero-based position in the return tuple
     * @param param    the original return declaration, or {@code null} if unavailable
     * @param type     the return type after generic type resolution
     */
    public nReturn(Ctx ctx, long ordinal, org.xvm.asm.Parameter param, TypeConstant type) {
        super(ctx);
        $ordinal = ordinal;
        $param   = param;
        $xvmType = ctx.pool().ensureParameterizedTypeConstant($baseType, type);
    }

    private final long $ordinal;

    private final org.xvm.asm.Parameter $param;

    public final TypeConstant $xvmType;

    /**
     * The base {@link TypeConstant type} for {@link Return}.
     */
    public static TypeConstant $baseType;

    static  {
        ModuleLoader  loader = (ModuleLoader) Return.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.Return");
        $baseType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    @Override
    public nType ReturnType$get(Ctx ctx) {
        return nType.$ensureType(ctx, $xvmType.getParamType(0));
    }

    @Override
    public long ordinal$get$p(Ctx ctx) {
        return $ordinal;
    }

    @Override
    public boolean hasName$p(Ctx ctx) {
        var name = $param == null ? null : $param.getName();
        if (name != null) {
            ctx.o0 = String.of(ctx, name);
            return true;
        }
        return false;
    }
}
