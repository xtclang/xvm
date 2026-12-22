package org.xtclang.ecstasy.reflect;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.PackageTemplate}.
 */
@JitGenerated
public interface PackageTemplate extends ClassTemplate {
    /**
     * The primitive implementation of the method:
     * {@code conditional ModuleTemplate imported()}.
     */
    @JitName
    boolean imported$p(Ctx ctx);
}
