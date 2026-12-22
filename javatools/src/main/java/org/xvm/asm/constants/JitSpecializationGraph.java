package org.xvm.asm.constants;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;

/**
 * The specializations of one declaration. The normalized type (e.g. {@code Array<Object>}) is the
 * widest node. Each L1 composition is an intersection of whole conditional incorporations.
 * L2 choices are independent refinements of individual arguments; materialize only the
 * requested nodes, not the Cartesian product of all primitive arguments.
 */
public final class JitSpecializationGraph {
    static final JitSpecializationGraph NONE =
            new JitSpecializationGraph(null, null, Set.of(), List.of(), false);

    static TypeConstant rootOf(TypeConstant type) {
        if (!type.isParameterizedDeep() || !type.isSingleUnderlyingClass(true)
                || type.isTuple() || type.isFunction() || type.isMethod()) {
            return null;
        }
        if (type.isModifyingType() && !(type instanceof ParameterizedTypeConstant)) {
            return type.replaceUnderlying(type.getConstantPool(), JitSpecializationGraph::rootOf);
        }
        return type.getSingleUnderlyingClass(true).getClassStructure().getNormalizedType();
    }

    /**
     * Uncached query for callers without a JIT type system. During compilation the class
     * structure can still change; only JitInfo caches the graph.
     */
    static JitSpecializationGraph forType(TypeConstant type) {
        TypeConstant root = rootOf(type);
        return root == null ? NONE
                : build(root, root.isVirtualChild() ? forType(root.getParentType()) : NONE);
    }

    static JitSpecializationGraph build(TypeConstant root, JitSpecializationGraph parent) {
        ConstantPool pool = root.getConstantPool();
        Set<List<TypeConstant>> compositions = new LinkedHashSet<>();
        compositions.add(List.copyOf(root.getParamTypes()));
        if (root.isParamsSpecified()) {
            TypeCanonicalizer canonicalizer = new TypeCanonicalizer(root);
            for (List<TypeConstant> limits : canonicalizer.specializationConditions(root)) {
                for (List<TypeConstant> previous : List.copyOf(compositions)) {
                    List<TypeConstant> combined = intersect(pool, previous, limits);
                    if (combined != null) {
                        compositions.add(combined);
                    }
                }
            }
        }

        // consult the declaration directly; the JIT lookup would re-enter graph construction
        ClassStructure clz = root.getSingleUnderlyingClass(true).getClassStructure();
        List<TypeConstant> primitives = clz.isJitL2Specializable()
                ? pool.getJitPrimitiveTypes().stream()
                        .filter(t -> !t.isNullable()).sorted().toList()
                : List.of();
        if (parent == NONE && compositions.size() == 1 && primitives.isEmpty()) {
            return NONE;
        }

        // only the initial specialization of a class has a central class
        boolean hasCentralClass = false;
        if (!primitives.isEmpty() && !root.isInterfaceType()) {
            ClassStructure clzSuper = clz.getSuper();
            hasCentralClass = clzSuper == null || !clzSuper.isJitL2Specializable();
        }
        return new JitSpecializationGraph(root, parent, compositions, primitives, hasCentralClass);
    }

    private JitSpecializationGraph(TypeConstant root, JitSpecializationGraph parent,
            Set<List<TypeConstant>> compositions, List<TypeConstant> primitives,
            boolean hasCentralClass) {
        this.root            = root;
        this.parent          = parent;
        this.compositions    = compositions;
        this.primitives      = primitives;
        this.hasCentralClass = hasCentralClass;
    }

    /**
     * @return the normalized root, or null if the declaration has no specializations
     */
    public TypeConstant root() {
        return root;
    }

    /**
     * @return true if the declaration or a virtual parent has distinct L1 compositions
     */
    public boolean isL1Specializable() {
        return compositions.size() > 1 || parent != null && parent.isL1Specializable();
    }

    /**
     * @return true if a primitive argument can specialize this declaration
     */
    public boolean isL2Specializable() {
        return !primitives.isEmpty();
    }

    /**
     * @return true if the declaration has a central class in addition to its central interface
     */
    public boolean hasCentralClass() {
        return hasCentralClass;
    }

    Node node(TypeConstant type) {
        if (this == NONE) {
            return empty;
        }
        // a foreign type must not keep a dependent pool alive through the shared graph
        ConstantPool pool = root.getConstantPool();
        if (type.getConstantPool() != pool) {
            type = pool.register(type);
            if (type.getConstantPool() != pool) {
                return new Node(type);
            }
        }
        return nodes.computeIfAbsent(type, Node::new);
    }

    /**
     * A JIT representation may be both an L1 composition and an L2 specialization (e.g. Byte[]).
     */
    public final class Node {
        private Node(TypeConstant type) {
            this.type = type;
            // an auto-narrowing return type such as this:class(Array)<Object> uses the same root
            this.isRoot = type != null && type.removeAutoNarrowing().equals(root);
            this.outer  = type == null || parent == NONE ? null : parent.node(type.getParentType());
            this.l1     = type != null && (compositions.size() > 1
                    && compositions.contains(type.getParamTypes()) || outer != null && outer.l1);
            // a formal argument can be constrained to a primitive without being in the list
            this.l2 = type != null && isL2Specializable() && (outer != null && outer.l2
                    || type.getParamTypes().stream().anyMatch(TypeConstant::isJitPrimitive));
        }

        public JitSpecializationGraph graph() {
            return JitSpecializationGraph.this;
        }

        /**
         * @return true if this node represents the normalized declaration
         */
        public boolean isRoot() {
            return isRoot;
        }

        public boolean isL1Specialized() {
            return l1;
        }

        public boolean isL2Specialized() {
            return l2;
        }

