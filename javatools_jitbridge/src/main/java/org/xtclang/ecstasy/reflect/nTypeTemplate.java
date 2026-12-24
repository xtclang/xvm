package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.text.String;

import org.xvm.asm.Annotation;
import org.xvm.asm.ClassStructure;
import org.xvm.asm.Component;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.PropertyStructure;

import org.xvm.asm.constants.AnnotatedTypeConstant;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the {@link TypeTemplate} interface.
 */
public class nTypeTemplate
        extends nConst
        implements TypeTemplate {

    private nTypeTemplate(Ctx ctx, TypeConstant type) {
        super(ctx);
        this.$type = type;
    }

    /**
     * The {@link TypeConstant} this template represents.
     */
    public final TypeConstant $type;

    /**
     * The {@link TypeConstant type} for {@link nTypeTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nTypeTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.TypeTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The native getter for the property:
     * {@code @RO String? name}.
     */
    public Object name$get(Ctx ctx) {
        if ($type.isSingleDefiningConstant()
            && $type.getDefiningConstant() instanceof ClassConstant idClz) {
            return String.of(ctx, $type.isVirtualChild() ? idClz.getName() : idClz.getPathString());
        }
        return Nullable.Null.$INSTANCE;
    }

    /**
     * The native getter for the property:
     * {@code @RO String desc}.
     */
    public String desc$get(Ctx ctx) {
        return String.of(ctx, $type.getValueString());
    }

    /**
     * The primitive getter for the property:
     * {@code @RO Boolean explicitlyImmutable}.
     */
    public boolean explicitlyImmutable$get$p(Ctx ctx) {
        return $type.isImmutabilitySpecified();
    }

    /**
     * The primitive getter for the property:
     * {@code @RO Boolean recursive}.
     */
    public boolean recursive$get$p(Ctx ctx) {
        return $type.containsRecursiveType();
    }

    /**
     * The native getter for the property:
     * {@code @RO TypeTemplate[] underlyingTypes}.
     */
    public ArrayᐸObjectᐳ underlyingTypes$get(Ctx ctx) {
        List<TypeTemplate> underlying;
        if ($type.isModifyingType()) {
            underlying = List.of($create(ctx, $type.getUnderlyingType()));
        } else if ($type.isRelationalType()) {
            underlying = List.of($create(ctx, $type.getUnderlyingType()),
                                 $create(ctx, $type.getUnderlyingType2()));
        } else if ($type.isFormalTypeSequence()) {
            underlying = List.of($create(ctx, $type)); // turtle type
        } else {
            underlying = List.of();
        }
        return ArrayᐸObjectᐳ.$makeArray(ctx, $xvmType, underlying);
    }

    /**
     * The native getter for the property:
     * {@code @RO Form form}.
     */
    public Form form$get(Ctx ctx) {
        switch ($type.getFormat()) {
            case ParameterizedType:
            case TerminalType:
                if ($type.isSingleDefiningConstant()) {
                    return switch ($type.getDefiningConstant().getFormat()) {
                        case Module,
                             Package,
                             Class,
                             ThisClass,
                             ParentClass,
                             ChildClass,
                             IsModule,
                             IsClass,
                             IsConst         -> Form.Class.$INSTANCE;
                        case NativeClass     -> Form.Pure.$INSTANCE;
                        case Property        -> Form.FormalProperty.$INSTANCE;
                        case TypeParameter   -> Form.FormalParameter.$INSTANCE;
                        case FormalTypeChild -> Form.FormalChild.$INSTANCE;
                        default              -> throw Exception.$illegalState(ctx,
                                                "unsupported format: "
                                                     + $type.getDefiningConstant().getFormat());
                    };
                } else {
                    return Form.Typedef.$INSTANCE;
                }

            case ImmutableType:
                return Form.Immutable.$INSTANCE;

            case AccessType:
                return Form.Access.$INSTANCE;

            case AnnotatedType:
                return Form.Annotated.$INSTANCE;

            case TurtleType:
                return Form.Sequence.$INSTANCE;

            case VirtualChildType:
                return Form.Child.$INSTANCE;

            case InnerChildType:
            case AnonymousClassType:
                return Form.Class.$INSTANCE;

            case PropertyClassType:
                return Form.Property.$INSTANCE;

            case UnionType:
                return Form.Union.$INSTANCE;

            case IntersectionType:
                return Form.Intersection.$INSTANCE;

            case DifferenceType:
                return Form.Difference.$INSTANCE;

            case RecursiveType:
                return Form.Typedef.$INSTANCE;

            case UnresolvedType:
            default:
                throw Exception.$illegalState(ctx, "unsupported type: " + $type);
        }
    }

    @Override
    public boolean fromClass$p(Ctx ctx) {
        if ($type.isExplicitClassIdentity(true)) {
            IdentityConstant id = $type.getSingleUnderlyingClass(true);
            ClassTemplate$Composition composition =
                    nClassTemplate.$create(ctx, (ClassStructure) id.getComponent());
            if ($type.isAnnotated()) {
                Annotation[] annotations = $type.getAnnotations();
                for (int i = annotations.length - 1; i >= 0; --i) {
                    AnnotationTemplate anno = AnnotationTemplate.$create(ctx, annotations[i]);
                    composition = ClassTemplate.AnnotatingComposition.$new(ctx, anno, composition);
                }
            }
            ctx.o0 = composition;
            return true;
        }
        return false;
    }

    @Override
    public boolean fromProperty$p(Ctx ctx) {
        if ($type.isSingleDefiningConstant()) {
            Constant def = $type.getDefiningConstant();
            if (def instanceof PropertyConstant prop) {
                ctx.o0 = nPropertyTemplate.$create(ctx, (PropertyStructure) prop.getComponent());
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean modifying$p(Ctx ctx) {
        if ($type.isModifyingType()) {
            ctx.o0 = nTypeTemplate.$create(ctx, $type.getUnderlyingType());
            return true;
        }
        return false;
    }

    @Override
    public boolean relational$p(Ctx ctx) {
        if ($type.isRelationalType()) {
            ctx.o0 = nTypeTemplate.$create(ctx, $type.getUnderlyingType());
            ctx.o1 = nTypeTemplate.$create(ctx, $type.getUnderlyingType2());
            return true;
        }
        return false;
    }

    @Override
    public boolean contained$p(Ctx ctx) {
        if ($type.isVirtualChild() || $type.isAnonymousClass()) {
            ctx.o0 = nTypeTemplate.$create(ctx, $type.getParentType());
            return true;
        }
        return false;
    }

    @Override
    public boolean accessSpecified$p(Ctx ctx) {
        if ($type.isAccessSpecified()) {
            ctx.o0 = Access.$convert(ctx, $type.getAccess());
            return true;
        }
        return false;
    }

    @Override
    public boolean annotated$p(Ctx ctx) {
        if ($type.isAnnotated()) {
            ctx.o0 = AnnotationTemplate.$create(ctx, $type.getAnnotations()[0]);
            return true;
        }
        return false;
    }

    @Override
    public boolean parameterized$p(Ctx ctx) {
        if ($type.isParamsSpecified()) {
            List<TypeTemplate> list = new ArrayList<>();
            for (TypeConstant param : $type.getParamTypesArray()) {
                list.add(nTypeTemplate.$create(ctx, param));
            }
            ctx.o0 = ArrayᐸObjectᐳ.$makeArray(ctx, $xvmType, list);
            return true;
        }
        return false;
    }

    @Override
    public TypeTemplate purify(Ctx ctx) {
        // TODO (there is a corresponding TODO comment in the interpreter)
        return this;
    }

    @Override
    public TypeTemplate parameterize(Ctx ctx, ArrayᐸObjectᐳ paramTypes) {
        if ($type.isParamsSpecified()) {
            throw InvalidType.$create(ctx, "Already parameterized " + $type.getValueString());
        }
        int count = paramTypes == null ? 0 : Math.toIntExact(paramTypes.size$get$p(ctx));
        if (count == 0) {
            return $create(ctx, $type.adoptParameters(ctx.pool(), TypeConstant.NO_TYPES));
        }

        TypeConstant[] params = new TypeConstant[count];
        for (int i = 0; i < count; i++) {
            nTypeTemplate template = (nTypeTemplate) paramTypes.getElement$p(ctx, i);
            params[i] = template.$type;
        }
        return $create(ctx, ctx.pool().ensureParameterizedTypeConstant($type, params));
    }

    @Override
    public TypeTemplate annotate(Ctx ctx, AnnotationTemplate anno) {
        TypeConstant     thisType   = $type;
        nClassTemplate   template   = (nClassTemplate) anno.template$get(ctx);
        ClassStructure   mixinClass = (ClassStructure) template.$component;
        IdentityConstant mixinId    = mixinClass.getIdentityConstant();

        if (mixinClass.getFormat() == Component.Format.ANNOTATION) {
            ConstantPool pool     = ctx.pool();
            TypeConstant typeInto = mixinClass.getTypeInto();

            // if an annotation is parameterized, we should attempt to adopt the parameters
            if (typeInto.isParamsSpecified() && !thisType.isParamsSpecified()) {
                thisType = thisType.adoptParameters(pool, typeInto);
            }

            // note, that the annotation could be into the Class itself
            if (thisType.isA(typeInto) ||
                    pool.ensureParameterizedTypeConstant(pool.typeClass(), thisType).isA(typeInto)) {

                ArrayᐸObjectᐳ args  = anno.arguments$get(ctx);
                long          count = args.size$get$p(ctx);
                Constant[]    constants;
                if (count > 0) {
                    // TODO - see xRTTypeTemplate.invokeAnnotate - we would somehow need to get a
                    //  Constant from an Argument
                    constants = Constant.NO_CONSTS;
                } else {
                    constants = Constant.NO_CONSTS;
                }

                AnnotatedTypeConstant typeAnno = pool.ensureAnnotatedTypeConstant(mixinId, constants, thisType);
                return $create(ctx, typeAnno);
            }
        }
        throw InvalidType.$create(ctx, "Invalid annotation: " + mixinId.getValueString());
    }

    @Override
    public boolean isA$p(Ctx ctx, TypeTemplate that) {
        return $type.isA(((nTypeTemplate) that).$type);
    }

    @Override
    public boolean resolveFormalType$p(Ctx ctx, String typeName) {
        TypeConstant resolved = $type.resolveGenericType(typeName.toString());
        if (resolved != null) {
            ctx.o0 = nTypeTemplate.$create(ctx, resolved);
            return true;
        }
        return false;
    }

    @Override
    public boolean reifyWithin$p(Ctx ctx, TypeSystem typeSystem) {
        // TODO - not sure if this is correct
        ctx.o0 = nType.$ensureType(ctx, $type);
        return true;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    /**
     * Create a {@link nTypeTemplate} from a {@link TypeConstant}.
     */
    public static nTypeTemplate $create(Ctx ctx, TypeConstant type) {
        // TODO cache templates?
        return new nTypeTemplate(ctx, type);
    }
}
