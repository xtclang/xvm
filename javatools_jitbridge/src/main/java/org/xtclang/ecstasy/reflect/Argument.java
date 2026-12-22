package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.Object;
import org.xtclang.ecstasy.nEnum;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.nUtil;
import org.xtclang.ecstasy.text.Char;
import org.xtclang.ecstasy.text.String;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.javajit.Builder;
import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.annotations.JitGenerated;

/**
 * The native implementation of {@code ecstasy.reflect.Argument}.
 */
@JitGenerated
public class Argument extends nConst {

    private Argument() {
        super(null);
    }

    /**
     * The base {@link TypeConstant type} for {@link Argument}.
     */
    public static TypeConstant $baseType;

    static  {
        ModuleLoader  loader = (ModuleLoader) Argument.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.Argument");
        $baseType = pool.ensureTerminalTypeConstant(clz);
    }

    @JitGenerated
    public long estimateStringLength$p(Ctx ctx) {
        return 0L;
    }

    @JitGenerated
    public AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        return appender;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    /**
     * Create a new {@link Argument} of the correct generic type.
     *
     * @param ctx       the current {@link Ctx context}
     * @param type  the argument's generic Referent type (which could be different to the
     *                  value's type, although value.is(Referent) == true). E.g. for
     *                  {@code Argument<String?>} the referent is {@code Nullable | String} so the
     *                  value could be either of Nullable or String.
     * @param value     the argument value
     * @param name      the argument name
     *
     * @return a new instance of an {@link Argument}
     */
    public static Argument $newInstance(Ctx ctx, TypeConstant type, Object value, Object name) {
        ConstantPool pool    = ctx.pool();
        TypeConstant argType = pool.ensureParameterizedTypeConstant(Argument.$baseType, type);

        try {
            var argClass = nUtil.loadJavaICClass(ctx, argType);

            // Argument<Referent extends Passable>(Referent value, String? name = Null)
            java.lang.reflect.Method instor;
            if (type.isJitPrimitive()) {
                var referentClass = nUtil.loadJavaICClass(ctx, type);
                instor = argClass.getDeclaredMethod(Builder.NEW, Ctx.class, TypeConstant.class,
                        referentClass, Object.class);
            } else {
                instor = argClass.getDeclaredMethod(Builder.NEW, Ctx.class,  TypeConstant.class,
                        Object.class, Object.class);
            }
            return (Argument) instor.invoke(null, ctx, argType, value, name);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
