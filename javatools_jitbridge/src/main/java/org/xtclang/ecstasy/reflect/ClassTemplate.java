package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;

import org.xtclang.ecstasy.text.String;

import org.xvm.javajit.Ctx;

import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of {@code ecstasy.reflect.ClassTemplate}.
 */
@JitGenerated
public interface ClassTemplate
        extends Object, ComponentTemplate, ClassTemplate$Composition {
    /**
     * The native implementation of the getter method for the property:
     * {@code @RO String displayName.get()}.
     */
    @JitGenerated
    default String displayName$get(Ctx ctx) {
        return null;
    }

    /**
     * The primitive implementation of the method:
     * {@code conditional PropertyTemplate fromProperty()}.
     */
    @JitName
    boolean fromProperty$p(Ctx ctx);

    /**
     * The native implementation of the method:
     * {@code Class!<> ensureClass(Type[] actualTypes = [])}.
     */
    @JitName
    Class ensureClass(Ctx ctx, ArrayᐸObjectᐳ actualTypes);

    /**
     * The primitive implementation of the method:
     * {@code conditional (AnnotationTemplate, Composition!) deannotate()}.
     */
    @JitName
    boolean deannotate$p(Ctx ctx);

    /**
     * The primitive implementation of the method:
     * {@code ComponentTemplate![] children()}.
     */
    @JitName
    @JitGenerated
    ArrayᐸObjectᐳ children(Ctx ctx);

    // ----- inner const AnnotatingComposition -----------------------------------------------------

    /**
     * The native implementation of the inner const
     * {@code ecstasy.reflect.ClassTemplate.AnnotatingComposition}.
     */
    @JitGenerated
    class AnnotatingComposition
            extends nConst
            implements ClassTemplate$Composition {

        private AnnotatingComposition() {
            super(null);
        }

        /**
         * The native constructor:
         * {@code AnnotatingComposition(AnnotationTemplate annoTemplate, Composition composition)}.
         */
        @JitGenerated
        @JitName
        public static AnnotatingComposition $new(Ctx ctx, AnnotationTemplate annoTemplate,
                                                 ClassTemplate$Composition composition) {
            return null;
        }

        /**
         * The native constructor:
         * {@code AnnotatingComposition(AnnotationTemplate annoTemplate, Composition composition)}.
         */
        @JitGenerated
        @JitName
        public static void construct(Ctx ctx, AnnotatingComposition thi$, AnnotationTemplate annoTemplate,
                                     ClassTemplate$Composition composition) {
        }
    }
}
