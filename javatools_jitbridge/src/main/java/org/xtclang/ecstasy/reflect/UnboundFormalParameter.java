package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.IllegalState;

import org.xvm.javajit.Ctx;

/**
 * Native support for {@code ecstasy.reflect.UnboundFormalParameter}.
 */
public class UnboundFormalParameter extends IllegalState {
    public UnboundFormalParameter(Ctx ctx) {
        super(ctx);
    }
}
