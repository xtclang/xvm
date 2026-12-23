package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nTuple;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Native implementation for `ecstasy.reflect.Function`.
 */
@JitGenerated
public interface Function extends Signature {
    /**
     * {@code ReturnTypes invoke(ParamTypes args)}
     */
    @JitName
    nTuple invoke(Ctx ctx, nTuple args);
}
