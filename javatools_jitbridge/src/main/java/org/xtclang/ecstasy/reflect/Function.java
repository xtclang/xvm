package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nTuple;

import org.xvm.javajit.Ctx;

/**
 * Native implementation for `ecstasy.reflect.Function`.
 */
public interface Function extends Signature {
    /**
     * {@code ReturnTypes invoke(ParamTypes args)}
     */
    // TODO we should fix this method name with @JitName but we cannot currently get
    //   the JitInfo for a Tuple type
    nTuple invoke(Ctx ctx, nTuple args);
}
