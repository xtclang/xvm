package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.PropertyStructure;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the interface {@link ClassTemplate} for property classes.
 */
public class nPropertyClassTemplate
        extends nComponentTemplate
        implements ClassTemplate {

    private nPropertyClassTemplate(Ctx ctx, PropertyStructure structure) {
        super(ctx, structure);
    }

    private static final ArrayᐸObjectᐳ NO_PARAMS;

    static {
        ModuleLoader loader = (ModuleLoader) nPropertyClassTemplate.class.getClassLoader();
        Ctx          ctx    = loader.getCtx();
        NO_PARAMS = ArrayᐸObjectᐳ.$makeArray(ctx, TypeParameter.$xvmType);
    }

    /**
     * The native getter method for the property:
     * {@code @RO String? implicitName}.
     */
    public Object implicitName$get(Ctx ctx) {
        return Nullable.Null.$INSTANCE;
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean virtualChild}.
     */
    public boolean virtualChild$get(Ctx ctx) {
        return false;
    }

    /**
     * The native getter method for the property:
     * {@code @RO Contribution[] contribs}.
     */
    public ArrayᐸObjectᐳ contribs$get(Ctx ctx) {
        PropertyStructure  clz    = (PropertyStructure) $component;
        List<Contribution> values = new ArrayList<>();
        Action             action;

        var list = clz.getContributionsAsList();
        for (var contrib : list) {
            nType type = nType.$ensureType(ctx, contrib.getTypeConstant());
            nTypeTemplate template    = type.template$get(ctx);
            Object        delegatee   = Nullable.Null.$INSTANCE;
            Object        constraints = Nullable.Null.$INSTANCE;

            switch (contrib.getComposition()) {
                case Annotation:
                    action = Action.AnnotatedBy.$INSTANCE;
                    break;
                case Extends:
                    action = Action.Extends.$INSTANCE;
                    break;
                case Implements:
                    action = Action.Implements.$INSTANCE;
                    break;
                default:
                    throw Exception.$illegalState(ctx, "Unsupported composition: "
                            + contrib.getComposition());
            }
            values.add(Contribution.$new(ctx, action, template, delegatee, constraints));
        }

        return ArrayᐸObjectᐳ.$makeArray(ctx, Contribution.$xvmType, values);
    }

    /**
     * The native getter method for the property:
     * {@code @RO TypeParameter[] typeParams}.
     */
    public ArrayᐸObjectᐳ typeParams$get(Ctx ctx) {
        return NO_PARAMS;
    }

    /**
     * The native getter method for the property:
     * {@code @RO ClassTemplate![] classes}.
     */
    public ArrayᐸObjectᐳ classes$get(Ctx ctx) {
        PropertyStructure   clz    = (PropertyStructure) $component;
        List<ClassTemplate> values = new ArrayList<>();

        for (var child : clz.children()) {
            switch (child.getFormat()) {
            case CLASS:
            case CONST:
                values.add(nClassTemplate.$create(ctx, (ClassStructure) child));
                break;
            }
        }

        return ArrayᐸObjectᐳ.$makeArray(ctx, nClassTemplate.$xvmType, values);
    }

    /**
     * The native getter method for the property:
     * {@code @RO MultiMethodTemplate[] multimethods}.
     */
    public ArrayᐸObjectᐳ multimethods$get(Ctx ctx) {
        throw Exception.$unsupported(ctx, "Not Implemented");
    }

    /**
     * The native getter method for the property:
     * {@code @RO PropertyTemplate[] properties}.
     */
    public ArrayᐸObjectᐳ properties$get(Ctx ctx) {
        PropertyStructure      clz    = (PropertyStructure) $component;
        List<PropertyTemplate> values = new ArrayList<>();

        for (var child : clz.children()) {
            if (child instanceof PropertyStructure prop) {
                values.add(nPropertyTemplate.$create(ctx, prop));
            }
        }

        return ArrayᐸObjectᐳ.$makeArray(ctx, nPropertyTemplate.$xvmType, values);
    }

    @Override
    public boolean fromProperty$p(Ctx ctx) {
        return true;
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean singleton}.
     */
    public boolean singleton$get$p(Ctx ctx) {
        return false;
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean hasDefault}.
     */
    public boolean hasDefault$get$p(Ctx ctx) {
        return false;
    }

    /**
     * The native getter method for the property:
     * {@code @RO SourceCodeInfo? sourceInfo}.
     */
    public Object sourceInfo$get(Ctx ctx) {
        return Nullable.Null.$INSTANCE;
    }

    /**
     * The native getter method for the property:
     * {@code @RO TypeTemplate type}.
     */
    public TypeTemplate type$get(Ctx ctx) {
        PropertyStructure clz  = (PropertyStructure) $component;
        TypeConstant      type = clz.getIdentityConstant().getType();
        return nTypeTemplate.$create(ctx, type);
    }

    @Override
    public Class ensureClass(Ctx ctx, ArrayᐸObjectᐳ actualTypes) {
        // TODO the interpreter throws Unsupported in RTPropertyClassTemplate.x
        throw Exception.$unsupported(ctx, "");
    }

    @Override
    public boolean deannotate$p(Ctx ctx) {
        // a Composition that is a ClassTemplate is not annotated
        return false;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    @Override
    protected TypeConstant $getChildType(Ctx ctx) {
        return nComponentTemplate.$xvmType;
    }

    public static nPropertyClassTemplate $create(Ctx ctx, PropertyStructure structure) {
        // TODO cache templates?
        return new nPropertyClassTemplate(ctx, structure);
    }

}
