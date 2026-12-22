package org.xtclang.ecstasy.reflect;

import java.lang.Class;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;

import java.lang.reflect.Method;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nObject;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.nUtil;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.Constant;

import org.xvm.asm.constants.PropertyClassTypeConstant;
import org.xvm.asm.constants.PropertyInfo;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Builder;
import org.xvm.javajit.Ctx;
import org.xvm.javajit.TypeSystem;

/**
 * A native implementation of the {@code ecstasy.reflect.Property} interface.
 */
public class nProperty
        extends nRef
        implements Property {

    /**
     * Create a {@link nProperty} instance that wraps a target {@link TypeConstant} and
     * {@link PropertyInfo}.
     */
    public nProperty(Ctx ctx, TypeConstant targetType, PropertyInfo property) {
        super(ctx, null, property.getType(), false);
        this.targetType = targetType;
        this.property   = property;
    }

    /**
     * The target type for this property.
     */
    private final TypeConstant targetType;

    /**
     * The {@link PropertyInfo} for this property.
     */
    public final PropertyInfo property;

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return property.getIdentity().getValueType(ctx.pool(), targetType);
    }

    @Override
    public nType Referent$get(Ctx ctx) {
        return super.Referent$get(ctx);
    }

    @Override
    public String name$get(Ctx ctx) {
        return String.of(ctx, property.getName());
    }

    @Override
    public boolean isConstant$p(Ctx ctx) {
        if (!property.isConstant()) {
            return false;
        }

        Constant value = property.getInitialValue();
        if (property.isJitInflated()) {
            ctx.o0 = ((nRef) nUtil.loadStaticRef(ctx, property)).get(ctx);
        } else if (value != null) {
            ctx.o0 = nUtil.loadConstant(ctx, value);
        } else if (Builder.isContainerScoped(property)) {
            ctx.o0 = nUtil.loadStaticRef(ctx, property);
        } else {
            ctx.o0 = loadInitializedConstant(ctx);
        }
        return true;
    }

    /**
     * Call the static getter method for a constant initialized property.
     */
    private java.lang.Object loadInitializedConstant(Ctx ctx) {
        try {
            TypeConstant owner  = property.getIdentity().getClassIdentity().getType();
            Class<?>     clz    = nUtil.loadJavaICClass(ctx, owner);
            var          name   = property.ensureJitName(ctx.container.typeSystem);
            Method       getter = clz.getDeclaredMethod(name + "$get", Ctx.class);
            return getter.invoke(null, ctx);
        } catch (ReflectiveOperationException e) {
            throw Exception.$xvmError(ctx, e.getMessage(), e);
        }
    }

    @Override
    public boolean readOnly$get$p(Ctx ctx) {
        return !property.isVar();
    }

    @Override
    public boolean hasUnreachableSetter$get$p(Ctx ctx) {
        return property.isSetterUnreachable();
    }

    @Override
    public boolean formal$get$p(Ctx ctx) {
        return property.isFormalType();
    }

    @Override
    public boolean hasField$get$p(Ctx ctx) {
        return property.hasField();
    }

    @Override
    public boolean injected$get$p(Ctx ctx) {
        return property.isInjected();
    }

    @Override
    public boolean lazy$get$p(Ctx ctx) {
        return property.isLazy();
    }

    @Override
    public boolean atomic$get$p(Ctx ctx) {
        return property.isAtomic();
    }

    @Override
    public boolean abstract$get$p(Ctx ctx) {
        return property.isAbstract();
    }

    @Override
    public boolean isOrigin$p(Ctx ctx, Ref ref) {
        if (ref instanceof nRefProp bound &&
                bound.$type instanceof PropertyClassTypeConstant type &&
                type.getProperty().equals(property.getIdentity()) &&
                bound.$outer.$xvmType(ctx).isA(targetType)) {
            ctx.o0 = bound.$outer;
            return true;
        }
        return false;
    }

    @Override
    public Ref of(Ctx ctx, Object target) {
        if (!(target instanceof nObject outer) || !outer.$xvmType(ctx).isA(targetType)) {
            throw Exception.$typeMismatch(ctx, property.getName());
        }
        if (property.isConstant()) {
            throw Exception.$unsupported(ctx, "Static property " + property.getName());
        }

        TypeSystem ts     = ctx.container.typeSystem;
        Class<?>   owner  = outer.getClass();
        Lookup     lookup = MethodHandles.publicLookup();
        try {
            MethodHandle getter = bindGetter(ts, outer);
            MethodHandle setter = property.isVar()
                    ? lookup.unreflect(owner.getMethod(property.ensureSetterJitMethodName(ts),
                            Ctx.class, getter.type().returnType())).bindTo(outer)
                    : null;
            MethodHandle assigned = property.isJitPotentiallyUnassigned()
                    ? lookup.unreflect(owner.getMethod(property.ensureJitName(ts) + Builder.AssignedGet,
                            Ctx.class)).bindTo(outer)
                    : null;
            TypeConstant type = ctx.pool().ensurePropertyClassTypeConstant(
                    targetType, property.getIdentity());
            if (property.isJitRefAnnotated() && !property.isJitInflated()) {
                // preserve the generated implementation of the reference annotations
                Class<? extends nRefProp> clz = ts.loader.loadClass(type.getJitICName(ts))
                        .asSubclass(nRefProp.class);
                return clz.getConstructor(Ctx.class, TypeConstant.class, boolean.class, nObject.class,
                                MethodHandle.class, MethodHandle.class, MethodHandle.class)
                        .newInstance(ctx, type, setter != null, outer, getter, setter, assigned);
            }
            return new nRefProp(ctx, type, setter != null, outer, getter, setter, assigned);
        } catch (ReflectiveOperationException e) {
            throw Exception.$xvmError(ctx, e.getMessage(), e);
        }
    }

    private MethodHandle bindGetter(TypeSystem ts, nObject outer) throws ReflectiveOperationException {
        Class<?> owner  = outer.getClass();
        var      name   = property.ensureGetterJitMethodName(ts);
        Lookup   lookup = MethodHandles.publicLookup();
        try {
            return lookup.unreflect(owner.getMethod(name, Ctx.class)).bindTo(outer);
        } catch (NoSuchMethodException e) {
            // computed properties may only have a primitive accessor
            TypeConstant type = property.getType();
            if (!type.isJavaPrimitive()) {
                throw e;
            }
            Method   getter = owner.getMethod(name + Builder.OPT, Ctx.class);
            Class<?> boxed  = ts.loader.loadClass(type.getJitCCName(ts));
            Method   box    = boxed.getMethod("$box", getter.getReturnType());
            return MethodHandles.filterReturnValue(lookup.unreflect(getter).bindTo(outer),
                    lookup.unreflect(box));
        }
    }
}
