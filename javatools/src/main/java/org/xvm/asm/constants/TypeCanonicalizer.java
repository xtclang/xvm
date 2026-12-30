package org.xvm.asm.constants;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Component;
import org.xvm.asm.Component.Contribution;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.GenericTypeResolver;
import org.xvm.asm.PropertyStructure;

/**
 * This class is used to compute the layer-one canonical type and to collect the constraints that
 * define a class's layer-one specializations as defined by {@link TypeConstant#getCanonicalType()}.
 */
class TypeCanonicalizer {
    private TypeCanonicalizer(TypeConstant type) {
        rootType = type;
        pool     = type.getConstantPool();
        rootClz  = type.getSingleUnderlyingClass(true).getClassStructure();

        resolveFormalTypes(rootClz.getNormalizedType(), constraintTypes);
    }

    /**
     * Determine whether the type omits its type arguments or specifies arguments equivalent to
     * those of its {@link TypeConstant#getCanonicalType() layer-one canonical form}. For a virtual
     * child, the parent type must also be canonical.
     */
    static boolean isCanonical(TypeConstant type) {
        if (!type.isParamsSpecified()) {
            return !type.isVirtualChild() || type.getParentType().isCanonicalType();
        }
        TypeConstant canonical = type.getCanonicalType();
        if (!canonical.isParamsSpecified() || type.getParamsCount() != canonical.getParamsCount()) {
            return false;
        }

        // compare the type arguments individually; in a rare case when C<T> neither consumes nor
        // produces T, C<Int> and C<Object> are mutually assignable, but String and Object are not
        for (int i = 0; i < type.getParamsCount(); ++i) {
            if (!type.getParamType(i).isEquivalent(canonical.getParamType(i))) {
                return false;
            }
        }
        return !type.isVirtualChild() || type.getParentType().isCanonicalType();
    }

    /**
     * Return the layer-one canonical type for the composition selected by the input's type
     * arguments, including any applicable conditional incorporations.
     *
     * <p>Preserve the original type's modifiers, but retain parameters only when the composition
     * has reachable conditional incorporations.
     *
     * <p>For example, consider a {@code Pair<Key, Value>} with a mixin that requires
     * {@code Key extends Hashable} and {@code Value extends Number}. The canonical type of
     * {@code Pair<String, Number>} is {@code Pair<Hashable, Number>}.
     */
    static TypeConstant canonicalize(TypeConstant type) {
        return new TypeCanonicalizer(type).canonicalize();
    }

    private TypeConstant canonicalize() {
        TypeConstant formalType = adoptFormalParameters();

        // collect composition constraints using the type's normalized arguments for the
        // class's formals
        resolveFormalTypes(rootType.normalizeParameters(), rootActualTypes);

        if (!collect(formalType, constraintTypes, Map.of(), new HashSet<>())) {
            return stripParameters(rootType);
        }

        collectDependentConstraints(formalType, constraintTypes);
        return formalType.resolveGenerics(pool, constraintTypes::get);
    }

    /**
     * Collect the type constraints imposed by each reachable conditional incorporation.
     * Keep the requirements of a single clause together, including its enclosing conditions.
     * <p/>
     * Start with the declared type constraints and leave actual arguments unspecified. A condition
     * must be satisfiable and narrow at least one of this class's formals. A condition on a
     * child's own parameter alone does not specialize the parent.
     *
     * <p>For example, let say we have the type {@code Pair<Key, Value>}. If one conditional mixin
     * requires both {@code Key extends Hashable} and {@code Value extends Number},
     * {@code collectConstraints} returns a set containing one list in parameter declaration
     * order: {@code [Hashable, Number]}. If two independent mixins each require one of those
     * constraints, the set contains two lists instead: {@code [Hashable, Object]} and
     * {@code [Object, Number]}.
     */
    static Set<List<TypeConstant>> collectConstraints(TypeConstant type) {
        return new TypeCanonicalizer(type).collectConstraints();
    }

    private Set<List<TypeConstant>> collectConstraints() {
        constraints = new LinkedHashSet<>();

        // Leave our own parameters open just like a virtual child's. If two requirements
        // refer to the same formal, they must be satisfiable by a single choice for it.
        Map<FormalConstant, Candidate> candidates = new HashMap<>();
        for (TypeConstant parameter : rootClz.getFormalType().getParamTypes()) {
            FormalConstant formal = (FormalConstant) parameter.getDefiningConstant();
            candidates.put(formal, new Candidate(parameter, constraintTypes.get(formal)));
        }
        collect(rootType.isAnnotated() ? adoptFormalParameters() : rootClz.getFormalType(),
                constraintTypes, candidates, new HashSet<>());
        return constraints;
    }

