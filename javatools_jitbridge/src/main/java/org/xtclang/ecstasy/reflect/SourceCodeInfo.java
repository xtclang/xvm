package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nConst;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.SourceCodeInfo}.
 */
@JitGenerated
public class SourceCodeInfo extends nConst {
    public SourceCodeInfo() {
        super(null);
    }

    @JitName
    @JitGenerated
    public static SourceCodeInfo $new$p(Ctx ctx, String sourceFile, long lineNumber) {
        return null;
    }

    @JitName
    @JitGenerated
    public static void construct(Ctx ctx, SourceCodeInfo thi$, String sourceFile, long lineNumber) {
    }
}
