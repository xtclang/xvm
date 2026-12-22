package org.xtclang.ecstasy.reflect;

import org.xtclang.ecstasy.nEnum;
import org.xtclang.ecstasy.nConst;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.text.String;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.annotations.JitGenerated;
import org.xvm.javajit.annotations.JitName;

/**
 * The native implementation of the inner interface
 * {@code ecstasy.reflect.ClassTemplate.Composition}.
 */
@JitGenerated
public interface ClassTemplate$Composition extends Object {

    @JitName
    @JitGenerated
    default boolean deannotate$p(Ctx ctx) {
        return false;
    }

    // ----- inner enum Action ---------------------------------------------------------------------

    /**
     * The native implementation of the inner enum
     * {@code ecstasy.reflect.ClassTemplate.Composition.Action}.
     */
    @JitGenerated
    class Action extends nEnum {
        protected Action() {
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
        public static class AnnotatedBy extends Action {
            @JitGenerated
            public static AnnotatedBy $INSTANCE;
        }

        @JitGenerated
        public static class Extends extends Action {
            @JitGenerated
            public static Extends $INSTANCE;
        }

        @JitGenerated
        public static class Implements extends Action {
            @JitGenerated
            public static Implements $INSTANCE;
        }

        @JitGenerated
        public static class Delegates extends Action {
            @JitGenerated
            public static Delegates $INSTANCE;
        }

        @JitGenerated
        public static class MixesInto extends Action {
            @JitGenerated
            public static MixesInto $INSTANCE;
        }

        @JitGenerated
        public static class Incorporates extends Action {
            @JitGenerated
            public static Incorporates $INSTANCE;
        }

        @JitGenerated
        public static class Imports extends Action {
            @JitGenerated
            public static Imports $INSTANCE;
        }
    }

    // ----- inner class Contribution --------------------------------------------------------------

    /**
     * The native implementation of the inner const
     * {@code ecstasy.reflect.ClassTemplate.Composition.Contribution}.
     */
    @JitGenerated
    class Contribution extends nConst {

        private Contribution() {
            super(null);
        }

        /**
         * The {@link TypeConstant type} for {@link Contribution}.
         */
        public static final TypeConstant $xvmType;

        static  {
            ModuleLoader  loader = (ModuleLoader) Contribution.class.getClassLoader();
            Ctx           ctx    = loader.getCtx();
            ConstantPool  pool   = ctx.pool();
            ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.ClassTemplate.Composition.Contribution");
            $xvmType = pool.ensureTerminalTypeConstant(clz);
        }

        @Override
        public TypeConstant $xvmType(Ctx ctx) {
            return $xvmType;
        }

        /**
         * The native constructor:
         * {@code Contribution(Action                     action,
         *                     TypeTemplate               ingredient,
         *                     PropertyTemplate?          delegatee = Null,
         *                     Map<String, TypeTemplate>? constraints = Null)}.
         */
        @JitName
        @JitGenerated
        public static Contribution $new(Ctx ctx, Action action, TypeTemplate ingredient,
                Object delegate, Object constraints) {
            return null;
        }

        /**
         * The native constructor:
         * {@code Contribution(Action                     action,
         *                     TypeTemplate               ingredient,
         *                     PropertyTemplate?          delegatee = Null,
         *                     Map<String, TypeTemplate>? constraints = Null)}.
         */
        @JitName
        @JitGenerated
        public static void construct(Ctx ctx, Contribution thi$, Action action, TypeTemplate ingredient,
                Object delegate, Object constraints) {
        }
    }
}
