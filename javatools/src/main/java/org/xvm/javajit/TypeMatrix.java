package org.xvm.javajit;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.CastTypeConstant;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.UnassignedTypeConstant;

/**
 * The matrix that can answer type questions for a given register at a given op address.
 */
public class TypeMatrix {

    public TypeMatrix(BuildContext bctx) {
        MethodStructure method = bctx.methodStruct;

        this.bctx  = bctx;
        this.views = new OpView[method.hasCode() ? method.getOps().length : 0];
    }

    private final BuildContext bctx;
    private final OpView[]     views;

    /**
     * The local constant ids for generic properties tracked by this matrix.
     */
    private final Map<PropertyConstant, Integer> generics = new HashMap<>();

    public record OpView(Map<Integer, TypeConstant> types, boolean isImmutable) {
        /**
         * @return a mutable copy of this view
         */
        public OpView copy() {
            return new OpView(new HashMap<>(types), false);
        }

        /**
         * @return an immutable copy of this view
         */
        public OpView freeze() {
            return isImmutable ? this : new OpView(types, true);
        }
    }

    // ----- collection phase ----------------------------------------------------------------------

    /**
     * Propagate all register types from current op to the next op.
     *
     * @return the set of registers that have widened their types
     */
    public Set<Integer> follow(int currAddr) {
        return follow(currAddr, currAddr + 1, -1);
    }

    /**
     * Propagate all register types from current op to the destination op.
     *
     * @param exceptId  if not {@code -1}, indicates the register or generic property id **not** to
     *                  propagate
     *
     * @return the set of registers that have widened their types
     */
    public Set<Integer> follow(int currAddr, int nextAddr, int exceptId) {
        return follow(views[currAddr], nextAddr, exceptId);
    }

    /**
     * Propagate all register types from the specified view to another op.
     *
     * @param exceptId  if not {@code -1}, indicates the register or generic property id **not** to
     *                  propagate
     *
     * @return the set of registers that have widened their types
     */
    private Set<Integer> follow(OpView currView, int nextAddr, int exceptId) {
        Set<Integer> changeSet = Collections.emptySet();

        if (nextAddr >= views.length) {
            return changeSet;
        }

        OpView nextView = views[nextAddr];

        if (currView != null) {
            if (nextView == null) {
                if (exceptId >= 0 && currView.types.containsKey(exceptId)) {
                    nextView = views[nextAddr] = currView.copy();
                    nextView.types.remove(exceptId);
                } else {
                    views[nextAddr] = currView.freeze();
                }
            } else {
                // merge the views
                changeSet = mergeTypes(currView, nextAddr, exceptId);
            }
        }
        return changeSet;
    }

    /**
     * Declare a register of the specified type and propagate all types to the next op.
     * A {@code currAddr} of {@code -1} declares the type at method entry.
     */
    public void declare(int currAddr, int regId, TypeConstant type) {
        assert type != null;

        if (currAddr == -1) {
            ensureMutableView(0).types.put(regId, type);
        } else if (views[currAddr + 1] == null) {
            follow(currAddr, currAddr + 1, regId);
            ensureMutableView(currAddr + 1).types.put(regId, type);
        } else {
            // a jump can bypass an initialized declaration and meet its fall-through path
            OpView outgoingView = views[currAddr].copy();
            outgoingView.types.put(regId, type);
            follow(outgoingView, currAddr + 1, -1);
        }

        if (regId >= 0) {
            bctx.scope.declareRegister(regId);
        }
    }

    /**
     * Declare a register with an initializer and propagate all types to the next op.
     * Narrow the register to the initializer's type when possible, retaining the declared type
     * for later assignments.
     */
    public void declare(int currAddr, int regId, TypeConstant type, int valueId) {
        // for "Type t = String", the initializer constant is Type<String>; calling
        // getArgumentType() would yield Type<Type<String>>
        TypeConstant valueType = valueId <= Op.CONSTANT_OFFSET &&
                        bctx.getConstant(valueId) instanceof TypeConstant valType
                ? valType
                : bctx.getArgumentType(valueId);

        declare(currAddr, regId, valueType.isA(type)
                ? computeAssignmentType(type, valueType)
                : type);
    }

