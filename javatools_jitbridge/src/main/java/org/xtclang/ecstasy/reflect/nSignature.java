package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xtclang.ecstasy.nObject;
import org.xtclang.ecstasy.nType;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.MethodStructure;

import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

/**
 * The native implementation of the interface {@code ecstasy.reflect.Signature}.
 */
public class nSignature
        extends nObject
        implements Signature {

    /**
     * Create a signature for a method or function.
     *
     * @param ctx       the current execution context
     * @param type      the effective method or function type after any bindings
     * @param methodId  the original Ecstasy declaration identity, or {@code null} if unavailable
     */
    public nSignature(Ctx ctx, TypeConstant type, MethodConstant methodId) {
        super(ctx);
        this.type         = type;
        this.methodId     = methodId;
        this.paramIndexes = null;
    }

    /**
     * Create a signature after binding parameters of another function.
     *
     * @param ctx     the current execution context
     * @param type    the resulting function type
     * @param source  the signature before binding
     * @param bound   the zero-based parameter positions in the source, in ascending order
     */
    protected nSignature(Ctx ctx, TypeConstant type, nSignature source, int[] bound) {
        super(ctx);
        this.type     = type;
        this.methodId = source.methodId;

        // each binding refers to the current signature, so compose it with earlier bindings
        int count = ctx.pool().extractFunctionParams(type).length;
        paramIndexes = new int[count];
        int next = 0;
        for (int i = 0; i < count + bound.length; i++) {
            if (next < bound.length && bound[next] == i) {
                next++;
            } else {
                paramIndexes[i - next] = source.$paramIndex(i);
            }
        }
    }

    /**
     * A mapping of the unbound parameters of this function signature to the parameter index in
     * the original function. If this signature is not for a bound function this field will be
     * {@code null}.
     */
    private final int[] paramIndexes;

    /**
     * The type of the method or function.
     */
    public final TypeConstant type;

    /**
     * Original declaration, or null for native functions without an Ecstasy declaration.
     */
    public final MethodConstant methodId;

    /**
     * The lazily created array of parameter types, ordered by ordinal.
     */
    private ArrayᐸObjectᐳ $params;

    /**
     * The lazily created array of return types, ordered by ordinal.
     */
    private ArrayᐸObjectᐳ $returns;

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return type;
    }

    /**
     * The native getter method for the property:
     * {@code @RO String name}.
     */
    public String name$get(Ctx ctx) {
        return String.of(ctx, methodId == null ? "native" : methodId.getName());
    }

    /**
     * The native getter method for the property:
     * {@code @RO Parameter[] params}.
     */
    public ArrayᐸObjectᐳ params$get(Ctx ctx) {
        ArrayᐸObjectᐳ params = $params;
        if (params == null) {
            TypeConstant[]  types  = ctx.pool().extractFunctionParams(type);
            MethodStructure method = $declaration();
            List<Parameter> list   = new ArrayList<>(types.length);

            for (int i = 0; i < types.length; i++) {
                var param = method == null ? null : method.getParam($paramIndex(i));
                list.add(new nParameter(ctx, i, param, types[i]));
            }
            params = $params = ArrayᐸObjectᐳ.$makeArray(ctx, nParameter.$baseType, list);
        }
        return params;
    }

    /**
     * The native getter method for the property:
     * {@code @RO Return[] returns}.
     */
    public ArrayᐸObjectᐳ returns$get(Ctx ctx) {
        ArrayᐸObjectᐳ returns = $returns;
        if (returns == null) {
            TypeConstant[]  types  = ctx.pool().extractFunctionReturns(type);
            MethodStructure method = $declaration();
            List<Return>    list   = new ArrayList<>(types.length);

            boolean declared = method != null && method.getReturnCount() == types.length;
            for (int i = 0; i < types.length; i++) {
                list.add(new nReturn(ctx, i, declared ? method.getReturn(i) : null, types[i]));
            }
            returns = $returns = ArrayᐸObjectᐳ.$makeArray(ctx, nReturn.$baseType, list);
        }
        return returns;
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean conditionalResult}.
     */
    public boolean conditionalResult$get$p(Ctx ctx) {
        MethodStructure method = $declaration();
        return method != null && method.isConditionalReturn();
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean futureResult}.
     */
    public boolean futureResult$get$p(Ctx ctx) {
        // TODO
        return false;
    }

    @Override
    public boolean hasTemplate$p(Ctx ctx) {
        MethodStructure method = $declaration();
        if (method == null) {
            return false;
        }
        ctx.o0 = nMethodTemplate.$create(ctx, method);
        return true;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    /**
     * Compute the function type after binding one parameter.
     *
     * @param ctx      the current execution context
     * @param current  the function type after earlier bindings in this operation
     * @param ordinal  the parameter ordinal in the source function
     * @param index    the parameter position in the current function type
     * @param actual   the bound type for a formal parameter, or null for a value parameter
     */
    public TypeConstant $bindParamType(Ctx ctx, TypeConstant current, int ordinal, int index,
                                       nType actual) {
        if (actual != null) {
            MethodStructure method   = $declaration();
            int             original = $paramIndex(ordinal);
            if (method != null && method.isTypeParameter(original)) {
                current = current.resolveGenerics(ctx.pool(), method.getParam(original)
                        .asGenericTypeResolver(methodId, actual.$dataType));
            }
        }
        return ctx.pool().bindFunctionParam(current, index);
    }

    /**
     * @return the {@link MethodStructure} for this signature or {@code null} if this signature
     *         does not have a {@link MethodStructure}
     */
    private MethodStructure $declaration() {
        return methodId == null ? null : (MethodStructure) methodId.getComponent();
    }

    /**
     * Compute the parameter index for a given ordinal.
     * <p>
     * If this signature is for a bound function then the returned index will be the parameter
     * index in the original function for the given ordinal in this function. If this signature
     * is not for a bound function the passed in ordinal is returned.
     *
     * @return the parameter index for a given ordinal
     */
    protected int $paramIndex(int ordinal) {
        return paramIndexes == null ? ordinal : paramIndexes[ordinal];
    }
}
