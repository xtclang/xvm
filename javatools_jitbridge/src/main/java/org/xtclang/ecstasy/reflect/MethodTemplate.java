package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.collections.Array;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.MethodTemplate}.
 */
@JitGenerated
public interface MethodTemplate
        extends ComponentTemplate {
    /**
     * The primitive implementation of the method:
     * {@code ComponentTemplate![] children()}.
     */
    @JitName
    @JitGenerated
    Array children(Ctx ctx);
}
