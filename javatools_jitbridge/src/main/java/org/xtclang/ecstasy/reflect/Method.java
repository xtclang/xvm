package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nFunction;
import org.xtclang.ecstasy.Object;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.Method}.
 */
@JitGenerated
public interface Method extends Signature {
    /**
     * The native implementation of
     * {@code Function<ParamTypes, ReturnTypes> bindTarget(Target target)}.
     */
    @JitName
    nFunction bindTarget(Ctx ctx, Object target);
}
