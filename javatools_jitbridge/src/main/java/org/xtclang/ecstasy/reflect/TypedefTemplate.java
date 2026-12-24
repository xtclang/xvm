package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.TypedefTemplate}.
 */
@JitGenerated
public interface TypedefTemplate extends ComponentTemplate {
    /**
     * The primitive implementation of the method:
     * {@code ComponentTemplate![] children()}.
     */
    @JitName
    @JitGenerated
    ArrayᐸObjectᐳ children(Ctx ctx);
}
