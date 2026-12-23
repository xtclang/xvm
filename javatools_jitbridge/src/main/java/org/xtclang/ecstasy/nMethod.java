package org.xtclang.ecstasy;

import java.lang.invoke.MethodHandle;

import org.xtclang.ecstasy.reflect.Method;
import org.xtclang.ecstasy.reflect.nSignature;

import org.xvm.asm.Constants.Access;
import org.xvm.asm.MethodStructure;

import org.xvm.asm.constants.MethodBody;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

/**
 * Native "Method" support.
 */
public class nMethod
        extends nSignature
        implements Method {

    /**
     * Create a method reference with an unbound target.
     *
     * @param ctx        the current execution context
     * @param type       the Ecstasy method type, including the target type
     * @param methodId   the identity of the original Ecstasy method declaration
     * @param stdMethod  the standard invocation handle with an unbound receiver
     * @param optMethod  the optimized invocation handle, or {@code null} if unavailable
     */
    public nMethod(Ctx ctx, TypeConstant type, MethodConstant methodId,
                   MethodHandle stdMethod, MethodHandle optMethod) {
        super(ctx, type, methodId);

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
        try {
            nObject      receiver     = (nObject) target;
            TypeConstant targetType   = receiver.$xvmType(ctx);
            TypeConstant functionType = ctx.pool().bindMethodTarget(type);
            if (functionType.containsFormalType(true)) {
                functionType = functionType.resolveGenerics(ctx.pool(), targetType);
            }

            // find the "top of the virtual chain" method on the target type
            MethodStructure method = (MethodStructure) methodId.getComponent();
            if (method == null || method.getAccess() != Access.PRIVATE) {
                MethodBody[] chain = targetType.ensureAccess(Access.PRIVATE).ensureTypeInfo()
                        .getOptimizedMethodChain(methodId);
                if (chain != null && chain.length > 0) {
                    method = chain[0].getMethodStructure();
                }
            }

            MethodConstant boundId = method == null ? methodId : method.getIdentityConstant();
            MethodHandle   std     = stdMethod.bindTo(target);
            MethodHandle   opt     = optMethod == null ? null : optMethod.bindTo(target);
            return new nFunction(ctx, functionType, boundId, std, opt, receiver.$isImmut());
        } catch (ClassCastException e) {
            throw Exception.$typeMismatch(ctx, e.getMessage());
        }
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return type;
    }
}
