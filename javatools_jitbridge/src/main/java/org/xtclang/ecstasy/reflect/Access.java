package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nEnum;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;

/**
 * The native implementation of the {@code ecstasy.reflect.Access} enum.
 */
@JitGenerated
public class Access extends nEnum {

    private Access() {
        super(null);
    }

    @JitGenerated
    @Override
    public String name$get(Ctx ctx) {
        return null;
    }

    @JitGenerated
    @Override
    public long ordinal$get$p(Ctx ctx) {
        return 0L;
    }

    /**
     * The native implementation of the {@code ecstasy.reflect.Access.Public} enum value.
     */
    @JitGenerated
    public static class Public extends Access {
        @JitGenerated
        public static Public $INSTANCE;
    }

    /**
     * The native implementation of the {@code ecstasy.reflect.Access.Protected} enum value.
     */
    @JitGenerated
    public static class Protected extends Access {
        @JitGenerated
        public static Protected $INSTANCE;
    }

    /**
     * The native implementation of the {@code ecstasy.reflect.Access.Private} enum value.
     */
    @JitGenerated
    public static class Private extends Access {
        @JitGenerated
        public static Private $INSTANCE;
    }

    /**
     * The native implementation of the {@code ecstasy.reflect.Access.Struct} enum value.
     */
    @JitGenerated
    public static class Struct extends Access {
        @JitGenerated
        public static Struct $INSTANCE;
    }

    // ----- JIT helpers ---------------------------------------------------------------------------

    /**
     * @return the native {@link Access} enum instance for the given Ecstasy ASM
     * {@link org.xvm.asm.Constants.Access} enum instance.
     */
    public static Access $convert(Ctx ctx, org.xvm.asm.Constants.Access access) {
        return switch (access) {
            case PUBLIC    -> Access.Public.$INSTANCE;
            case PROTECTED -> Access.Protected.$INSTANCE;
            case PRIVATE   -> Access.Private.$INSTANCE;
            case STRUCT    -> Access.Struct.$INSTANCE;
            default -> throw Exception.$illegalArg(ctx,"Unsupported access: " + access);
        };
    }
}
