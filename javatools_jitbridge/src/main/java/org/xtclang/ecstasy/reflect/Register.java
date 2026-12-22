package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nConst;

import org.xvm.javajit.Ctx;

/**
 * The native representation of {@code ecstasy.reflect.Register}.
 */
public class Register extends nConst {

    private Register(Ctx ctx, long register) {
        super(ctx);
        this.register = register;
    }

    /**
     * The field for the {@code Int register} property.
     */
    public long register;

    /**
     * @return a {@link Register} wrapping the {@code register} value.
     */
    public static Register $box(Ctx ctx, long register) {
        return new Register(ctx, register);
    }
}
