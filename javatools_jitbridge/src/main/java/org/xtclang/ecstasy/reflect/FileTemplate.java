package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.nEnum;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.asm.FileStructure;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.FileTemplate}.
 */
@JitGenerated
public interface FileTemplate
        extends ComponentTemplate {
    /**
     * The primitive implementation of the method:
     * {@code ComponentTemplate![] children()}.
     */
    @JitName
    @JitGenerated
    ArrayᐸObjectᐳ children(Ctx ctx);

    // ----- inner enum: Kind ----------------------------------------------------------------------

    /**
     * The native implementation of the inner enum {@code ecstasy.reflect.FileTemplate.Kind}.
     */
    @JitGenerated
    class Kind extends nEnum {

        private Kind() {
            super(null);
        }

        @JitGenerated
        public String name$get(Ctx ctx) {
            return null;
        }

        @JitGenerated
        public long ordinal$get$p(Ctx ctx) {
            return 0L;
        }

        @JitGenerated
        public static class Single extends Kind {
            @JitGenerated
            public static Single $INSTANCE;
        }

        @JitGenerated
        public static class Library extends Kind {
            @JitGenerated
            public static Library $INSTANCE;
        }

        @JitGenerated
        public static class Linked extends Kind {
            @JitGenerated
            public static Linked $INSTANCE;
        }

        // ----- JIT helpers ---------------------------------------------------------------------------

        /**
         * @return the native {@link Kind} enum instance for the given Ecstasy ASM
         * {@link org.xvm.asm.FileStructure.FileKind} enum instance.
         */
        public static Kind $convert(Ctx ctx, FileStructure.FileKind kind) {
            return switch (kind) {
                case Single  -> Single.$INSTANCE;
                case Library -> Library.$INSTANCE;
                case Linked  -> Linked.$INSTANCE;
                default -> throw Exception.$unsupported(ctx, "Unknown FileKind: " + kind);
            };
        }
    }
}
