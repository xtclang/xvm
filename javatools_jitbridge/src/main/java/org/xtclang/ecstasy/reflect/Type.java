package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.Boolean;
import org.xtclang.ecstasy.Const;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.nType;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * Native representation of `ecstasy.Type`.
 */
@JitGenerated
public interface Type extends Const {

    /**
     * {@code conditional function DataType(Struct) structConstructor(OuterType? outer = Null)}
     */
    Boolean structConstructor(Ctx ctx, boolean async, Type OuterType, Object outer);

    @JitName
    @JitGenerated
    static Boolean equals(Ctx ctx, boolean async, nType CompileType, Type value1, Type value2) {
        return null;
    }

    @JitName
    @JitGenerated
    default Boolean hashed(Ctx ctx, boolean async) {
        return null;
    }
}
