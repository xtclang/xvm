package org.xtclang.ecstasy.reflect;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.PropertyTemplate}.
 */
@JitGenerated
public interface PropertyTemplate
        extends ComponentTemplate {
    /**
     * The primitive implementation of the method:
     * {@code conditional Const hasInitialValue()}.
     */
    @JitName
    boolean hasInitialValue$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code conditional MethodTemplate hasInitializer()}.
     */
    @JitName
    boolean hasInitializer$p(Ctx ctx);
}
