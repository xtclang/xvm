package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.xtclang.ecstasy.AppenderᐸCharᐳ;
import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;
import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.nUtil;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Component;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Constants;
import org.xvm.asm.PropertyStructure;

import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * All Ecstasy {@code Class<...>} types must extend this class.
 */
@JitGenerated
public class Class
        extends nConst {

    protected Class(Ctx ctx, TypeConstant publicType) {
        super(ctx);

        $publicType = publicType;

        ClassTemplate$Composition composition;
        if (publicType.isSingleDefiningConstant() &&
                publicType.getDefiningConstant() instanceof IdentityConstant id) {
            Component component = id.getComponent();
            composition = component instanceof PropertyStructure prop
                    ? nPropertyClassTemplate.$create(ctx, prop)
                    : nClassTemplate.$create(ctx, (ClassStructure) component);
        } else {
            // all we can say, it's a ComponentTemplate of Object
            Component component = ctx.pool().clzObject().getComponent();
            composition = nClassTemplate.$create(ctx, (ClassStructure) component);
        }

//         TODO when we can create canonicalParams we should be able to just call construct instead
//          of directly setting the composition field, e.g:
//        Object canonicalParams = Nullable.Null.$INSTANCE; // requires Map support
//        Object allocateStruct  = Nullable.Null.$INSTANCE;
//        Object allocateDefault = Nullable.Null.$INSTANCE;
//        construct(ctx, this, composition, canonicalParams, allocateStruct, allocateDefault);
        this.composition = composition;
    }

    /**
     * The PublicType of the class.
     */
    public final TypeConstant $publicType;

    /**
     * The field for the property {@code Composition composition}.
     */
    public ClassTemplate$Composition composition;

    @Override public TypeConstant $xvmType(Ctx ctx) {
        ConstantPool pool = ctx.pool();
        return pool.ensureClassTypeConstant(pool.clzClass(), null,
                $publicType,
                $publicType.ensureAccess(Constants.Access.PROTECTED),
                $publicType.ensureAccess(Constants.Access.PRIVATE),
                $publicType.ensureAccess(Constants.Access.STRUCT));
    }

    /**
     * The constructor:
     * {@code construct(Composition            composition,
     *                  ListMap<String, Type>? canonicalParams = Null,
     *                  Allocator?             allocateStruct  = Null,
     *                  function StructType()? allocateDefault = Null)}.
     */
    @JitName
    @JitGenerated
    public static Class $new(Ctx ctx, TypeConstant type, ClassTemplate$Composition composition,
            Object canonicalParams, Object allocateStruct,  Object allocateDefault) {
        return null;
    }

    /**
     * The constructor:
     * {@code construct(Composition            composition,
     *                  ListMap<String, Type>? canonicalParams = Null,
     *                  Allocator?             allocateStruct  = Null,
     *                  function StructType()? allocateDefault = Null)}.
     */
    @JitName
    @JitGenerated
    public static void construct(Ctx ctx, Class thi$, ClassTemplate$Composition composition,
            Object canonicalParams, Object allocateStruct,  Object allocateDefault) {
    }

    /**
     * The native implementation of the getter method for property:
     * {@code @RO Boolean abstract}.
     */
    public boolean abstract$get$p(Ctx ctx) {
        return $publicType.ensureTypeInfo().isAbstract();
    }

    /**
     * The native implementation of the getter method for property:
     * {@code Boolean Boolean virtualChild}.
     */
    public boolean virtualChild$get$p(Ctx ctx) {
        return $publicType.isVirtualChild();
    }

    /**
     * The native implementation of the lazy property calc method:
     * {@code private @Lazy PublicType singletonInstance.calc()}.
     */
    public Object singletonInstance$calc(Ctx ctx) {
        IdentityConstant id = $publicType.getSingleUnderlyingClass(true);
        return nUtil.loadConstant(ctx, ctx.pool().ensureSingletonConstConstant(id));
    }

    /**
     * The native implementation of the lazy property calc method:
     * {@code private @Lazy PublicType defaultInstance.calc()}.
     */
    public Object defaultInstance$calc(Ctx ctx) {
        Constant constant = $publicType.getDefaultValue();
        if (constant == null) {
            throw Exception.$illegalState(ctx, "baseTemplate.hasDefault && alloc != Null");
        }
        return nUtil.loadConstant(ctx, constant);
    }

    /**
     * The native implementation of
     * {@code (Class!<> deannotated, Annotation[] annotations) deannotate()}.
     */
    // TODO the JIT can compile the natural code for this method but it will not execute it calls
    //  ArrayᐸObjectᐳ.reverse() which requires ArrayᐸObjectᐳ.split to work one this are fixed we
    //  can remove this method
    @JitName
    public Class deannotate(Ctx ctx) {
        List<Annotation> annotations = new ArrayList<>();
        nType            type        = nType.$ensureType(ctx, $publicType);
        if (type.annotated$p(ctx)) {
            do {
                Annotation anno = (Annotation) ctx.o0;
                annotations.add(anno);
                type.modifying$p(ctx);
                type = (nType) ctx.o0;
            } while (type.annotated$p(ctx));
            type.fromClass$p(ctx);
            Class clz = (Class) ctx.o0;
            if (annotations.size() > 1) {
                Collections.reverse(annotations);
            }
            ctx.o0 = ArrayᐸObjectᐳ.$makeArray(ctx, Annotation.$xvmType, annotations);
            return clz;
        }
        ctx.o0 = ArrayᐸObjectᐳ.$makeArray(ctx, Annotation.$xvmType, annotations);
        return this;
    }

    /**
     * The getter method for the property:
     * {@code @RO String displayName.get()}
     */
    // TODO remove this when the JIT can compile and execute this method from natural code
    public String displayName$get(Ctx ctx) {
        if (composition instanceof ClassTemplate template) {
            return template.displayName$get(ctx);
        }
        return String.of(ctx, $publicType.getSingleUnderlyingClass(true).getName());
    }

    // ----- Stringable methods --------------------------------------------------------------------

    // TODO remove this when we can compile all of Class
    public long estimateStringLength$p(Ctx ctx) {
        IdentityConstant id = ctx.pool().ensureClassConstant($publicType);
        return id.getName().length();
    }

    // TODO remove this when we can compile all of Class
    public AppenderᐸCharᐳ appendTo(Ctx ctx, AppenderᐸCharᐳ appender) {
        IdentityConstant id = ctx.pool().ensureClassConstant($publicType);
        return String.of(ctx, id.getName()).appendTo(ctx, appender);
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    public static Class $xvmClass(Ctx ctx, TypeConstant type) {
        // TODO cache classes?
        var typeSystem  = ctx.container.typeSystem;
        var className   = type.getJitImplName(typeSystem);
        var classOfType = TypeSystem.classOfClass(className);
        try {
            java.lang.Class<?> clz;
            try {
                clz = typeSystem.loader.loadClass(classOfType);
            } catch (ClassNotFoundException cnfe) {
                return new Class(ctx, type);
            }
            return (Class) clz.getDeclaredConstructor(Ctx.class, TypeConstant.class).
                    newInstance(ctx, type);

        } catch (Throwable e) {
            throw Exception.$xvmError(ctx, "Failed to load a class for: " + className, e);
        }
    }
}
