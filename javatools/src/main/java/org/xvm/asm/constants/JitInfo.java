package org.xvm.asm.constants;

import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.TypeSystem;

import java.lang.constant.ClassDesc;

import java.lang.ref.WeakReference;

import java.util.Set;

/**
 * Cached information about the JIT's JVM representation of an Ecstasy type.
 *
 * Names and descriptors are cached without retaining a TypeSystem or ModuleLoader.
 * Terms are defined in the "jit-class-names.txt" doc.
 */
public class JitInfo {
    /**
     * Construct a JitInfo.
     *
     * @param loader    the ModuleLoader for this type
     * @param jitType   the canonical JIT type
     * @param isNewable true iff the type represents an instantiable class
     */
    public JitInfo(ModuleLoader loader, TypeConstant jitType, boolean isNewable) {
        this(loader, jitType, isNewable, false);
    }

    /**
     * Construct JIT metadata from the canonical type and its construction flags.
     *
     * @param loader     the module loader for this type
     * @param jitType    the canonical JIT type used for implementation and construction
     * @param isNewable  true iff the type represents an instantiable class
     * @param isDynamic  true if the instance class is selected at runtime, which requires
     *                   {@code isNewable}
     */
    public JitInfo(ModuleLoader loader, TypeConstant jitType, boolean isNewable, boolean isDynamic) {
        assert isNewable || !isDynamic;
        assert jitType != null && loader != null;

        this.loader    = loader.weakRef;
        this.jitType   = jitType;
        this.isNewable = isNewable;
        this.jicForm   = isDynamic ? JICForm.Dynamic : null;
    }

