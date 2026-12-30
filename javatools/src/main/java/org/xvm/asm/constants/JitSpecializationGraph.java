package org.xvm.asm.constants;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;

import org.xvm.asm.constants.JitInfo.Specialization;

import org.xvm.javajit.TypeSystem;

/**
 * The specializations of one declaration. The normalized type (e.g. {@code Array<Object>}) is the
 * widest node. Each L1 composition is an intersection of whole conditional incorporations.
 * L2 choices are independent refinements of individual arguments; materialize only the
 * requested nodes, not the Cartesian product of all primitive arguments.
 */
public class JitSpecializationGraph {
    /**
     * Build the graph from the declaration's L1 compositions and L2 specialization choices.
     * A virtual child can specialize through its parent alone. For example, {@code P<Int>.C}
     * and {@code P<Object>.C} are distinct nodes even when {@code C} declares no type parameters.
     *
     * @param root  the normalized declaration type, including any modifiers
     *
     * @return the graph, or {@link #NONE} if neither the declaration nor its parent specializes
     */
    public static JitSpecializationGraph build(TypeConstant root) {
        JitSpecializationGraph parent = root.isVirtualChild()
                ? root.getParentType().getJitSpecializationGraph()
                : NONE;

        ConstantPool            pool         = root.getConstantPool();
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
        ClassStructure     clz        = root.getSingleUnderlyingClass(true).getClassStructure();
        List<TypeConstant> primitives = clz.isJitL2Specializable()
                ? pool.getNonNullableJitPrimitiveTypes()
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

    /**
     * Construct the shared empty graph.
     */
    private JitSpecializationGraph() {
        root              = null;
        parent            = null;
        compositions      = Set.of();
        primitives        = List.of();
        isL1Specializable = false;
        hasCentralClass   = false;
    }

    /**
     * Construct {@link JitSpecializationGraph}.
     */
    private JitSpecializationGraph(TypeConstant root, JitSpecializationGraph parent,
                                   Set<List<TypeConstant>> compositions,
                                   List<TypeConstant> primitives, boolean hasCentralClass) {
        assert root != null && parent != null;

        this.root              = root;
        this.parent            = parent;
        this.compositions      = compositions;
        this.primitives        = primitives;
        this.isL1Specializable = compositions.size() > 1 || parent.isL1Specializable();
        this.hasCentralClass   = hasCentralClass;
    }

    /**
     * @return the normalized root, or null if the declaration has no specializations
     */
    TypeConstant root() {
        return root;
    }

    /**
     * @return true if the declaration or a virtual parent has distinct L1 compositions
     */
    boolean isL1Specializable() {
        return isL1Specializable;
    }

    /**
     * @return true if a primitive argument can specialize this declaration
     */
    boolean isL2Specializable() {
        return !primitives.isEmpty();
    }

    /**
     * @return true if the declaration has a central class in addition to its central interface
     */
    boolean hasCentralClass() {
        return hasCentralClass;
    }

    /**
     * Create the node for a JIT type of this declaration.
     *
     * @param type  the JIT type, including any enclosing type arguments
     * @param ts    the type system used to look up the enclosing specialization
     *
     * @return the node for the type, or the shared empty node for {@link #NONE}
     */
    Specialization specialization(TypeConstant type, TypeSystem ts) {
        if (this == NONE) {
            return Specialization.EMPTY;
        }

        Specialization outer = parent == NONE ? null
                : parent.resolveSpecialization(type.getParentType(), ts);
        return new Specialization(this, type, outer);
    }

    private Specialization resolveSpecialization(TypeConstant type, TypeSystem ts) {
        // an intermediate type can canonicalize to a different specialization; for example,
        // widening Parent<Number> to Parent<Object> can erase a conditional child's Hashable
        JitInfo info = type.ensureJitInfo(ts);
        return type.equals(info.jitType()) ? info.specialization() : specialization(type, ts);
    }

    /**
     * @return true if a narrower L1 composition or primitive binding exists for the specialization
     */
    boolean computeCanNarrow(Specialization spec) {
        if (spec.outer != null && spec.outer.hasMoreSpecializedForm()) {
            return true;
        }

        List<TypeConstant> args = spec.jitType.getParamTypes();
        for (TypeConstant arg : args) {
            for (TypeConstant primitive : primitives) {
                if (primitive.isA(arg) && !arg.isA(primitive)) {
                    return true;
                }
            }
        }

        boolean isPrimitive = spec.isPrimitiveL2Specialized();
        for (List<TypeConstant> composition : compositions) {
            List<TypeConstant> candidate = candidateFor(composition, args, isPrimitive);
            if (candidate != null && !candidate.equals(args) && refines(candidate, args)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the immediate supertypes of the specified node, including those arising
     *         from specialization of the virtual parent
     */
    Set<TypeConstant> computeSupertypes(Specialization spec) {
        TypeConstant            type        = spec.jitType;
        boolean                 isPrimitive = spec.isPrimitiveL2Specialized();
        List<TypeConstant>      args        = type.getParamTypes();
        Set<List<TypeConstant>> closest     = new LinkedHashSet<>();

        for (List<TypeConstant> composition : compositions) {
            List<TypeConstant> candidate = candidateFor(composition, args, isPrimitive);
            if (candidate == null || !refines(args, candidate)) {
                continue;
            }
            if (!candidate.equals(args)) {
                addClosest(closest, candidate);
            } else if (isPrimitive) {
                // relax just one primitive at a time (e.g. Map<Int, Int> has two parents)
                for (int i = 0; i < args.size(); ++i) {
                    TypeConstant arg = args.get(i);
                    if (arg.isJitPrimitive() && !arg.equals(composition.get(i))) {
                        List<TypeConstant> relaxed = new ArrayList<>(args);
                        relaxed.set(i, composition.get(i));
                        addClosest(closest, specialize(composition, relaxed));
                    }
                }
            }
        }

        Set<TypeConstant> result = new LinkedHashSet<>();
        if (spec.outer != null) {
            for (TypeConstant enclosing : spec.outer.supertypes()) {
                result.add(variant(type, enclosing, args));
            }
        }
        for (List<TypeConstant> candidate : closest) {
            result.add(variant(type, null, candidate));
        }
        return Collections.unmodifiableSet(result);
    }

    /**
     * @return all direct and indirect supertypes of the specified node
     */
    Set<TypeConstant> computeAllSupertypes(Specialization spec, TypeSystem ts) {
        Set<TypeConstant> result = new LinkedHashSet<>();
        collectSupertypes(spec, ts, result);
        return Collections.unmodifiableSet(result);
    }

    private void collectSupertypes(Specialization spec, TypeSystem ts, Set<TypeConstant> result) {
        for (TypeConstant supertype : spec.supertypes()) {
            if (result.add(supertype)) {
                collectSupertypes(resolveSpecialization(supertype, ts), ts, result);
            }
        }
    }

    /**
     * @return the L1 composition with this node's primitive arguments, or null if incompatible
     */
    private List<TypeConstant> candidateFor(List<TypeConstant> composition,
                                            List<TypeConstant> args, boolean isPrimitive) {
        if (!isPrimitive) {
            return composition;
        }

        // keep existing primitive arguments in their positions
        for (int i = 0; i < args.size(); ++i) {
            TypeConstant arg = args.get(i);
            if (arg.isJitPrimitive() && !arg.isA(composition.get(i))) {
                return null;
            }
        }
        return specialize(composition, args);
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

    private static void addClosest(Set<List<TypeConstant>> closest, List<TypeConstant> candidate) {
        for (List<TypeConstant> other : closest) {
            if (refines(other, candidate)) {
                return;
            }
        }
        closest.removeIf(other -> refines(candidate, other));
        closest.add(candidate);
    }

    /**
     * Shared empty graph for types without specializations.
     */
    static final JitSpecializationGraph NONE = new JitSpecializationGraph();

    private final TypeConstant             root;
    private final JitSpecializationGraph   parent;
    private final Set<List<TypeConstant>>  compositions;
    private final List<TypeConstant>       primitives;
    private final boolean                  isL1Specializable;
    private final boolean                  hasCentralClass;
}
