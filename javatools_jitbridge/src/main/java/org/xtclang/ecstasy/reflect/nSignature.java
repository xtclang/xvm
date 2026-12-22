package org.xtclang.ecstasy.reflect;

import java.util.ArrayList;
import java.util.List;

import org.xtclang.ecstasy.Exception;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xtclang.ecstasy.nConst;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;

/**
 * The native implementation of the interface {@code ecstasy.reflect.Signature}.
 */
public class nSignature
        extends nConst
        implements Signature {

    public nSignature(Ctx ctx, TypeConstant type) {
        super(ctx);
        this.type = type;
    }

    /**
     * The type of the method or function.
     */
    public final TypeConstant type;

    /**
     * The lazily created array of parameter types, ordered by ordinal.
     */
    private ArrayᐸObjectᐳ $params;

    /**
     * The lazily created array of return types, ordered by ordinal.
     */
    private ArrayᐸObjectᐳ $returns;

    /**
     * The native getter method for the property:
     * {@code @RO String name}.
     */
    public String name$get(Ctx ctx) {
        // TODO
        throw Exception.$unsupported(ctx, "TODO");
    }

    /**
     * The native getter method for the property:
     * {@code @RO Parameter[] params}.
     */
    public ArrayᐸObjectᐳ params$get(Ctx ctx) {
        ArrayᐸObjectᐳ params = $params;
        if (params == null) {
            List<Parameter> list = new ArrayList<>();
// TODO the JIT does not currently pass the MethodStructure when creating a nFunction or nMethod
//            MethodStructure struct  = (MethodStructure) $method.getComponent();
//            long            ordinal = 0;
//            for (org.xvm.asm.Parameter param : struct.getParamArray()) {
//                list.add(nParameter.$create(ctx, ordinal++, param));
//            }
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
            List<Return> list = new ArrayList<>();
// TODO the JIT does not currently pass the MethodStructure when creating a nFunction or nMethod
//            MethodStructure struct  = (MethodStructure) $method.getComponent();
//            long            ordinal = 0;
//            for (org.xvm.asm.Parameter param : struct.getReturnArray()) {
//                list.add(nReturn.$create(ctx, ordinal++, param));
//            }
            returns = $returns = ArrayᐸObjectᐳ.$makeArray(ctx, nReturn.$baseType, list);
        }
        return returns;
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean conditionalResult}.
     */
    public boolean conditionalResult$get$p(Ctx ctx) {
        // TODO
        return false;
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
        // TODO
        return false;
    }
}