    /**
     * Declare a generic property at method entry, using its resolved constraint as the initial
     * type for narrowing.
     */
    public void declareGenericProperty(int propertyId, PropertyConstant property) {
        assert property.isFormalType();

        generics.put(property, propertyId);
        declare(-1, propertyId, property.getConstraintType().resolveConstraints());
    }

    /**
     * Propagate all types from current op to the next op and assign the specified register's type.
     */
    public void assign(int currAddr, int regId, TypeConstant type) {
        assign(currAddr, currAddr + 1, regId, type);
    }

    /**
     * Propagate all types from current op to the destination op and assign the specified register's
     * type.
     */
    public void assign(int currAddr, int nextAddr, int regId, TypeConstant type) {
        assert currAddr >= 0 && type != null;

        if (bctx.isProperty(regId) && !bctx.isGenericProperty(regId)) {
            // some ops can store their result directly into a property; its declared type must not
            // participate in register type flow
            follow(currAddr, nextAddr, -1);
            return;
        }

        OpView       currView     = views[currAddr];
        OpView       incomingView = views[nextAddr];
        TypeConstant currType     = unwrap(currView.types.get(regId));
        TypeConstant incomingType = incomingView == null
                ? null
                : incomingView.types.get(regId);

        // the assigned register replaces its previous value on this path; all other registers flow
        // through unchanged
        follow(currView, nextAddr, regId);

        if (currType == null) {
            if (regId >= 0) {
                bctx.scope.declareRegister(regId);
            }
        }
        type = computeAssignmentType(currType, type);

        OpView nextView = ensureMutableView(nextAddr);
        if (incomingType == null) {
            // another incoming path may bypass even the register's declaration
            nextView.types.put(regId, incomingView == null
                    ? type
                    : new UnassignedTypeConstant(type));
        } else {
            boolean unassigned = incomingType instanceof UnassignedTypeConstant;
            if (unassigned) {
                bctx.registerConditionalAssignment(regId);
                incomingType = unwrap(incomingType);
            }
            mergeType(nextView.types, regId, type, incomingType);
            if (unassigned) {
                nextView.types.compute(regId, (_, merged) -> new UnassignedTypeConstant(unwrap(merged)));
            }
        }
    }

    /**
     * Propagate all register types from the current op to the next op and atomically assign the
     * specified register types.
     */
    public void assignAll(int currAddr, int[] regIds, TypeConstant[] types) {
        assert currAddr >= 0 && regIds.length == types.length;

        // TODO: avoid copying the entire view by allowing follow() to exclude all assigned registers
        OpView currView     = views[currAddr];
        OpView outgoingView = currView.copy();
        for (int i = 0, c = regIds.length; i < c; i++) {
            int regId = regIds[i];
            if (regId == Op.A_IGNORE || regId == Op.A_IGNORE_ASYNC || bctx.isProperty(regId)) {
                // no impact on the register type flow
                continue;
            }

            TypeConstant currType = unwrap(currView.types.get(regId));
            if (currType == null) {
                bctx.scope.declareRegister(regId);
            }
            outgoingView.types.put(regId, computeAssignmentType(currType, types[i]));
        }
        follow(outgoingView, currAddr + 1, -1);
    }

    /**
     * Remove all the type information for registers at the current address that are higher that
     * the specified register id.
     */
    public void removeRegisters(int currAddr, int topRegId) {
        if (currAddr < views.length && views[currAddr] != null) {
            ensureMutableView(currAddr).types.entrySet().
                removeIf(entry -> entry.getKey() >= topRegId);
        }
    }

    /**
     * Remove type information at the jump destination for registers that belong to scopes
     * implicitly exited by the jump.
     *
     * @param jumpAddr  the jump destination
     * @param cExits    the number of scopes exited by the jump
     */
    public void cleanupJump(int jumpAddr, int cExits) {
        if (cExits > 0 && isReached(jumpAddr)) {
            Scope scope = bctx.scope;
            while (cExits-- > 0) {
                scope = scope.parent;
                assert scope != null;
            }
            removeRegisters(jumpAddr, scope.topReg);
        }
    }

