package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import java.util.concurrent.ConcurrentHashMap;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.MultiMethodStructure;
import org.xvm.asm.PropertyStructure;

import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.StringConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the interface {@link ClassTemplate}
 */
public class nClassTemplate
        extends nComponentTemplate
        implements ClassTemplate {

    /**
     * Create a {@link nClassTemplate} wrapping a {@link ClassStructure}.
     */
    public nClassTemplate(Ctx ctx, ClassStructure structure) {
        super(ctx, structure);
    }

    /**
     * The {@link TypeConstant type} for {@link nClassTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nClassTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.ClassTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The native getter method for the property:
     * {@code @RO String? implicitName}.
     */
    public Object implicitName$get(Ctx ctx) {
        ClassStructure   clz = (ClassStructure) $component;
        IdentityConstant id  = clz.getIdentityConstant();
        if (id instanceof ClassConstant idClz) {
            var alias = idClz.getImplicitImportName();
            if (alias != null) {
                return String.of(ctx, alias);
            }
        }
        return Nullable.Null.$INSTANCE;
    }

    /**
     * The native getter method for the property:
     * {@code @RO Contribution[] contribs}.
     */
    public ArrayᐸObjectᐳ contribs$get(Ctx ctx) {
        ClassStructure     clz    = (ClassStructure) $component;
        List<Contribution> values = new ArrayList<>();
        Action             action;

        var list = clz.getContributionsAsList();
        for (var contrib : list) {
            TypeConstant type        = contrib.getTypeConstant();
            Object       delegatee   = Nullable.Null.$INSTANCE; // PropertyTemplate?
            Object       constraints = Nullable.Null.$INSTANCE; // Map<String, TypeTemplate>?

            switch (contrib.getComposition()) {
                case Annotation:
                    action = Action.AnnotatedBy.$INSTANCE;
                    // the ingredient is the annotated class, including the original arguments
                    type = ctx.pool().ensureAnnotatedTypeConstant(
                            clz.getIdentityConstant().getType(), contrib.getAnnotation());
                    break;
                case Extends:
                    action = Action.Extends.$INSTANCE;
                    break;
                case Implements:
                    action = Action.Implements.$INSTANCE;
                    break;
                case Delegates:
                    action = Action.Delegates.$INSTANCE;
                    break;
                case Incorporates:
                    action = Action.Incorporates.$INSTANCE;
                    // TODO - requires Map support
                    //  1. Retrieve the constraints using contrib.getTypeParams().
                    //  2. Convert each parameter name to an Ecstasy String.
                    //  3. Convert each constraint to a TypeTemplate, substituting Object for unconstrained parameters.
                    //  4. Construct an Ecstasy ListMap<String, TypeTemplate>.
                    //  5. Pass it to Contribution.$new() as constraints.
                    break;
                case Into:
                    action = Action.MixesInto.$INSTANCE;
                    break;
                case Import:
                    action = Action.Imports.$INSTANCE;
                    break;
                default:
                    throw Exception.$illegalState(ctx, "Unsupported composition: "
                            + contrib.getComposition());
            }
            nTypeTemplate template = nType.$ensureType(ctx, type).template$get(ctx);
            values.add(Contribution.$new(ctx, action, template, delegatee, constraints));
        }

        return ArrayᐸObjectᐳ.$makeArray(ctx, Contribution.$xvmType, values);
    }

    /**
     * The native getter method for the property:
     * {@code @RO TypeParameter[] typeParams}.
     */
    public ArrayᐸObjectᐳ typeParams$get(Ctx ctx) {
        ClassStructure      clz    = (ClassStructure) $component;
        List<TypeParameter> values = new ArrayList<>();

        List<Map.Entry<StringConstant, TypeConstant>> list = clz.getTypeParamsAsList();
        for (Map.Entry<StringConstant, TypeConstant> entry : list) {
            String        name = String.of(ctx, entry.getKey().getValue());
            nTypeTemplate type = nTypeTemplate.$create(ctx, entry.getValue());
            values.add(TypeParameter.$new(ctx, name, type));
        }

        return ArrayᐸObjectᐳ.$makeArray(ctx, TypeParameter.$xvmType, values);
    }

    /**
     * The native getter method for the property:
     * {@code @RO ClassTemplate![] classes}.
     */
    public ArrayᐸObjectᐳ classes$get(Ctx ctx) {
        ClassStructure      clz    = (ClassStructure) $component;
        List<ClassTemplate> values = new ArrayList<>();

        for (var child : clz.children()) {
            switch (child.getFormat()) {
            case INTERFACE:
            case CLASS:
            case CONST:
            case ENUM:
            case ENUMVALUE:
            case ANNOTATION:
            case MIXIN:
            case SERVICE:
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
        ClassStructure            clz    = (ClassStructure) $component;
        List<MultiMethodTemplate> values = new ArrayList<>();

        for (var child : clz.children()) {
            if (child instanceof MultiMethodStructure method) {
                values.add(nMultiMethodTemplate.$create(ctx, method));
            }
        }

        return ArrayᐸObjectᐳ.$makeArray(ctx, nMultiMethodTemplate.$xvmType, values);
    }

    /**
     * The native getter method for the property:
     * {@code @RO PropertyTemplate[] properties}.
     */
    public ArrayᐸObjectᐳ properties$get(Ctx ctx) {
        ClassStructure         clz    = (ClassStructure) $component;
        List<PropertyTemplate> values = new ArrayList<>();

        for (var child : clz.children()) {
            if (child instanceof PropertyStructure prop) {
                values.add(nPropertyTemplate.$create(ctx, prop));
            }
        }

        return ArrayᐸObjectᐳ.$makeArray(ctx, nPropertyTemplate.$xvmType, values);
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean singleton}.
     */
    public boolean singleton$get$p(Ctx ctx) {
        return ((ClassStructure) $component).isSingleton();
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean hasDefault}.
     */
    public boolean hasDefault$get$p(Ctx ctx) {
        return ((ClassStructure) $component).getNormalizedType().getDefaultValue() != null;
    }

    /**
     * The native getter method for the property:
     * {@code @RO SourceCodeInfo? sourceInfo}.
     */
    public Object sourceInfo$get(Ctx ctx) {
        // TODO org.xvm.asm.ClassStructure does not currently retain the declaration line number
        return Nullable.Null.$INSTANCE;
    }

    /**
     * The native getter method for the property:
     * {@code @RO TypeTemplate type}.
     */
    public TypeTemplate type$get(Ctx ctx) {
        ClassStructure clz  = (ClassStructure) $component;
        TypeConstant   type = clz.getIdentityConstant().getType();
        return nTypeTemplate.$create(ctx, type);
    }

    /**
     * The native getter method for the property:
     * {@code @RO Boolean virtualChild}.
     */
    public boolean virtualChild$get$p(Ctx ctx) {
        return ((ClassStructure) $component).isVirtualChild();
    }

    @Override
    public Class ensureClass(Ctx ctx, ArrayᐸObjectᐳ actualTypes) {
        throw Exception.$unsupported(ctx,
                "TODO: This Composition has not been loaded into a container");
    }

    @Override
    public boolean deannotate$p(Ctx ctx) {
        // ClassTemplate annotations are actually contributions
        return false;
    }

    @Override
    public boolean fromProperty$p(Ctx ctx) {
        return false;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    @Override
    protected TypeConstant $getChildType(Ctx ctx) {
        return nComponentTemplate.$xvmType;
    }

    // TODO Temporary cache until reflection template caching is implemented.
    private static final Map<TypeConstant, nClassTemplate> TEMPLATE_CACHE =
            new ConcurrentHashMap<>();

    public static nClassTemplate $create(Ctx ctx, ClassStructure structure) {
        return TEMPLATE_CACHE.computeIfAbsent(structure.getFormalType(),
                type -> new nClassTemplate(ctx, structure));
    }
}
