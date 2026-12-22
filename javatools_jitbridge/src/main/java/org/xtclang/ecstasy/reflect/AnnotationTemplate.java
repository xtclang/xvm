package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;

import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.nObject;
import org.xtclang.ecstasy.nUtil;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.AnnotatingTemplate}.
 */
@JitGenerated
public class AnnotationTemplate extends nConst {

    private AnnotationTemplate() {
        super(null);
    }

    /**
     * The {@link TypeConstant type} for {@link AnnotationTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) AnnotationTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.AnnotationTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The constructor
     * {@code AnnotationTemplate(ClassTemplate template, Argument[] arguments)}.
     */
    @JitGenerated
    @JitName
    public static AnnotationTemplate $new(Ctx ctx, ClassTemplate template, ArrayᐸObjectᐳ arguments) {
        return null;
    }

    /**
     * The constructor
     * {@code AnnotationTemplate(ClassTemplate template, Argument[] arguments)}.
     */
    @JitGenerated
    @JitName
    public static void construct(Ctx ctx, AnnotationTemplate thi$, ClassTemplate template, ArrayᐸObjectᐳ arguments) {
    }

    /**
     * The native implementation of the getter method for the property:
     * {@code ClassTemplate template}.
     */
    @JitGenerated
    public ClassTemplate template$get(Ctx ctx) {
        return null;
    }

    /**
     * The native implementation of the getter method for the property:
     * {@code Argument[] arguments}.
     */
    @JitGenerated
    public ArrayᐸObjectᐳ arguments$get(Ctx ctx) {
        return null;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    /**
     * @return an {@code AnnotationTemplate} instance created from an Ecstasy ASM
     *         {@code org.xvm.asm.Annotation}.
     */
    public static AnnotationTemplate $create(Ctx ctx, org.xvm.asm.Annotation ann) {
        IdentityConstant id      = (IdentityConstant) ann.getAnnotationClass();
        ClassTemplate    clz     = nClassTemplate.$create(ctx, (ClassStructure) id.getComponent());
        List<Argument>   argList = new ArrayList<>();

        for (org.xvm.asm.Constant param : ann.getParams()) {
            nObject value = nUtil.loadConstant(ctx, param);
            argList.add(Argument.$newInstance(ctx, param.getType(), value, Nullable.Null.$INSTANCE));
        }

        ArrayᐸObjectᐳ args = ArrayᐸObjectᐳ.$makeArray(ctx, Argument.$baseType, argList);
        return AnnotationTemplate.$new(ctx, clz, args);
    }
}
