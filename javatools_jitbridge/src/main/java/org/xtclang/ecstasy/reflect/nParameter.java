package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.nUtil;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the {@link Parameter} interface.
 */
public class nParameter
        extends nConst
        implements Parameter {

    /**
     * Create a parameter in a method or function signature.
     *
     * @param ctx      the current execution context
     * @param ordinal  the zero-based position among the unbound parameters
     * @param param    the original parameter declaration, or {@code null} if unavailable
     * @param type     the parameter type after generic type resolution
     */
    public nParameter(Ctx ctx, long ordinal, org.xvm.asm.Parameter param, TypeConstant type) {
        super(ctx);
        this.ordinal  = ordinal;
        this.param    = param;
        this.$xvmType = ctx.pool().ensureParameterizedTypeConstant($baseType, type);
    }

    /**
     * The field for the property {@code @RO Int ordinal}.
     */
    public final long ordinal;

    /**
     * The field for the optional property name.
     */
    public final org.xvm.asm.Parameter param;

    /**
     * The type of this property.
     */
    public final TypeConstant $xvmType;

    /**
     * The base {@link TypeConstant type} for {@link Parameter}.
     */
    public static TypeConstant $baseType;

    static  {
        ModuleLoader loader = (ModuleLoader) Parameter.class.getClassLoader();
        Ctx          ctx    = loader.getCtx();
        $baseType = ctx.pool().typeParameter();
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    @Override
    public nType ParamType$get(Ctx ctx) {
        return nType.$ensureType(ctx, $xvmType.getParamType(0));
    }

    @Override
    public long ordinal$get$p(Ctx ctx) {
        return ordinal;
    }

    @Override
    public boolean hasName$p(Ctx ctx) {
        var name = param == null ? null : param.getName();
        if (name != null) {
            ctx.o0 = String.of(ctx, name);
            return true;
        }
        return false;
    }

    @Override
    public boolean formal$get$p(Ctx ctx) {
        return param != null && param.isTypeParameter();
    }

    @Override
    public boolean defaultValue$p(Ctx ctx) {
        // TODO this is incorrect, it always returns the default in ctx.o0 instead of using the
        //  primitive context fields. This then breaks code that calls this method for a
        //  primitive, as it reads the result from the context primitive fields. What we really
        //  need is a real generified Parameter implementation
        if (param != null && param.hasDefaultValue()) {
            ctx.o0 = nUtil.loadConstant(ctx, param.getDefaultValue());
            return true;
        }
        return false;
    }
}
