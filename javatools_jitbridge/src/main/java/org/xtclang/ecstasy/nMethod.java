package org.xtclang.ecstasy;

import java.lang.invoke.MethodHandle;

import org.xtclang.ecstasy.reflect.Method;
import org.xtclang.ecstasy.reflect.nSignature;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

/**
 * Native "Method" support.
 */
public class nMethod
        extends nSignature
        implements Method {

    public nMethod(Ctx ctx, TypeConstant type, MethodHandle stdMethod, MethodHandle optMethod) {
        super(ctx, type);

        assert type.isMethod();

        this.type      = type;
        this.stdMethod = stdMethod;
        this.optMethod = optMethod;
    }

    public final TypeConstant type;
    public final MethodHandle stdMethod;
    public final MethodHandle optMethod;

    @Override
    public nFunction bindTarget(Ctx ctx, Object target) {
        TypeConstant functionType = ctx.pool().bindMethodTarget(type);
        try {
            MethodHandle std = stdMethod.bindTo(target);
            MethodHandle opt = optMethod == null ? null : optMethod.bindTo(target);
            return new nFunction(ctx, functionType, std, opt, ((nObject) target).$isImmut());
        } catch (ClassCastException e) {
            throw Exception.$typeMismatch(ctx, e.getMessage());
        }
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return type;
    }

    @Override
    public boolean $isImmut() {
        return true;
    }
}