    /**
     * Narrow each dependent type parameter's constraint to reflect the constraints on the
     * parameters it depends on. Repeat until no constraint changes.
     */
    private void collectDependentConstraints(TypeConstant formalType,
                                             Map<FormalConstant, TypeConstant> canonical) {
        // narrowing T also narrows U when U is declared as "U extends T"
        GenericTypeResolver resolver = GenericTypeResolver.
                chain(canonical::get, createFormalTypeResolver(formalType));

        boolean isChanged;
        do {
            isChanged = false;
            for (FormalConstant formal : canonical.keySet()) {
                TypeConstant previous = canonical.get(formal);
                TypeConstant current  = formal.getConstraintType().resolveGenerics(pool, resolver);
                TypeConstant narrowed = previous.combine(pool, current);

                if (!narrowed.equals(previous)) {
                    canonical.put(formal, narrowed);
                    isChanged = true;
                }
            }
        } while (isChanged);
    }

    /**
     * Strip the type's own parameters while preserving its modifiers. For a dependent type,
     * canonicalize its enclosing type.
     *
     * <p>For example, {@code Holder<String>.Child<String>} becomes {@code Holder<Object>.Child}.
     */
    private TypeConstant stripParameters(TypeConstant type) {
        if (type instanceof ParameterizedTypeConstant) {
            type = type.getUnderlyingType();
        }
        if (type instanceof AbstractDependantTypeConstant) {
            return type.getCanonicalType();
        }
        return type.isModifyingType()
                ? type.replaceUnderlying(pool, this::stripParameters)
                : type;
    }

    /**
     * Walk composition edges, not property types or static nested classes. An "into" clause is
     * a requirement on the target, not another incorporated implementation.
     *
     * <p>Actual arguments are shared throughout the walk and are used to test conditions.
     * Candidates carry the current branch's constraints. Formal types let the traversal trace
     * those constraints back to the original class even when a contribution renames or
     * rearranges its parameters.
     *
     * @param type        the type whose composition to examine
     * @param canonicals  the current constraints on the root class's formal parameters
     * @param candidates  the origin and current constraint of each open formal on this branch
     * @param visits      the visits recorded so far, keyed by both type and candidates; different
     *                    constraints can make different mixins applicable to the same type
     *
     * @return true iff the traversal encountered a conditional incorporation, whether or not
     *         its condition was satisfied
     */
    private boolean collect(TypeConstant type,
                            Map<FormalConstant, TypeConstant> canonicals,
                            Map<FormalConstant, Candidate>    candidates,
                            Set<Visit>                        visits) {
        if (!visits.add(new Visit(type, candidates))) {
            return false;
        }

        // don't short-circuit; every branch can contribute constraints
        if (type instanceof AnnotatedTypeConstant annotated) {
            return collect(annotated.getAnnotationType(), canonicals, candidates, visits)
                 | collect(annotated.getUnderlyingType(), canonicals, candidates, visits);
        }
        if (type.isModifyingType() && !(type instanceof ParameterizedTypeConstant)) {
            return collect(type.getUnderlyingType(), canonicals, candidates, visits);
        }

        if (!type.isSingleUnderlyingClass(true)) {
            return false;
        }

        ClassStructure      clz           = type.getSingleUnderlyingClass(true).getClassStructure();
        GenericTypeResolver resolver      = createFormalTypeResolver(type);
        boolean             isConditional = false;
        for (Contribution contrib : clz.getContributionsAsList()) {
            switch (contrib.getComposition()) {
            case Annotation:
                if (!clz.isIntoClassAnnotation(contrib.getTypeConstant())) {
                    TypeConstant annotation = pool.ensureAnnotatedTypeConstant(
                            type, contrib.getAnnotation()).getAnnotationType();
                    isConditional |= collect(annotation, canonicals, candidates, visits);
                }
                break;

            case Incorporates:
                if (contrib.isConditional()) {
                    isConditional = true;
                    TypeConstant mixinType = contrib.getTypeConstant().normalizeParameters()
                            .resolveGenerics(pool, resolver);
                    ConditionMatch match = matchCondition(mixinType, contrib, resolver, candidates);
                    if (match != null) {
                        // canonicalization accumulates all matches; when collecting constraints,
                        // only nested contributions inherit this match's requirements
                        Map<FormalConstant, TypeConstant> branch = constraints == null
                                ? canonicals
                                : new LinkedHashMap<>(canonicals);
                        for (Requirement requirement : match.requirements()) {
                            applyConstraintAtOrigin(requirement.origin(), requirement.constraint(),
                                    branch, candidates);
                        }
                        if (constraints != null && !branch.equals(canonicals)) {
                            collectDependentConstraints(rootClz.getFormalType(), branch);

                            // collect the constraints in the root class's parameter declaration order
                            constraints.add(List.copyOf(branch.values()));
                        }
                        collect(mixinType, branch, match.narrowedCandidates(), visits);
                    }
                    break;
                }
                // fall through
            case Extends:
            case Implements:
            case Delegates:
                isConditional |= collect(contrib.resolveGenerics(pool, resolver),
                        canonicals, candidates, visits);
                break;

            default:
                break;
            }
        }

        return isConditional | collectChildren(clz, resolver, canonicals, candidates, visits);
    }

