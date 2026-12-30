package org.xtclang.ecstasy;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import org.xtclang.ecstasy.reflect.Function;
import org.xtclang.ecstasy.reflect.Parameter;
import org.xtclang.ecstasy.reflect.UnboundFormalParameter;
import org.xtclang.ecstasy.reflect.nParameter;
import org.xtclang.ecstasy.reflect.nSignature;

import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.JitMethodDesc;

/**
 * Native "Function" support.
 */
public class nFunction extends nSignature implements Function {
    /**
     * Create a native function without an Ecstasy declaration.
     *
     * @param ctx        the current execution context
     * @param type       the Ecstasy function type
     * @param stdMethod  the standard invocation handle
     * @param optMethod  the optimized invocation handle, or {@code null} if unavailable
     * @param immutable  whether the function is immutable
     */
    public nFunction(Ctx ctx, TypeConstant type,
                     MethodHandle stdMethod, MethodHandle optMethod, boolean immutable) {
        this(ctx, type, null, stdMethod, optMethod, immutable);
    }

    /**
     * Create a function that retains its original declaration across bindings.
     *
     * @param ctx        the current execution context
     * @param type       the effective function type with only the remaining parameters
     * @param methodId   the original Ecstasy declaration identity, or {@code null} if unavailable
     * @param stdMethod  the standard invocation handle
     * @param optMethod  the optimized invocation handle, or {@code null} if unavailable
     * @param immutable  whether the function is immutable
     */
    public nFunction(Ctx ctx, TypeConstant type, MethodConstant methodId,
                     MethodHandle stdMethod, MethodHandle optMethod, boolean immutable) {
        super(ctx, type, methodId);

        assert type.isFunction();

        this.stdMethod = stdMethod;
        this.optMethod = optMethod;
        if (immutable) {
            super.$makeImmut(ctx);
        }
    }

    /**
     * Create a partially bound function with the remaining parameters of the source function.
     *
     * @param ctx        the current execution context
     * @param type       the resulting function type
     * @param source     the function before binding
     * @param bound      the zero-based parameter positions bound in the source, in ascending order
     * @param stdMethod  the bound standard invocation handle
     * @param optMethod  the bound optimized invocation handle, or {@code null} if unavailable
     * @param immutable  whether the resulting function is immutable
     */
    public nFunction(Ctx ctx, TypeConstant type, nFunction source, int[] bound,
                     MethodHandle stdMethod, MethodHandle optMethod, boolean immutable) {
        super(ctx, type, source, bound);

        assert type.isFunction();

        this.stdMethod = stdMethod;
        this.optMethod = optMethod;
        if (immutable) {
            super.$makeImmut(ctx);
        }
    }

    /**
     * The standard method handle for this function; never null.
     */
    public final MethodHandle stdMethod;

    /**
     * The optimized method handle for this function; can be null.
     */
    public final MethodHandle optMethod;

    private static final nObject[] EMPTY_ARGS = new nObject[0];

    @Override
    public nFunction bind(Ctx ctx, nType paramType, Parameter param, Object value) {
        ConstantPool   pool    = ctx.pool();
        TypeConstant[] params  = pool.extractFunctionParams(type);
        long           ordinal = param.ordinal$get$p(ctx);
        if (ordinal < 0 || ordinal >= params.length || !(param instanceof nParameter parameter)) {
            throw Exception.$illegalArg(ctx, "Parameter does not belong to this function");
        }

        // separate references to the same function can produce distinct parameter wrappers
        nParameter expected = (nParameter) params$get(ctx).getElement$p(ctx, ordinal);
        if (parameter != expected && (parameter.param == null || parameter.param != expected.param
                || !parameter.$xvmType.equals(expected.$xvmType))) {
            throw Exception.$illegalArg(ctx, "Parameter does not belong to this function");
        }

        int index = (int) ordinal;
        if (params[index].containsFormalType(true)) {
            throw new UnboundFormalParameter(ctx).$init(ctx, "Unresolved " + params[index].getValueString());
        }

        nObject argument = (nObject) value;
        if (!argument.$xvmType(ctx).isA(params[index])) {
            throw Exception.$typeMismatch(ctx, "Expected " + params[index].getValueString());
        }

        nType actualType = value instanceof nType typeArg ? typeArg : null;
        if (parameter.formal$get$p(ctx) && actualType == null) {
            throw Exception.$typeMismatch(ctx, "Expected a type argument");
        }

        // the standard handle takes the context before the boxed Ecstasy arguments
        MethodHandle bound     = MethodHandles.insertArguments(stdMethod, index + 1, value);
        TypeConstant boundType = $bindParamType(ctx, type, index, actualType);
        MethodHandle opt       = bindOptimized(ctx, index, value, boundType);
        return new nFunction(ctx, boundType, this, new int[] {index}, bound, opt,
                $isImmut() && argument.$isImmut());
    }

