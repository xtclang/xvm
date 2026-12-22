package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.Const;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.Signature}.
 */
@JitGenerated
public interface Signature extends Const {
    /**
     * The primitive implementation of the method
     * {@code conditional MethodTemplate hasTemplate()}.
     */
    @JitName
    boolean hasTemplate$p(Ctx ctx);
}
