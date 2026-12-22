package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nEnum;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;

/**
 * The native implementation of the interface {@code ecstasy.reflect.ParameterTemplate}.
 */
@JitGenerated
public interface ParameterTemplate extends Object {

    // ----- inner enum Category -------------------------------------------------------------------

    /**
     * The native implementation of the {@link Category} enum.
     */
    @JitGenerated
    class Category extends nEnum {
        private Category() {
            super(null);
        }

        @Override
        @JitGenerated
        public String name$get(Ctx ctx) {
            return null;
        }

        @Override
        @JitGenerated
        public long ordinal$get$p(Ctx ctx) {
            return 0;
        }

        @JitGenerated
        public static class RegularParameter extends Category {
            @JitGenerated
            public static RegularParameter $INSTANCE;
        }

        @JitGenerated
        public static class DefaultParameter extends Category {
            @JitGenerated
            public static DefaultParameter $INSTANCE;
        }

        @JitGenerated
        public static class TypeParameter extends Category {
            @JitGenerated
            public static TypeParameter $INSTANCE;
        }

        @JitGenerated
        public static class RegularReturn extends Category {
            @JitGenerated
            public static RegularReturn $INSTANCE;
        }

        @JitGenerated
        public static class ConditionalReturn extends Category {
            @JitGenerated
            public static ConditionalReturn $INSTANCE;
        }
    }
}
