package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nEnum;
import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xtclang.ecstasy.text.Char;
import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.ComponentTemplate}.
 */
@JitGenerated
public interface ComponentTemplate extends Object {
    /**
     * The native implementation of the getter method for the property
     * {@code @RO ComponentTemplate!? parent}.
     */
    @JitGenerated
    default Object parent$get(Ctx ctx) {
        return null;
    }

    /**
     * The primitive implementation of the method:
     * {@code ComponentTemplate![] children()}.
     */
    @JitName
    @JitGenerated
    ArrayᐸObjectᐳ children(Ctx ctx);

    /**
     * The getter method for the property:
     * {@code @RO String name}.
     */
    String name$get(Ctx ctx);

    // TODO remove this method when the JIT can compile the natural code
    default String path$get(Ctx ctx) {
        Object parent = parent$get(ctx);
        String name   = name$get(ctx);
        if (parent instanceof Nullable) {
            return name;
        } else if (parent instanceof ModuleTemplate mod) {
            return mod.path$get(ctx).add(ctx, name);
        } else {
            return ((ComponentTemplate) parent).path$get(ctx)
                    .add(ctx, Char.$box('.'))
                    .add(ctx, name$get(ctx));
        }
    }

    // ----- inner enum Format ---------------------------------------------------------------------

    /**
     * The native implementation of the enum {@code ecstasy.reflect.ComponentTemplate.Format}.
     */
    @JitGenerated
    class Format extends nEnum {

        private Format() {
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
        public static class Interface extends Format {
            @JitGenerated
            public static Interface $INSTANCE;
        }

        @JitGenerated
        public static class Class extends Format {
            @JitGenerated
            public static Class $INSTANCE;
        }

        @JitGenerated
        public static class Const extends Format {
            @JitGenerated
            public static Const $INSTANCE;
        }

        @JitGenerated
        public static class Enum extends Format {
            @JitGenerated
            public static Enum $INSTANCE;
        }

        @JitGenerated
        public static class EnumValue extends Format {
            @JitGenerated
            public static EnumValue $INSTANCE;
        }

        @JitGenerated
        public static class Annotation extends Format {
            @JitGenerated
            public static Annotation $INSTANCE;
        }

        @JitGenerated
        public static class Mixin extends Format {
            @JitGenerated
            public static Mixin $INSTANCE;
        }

        @JitGenerated
        public static class Service extends Format {
            @JitGenerated
            public static Service $INSTANCE;
        }

        @JitGenerated
        public static class Package extends Format {
            @JitGenerated
            public static Package $INSTANCE;
        }

        @JitGenerated
        public static class Module extends Format {
            @JitGenerated
            public static Module $INSTANCE;
        }

        @JitGenerated
        public static class TypeDef extends Format {
            @JitGenerated
            public static TypeDef $INSTANCE;
        }

        @JitGenerated
        public static class Property extends Format {
            @JitGenerated
            public static Property $INSTANCE;
        }

        @JitGenerated
        public static class Method extends Format {
            @JitGenerated
            public static Method $INSTANCE;
        }

        @JitGenerated
        public static class Reserved_D extends Format {
            @JitGenerated
            public static Reserved_D $INSTANCE;
        }

        @JitGenerated
        public static class MultiMethod extends Format {
            @JitGenerated
            public static MultiMethod $INSTANCE;
        }

        @JitGenerated
        public static class File extends Format {
            @JitGenerated
            public static File $INSTANCE;
        }

        /**
         * @return the {@link Format} enum value corresponding to the Ecstasy ASM
         *         {@link org.xvm.asm.Component.Format}.
         */
        public static Format $convert(org.xvm.asm.Component.Format format) {
            return switch (format) {
                case INTERFACE   -> Interface.$INSTANCE;
                case CLASS       -> Class.$INSTANCE;
                case CONST       -> Const.$INSTANCE;
                case ENUM        -> Enum.$INSTANCE;
                case ENUMVALUE   -> EnumValue.$INSTANCE;
                case ANNOTATION  -> Annotation.$INSTANCE;
                case MIXIN       -> Mixin.$INSTANCE;
                case SERVICE     -> Service.$INSTANCE;
                case PACKAGE     -> Package.$INSTANCE;
                case MODULE      -> Module.$INSTANCE;
                case TYPEDEF     -> TypeDef.$INSTANCE;
                case PROPERTY    -> Property.$INSTANCE;
                case METHOD      -> Method.$INSTANCE;
                case RSVD_D      -> Reserved_D.$INSTANCE;
                case MULTIMETHOD -> MultiMethod.$INSTANCE;
                case FILE        -> File.$INSTANCE;
                default -> throw new IllegalStateException("Unsupported format: " + format);
            };
        }
    }
}
