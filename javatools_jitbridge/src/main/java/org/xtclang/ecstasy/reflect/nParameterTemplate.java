package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nObject;
import org.xtclang.ecstasy.nUtil;
import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.text.String;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the {@link ParameterTemplate} interface.
 */
public class nParameterTemplate
        extends nObject
        implements ParameterTemplate {

    public nParameterTemplate(Ctx ctx, org.xvm.asm.Parameter param) {
        super(ctx);
        this.param = param;
    }

    /**
     * The wrapped {@link org.xvm.asm.Parameter}.
     */
    private final org.xvm.asm.Parameter param;

    /**
     * The {@link TypeConstant type} for {@link nParameterTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nParameterTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.ParameterTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The native getter for {@code String? name}.
     */
    public Object name$get(Ctx ctx) {
        var name = param.getName();
        return name == null ? Nullable.Null.$INSTANCE : String.of(ctx, name);
    }

    /**
     * The native getter for {@code TypeTemplate type}.
     */
    public TypeTemplate type$get(Ctx ctx) {
        return nTypeTemplate.$create(ctx, param.getType());
    }

    /**
     * The primitive getter for {@code Int index}.
     */
    public long index$get$p(Ctx ctx) {
        return param.getIndex();
    }

    /**
     * The native getter for {@code Category category}.
     */
    public Category category$get(Ctx ctx) {
        if (!param.isParameter()) {
            return param.isConditionalReturn()
                    ? Category.ConditionalReturn.$INSTANCE
                    : Category.RegularReturn.$INSTANCE;
        }
        if (param.isTypeParameter()) {
            return Category.TypeParameter.$INSTANCE;
        }
        if (param.hasDefaultValue()) {
            return Category.DefaultParameter.$INSTANCE;
        }
        return Category.RegularParameter.$INSTANCE;
    }

    /**
     * The native getter for {@code (immutable Object) defaultValue}.
     */
    public Object defaultValue$get(Ctx ctx) {
        if (param.hasDefaultValue()) {
            return nUtil.loadConstant(ctx, param.getDefaultValue());
        }
        return Nullable.Null.$INSTANCE;
    }
}
