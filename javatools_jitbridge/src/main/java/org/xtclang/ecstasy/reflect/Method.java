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

    /**
     * The native implementation of {@code conditional String[] formalParamNames(Int i)}.
     */
    @JitName
    boolean formalParamNames$p(Ctx ctx, long index);

    /**
     * The native implementation of {@code conditional String[] formalReturnNames(Int i)}.
     */
    @JitName
    boolean formalReturnNames$p(Ctx ctx, long index);
}