    /**
     * Preserve the callable and implementation mappings while removing the instantiable class.
     */
    public JitInfo withoutJic() {
        return isNewable()
                ? new JitInfo(loader(), jitType, false)
                : this;
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * A weak reference to the ModuleLoader, used to verify that this JitInfo is from the correct
     * TypeSystem.
     */
    private final WeakReference<ModuleLoader> loader;

    /**
     * The canonical JIT type.
     */
    private final TypeConstant jitType;

    /**
     * Specialization of the canonical JIT type.
     */
    private volatile Specialization specialization;

    /**
     * Is this type newable.
     */
    private final boolean isNewable;

    /**
     * The categorization of the JIC, describing how an instance is to be created.
     */
    private volatile JICForm jicForm;

    /**
     * Cached JCC name.
     */
    private volatile String jccName;

    /**
     * Cached JIC name.
     */
    private volatile String jicName;

    /**
     * Cached Java implementation class name.
     */
    private volatile String jImplName;

    // ----- public API ----------------------------------------------------------------------------

    /**
     * @return true if this JitInfo is still valid because its ModuleLoader has not been GC'd
     */
    public boolean isValid() {
        return peekLoader() != null;
    }

    /**
     * @param ts  a TypeSystem
     *
     * @return true if this JitInfo is valid for that TypeSystem
     */
    public boolean isValidIn(TypeSystem ts) {
        ModuleLoader loader = peekLoader();
        return loader != null && ts.contains(loader);
    }

    /**
     * @return the TypeSystem that this JitInfo is tied to
     *
     * @throws IllegalStateException iff the TypeSystem has been garbage collected
     */
    public TypeSystem typeSystem() {
        ModuleLoader loader = peekLoader();
        if (loader == null) {
            throw new IllegalStateException("TypeSystem for " + this + " has been garbage collected");
        }
        return loader.typeSystem;
    }

    /**
     * @return the TypeSystem that this JitInfo is tied to, or null if the TypeSystem was GC'd
     */
    public TypeSystem peekTypeSystem() {
        ModuleLoader loader = peekLoader();
        return loader == null ? null : loader.typeSystem;
    }

    /**
     * @return the ModuleLoader that this JitInfo is tied to
     *
     * @throws IllegalStateException iff the ModuleLoader has been garbage collected
     */
    public ModuleLoader loader() {
        ModuleLoader loader = peekLoader();
        if (loader == null) {
            throw new IllegalStateException("ModuleLoader for " + this + " has been garbage collected");
        }
        return loader;
    }

    /**
     * @return the ModuleLoader that this JitInfo is tied to, or null if that ModuleLoader was GC'd
     */
    public ModuleLoader peekLoader() {
        return loader.get();
    }

    /**
     * @return the canonical JIT type
     */
    public TypeConstant jitType() {
        return jitType;
    }

    /**
     * @return the specialization graph owned by the normalized declaration's JitInfo
     */
    private JitSpecializationGraph specializationGraph() {
        return specialization().graph;
    }

    /**
     * @return this JIT type's position in its declaration's specialization graph
     */
    public Specialization specialization() {
        Specialization spec = specialization;
        if (spec != null) {
            return spec;
        }

        TypeConstant root = jitType.getJitSpecializationRoot();
        if (root == null) {
            return specialization = Specialization.EMPTY;
        }

        TypeSystem ts    = typeSystem();
        JitInfo    owner = root.ensureJitInfo(ts);

        // Bag<Int> and Bag<Object> must synchronize on the same JitInfo to create their graph
        JitSpecializationGraph graph;
        synchronized (owner) {
            if (owner.specialization == null) {
                TypeConstant           type   = owner.jitType;
                JitSpecializationGraph parent = type.isVirtualChild()
                        ? type.getParentType().ensureJitInfo(ts).specializationGraph()
                        : JitSpecializationGraph.NONE;
                graph = JitSpecializationGraph.build(type, parent);
                owner.specialization = graph.specialization(type);
            } else {
                graph = owner.specialization.graph;
            }
        }
        return specialization = graph.specialization(jitType);
    }

    /**
     * @return true iff the JIT type is newable
     */
    public boolean isNewable() {
        return isNewable;
    }

    /**
     * @return true iff the class to instantiate is selected at runtime
     */
    public boolean isDynamic() {
        return jicForm == JICForm.Dynamic;
    }

    /**
     * @return the JICForm that defines how an instance of the type gets created
     */
    public JICForm jicForm() {
        JICForm form = jicForm;
        if (form == null) {
            jicForm = form = computeJicForm();
        }
        return form;
    }

    /**
     * @return true iff the JCC is an interface, indicating the use of the "invokeinterface" op
     */
    public boolean isJccInterface() {
        if (jitType instanceof PropertyClassTypeConstant property) {
            return property.getRefType().isJitCCInterface(typeSystem());
        }

        TypeConstant type = jitType.removeAnnotations();
        if (isJitImplInterface() || type.isJitDerivedVirtualChild()) {
            return true;
        }
        if (!type.isClassType()) {
            return false;
        }

        // Array<Int> implements iArray<Number> but cannot extend the Array<Number> class
        TypeSystem ts = typeSystem();
        return type.jitUsesCenterColumn(ts)
                ? type.jitUsesCentralInterface(ts)
                : specialization().hasMoreSpecializedForm();
    }

    /**
     * @return true iff JIT type's Impl shape is a Java interface
     */
    public boolean isJitImplInterface() {
        return (jitType.isInterfaceType() || jitType.getExplicitClassFormat().mixesIn())
                && !jitType.isTuple() && !jitType.isTypeOfType() && !jitType.isNativeRef()
                && !jitType.isFunction();
    }

    /**
     * @return the Ecstasy type used to resolve member signatures on the Java call class
     */
    public TypeConstant jccType() {
        Specialization spec = specialization();
        return spec.usesCentralClass() ? spec.root() : jitType;
    }

    /**
     * @return the "Java Call Class" name
     */
    public String jccName() {
        String name = jccName;
        if (name == null) {
            jccName = name = jitType.computeJccName(this);
        }
        return name;
    }

    /**
     * @return the "Java Instance Class" name, or {@code null} if no name is available
     */
    public String jicName() {
        if (!isNewable) {
            return null;
        }

        String name = jicName;
        if (name == null) {
            jicName = name = jitType.computeJicName(this);
        }
        return name;
    }

    /**
     * @return the "Java Implementation Class" name
     */
    public String jImplName() {
        String name = jImplName;
        if (name == null) {
            jImplName = name = jitType.computeJImplName(this);
        }
        return name;
    }

    /**
     * @return the Java descriptor for the callable class
     */
    public ClassDesc jccDesc() {
        return ClassDesc.of(jccName());
    }

    /**
     * For {@link JICForm#Dynamic}, the descriptor represents the canonical type. The actual
     * class to instantiate is selected at runtime from the resolved type arguments.
     *
     * @return the Java instance class descriptor for the canonical JIT type
     *
     * @throws IllegalStateException if the type is not newable
     */
    public ClassDesc jicDesc() {
        if (!isNewable()) {
            throw new IllegalStateException("type " + jitType.getValueString() + " is not newable");
        }

        String name = jicName();
        return name == null ? null : ClassDesc.of(name);
    }

    /**
     * @return the Java descriptor for the implementation class
     */
    public ClassDesc jImplDesc() {
        return ClassDesc.of(jImplName());
    }

    // ----- internal ------------------------------------------------------------------------------

    private JICForm computeJicForm() {
        if (!isNewable) {
            return JICForm.Abstract;
        }

        if (jitType instanceof PropertyClassTypeConstant) {
            return JICForm.Simple;
        }

        boolean hasOuter = jitType.isInstanceChild();
        return jitType.hasJitRuntimeType()
                ? hasOuter ? JICForm.GenericChild : JICForm.Generic
                : hasOuter ? JICForm.Child        : JICForm.Simple;
    }

    // ----- inner class: Specialization -----------------------------------------------------------

    /**
     * A JIT representation may be both an L1 composition and an L2 specialization (e.g. Byte[]).
     */
    public static class Specialization {
        /**
         * Construct the shared empty specialization for types without a specialization graph.
         */
        private Specialization() {
            graph      = JitSpecializationGraph.NONE;
            jitType    = null;
            outer      = null;
            isRoot     = false;
            isL2       = false;
            supertypes = Set.of();
            canNarrow  = false;
        }

        /**
         * @param graph    the graph shared by this declaration's specializations
         * @param jitType  the canonical JIT type
         * @param outer    the enclosing specialization of a virtual child, if any
         */
        Specialization(JitSpecializationGraph graph, TypeConstant jitType, Specialization outer) {
            assert graph != null && graph != JitSpecializationGraph.NONE && jitType != null;

            this.graph   = graph;
            this.jitType = jitType;
            this.outer   = outer;

            // an auto-narrowing return type such as this:class(Array)<Object> uses the same root
            this.isRoot = jitType.removeAutoNarrowing().equals(graph.root());

            // a formal argument can be constrained to a primitive without being in the list
            this.isL2 = graph.isL2Specializable() && (outer != null && outer.isL2
                    || jitType.getParamTypes().stream().anyMatch(TypeConstant::isJitPrimitive));
        }

        /**
         * @return the normalized declaration, or null if there are no specializations
         */
        private TypeConstant root() {
            return graph.root();
        }

        /**
         * @return true if this declaration or its virtual parent has distinct L1 compositions
         */
        boolean isL1Specializable() {
            return graph.isL1Specializable();
        }

        /**
         * @return true if this declaration has a central class in addition to its central interface
         */
        public boolean hasCentralClass() {
            return graph.hasCentralClass();
        }

        /**
         * @return true if this node represents the normalized declaration
         */
        public boolean isRoot() {
            return isRoot;
        }

        /**
         * @return true if this type or its virtual parent has a primitive L2 specialization
         */
        public boolean isPrimitiveL2Specialized() {
            return isL2;
        }

        /**
         * @return true if calls use the shoulder's central class, e.g. {@code Array<Number>}
         *         calls through {@code Array} while {@code Array<Int>} keeps its specialized class
         */
        public boolean usesCentralClass() {
            return hasCentralClass() && !isL2;
        }

        /**
         * @return true if a narrower specialization exists, e.g. {@code HashMap<Int, Int>}
         *         for {@code HashMap<Int, Shareable>}
         */
        public boolean hasMoreSpecializedForm() {
            Boolean result = canNarrow;
            if (result == null) {
                canNarrow = result = graph.computeCanNarrow(this);
            }
            return result;
        }

        /**
         * @return the immediate supertypes in the specialization graph, including those
         *         arising from specialization of the virtual parent
         */
        public Set<TypeConstant> supertypes() {
            Set<TypeConstant> types = supertypes;
            if (types == null) {
                supertypes = types = graph.computeSupertypes(this);
            }
            return types;
        }

        /**
         * @return all direct and indirect supertypes in the specialization graph
         */
        public Set<TypeConstant> allSupertypes() {
            return graph.computeAllSupertypes(this);
        }

        /**
         * The canonical JIT type represented by this specialization, or {@code null} for
         * {@link #EMPTY}.
         */
        final TypeConstant jitType;

        /**
         * The virtual parent's specialization, or {@code null} if there is no virtual parent with a
         * specialization graph.
         */
        final Specialization outer;

        private final    JitSpecializationGraph graph;
        private final    boolean                isRoot;
        private final    boolean                isL2;
        private volatile Set<TypeConstant>      supertypes;
        private volatile Boolean                canNarrow;

        static final Specialization EMPTY = new Specialization();
    }

    // ----- JICForm enumeration -------------------------------------------------------------------

    /**
     * Defines the meaning of a JIT Instance Class (JIC).
     *
     * For a given type, there is a "JIT Instance Class" (JIC), which may be null if the type cannot
     * be instantiated ("Abstract"), may be directly newable ("Simple"), and so on.
     *
     * @see org.xvm.javajit.builders.CommonBuilder#assembleNew
     */
    public enum JICForm {
        /**
         * There is no JIC because the type is not instantiable.
         */
        Abstract,
        /**
         * The JIC has the simple (Ctx-only) instantiation helper.
         */
        Simple,
        /**
         * The JIC has the simple-with-type (Ctx, TypeConstant) instantiation helper.
         */
        Generic,
        /**
         * The JIC has a virtual child (Ctx, Outer) instantiation helper.
         */
        Child,
        /**
         * The JIC has a virtual child with type (Ctx, TypeConstant, Outer) instantiation helper.
         */
        GenericChild,
        /**
         * The JIC requires runtime evaluation, because its name depends on type information that is
         * only available at runtime. For example, the code "new Element[]" (where "Element" is a
         * Type Parameter Type) needs to have the actual value of "Element" in order to know what
         * L1/L2 specialized class of "Array" to instantiate.
         */
        Dynamic,
    }
}
