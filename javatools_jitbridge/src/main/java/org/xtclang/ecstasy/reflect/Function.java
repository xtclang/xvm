package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nFunction;
import org.xtclang.ecstasy.nTuple;
import org.xtclang.ecstasy.nType;
import org.xtclang.ecstasy.Object;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Native implementation for `ecstasy.reflect.Function`.
 */
@JitGenerated
public interface Function extends Signature {
    /**
     * The native implementation of the method:
     * {@code <ParamType> Function!<> bind(Parameter<ParamType> param, ParamType value)}.
     */
    @JitName
    nFunction bind(Ctx ctx, nType paramType, Parameter param, Object value);

    /**
     * The native implementation of the method:
     * {@code ReturnTypes invoke(ParamTypes args)}.
     */
    @JitName
    nTuple invoke(Ctx ctx, nTuple args);
}