        /**
         * @return true if calls use the shoulder's central class, e.g. {@code Array<Number>}
         *         calls through {@code Array} while {@code Array<Int>} keeps its specialized class
         */
        public boolean usesCentralClass() {
            return hasCentralClass && !l2;
        }

        public boolean hasMoreSpecializedForm() {
            return !subtypes().isEmpty();
        }

        /**
         * @return immediate wider specializations, including those of the virtual parent
         */
        public Set<TypeConstant> supertypes() {
            Set<TypeConstant> types = wider;
            if (types == null) {
                wider = types = neighbors(true);
            }
            return types;
        }

        /**
         * @return immediate narrower specializations, whether or not their classes have been loaded
         */
        public Set<TypeConstant> subtypes() {
            Set<TypeConstant> types = narrower;
            if (types == null) {
                narrower = types = neighbors(false);
            }
            return types;
        }

        private Set<TypeConstant> neighbors(boolean up) {
            if (type == null) {
                return Set.of();
            }

            List<TypeConstant> args = type.getParamTypes();
            Set<List<TypeConstant>> closest = new LinkedHashSet<>();
            NextComposition: for (List<TypeConstant> composition : compositions) {
                // keep existing primitive arguments in their positions
                for (int i = 0; i < args.size(); ++i) {
                    TypeConstant arg = args.get(i);
                    if (l2 && arg.isJitPrimitive() && !arg.isA(composition.get(i))) {
                        continue NextComposition;
                    }
                }

                List<TypeConstant> candidate = l2 ? specialize(composition, args) : composition;
                if (candidate.equals(args)) {
                    if (up) {
                        // relax just one primitive at a time (e.g. Map<Int, Int> has two parents)
                        for (int i = 0; i < args.size(); ++i) {
                            if (l2 && args.get(i).isJitPrimitive()
                                    && !args.get(i).equals(composition.get(i))) {
                                List<TypeConstant> relaxed = new ArrayList<>(args);
                                relaxed.set(i, composition.get(i));
                                addClosest(closest, specialize(composition, relaxed), true);
                            }
                        }
                    }
                } else if (up ? refines(args, candidate) : refines(candidate, args)) {
                    addClosest(closest, candidate, up);
                }
            }

            if (!up) {
                for (int i = 0; i < args.size(); ++i) {
                    TypeConstant arg = args.get(i);
                    for (TypeConstant primitive : primitives) {
                        if (primitive.isA(arg) && !arg.isA(primitive)) {
                            List<TypeConstant> candidate = new ArrayList<>(args);
                            candidate.set(i, primitive);
                            addClosest(closest, specialize(args, candidate), false);
                        }
                    }
                }
            }

            Set<TypeConstant> result = new LinkedHashSet<>();
            if (outer != null) {
                for (TypeConstant enclosing : up ? outer.supertypes() : outer.subtypes()) {
                    result.add(variant(type, enclosing, args));
                }
            }
            for (List<TypeConstant> candidate : closest) {
                result.add(variant(type, null, candidate));
            }
            return Collections.unmodifiableSet(result);
        }

        private final TypeConstant type;
        private final boolean      isRoot;
        private final Node         outer;
        private final boolean      l1;
        private final boolean      l2;
        private volatile Set<TypeConstant> wider;
        private volatile Set<TypeConstant> narrower;
    }

    private List<TypeConstant> specialize(List<TypeConstant> composition, List<TypeConstant> args) {
        ClassStructure clz = root.getSingleUnderlyingClass(true).getClassStructure();
        return List.of(ParameterizedTypeConstant.specializeParameters(root.getConstantPool(), clz,
                composition.toArray(TypeConstant.NO_TYPES), args.toArray(TypeConstant.NO_TYPES)));
    }

    private static TypeConstant variant(TypeConstant type, TypeConstant parent,
                                        List<TypeConstant> args) {
        ConstantPool pool = type.getConstantPool();
        if (type.isModifyingType() && !(type instanceof ParameterizedTypeConstant)) {
            return type.replaceUnderlying(pool, t -> variant(t, parent, args));
        }
        TypeConstant base = type.isParamsSpecified() ? type.getUnderlyingType() : type;
        if (parent != null) {
            base = base.cloneSingle(pool, parent);
        }
        return args.isEmpty() ? base
                : pool.ensureParameterizedTypeConstant(base, args.toArray(TypeConstant.NO_TYPES));
    }

    private static List<TypeConstant> intersect(ConstantPool pool, List<TypeConstant> left,
                                                List<TypeConstant> right) {
        List<TypeConstant> result = new ArrayList<>(left.size());
        for (int i = 0; i < left.size(); ++i) {
            TypeConstant a = left.get(i);
            TypeConstant b = right.get(i);
            if (a.isIncompatibleCombo(b)) {
                return null;
            }
            result.add(a.combine(pool, b));
        }
        return result;
    }

    // compare arguments, not the containing class, which can be invariant or ignore a parameter
    private static boolean refines(List<TypeConstant> left, List<TypeConstant> right) {
        for (int i = 0; i < left.size(); ++i) {
            if (!left.get(i).isA(right.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static void addClosest(Set<List<TypeConstant>> closest, List<TypeConstant> candidate,
                                   boolean up) {
        for (List<TypeConstant> other : closest) {
            if (up ? refines(other, candidate) : refines(candidate, other)) {
                return;
            }
        }
        closest.removeIf(other -> up ? refines(candidate, other) : refines(other, candidate));
        closest.add(candidate);
    }

    private final TypeConstant root;
    private final JitSpecializationGraph parent;
    private final Set<List<TypeConstant>> compositions;
    private final List<TypeConstant> primitives;
    private final boolean hasCentralClass;
    private final ConcurrentHashMap<TypeConstant, Node> nodes = new ConcurrentHashMap<>();
    private final Node empty = new Node(null);
}
