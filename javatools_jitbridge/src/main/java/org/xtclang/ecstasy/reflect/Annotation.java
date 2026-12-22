package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.nUtil;
import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

import org.xvm.runtime.Utils;

/**
 * The native implementation of {@code ecstasy.reflect.Annotation}.
 */
@JitGenerated
public class Annotation extends nConst {

    private Annotation() {
        super(null);
    }

    /**
     * The native field for the {@code annoClass} property.
     */
    public Class annoClass;

    /**
     * The native field for the {@code arguments} property.
     */
    public ArrayᐸObjectᐳ arguments;

    /**
     * The {@link TypeConstant type} for {@link Annotation}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) Annotation.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.Annotation");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The constructor
     * {@code Annotation(Class annoClass, Argument[] arguments = [])}
     */
    @JitGenerated
    @JitName
    public static Annotation $new(Ctx ctx, Class annoClass, ArrayᐸObjectᐳ arguments) {
        return null;
    }

    /**
     * The constructor
     * {@code Annotation(Class annoClass, Argument[] arguments = [])}
     */
    @JitGenerated
    @JitName
    public static void construct(Ctx ctx, Annotation thi$, Class annoClass, ArrayᐸObjectᐳ arguments) {
    }

    // TODO remove when the JIT can compile and execute this from natural code
    public long estimateStringLength$p(Ctx ctx) {
        long count  = arguments.size$get$p(ctx);
        long length = 1 + annoClass.displayName$get(ctx).size$get$p(ctx);

        // parentheses and comma-space separators add two characters per argument
        for (long i = 0; i < count; i++) {
            Argument arg = (Argument) arguments.getElement$p(ctx, i);
            length += 2 + arg.estimateStringLength$p(ctx);
        }
        return length;
    }

    // TODO remove when the JIT can compile and execute this from natural code
    public AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        appender = appender.add$p(ctx, '@');
        appender = annoClass.displayName$get(ctx).appendTo(ctx, appender);
        long count = arguments.size$get$p(ctx);
        if (count > 0) {
            appender = appender.add$p(ctx, '(');
            for (long i = 0; i < count; i++) {
                Argument arg = (Argument) arguments.getElement$p(ctx, i);
                if (i != 0) {
                    appender = appender.add$p(ctx, ',');
                    appender = appender.add$p(ctx, ' ');
                }
                appender = arg.appendTo(ctx, appender);
            }
            appender = appender.add$p(ctx, ')');
        }
        return appender;
    }

    // ----- JIT helpers ---------------------------------------------------------------------------

    /**
     * @return the native {@link Annotation} instance created from an Ecstasy ASM
     * {@link org.xvm.asm.Annotation} instance.
     */
    public static Annotation $convert(Ctx ctx, org.xvm.asm.Annotation annotation) {
        IdentityConstant id     = (IdentityConstant) annotation.getAnnotationClass();
        Class            clz    = Class.$xvmClass(ctx, id.getType());
        Constant[]       params = annotation.getParams();

        MethodStructure constructor = id.getComponent() instanceof ClassStructure structure
                ? structure.findMethod("construct", params.length)
                : null;

        int            count = constructor == null ? params.length : constructor.getParamCount();
        List<Argument> list  = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            Constant arg = Utils.getAnnoArgument(constructor, params, i);
            if (arg == null) {
                throw Exception.$illegalState(ctx, "Missing annotation argument " + i + " for "
                        + id.getValueString());
            }
            Object value = nUtil.loadConstant(ctx, arg);
            list.add(Argument.$newInstance(ctx, arg.getType(), value, Nullable.Null.$INSTANCE));
        }
        ArrayᐸObjectᐳ args = ArrayᐸObjectᐳ.$makeArray(ctx, Argument.$baseType, list);

        return $new(ctx, clz, args);
    }
}