    // ----- collection phase helpers --------------------------------------------------------------

    /**
     * @return true iff there is an OpView for the specified address
     */
    public boolean isReached(int addr) {
        return views[addr] != null;
    }

    /**
     * Ensure a mutable view at the specified address.
     */
    protected OpView ensureMutableView(int addr) {
        OpView view = views[addr];
        return view == null
            ? views[addr] = new OpView(new HashMap<>(), false)
            : view.isImmutable
                ? views[addr] = view.copy()
                : view;
    }

    /**
     * Compute the type of a register after assigning a value of the specified type.
     *
     * This is not a symmetric control-flow merge; it preserves the register's original base type
     * while recording the narrower assigned type. For example, assigning {@code Derived} to
     * {@code Base} produces {@code Cast(Base, Derived)}, while merging those path types produces
     * {@code Base}.
     */
    private TypeConstant computeAssignmentType(TypeConstant currType, TypeConstant assignType) {
        if (currType == null || assignType.equals(currType)) {
            return assignType;
        }

        if (currType instanceof CastTypeConstant inferredType) {
            currType = inferredType.getBaseType();
        }

        if (assignType.equals(currType)) {
            return assignType;
        }

        // use CastTypeConstant to remember the original type;
        if (assignType instanceof CastTypeConstant inferredType) {
            TypeConstant baseType = inferredType.getBaseType();
            if (baseType.equals(currType)) {
                return assignType;
            }
            assignType = inferredType.getUnderlyingType2();
        }
        return new CastTypeConstant(bctx.pool(), currType, assignType);
    }

    /**
     * Merge the `currView` into the view corresponding to the `nextAddr` with an exception to
     * the specified register.
     *
     * @return the set of registers that have widened their types
     */
    protected Set<Integer> mergeTypes(OpView currView, int nextAddr, int exceptId) {
        OpView nextView = views[nextAddr];
        assert nextView != null;

        Set<Integer> changeSet = Collections.emptySet();
        for (var entry : currView.types.entrySet()) {
            Integer regId = entry.getKey();
            if (regId == -1 || regId == exceptId) {
                continue;
            }

            // an UnassignedTypeConstant (UTC) preserves a possibly unassigned incoming path:
            // 1) UTC(A) + null   -> UTC(A)
            // 2) A      + null   -> UTC(A); even the declaration may have been skipped
            // 3) UTC(A) + UTC(B) -> UTC(merge(A, B))
            // 4) UTC(A) + B      -> UTC(merge(A, B)) and register the conditional assignment
            // 5) A      + UTC(B) -> UTC(merge(A, B)) and register the conditional assignment
            // 6) A      + B      -> merge(A, B)
            TypeConstant currType        = entry.getValue();
            TypeConstant nextType        = nextView.types.get(regId);
            boolean      currUnassigned  = currType instanceof UnassignedTypeConstant;
            boolean      nextUnassigned  = nextType == null ||
                                           nextType instanceof UnassignedTypeConstant;
            boolean      mergeUnassigned = currUnassigned || nextUnassigned;
            if (currUnassigned == nextUnassigned) {
                if (currType.equals(nextType)) {
                    continue;
                }
            } else if (nextType != null) {
                // rules 4 and 5: only one incoming path is assigned
                bctx.registerConditionalAssignment(regId);
            }

            currType = unwrap(currType);
            nextType = unwrap(nextType);

            if (nextView.isImmutable) {
                views[nextAddr] = nextView = nextView.copy();
            }

            if (mergeType(nextView.types, regId, currType, nextType)) {
                if (changeSet.isEmpty()) {
                    changeSet = new HashSet<>();
                }
                changeSet.add(regId);
            }

            if (mergeUnassigned) {
                // rules 1-5: preserve the possibly unassigned path
                nextView.types.compute(regId, (_, type) -> new UnassignedTypeConstant(unwrap(type)));
            }
        }

        // rule 2 with the views reversed: if currView is missing entries present in nextView,
        // mark those registers as potentially unassigned
        for (var entry : nextView.types.entrySet()) {
            int          regId    = entry.getKey();
            TypeConstant nextType = entry.getValue();
            if (regId >= 0 && regId != exceptId && !currView.types.containsKey(regId) &&
                    !(nextType instanceof UnassignedTypeConstant)) {
                if (nextView.isImmutable) {
                    views[nextAddr] = nextView = nextView.copy();
                }
                nextView.types.replace(regId, new UnassignedTypeConstant(nextType));
            }
        }
        return changeSet;
    }