    /**
     * Visit virtual children with their own parameters left open and enclosing parameters resolved.
     */
    private boolean collectChildren(Component parent, GenericTypeResolver resolver,
                                    Map<FormalConstant, TypeConstant> canonical,
                                    Map<FormalConstant, Candidate>    candidates,
                                    Set<Visit>                        visits) {
        boolean isConditional = false;
        for (Component child : parent.children()) {
            switch (child) {
            case ClassStructure childClz when childClz.isVirtualChild():
                // keep child parameters open so their type constraints determine which
                // incorporations are possible without fixing a choice for the child
                TypeConstant formalType = childClz.getFormalType();
                TypeConstant actualType = formalType.resolveGenerics(pool, formal ->
                        formal.getParentConstant().equals(childClz.getIdentityConstant())
                                ? null
                                : resolver.resolveFormalType(formal));
                Map<FormalConstant, Candidate> childCandidates = new HashMap<>(candidates);
                int i = 0;
                for (TypeConstant constraint : childClz.getTypeParams().values()) {
                    FormalConstant formal = (FormalConstant) formalType.getParamType(i++).getDefiningConstant();
                    TypeConstant   origin = constraint.resolveGenerics(pool, resolver);
                    TypeConstant   actual = resolveActualType(origin, childCandidates);

                    childCandidates.put(formal, new Candidate(origin, actual));
                }
                isConditional |= collect(actualType, canonical, Map.copyOf(childCandidates),
                        visits);
                break;

            case PropertyStructure prop:
                isConditional |= collectChildren(prop, resolver, canonical, candidates, visits);
                break;

            default:
                break;
            }
        }
        return isConditional;
    }

    /**
     * Match the entire conjunction before returning its requirements. A child parameter
     * can satisfy a condition if its current type constraint is compatible with the required type.
     */
    private ConditionMatch matchCondition(TypeConstant typeMixin, Contribution contrib,
                                          GenericTypeResolver            resolver,
                                          Map<FormalConstant, Candidate> candidates) {
        Map<FormalConstant, Candidate> narrowed       = new HashMap<>(candidates);
        List<Requirement>              requirements   = new ArrayList<>();
        boolean                        hasConstraints = constraints != null;

        int nextParam = 0;
        for (TypeConstant mixinConstraint : contrib.getTypeParams().values()) {
            int index = nextParam++;
            if (mixinConstraint == null) {
                continue;
            }

            TypeConstant   parameter        = typeMixin.getParamType(index);
            TypeConstant   constraint       = mixinConstraint.resolveGenerics(pool, resolver);
            TypeConstant   actualConstraint = resolveActualType(constraint, narrowed);
            FormalConstant formal           = parameter.isFormalType()
                    ? (FormalConstant) parameter.getDefiningConstant()
                    : null;
            Candidate candidate = formal == null ? null : narrowed.get(formal);

            if (candidate == null) {
                TypeConstant actual = resolveActualType(parameter, narrowed);
                if (hasConstraints && parameter.containsFormalType(true)
                        ? actual.isIncompatibleCombo(actualConstraint)
                        : !actual.isA(actualConstraint)) {
                    return null;
                }
                requirements.add(new Requirement(parameter, constraint));
                continue;
            }

            TypeConstant current = candidate.constraint();
            if (current.isIncompatibleCombo(actualConstraint)) {
                return null;
            }
            if (hasConstraints || current.isA(actualConstraint)) {
                requirements.add(new Requirement(candidate.origin(), constraint));
            }
            narrowed.put(formal, new Candidate(candidate.origin(),
                    current.combine(pool, actualConstraint)));
        }
        return new ConditionMatch(Map.copyOf(narrowed), requirements);
    }

    /**
     * Resolve formals to their actual arguments or, when open, to their candidate constraints.
     */
    private TypeConstant resolveActualType(TypeConstant type,
                                           Map<FormalConstant, Candidate> candidates) {
        return type.resolveGenerics(pool,
                GenericTypeResolver.chain(rootActualTypes::get,
                formal -> {
                    Candidate candidate = candidates.get(formal);
                    return candidate == null ? null : candidate.constraint();
                })
        );
    }