    @Override
    public nTuple invoke(Ctx ctx, nTuple args) {
        // almost *never* called directly except from reflection based code
        TypeConstant returnType = type.getParamType(1);
        int          retCount   = returnType.getParamsCount();
        nObject[]    returns;

        try {
            MethodHandle h = stdMethod.bindTo(ctx);
            for (nObject arg : args.$values) {
                h = h.bindTo(arg);
            }

            if (retCount == 0) {
                h.invoke();
                returns = EMPTY_ARGS;
            } else {
                nObject retVal = (nObject) h.invoke();

                returns    = new nObject[retCount];
                returns[0] = retVal;

                if (retCount > 9) {
                    // the function has more than 9 return values
                    // copy (retCount - 9)) return values from the ctx.oN array to positions 9 and
                    // above in the returns array
                    System.arraycopy(ctx.oN, 0, returns, 9, retCount - 9);
                }

                // process return values eight and below
                // each matching case will fall through to the next case to process the
                // remaining return values
                switch (Math.min(retCount, 9)) {
                    case 9:
                        returns[8] = (nObject) ctx.o7;
                    case 8:
                        returns[7] = (nObject) ctx.o6;
                    case 7:
                        returns[6] = (nObject) ctx.o5;
                    case 6:
                        returns[5] = (nObject) ctx.o4;
                    case 5:
                        returns[4] = (nObject) ctx.o3;
                    case 4:
                        returns[3] = (nObject) ctx.o2;
                    case 3:
                        returns[2] = (nObject) ctx.o1;
                    case 2:
                        returns[1] = (nObject) ctx.o0;
                }
            }
        } catch (Throwable e) {
            if (e instanceof nException nEx) {
                throw nEx;
            }
            throw Exception.$xvmError(ctx, e.getMessage(), e);
        }
        return new nTuple(ctx, returnType, returns);
    }

