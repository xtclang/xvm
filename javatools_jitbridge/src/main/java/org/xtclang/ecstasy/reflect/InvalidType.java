package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nException;

import org.xvm.javajit.Ctx;

/**
 * Native support of the {@code ecstasy.reflect.InvalidType} exception.
 */
public class InvalidType extends Exception {

    public InvalidType(Ctx ctx) {
        super(ctx);
    }

    /**
     * A helper method to create an instance of {@code InvalidType} exception.
     */
    public static nException $create(Ctx ctx, java.lang.String text) {
        return new InvalidType(ctx).$init(ctx, text);
    }
}
