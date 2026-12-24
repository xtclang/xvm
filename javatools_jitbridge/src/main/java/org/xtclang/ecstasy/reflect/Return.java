package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.Const;
import org.xtclang.ecstasy.nType;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.Return}
 */
@JitGenerated
public interface Return extends Const {
    /**
     * The native implementation of the getter method for the property:
     * {@code ParamType}.
     */
    nType ReturnType$get(Ctx ctx);

    /**
     * The primitive implementation of the getter method for the property:
     * {@code @RO Int ordinal}.
     */
    long ordinal$get$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code conditional String hasName()}.
     */
    @JitName
    boolean hasName$p(Ctx ctx);
}
