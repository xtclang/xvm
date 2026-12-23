package org.xtclang.ecstasy;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;

import org.xtclang.ecstasy.reflect.Function;
import org.xtclang.ecstasy.reflect.nSignature;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

/**
 * Native "Function" support.
 */
public class nFunction extends nSignature implements Function {
    public nFunction(Ctx ctx, TypeConstant type,
                     MethodHandle stdMethod, MethodHandle optMethod, boolean immmutable) {
        super(ctx, type);

        assert type.isFunction();

        this.type      = type;
        this.stdMethod = stdMethod;
        this.optMethod = optMethod;
        this.immutable = immmutable;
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
