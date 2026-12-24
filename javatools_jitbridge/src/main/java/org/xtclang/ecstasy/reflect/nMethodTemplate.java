package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the interface {@link MethodTemplate}
 */
public class nMethodTemplate
        extends nComponentTemplate
        implements MethodTemplate {

    private nMethodTemplate(Ctx ctx, MethodStructure structure) {
        super(ctx, structure);
    }

    /**
     * The {@link TypeConstant type} for {@link nMethodTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nMethodTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.MethodTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The native getter method for the property:
     * {@code @RO MultiMethodTemplate parent}.
     */
    @Override
    public MultiMethodTemplate parent$get(Ctx ctx) {
        return (MultiMethodTemplate) super.parent$get(ctx);
    }

    /**
     * The native getter method for the property:
     * {@code Annotation[] annotations}.
     */
    public ArrayᐸObjectᐳ annotations$get(Ctx ctx) {
        MethodStructure  struct = (MethodStructure) $component;
        List<Annotation> list   = new ArrayList<>();
        for (org.xvm.asm.Annotation annotation : struct.getAnnotations()) {
            list.add(Annotation.$convert(ctx, annotation));
        }
        return ArrayᐸObjectᐳ.$makeArray(ctx, Annotation.$xvmType, list);
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean hasCode}.
     */
    public boolean hasCode$get$p(Ctx ctx) {
        return ((MethodStructure) $component).hasCode();
    }

    /**
     * The native getter method for the property:
     * {@code ParameterTemplate[] parameters}.
     */
    public ArrayᐸObjectᐳ parameters$get(Ctx ctx) {
        MethodStructure         struct = (MethodStructure) $component;
        List<ParameterTemplate> list   = new ArrayList<>();
        for (org.xvm.asm.Parameter param : struct.getParamArray()) {
            list.add(new nParameterTemplate(ctx, param));
        }
        return ArrayᐸObjectᐳ.$makeArray(ctx, nParameterTemplate.$xvmType, list);
    }

    /**
     * The native getter method for the property:
     * {@code ParameterTemplate[] returns}.
     */
    public ArrayᐸObjectᐳ returns$get(Ctx ctx) {
        MethodStructure         struct = (MethodStructure) $component;
        List<ParameterTemplate> list   = new ArrayList<>();
        for (org.xvm.asm.Parameter param : struct.getReturnArray()) {
            list.add(new nParameterTemplate(ctx, param));
        }
        return ArrayᐸObjectᐳ.$makeArray(ctx, nParameterTemplate.$xvmType, list);
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    @Override
    protected TypeConstant $getChildType(Ctx ctx) {
        return nComponentTemplate.$xvmType;
    }

    /**
     * Create a {@link nMethodTemplate} for the specified {@link MethodStructure}.
     */
    public static nMethodTemplate $create(Ctx ctx, MethodStructure structure) {
        // TODO cache templates?
        return new nMethodTemplate(ctx, structure);
    }
}