    @Override
    public void $makeImmut(Ctx ctx) {
        // a bound MethodHandle doesn't expose its captures for freezing
        if (!$isImmut()) {
            throw Exception.$unsupported(ctx, "Cannot freeze a function with mutable captures");
        }
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    /**
     * Called by code generated by {@link org.xvm.asm.OpCallable#loadOptimizedHandle}.
     *
     * @return true iff the optimized method has the specified type
     */
    public boolean $hasOptMethod(MethodType mt) {
        return optMethod != null && optMethod.type().equals(mt);
    }

    /**
     * Called by code generated by {@link org.xvm.asm.OpCallable#loadOptimizedHandle}.
     *
     * @return true iff the optimized method matches both the JVM signature and the Ecstasy
     *         return tuple
     */
    public boolean $hasOptMethod(MethodType mt, TypeConstant returns) {
        return $hasOptMethod(mt) && type.getParamType(1).equals(returns);
    }

    /**
     * Retain an optimized handle for invocation or further binding of erased arguments.
     */
    private MethodHandle bindOptimized(Ctx ctx, int index, Object value, TypeConstant boundType) {
        if (optMethod == null) {
            return null;
        }

        // binding cannot fix an erased return; secondary returns travel through Ctx
        // and are invisible to MethodType comparisons, even on an otherwise exact match
        if (methodId != null) {
            for (TypeConstant result : methodId.getRawReturns()) {
                if (result.containsFormalType(true)) {
                    return null;
                }
            }
        }

        JitMethodDesc after = functionDescriptor(ctx, boundType);
        if (!after.isOptimized) {
            return null;
        }

        JitMethodDesc before = functionDescriptor(ctx, type);
        if (!matchesOptimized(before, optMethod.type())) {
            before = erasedDescriptor(ctx, type, -1);
            if (!matchesOptimized(before, optMethod.type())) {
                return null;
            }
        }

        int      position = before.getImplicitParamCount() + before.getOptimizedParamIndex(index);
        Class<?> carrier  = optMethod.type().parameterType(position);
        if (!carrier.isPrimitive() && !carrier.isInstance(value)) {
            return null;
        }
        MethodHandle bound;
        if (before.getOptimizedParam(index).flavor.isNullablePrimitive()) {
            int slots = before.getAllOptimizedParamIndexes(index).length;
            bound = bindNullable(optMethod, position, slots, value);
        } else {
            bound = nMethod.$bindOptimized(optMethod, position, value);
        }
        if (matchesOptimized(after, bound.type())) {
            return bound;
        }
        return matchesOptimized(erasedDescriptor(ctx, boundType, index), bound.type()) ? bound : null;
    }

    /**
     * Reconstruct the implementation signature using the original formal parameters.
     *
     * @param ctx       the execution context
     * @param fnType    the effective function type
     * @param removed   the parameter being bound, or -1 for the source signature
     *
     * @return the erased descriptor, or null if the layout cannot be established
     */
    private JitMethodDesc erasedDescriptor(Ctx ctx, TypeConstant fnType, int removed) {
        if (methodId == null) {
            return null;
        }

        ConstantPool   pool     = ctx.pool();
        TypeConstant[] declared = methodId.getRawParams();
        TypeConstant[] params   = pool.extractFunctionParams(fnType).clone();
        for (int i = 0; i < params.length; i++) {
            // map through this binding before applying the source's earlier bindings
            int original = $paramIndex(removed >= 0 && i >= removed ? i + 1 : i);
            if (original >= declared.length) {
                return null;
            }
            // removing nullability from a formal with a nullable constraint can yield T - Nullable
            TypeConstant param = declared[original];
            if (param.isFormalType() || param.removeNullable().isFormalType()) {
                params[i] = param;
            }
        }
        return JitMethodDesc.of(ctx.container.typeSystem, null, JitMethodDesc.JMD_STATIC,
                params, pool.extractFunctionReturns(fnType), params.length);
    }

    /**
     * Bind a nullable primitive's value slots and trailing null indicator.
     */
    private static MethodHandle bindNullable(MethodHandle handle, int position, int slots, Object value) {
        if (value != Nullable.Null.$INSTANCE) {
            // bind the indicator first so the value stays at its original position
            handle = MethodHandles.insertArguments(handle, position + slots - 1, false);
            return nMethod.$bindOptimized(handle, position, value);
        }

        var args = new java.lang.Object[slots];
        for (int i = 0; i < slots - 1; i++) {
            // note: insertArguments will widen the integer zero to the required type if necessary
            args[i] = handle.type().parameterType(position + i) == boolean.class
                    ? java.lang.Boolean.FALSE
                    : java.lang.Integer.valueOf(0);
        }
        args[slots - 1] = java.lang.Boolean.TRUE;
        return MethodHandles.insertArguments(handle, position, args);
    }

    private static JitMethodDesc functionDescriptor(Ctx ctx, TypeConstant type) {
        ConstantPool   pool   = ctx.pool();
        TypeConstant[] params = pool.extractFunctionParams(type);
        return JitMethodDesc.of(ctx.container.typeSystem, null, JitMethodDesc.JMD_STATIC,
                params, pool.extractFunctionReturns(type), params.length);
    }

    private static boolean matchesOptimized(JitMethodDesc desc, MethodType mt) {
        return desc != null && desc.isOptimized &&
                desc.optimizedMD.equals(mt.describeConstable().orElse(null));
    }
}
