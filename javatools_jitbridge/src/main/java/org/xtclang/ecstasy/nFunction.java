package org.xtclang.ecstasy;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;

import org.xtclang.ecstasy.reflect.Function;
import org.xtclang.ecstasy.reflect.nSignature;

import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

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

        this.type      = type;
        this.stdMethod = stdMethod;
        this.optMethod = optMethod;
        this.immutable = immutable;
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

        this.type      = type;
        this.stdMethod = stdMethod;
        this.optMethod = optMethod;
        this.immutable = immutable;
    }

    public final TypeConstant type;
    public final MethodHandle stdMethod;
    public final MethodHandle optMethod;
    public final boolean      immutable;

    private static final nObject[] EMPTY_ARGS = new nObject[0];

    /**
     * @return true iff the optimized method has the specified type
     */
    public boolean $hasOptMethod(MethodType type) {
        return optMethod != null && optMethod.type().equals(type);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return type;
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

                returns = new nObject[retCount];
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
    public boolean $isImmut() {
        return immutable;
    }
}
