package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.Const;
import org.xtclang.ecstasy.nEnum;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.TypeTemplate}.
 */
@JitGenerated
public interface TypeTemplate extends Const {
    /**
     * The primitive implementation of the method:
     * {@code conditional Composition fromClass()}.
     */
    @JitName
    boolean fromClass$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code conditional Composition fromProperty()}.
     */
    @JitName
    boolean fromProperty$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code conditional TypeTemplate! modifying()}.
     */
    @JitName
    boolean modifying$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code conditional (TypeTemplate!, TypeTemplate!) relational()}.
     */
    @JitName
    boolean relational$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code conditional TypeTemplate! contained()}.
     */
    @JitName
    boolean contained$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code conditional Access accessSpecified()}.
     */
    @JitName
    boolean accessSpecified$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code conditional AnnotationTemplate annotated()}.
     */
    @JitName
    boolean annotated$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code conditional TypeTemplate![] parameterized()}.
     */
    @JitName
    boolean parameterized$p(Ctx ctx);

    /**
     * The native implementation of the method:
     * {@code TypeTemplate! purify()}.
     */
    @JitName
    TypeTemplate purify(Ctx ctx);

    /**
     * The native implementation of the method:
     * {@code TypeTemplate! parameterize(TypeTemplate![] paramTypes = [])}.
     */
    @JitName
    TypeTemplate parameterize(Ctx ctx, ArrayᐸObjectᐳ paramTypes);

    /**
     * The native implementation of the method:
     * {@code TypeTemplate! annotate(AnnotationTemplate anno)}.
     */
    @JitName
    TypeTemplate annotate(Ctx ctx, AnnotationTemplate anno);

    /**
     * The primitive implementation of the method:
     * {@code Boolean isA(TypeTemplate! that)}.
     */
    @JitName
    boolean isA$p(Ctx ctx, TypeTemplate that);

    /**
     * The primitive implementation of the method:
     * {@code conditional TypeTemplate resolveFormalType(String typeName)}.
     */
    @JitName
    boolean resolveFormalType$p(Ctx ctx, String typeName);

    /**
     * The primitive implementation of the method:
     * {@code conditional Type reifyWithin(TypeSystem typeSystem)}.
     */
    @JitName
    boolean reifyWithin$p(Ctx ctx, TypeSystem typeSystem);

    // ----- inner enum: Form ----------------------------------------------------------------------

    /**
     * The native implementation of the inner enum {@code ecstasy.reflect.TypeTemplate.Form}.
     */
    @JitGenerated
    class Form extends nEnum {

        private Form() {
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
        public static class Pure extends Form {
            @JitGenerated
            public static Pure $INSTANCE;
        }

        @JitGenerated
        public static class Class extends Form {
            @JitGenerated
            public static Class $INSTANCE;
        }

        @JitGenerated
        public static class FormalProperty extends Form {
            @JitGenerated
            public static FormalProperty $INSTANCE;
        }

        @JitGenerated
        public static class FormalParameter extends Form {
            @JitGenerated
            public static FormalParameter $INSTANCE;
        }

        @JitGenerated
        public static class FormalChild extends Form {
            @JitGenerated
            public static FormalChild $INSTANCE;
        }

        @JitGenerated
        public static class Typedef extends Form {
            @JitGenerated
            public static Typedef $INSTANCE;
        }

        @JitGenerated
        public static class Immutable extends Form {
            @JitGenerated
            public static Immutable $INSTANCE;
        }

        @JitGenerated
        public static class Access extends Form {
            @JitGenerated
            public static Access $INSTANCE;
        }

        @JitGenerated
        public static class Annotated extends Form {
            @JitGenerated
            public static Annotated $INSTANCE;
        }

        @JitGenerated
        public static class Service extends Form {
            @JitGenerated
            public static Service $INSTANCE;
        }

        @JitGenerated
        public static class Sequence extends Form {
            @JitGenerated
            public static Sequence $INSTANCE;
        }

        @JitGenerated
        public static class Child extends Form {
            @JitGenerated
            public static Child $INSTANCE;
        }

        @JitGenerated
        public static class Property extends Form {
            @JitGenerated
            public static Property $INSTANCE;
        }

        @JitGenerated
        public static class Union extends Form {
            @JitGenerated
            public static Union $INSTANCE;
        }

        @JitGenerated
        public static class Intersection extends Form {
            @JitGenerated
            public static Intersection $INSTANCE;
        }

        @JitGenerated
        public static class Difference extends Form {
            @JitGenerated
            public static Difference $INSTANCE;
        }
    }
}