    /**
     * Merge the `currType` with the `mergeType` in the `types` map.
     *
     * @return true iff the register type has been widened
     */
    private boolean mergeType(Map<Integer, TypeConstant> types, Integer regId,
                              TypeConstant currType, TypeConstant mergeType) {
        if (mergeType == null) {
            types.put(regId, currType);
            return true;
        } else if (!mergeType.equals(currType)) {
            if (currType.isA(mergeType)) {
                return false;
            } else if (mergeType.isA(currType)) {
                types.put(regId, currType);
            } else {
                TypeConstant baseType = null;
                if (currType instanceof CastTypeConstant inferredType) {
                    baseType = inferredType.getBaseType();
                    currType = inferredType.getUnderlyingType2();
                    assert mergeType.isA(baseType);
                }

                if (mergeType instanceof CastTypeConstant inferredType) {
                    baseType  = inferredType.getBaseType();
                    mergeType = inferredType.getUnderlyingType2();
                }

                ConstantPool pool      = bctx.pool();
                TypeConstant unionType = currType.union(pool, mergeType);
                types.put(regId, baseType == null // this usually means an "out-of-scope" var
                              || baseType.isEquivalent(unionType)
                    ? unionType
                    : new CastTypeConstant(pool, baseType, unionType));
            }
            return true;
        }
        return false;
    }

    /**
     * Remove the synthetic unassigned marker from the specified type.
     */
    private static TypeConstant unwrap(TypeConstant type) {
        return type instanceof UnassignedTypeConstant unassigned
                ? unassigned.getUnderlyingType()
                : type;
    }

    // ----- retrieval phase -----------------------------------------------------------------------

    /**
     * @return true iff the incoming register type is unknown or marked as "unassigned", in which
     *         case code generation may need to supply a default value to satisfy the verifier
     */
    public boolean needsInitialization(int regId, int addr) {
        OpView       view = views[addr];
        TypeConstant type = view == null ? null : view.types.get(regId);
        return type == null || type instanceof UnassignedTypeConstant;
    }

    /**
     * A specialization may have replaced the property's formal type with its constraint.
     */
    public TypeConstant augmentPropertyType(PropertyConstant property, TypeConstant type, int addr) {
        TypeConstant declared = property.getType();
        if (declared.isFormalType() && declared.getDefiningConstant() instanceof PropertyConstant formal) {
            Integer id = generics.get(formal);
            if (id != null && getType(id, addr) instanceof CastTypeConstant cast) {
                return cast.getUnderlyingType2();
            }
        }
        return augmentPropertyType(type, addr);
    }

    /**
     * Augment a property type with any generic type narrowing known at the specified address.
     */
    public TypeConstant augmentPropertyType(TypeConstant type, int addr) {
        return type.containsFormalType(true)
                ? type.resolveGenerics(bctx.pool(),
                    formal -> formal instanceof PropertyConstant prop
                        ? getGenericType(prop, addr)
                        : null)
                : type;
    }

    /**
     * Resolve a generic type from the narrowing information at the specified address.
     */
    private TypeConstant getGenericType(PropertyConstant formal, int addr) {
        Integer propId = generics.get(formal);
        if (propId == null) {
            return null;
        }

        OpView       view = views[addr];
        TypeConstant type = view == null ? null : unwrap(view.types.get(propId));

        // preserve the formal type unless it has been narrowed
        return type instanceof CastTypeConstant castType
                ? castType.getUnderlyingType2()
                : null;
    }

    /**
     * @return the type for the specified register or generic property at the specified address
     */
    public TypeConstant getType(int regId, int addr) {
        OpView view = views[addr];
        return view == null ? null : unwrap(view.types.get(regId));
    }
}
