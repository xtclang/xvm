package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Component;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.FileStructure;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.MultiMethodStructure;
import org.xvm.asm.PackageStructure;
import org.xvm.asm.PropertyStructure;
import org.xvm.asm.TypedefStructure;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The base class for native implementations of the interface {@link ComponentTemplate}.
 */
public abstract class nComponentTemplate
        extends nConst
        implements ComponentTemplate {

    /**
     * Create a {@link nComponentTemplate} wrapping a {@link Component}.
     */
    protected nComponentTemplate(Ctx ctx, Component component) {
        super(ctx);
        this.$component = component;
    }

    /**
     * The wrapped {@link Component}.
     */
    public final Component $component;

    /**
     * The {@link TypeConstant type} for {@link nComponentTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nComponentTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.ComponentTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The native implementation of the getter method for the property:
     * {@code @RO Access access}.
     */
    public Access access$get(Ctx ctx) {
        return Access.$convert(ctx, $component.getAccess());
    }

    /**
     * The native implementation of the getter method for the property:
     * {@code @RO String? doc}.
     */
    public Object doc$get(Ctx ctx) {
        var doc = $component.getDocumentation();
        return doc == null ? Nullable.Null.$INSTANCE : String.of(ctx, doc);
    }

    /**
     * The native implementation of the getter method for the property:
     * {@code @RO Format format}.
     */
    public Format format$get(Ctx ctx) {
        return Format.$convert($component.getFormat());
    }

    /**
     * The primitive implementation of the getter method for the property:
     * {@code @RO Boolean isAbstract}.
     */
    public boolean isAbstract$get$p(Ctx ctx) {
        return $component.isAbstract();
    }

    /**
     * The primitive implementation of the getter method for the property:
     * {@code @RO Boolean isStatic}.
     */
    public boolean isStatic$get$p(Ctx ctx) {
        return $component.isStatic();
    }

    /**
     * The native implementation of the getter method for the property:
     * {@code @RO String name}.
     */
    public String name$get(Ctx ctx) {
        return String.of(ctx, $component.getSimpleName());
    }

    /**
     * The native implementation of the getter method for the property:
     * {@code @RO ComponentTemplate!? parent}.
     */
    public Object parent$get(Ctx ctx) {
        Component parent = $component.getParent();
        return parent != null ? $createComponent(ctx, parent) : Nullable.Null.$INSTANCE;
    }

    /**
     * The primitive implementation of the getter method for the property:
     * {@code @RO Boolean synthetic}.
     */
    public boolean synthetic$get$p(Ctx ctx) {
        return $component.isSynthetic();
    }

    @Override
    public ArrayᐸObjectᐳ children(Ctx ctx) {
        List<ComponentTemplate> values = new ArrayList<>();
        for (var child : $component.children()) {
            values.add($createComponent(ctx, child));
        }
        return ArrayᐸObjectᐳ.$makeArray(ctx, $getChildType(ctx), values);
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    protected abstract TypeConstant $getChildType(Ctx ctx);

    /**
     * @return an instance of the {@link ComponentTemplate} subclass corresponding to the specified
     * {@link Component}.
     */
    public static ComponentTemplate $createComponent(Ctx ctx, org.xvm.asm.Component component) {
        org.xvm.asm.Component.Format format = component.getFormat();
        return switch (format) {
            case CLASS,
                 CONST,
                 INTERFACE,
                 ENUM,
                 ENUMVALUE,
                 ANNOTATION,
                 MIXIN,
                 SERVICE     -> nClassTemplate.$create(ctx, (ClassStructure) component);
            case FILE        -> nFileTemplate.$create(ctx, (FileStructure) component);
            case MODULE      -> nModuleTemplate.$create(ctx, (ModuleStructure) component);
            case PACKAGE     -> nPackageTemplate.$create(ctx, (PackageStructure) component);
            case PROPERTY    -> nPropertyClassTemplate.$create(ctx, (PropertyStructure) component);
            case METHOD      -> nMethodTemplate.$create(ctx, (MethodStructure) component);
            case MULTIMETHOD -> nMultiMethodTemplate.$create(ctx, (MultiMethodStructure) component);
            case TYPEDEF     -> nTypedefTemplate.$create(ctx, (TypedefStructure) component);
            default          -> throw Exception.$unsupported(ctx,
                                    "Unsupported component format: " + format);
        };
    }
}