    /**
     * Trace an applicable requirement through candidate origins to the original class.
     */
    private void applyConstraintAtOrigin(TypeConstant origin, TypeConstant constraint,
                                         Map<FormalConstant, TypeConstant> canonical,
                                         Map<FormalConstant, Candidate>    candidates) {
        if (origin.isFormalType()) {
            Candidate candidate = candidates.get((FormalConstant) origin.getDefiningConstant());
            if (candidate != null && !candidate.origin().equals(origin)) {
                if (constraints != null || candidate.constraint().isA(
                        resolveActualType(constraint, candidates))) {
                    applyConstraintAtOrigin(candidate.origin(), constraint, canonical, candidates);
                }
                return;
            }
        }
        applyConstraint(origin, constraint, canonical);
    }

    /**
     * Replace the type's own arguments with the declaration's formal parameters.
     */
    private TypeConstant adoptFormalParameters() {
        return stripParameters(rootType)
                .adoptParameters(pool, rootClz.getFormalType().getParamTypesArray());
    }

    /**
     * Create a resolver that matches formals to their arguments by identity in the supplied type
     * and its enclosing virtual parents.
     */
    private GenericTypeResolver createFormalTypeResolver(TypeConstant actualType) {
        Map<FormalConstant, TypeConstant> resolvedTypes = new HashMap<>();

        TypeConstant type = actualType;
        while (true) {
            resolveFormalTypes(type, resolvedTypes);
            if (!type.isVirtualChild()) {
                break;
            }
            type = type.getParentType();
        }
        return formal -> {
            TypeConstant resolved = resolvedTypes.get(formal);
            return resolved == null
                    ? actualType.resolveFormalType(formal)
                    : resolved;
        };
    }

    /**
     * Resolve the type's own formal parameters in declaration order.
     */
    private static void resolveFormalTypes(TypeConstant type,
                                           Map<FormalConstant, TypeConstant> resolvedTypes) {
        TypeConstant formalType = type.getSingleUnderlyingClass(true).getFormalType();
        int          ix         = 0;
        for (TypeConstant parameter : formalType.getParamTypes()) {
            FormalConstant formal = (FormalConstant) parameter.getDefiningConstant();
            resolvedTypes.put(formal, type.isTuple()
                    ? type.resolveFormalType(formal)
                    : type.getParamType(ix));
            ++ix;
        }
    }

    /**
     * Narrow the constraints on this class's formals, descending into matching type arguments.
     * Comparing formal identities avoids capturing a child's parameter with the same name.
     */
    private void applyConstraint(TypeConstant type, TypeConstant constraint,
                                 Map<FormalConstant, TypeConstant> canonical) {
        if (type.isFormalType()) {
            FormalConstant formal   = (FormalConstant) type.getDefiningConstant();
            TypeConstant   previous = canonical.get(formal);
            if (previous != null) {
                canonical.put(formal, previous.combine(pool, constraint));
            }
        } else if (type.isParamsSpecified() && type.isSingleUnderlyingClass(true)) {
            ClassStructure structure = type.getSingleUnderlyingClass(true).getClassStructure();
            int ix = 0;
            for (StringConstant name : structure.getTypeParams().keySet()) {
                TypeConstant paramType = constraint.resolveGenericType(name.getValue());
                if (paramType != null) {
                    applyConstraint(type.getParamType(ix), paramType, canonical);
                }
                ++ix;
            }
        }
    }

    private final ConstantPool   pool;
    private final TypeConstant   rootType;
    private final ClassStructure rootClz;

    /**
     * The root class's formals mapped to their actual type arguments; empty when the root's
     * formals are left open by {@link #collectConstraints()}.
     */
    private final Map<FormalConstant, TypeConstant> rootActualTypes = new HashMap<>();

    /**
     * The root class's formals mapped to their current constraints. Each starts with its declared
     * constraint and may be narrowed by applicable conditional incorporations.
     */
    private final Map<FormalConstant, TypeConstant> constraintTypes = new LinkedHashMap<>();

    /**
     * The constraints collected by {@link #collectConstraints()}, or {@code null} during
     * {@link #canonicalize()}. Each list represents one conditional incorporation, including
     * its enclosing conditions, in the root class's parameter declaration order.
     */
    private Set<List<TypeConstant>> constraints;

    private record Candidate(TypeConstant origin, TypeConstant constraint) {}
    private record ConditionMatch(Map<FormalConstant, Candidate> narrowedCandidates,
                                  List<Requirement> requirements) {}
    private record Requirement(TypeConstant origin, TypeConstant constraint) {}
    private record Visit(TypeConstant type, Map<FormalConstant, Candidate> candidates) {}
}
