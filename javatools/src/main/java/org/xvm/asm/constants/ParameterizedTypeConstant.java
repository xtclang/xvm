package org.xvm.asm.constants;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import java.util.concurrent.locks.StampedLock;

import java.util.function.Consumer;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ComponentResolver.ResolutionResult;
import org.xvm.asm.ComponentResolver.ResolutionCollector;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.GenericTypeResolver;
import org.xvm.asm.Register;

import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.TypeSystem;

import org.xvm.util.Hash;
import org.xvm.util.Severity;

import static org.xvm.asm.ErrorListener.Silence.PROBE;
import static org.xvm.asm.ErrorListener.silent;

import static org.xvm.util.Handy.cow;
import static org.xvm.util.Handy.readIndex;
import static org.xvm.util.Handy.readMagnitude;
import static org.xvm.util.Handy.writeMagnitude;
import static org.xvm.util.Handy.writePackedLong;

/**
 * A TypeConstant that represents a parameterized type.
 */
public class ParameterizedTypeConstant
        extends TypeConstant {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a constant whose value is a type-parameterized type.
     *
     * @param pool             the ConstantPool that will contain this Constant
     * @param constType        a TypeConstant representing the parameterized type
     * @param constTypeParams  a number of TypeConstants representing the type parameters
     */
    public ParameterizedTypeConstant(ConstantPool pool, TypeConstant constType,
                                     TypeConstant... constTypeParams) {
        super(pool);

        if (constType == null) {
            throw new IllegalArgumentException("type required");
        }
        if (constType.isParamsSpecified()) {
            throw new IllegalArgumentException("type is already parameterized");
        }

        switch (constType.getFormat()) {
        case TerminalType:
        case VirtualChildType:
        case InnerChildType:
        case AnonymousClassType:
        case UnresolvedType:
            break;

        default:
            throw new IllegalArgumentException("Invalid format: " + constType);
        }

        if (constTypeParams == null) {
            throw new IllegalArgumentException("must have parameters");
        }

        m_constType   = constType;
        m_atypeParams = constTypeParams;
    }

    /**
     * Constructor used for deserialization.
     *
     * @param pool    the ConstantPool that will contain this Constant
     * @param format  the format of the Constant in the stream
     * @param in      the DataInput stream to read the Constant value from
     *
     * @throws IOException  if an issue occurs reading the Constant value
     */
    public ParameterizedTypeConstant(ConstantPool pool, Format format, DataInput in)
            throws IOException {
        super(pool);

        m_iType = readIndex(in);

        int cTypes = readMagnitude(in);
        if (cTypes > 0) {
            int[] aiType = new int[cTypes];
            for (int i = 0; i < cTypes; ++i) {
                aiType[i] = readIndex(in);
            }
            m_aiTypeParams = aiType;
        }
    }

    @Override
    protected void resolveConstants() {
        ConstantPool pool = getConstantPool();

        m_constType = pool.getConstant(m_iType, TypeConstant.class);

        if (m_aiTypeParams == null) {
            m_atypeParams = ConstantPool.NO_TYPES;
        } else {
            int            cParams     = m_aiTypeParams.length;
            TypeConstant[] atypeParams = new TypeConstant[cParams];
            for (int i = 0; i < cParams; ++i) {
                atypeParams[i] = pool.getConstant(m_aiTypeParams[i], TypeConstant.class);
            }
            m_atypeParams  = atypeParams;
            m_aiTypeParams = null;
        }
    }

    // ----- TypeConstant methods ------------------------------------------------------------------

    @Override
    public boolean isModifyingType() {
        return true;
    }

    @Override
    public TypeConstant getUnderlyingType() {
        return m_constType;
    }

    @Override
    public boolean isShared(ConstantPool poolOther) {
        if (!super.isShared(poolOther)) {
            return false;
        }

        for (TypeConstant typeParam : m_atypeParams) {
            if (!typeParam.isShared(poolOther)) {
                return false;
            }
        }

        return true;
    }

    @Override
    public boolean isParamsSpecified() {
        return true;
    }

    @Override
    public List<TypeConstant> getParamTypes() {
        return m_atypeParams.length == 0
                ? Collections.emptyList()
                : Arrays.asList(m_atypeParams);
    }

    @Override
    public TypeConstant[] getParamTypesArray() {
        return m_atypeParams;
    }

    @Override
    public int getTypeDepth() {
        int nDepth = 1;
        for (TypeConstant typeParam : m_atypeParams) {
            nDepth = Math.max(nDepth, typeParam.getTypeDepth() + 1);
        }
        return nDepth;
    }

    @Override
    protected TypeConstant getGenericParamType(String sName, List<TypeConstant> listParams) {
        assert listParams.isEmpty();
        return super.getGenericParamType(sName, getParamTypes());
    }

    @Override
    public boolean isCanonicalType() {
        return TypeCanonicalizer.isCanonical(this);
    }

    @Override
    public TypeConstant getCanonicalType() {
        return new TypeCanonicalizer(this).canonicalize(this);
    }

    @Override
    public TypeConstant resolveFormalType(FormalConstant constFormal) {
        switch (constFormal.getFormat()) {
        case Property:
            return resolveGenericType(constFormal.getName());

        case FormalTypeChild: {
            FormalTypeChildConstant constChild  = (FormalTypeChildConstant) constFormal;
            FormalConstant          constParent = constChild.getParentConstant();
            TypeConstant            typeParent  = resolveFormalType(constParent);
            if (typeParent != null) {
                // this could be either resolution of the generic type's constraint (e.g.
                // Serializable.Key in MapMapping.x) or Type's generic type (e.g. Key.DataType in
                // the same class)
                String       sName        = constChild.getName();
                TypeConstant typeResolved = typeParent.resolveGenericType(sName);
                return typeResolved == null && !typeParent.isFormalType()
                        ? typeParent.getType().resolveGenericType(sName)
                        : typeResolved;
            }
            break;
        }

        case TypeParameter: {
            TypeParameterConstant constParam = (TypeParameterConstant) constFormal;
            MethodConstant        idMethod   = constParam.getMethod();
            if (idMethod.isLambda()) {
                // lambdas capture generic types as formal type parameters of the same name
                return resolveGenericType(constParam.getName());
            }
            break;
        }
        }
        return null;
    }

    @Override
    public boolean isExplicitClassIdentity(boolean fAllowParams) {
        return fAllowParams && getUnderlyingType().isExplicitClassIdentity(false);
    }

    @Override
    public boolean containsAutoNarrowing(boolean fAllowVirtChild) {
        if (m_constType.containsAutoNarrowing(fAllowVirtChild)) {
            return true;
        }

        for (TypeConstant typeParam : m_atypeParams) {
            if (typeParam.containsAutoNarrowing(fAllowVirtChild)) {
                return true;
            }
        }

        return false;
    }

    @Override
    public TypeConstant getExplicitClassInto(boolean fResolve) {
        TypeConstant constResolved = m_constType.getExplicitClassInto();

        return fResolve
                ? constResolved.resolveGenerics(getConstantPool(), this)
                : constResolved;
    }

    @Override
    public TypeConstant resolveTypedefs() {
        TypeConstant constOriginal = m_constType;
        TypeConstant constResolved = constOriginal.resolveTypedefs();

        if (constResolved.isParamsSpecified()) {
            // TODO: soft assert; needs to be removed
            System.err.println("Unexpected type parameters for " + constOriginal.getValueString());
            return constResolved;
        }

        TypeConstant[] aconstOriginal = m_atypeParams;
        TypeConstant[] aconstResolved = aconstOriginal;
        for (int i = 0, c = aconstOriginal.length; i < c; ++i) {
            aconstResolved = cow(aconstOriginal, aconstResolved, i,
                    aconstOriginal[i].resolveTypedefs());
        }
        return constResolved == constOriginal && aconstResolved == aconstOriginal
                ? this
                : getConstantPool().ensureParameterizedTypeConstant(constResolved, aconstResolved);
    }

    @Override
    public TypeConstant resolveGenerics(ConstantPool pool, GenericTypeResolver resolver) {
        // don't cache results for non-constant (e.g. Frame) or "foreign type" resolvers
        boolean fCache;
        if (resolver instanceof TypeConstant typeResolver && pool == this.getConstantPool() &&
                pool == typeResolver.getConstantPool()) {
            fCache       = true;
            typeResolver = typeResolver.removeAccess();
            long stamp   = m_lockPrev.tryOptimisticRead();
            if (stamp != 0) {
                TypeConstant typeResolvedPrev = m_typeResolvedPrev;
                if (typeResolver.equals(m_typeResolverPrev) && m_lockPrev.validate(stamp)) {
                    return typeResolvedPrev;
                }
            }
        } else {
            fCache = false;
        }

        TypeConstant constOriginal = m_constType;
        TypeConstant constResolved = constOriginal.resolveGenerics(pool, resolver);

        assert !constResolved.isParamsSpecified();

        TypeConstant[] aconstOriginal = m_atypeParams;
        TypeConstant[] aconstResolved = aconstOriginal;
        for (int i = 0, c = aconstOriginal.length; i < c; ++i) {
            TypeConstant constParamOriginal = aconstOriginal[i];
            TypeConstant constParamResolved = constParamOriginal.resolveGenerics(pool, resolver);
            if (constParamOriginal != constParamResolved) {
                if (constOriginal.isTuple() && constParamOriginal.isFormalTypeSequence()) {
                    // "ElementTypes" -> Tuple<T1, T2, T3>
                    assert c == 1 && constParamResolved.isTuple();
                    aconstResolved = constParamResolved.getParamTypesArray();
                } else {
                    aconstResolved = cow(aconstOriginal, aconstResolved, i, constParamResolved);
                }
            }
        }

        TypeConstant typeResolved = constResolved == constOriginal && aconstResolved == aconstOriginal
                ? this
                : pool.ensureParameterizedTypeConstant(constResolved, aconstResolved);

        if (fCache) {
            long stamp = m_lockPrev.tryWriteLock();
            if (stamp != 0) {
                m_typeResolvedPrev = typeResolved;
                m_typeResolverPrev = (TypeConstant) resolver;
                m_lockPrev.unlockWrite(stamp);
            }
        }
        return typeResolved;
    }

    @Override
    public TypeConstant resolveConstraints(boolean fPendingOnly) {
        TypeConstant constOriginal = m_constType;
        TypeConstant constResolved = constOriginal.resolveConstraints(fPendingOnly);

        assert !constResolved.isParamsSpecified();

        TypeConstant[] aconstOriginal = m_atypeParams;
        TypeConstant[] aconstResolved = aconstOriginal;
        for (int i = 0, c = aconstOriginal.length; i < c; ++i) {
            aconstResolved = cow(aconstOriginal, aconstResolved, i,
                    aconstOriginal[i].resolveConstraints(fPendingOnly));
        }

        return constResolved == constOriginal && aconstResolved == aconstOriginal
                ? this
                : getConstantPool().ensureParameterizedTypeConstant(constResolved, aconstResolved);
    }

    @Override
    public TypeConstant resolveDynamicConstraints(Register register) {
        TypeConstant constUnderlying = m_constType;

        assert !constUnderlying.isDynamicType();

        TypeConstant[] aconstOriginal = m_atypeParams;
        TypeConstant[] aconstResolved = aconstOriginal;
        for (int i = 0, c = aconstOriginal.length; i < c; ++i) {
            aconstResolved = cow(aconstOriginal, aconstResolved, i,
                    aconstOriginal[i].resolveDynamicConstraints(register));
        }

        return aconstResolved == aconstOriginal
                ? this
                : getConstantPool().ensureParameterizedTypeConstant(constUnderlying, aconstResolved);
    }

    @Override
    public boolean containsFormalType(boolean fAllowParams) {
        if (fAllowParams) {
            for (TypeConstant typeParam : m_atypeParams) {
                if (typeParam.containsFormalType(true)) {
                    return true;
                }
            }
        }

        return false;
    }

    @Override
    public void collectFormalTypes(boolean fAllowParams, Set<TypeConstant> setFormal) {
        if (fAllowParams) {
            for (TypeConstant typeParam : m_atypeParams) {
                typeParam.collectFormalTypes(fAllowParams, setFormal);
            }
        }
    }

    @Override
    public boolean containsDynamicType(Register register) {
        for (TypeConstant typeParam : m_atypeParams) {
            if (typeParam.containsDynamicType(register)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean containsGenericType(boolean fAllowParams) {
        if (fAllowParams) {
            for (TypeConstant typeParam : m_atypeParams) {
                if (typeParam.containsGenericType(fAllowParams)) {
                    return true;
                }
            }
        }

        return false;
    }

    @Override
    public boolean containsTypeParameter(boolean fAllowParams) {
        if (fAllowParams) {
            for (TypeConstant typeParam : m_atypeParams) {
                if (typeParam.containsTypeParameter(true)) {
                    return true;
                }
            }
        }

        return false;
    }

    @Override
    public boolean containsRecursiveType() {
        for (TypeConstant type : m_atypeParams) {
            if (type.containsRecursiveType()) {
                return true;
            }
        }

        return false;
    }

    @Override
    public TypeConstant adoptParameters(ConstantPool pool, TypeConstant[] atypeParams) {
        if (atypeParams == null) {
            atypeParams = m_atypeParams;
        } else {
            // make sure we don't adopt wider types over current narrower ones
            for (int i = 0, c = Math.min(atypeParams.length, m_atypeParams.length); i < c; i++) {
                TypeConstant typeAdopt = atypeParams[i];
                TypeConstant typeCurr  = m_atypeParams[i];
                if (!typeAdopt.isA(typeCurr) && !typeCurr.isFormalType()) {
                    // unfortunately, there is no way to merge the adoptees and current types
                    // in a predictable manner; need to discard the entire batch in favor of the
                    // current types
                    // TODO: soft assert; needs to be removed
                    System.err.println("Un-adoptable type parameter " + typeAdopt + " for " + this);
                    atypeParams = m_atypeParams;
                    break;
                }
            }
        }
        return m_constType.adoptParameters(pool, atypeParams);
    }

    @Override
    public TypeConstant[] collectGenericParameters() {
        // already parameterized type is not formalizable
        return null;
    }

    @Override
    public TypeConstant resolveAutoNarrowing(ConstantPool pool, boolean fRetainParams,
                                             TypeConstant typeTarget, IdentityConstant idCtx) {
        // there are a number of scenarios to consider here;
        // let's assume there a class C<T>, which has a number of auto-narrowing methods:
        //  1) C f1(); // same as C<T> f1();
        //  2) immutable C f2();
        //  3) C<X> f3();
        //  4) A<C> f4();
        //  5) A<C<X>> f4();
        // and this type represents the return type of that method.
        //
        // Let's say that there is a class D<U> that extends (or mixes into) C<U>;
        // then we are expecting the following results:
        //
        //  scenario/this  | target | result
        // --------------------------------------------------------------
        //     1a) C       |   D    |   D
        //     2a) imm C   |   D    |   imm D
        //     3a) C<X>    |   D    |   D<Y> where Y is resolved against C<X>
        //     4a) A<C>    |   D    |   A<D>
        //     5a) A<C<X>> |   D    |   A<D<Y>> where Y is resolved against C<X>
        //                 |        |
        //     1b) C       |   D<Z> |   D<Z>
        //     2b) imm C   |   D<Z> |   imm D<Z>
        //     3b) C<X>    |   D<Z> |   D<Y> where Y is resolved against C<Z>
        //     4b) A<C>    |   D<Z> |   A<D<Z>>
        //     5b) A<C<X>> |   D<Z> |   A<D<Y>> where Y is resolved against C<Z>
        //
        // Scenarios 1 and 2 are dealt by the TerminalTypeConstant and ImmutableTypeConstant,
        // so here we only need to deal with 3, 4 and 5

        TypeConstant constOriginal = m_constType;
        TypeConstant constResolved = constOriginal.
                                        resolveAutoNarrowing(pool, fRetainParams, typeTarget, idCtx);

        if (fRetainParams) {
            if (constOriginal == constResolved) {
                return this;
            }

            if (constResolved.isParamsSpecified()) {
                // scenario 3b; see below
                return constResolved;
            }

            // scenario 3a; see below
            if (constResolved.isExplicitClassIdentity(true)) {
                IdentityConstant idClz = constResolved.getSingleUnderlyingClass(true);
                ClassStructure   clz   = idClz.getClassStructure();

                if (clz.isParameterized()) {
                    return pool.ensureParameterizedTypeConstant(constResolved, m_atypeParams);
                }
            }
            return constResolved;
        }

        if (constOriginal == constResolved) {
            // scenarios 4, 5
            TypeConstant[] aconstOriginal = m_atypeParams;
            TypeConstant[] aconstResolved = aconstOriginal;
            for (int i = 0, c = aconstOriginal.length; i < c; ++i) {
                aconstResolved = cow(aconstOriginal, aconstResolved, i,
                    aconstOriginal[i].resolveAutoNarrowing(pool, false, typeTarget, idCtx));
            }

            return aconstResolved == aconstOriginal
                    ? this
                    : pool.ensureParameterizedTypeConstant(constOriginal, aconstResolved);
        } else {
            if (constResolved.isParamsSpecified()) {
                // scenario 3b
                return constResolved;
            } else {
                // scenario 3a
                if (constResolved.isExplicitClassIdentity(true)) {
                    IdentityConstant idClz = constResolved.getSingleUnderlyingClass(true);
                    ClassStructure   clz   = idClz.getClassStructure();

                    if (clz.isParameterized()) {
                        TypeConstant[] aconstOriginal = m_atypeParams;
                        TypeConstant[] aconstResolved = aconstOriginal;
                        for (int i = 0, c = aconstOriginal.length; i < c; ++i) {
                            aconstResolved = cow(aconstOriginal, aconstResolved, i,
                                    aconstOriginal[i].resolveAutoNarrowing(pool, false, typeTarget, idCtx));
                        }
                        return pool.ensureParameterizedTypeConstant(constResolved, aconstResolved);
                    }
                    return constResolved;
                }

                // TODO: how to figure out a case of the resolved type not being congruent
                //       to the original type and not parameterizable by our parameters?
                return constResolved;
            }
        }
    }

    @Override
    public TypeConstant resolveTypeParameter(TypeConstant typeActual, FormalConstant constFormal) {
        // a class's type parameter is also found by its name, as this type's class's parameter of
        // that name; a method's type parameter only where this type refers to it: a method's
        // Element is not Array's Element in Array<Result>
        boolean fByName     = !(constFormal instanceof TypeParameterConstant);
        String  sFormalName = constFormal.getName();

        typeActual = typeActual.resolveTypedefs();

        // unroll the actual type down to the parameterized type
        Unroll:
        while (true) {
            if (!typeActual.isModifyingType()) {
                // the actual type is not parameterized, but could have a contribution that
                // resolves the specified formal type, e.g. String, which implements Iterable<Char>
                // and therefore resolves "Element" to Char
                return fByName
                        ? typeActual.resolveGenericType(sFormalName)
                        : resolveByClassParameters(typeActual, constFormal);
            }

            switch (typeActual.getFormat()) {
            case ParameterizedType:
                break Unroll;

            case AnnotatedType: {
                // try to resolve the parameter using the annotated type by itself first;
                // if that doesn't work go down to the underlying type
                TypeConstant typeAnno    = ((AnnotatedTypeConstant) typeActual).getAnnotationType();
                TypeConstant typeResolve = resolveTypeParameter(typeAnno, constFormal);
                if (typeResolve != null) {
                    return typeResolve;
                }
                // fall through
            }
            default:
                typeActual = typeActual.getUnderlyingType();
                break;
            }
        }

        ParameterizedTypeConstant that = (ParameterizedTypeConstant) typeActual;

        // the underlying terminal type for the actual type must fit this underlying type
        TypeConstant typeTermThis = this.m_constType;
        TypeConstant typeTermThat = that.m_constType;
        if (!typeTermThat.isA(typeTermThis)) {
            // the only special (but important) scenario is a resolution of Type<T> from Class<T>
            if (typeTermThis.isTypeOfType() && typeTermThat.equals(getConstantPool().typeClass())) {
                TypeConstant typeThis = this.getParamType(0); // DataType
                TypeConstant typeThat = that.getParamType(0); // PublicType

                return typeThis.resolveTypeParameter(typeThat, constFormal);
            }
            return null;
        }

        IdentityConstant idThis  = typeTermThis.getSingleUnderlyingClass(true);
        IdentityConstant idThat  = typeTermThat.getSingleUnderlyingClass(true);
        ClassStructure   clzThis = idThis.getClassStructure();
        int              iParam  = fByName ? clzThis.indexOfGenericParameter(sFormalName) : -1;

        if (iParam >= 0) {
            return idThis.equals(idThat)
                    ? typeActual.getParamType(iParam)
                    : typeActual.resolveGenericType(sFormalName);
        }

        // the name is not known by this class, or is a method's; recurse over the parameter types
        if (idThis.equals(idThat)) {
            TypeConstant[] atypeThis = this.m_atypeParams;
            TypeConstant[] atypeThat = that.m_atypeParams;

            for (int i = 0, c = Math.min(atypeThis.length, atypeThat.length); i < c; ++i) {
                TypeConstant typeResult = atypeThis[i].resolveTypeParameter(atypeThat[i], constFormal);
                if (typeResult != null) {
                    return typeResult;
                }
            }
            return null;
        }

        // the formal type parameters could have different positions
        return resolveByClassParameters(typeActual, constFormal);
    }

    /**
     * Resolve the specified formal type by this type's parameter types, each matched to the
     * actual type's type for the parameter of this type's class at that position.
     *
     * @return the resolved actual type or null if this type's parameter types don't refer to the
     *         formal type
     */
    private TypeConstant resolveByClassParameters(TypeConstant typeActual, FormalConstant constFormal) {
        ClassStructure clzThis = (ClassStructure) m_constType.getSingleUnderlyingClass(true).getComponent();
        int            iParam  = 0;
        for (StringConstant constName : clzThis.getTypeParams().keySet()) {
            // a parameter that this type leaves out refers to no formal type
            if (iParam >= m_atypeParams.length) {
                break;
            }
            TypeConstant typeThat = typeActual.resolveGenericType(constName.getValue());
            if (typeThat != null) {
                TypeConstant typeThis   = m_atypeParams[iParam];
                TypeConstant typeResult = typeThis.resolveTypeParameter(typeThat, constFormal);
                if (typeResult != null) {
                    return typeResult;
                }
            }
            iParam++;
        }
        return null;
    }

    @Override
    public TypeConstant resolvePending(ConstantPool pool, TypeConstant typeActual) {
        if (typeActual instanceof ParameterizedTypeConstant that) {
            TypeConstant constUnderlyingThis = this.m_constType;
            TypeConstant constUnderlyingThat = that.m_constType;
            if (constUnderlyingThat.isA(constUnderlyingThis)) {
                TypeConstant[] aconstThis     = this.m_atypeParams;
                TypeConstant[] aconstThat     = that.m_atypeParams;
                TypeConstant[] aconstResolved = aconstThis;

                for (int i = 0, c = Math.min(aconstThis.length, aconstThat.length); i < c; ++i) {
                    aconstResolved = cow(aconstThis, aconstResolved, i,
                            aconstThis[i].resolvePending(pool, aconstThat[i]));
                }

                return aconstResolved == aconstThis
                        ? this
                        : getConstantPool().ensureParameterizedTypeConstant(
                                constUnderlyingThis, aconstResolved);
            }
        }

        return super.resolvePending(pool, typeActual);
    }

    @Override
    protected TypeConstant cloneSingle(ConstantPool pool, TypeConstant type) {
        return pool.ensureParameterizedTypeConstant(type, m_atypeParams);
    }

    @Override
    public ResolutionResult resolveContributedName(
            String sName, Access access, MethodConstant idMethod, ResolutionCollector collector) {
        ResolutionResult result = super.resolveContributedName(sName, access, idMethod, collector);
        if (result == ResolutionResult.RESOLVED) {
            return result;
        }

        for (TypeConstant typeParam : m_atypeParams) {
            ResolutionResult resultParam = typeParam.resolveContributedName(sName, access, idMethod, collector);
            if (resultParam == ResolutionResult.RESOLVED) {
                return resultParam;
            }
        }

        return result;
    }

    @Override
    public TypeConstant widenEnumValueTypes() {
        TypeConstant[] aconstOriginal = m_atypeParams;
        TypeConstant[] aconstResolved = aconstOriginal;

        for (int i = 0, c = aconstOriginal.length; i < c; ++i) {
            aconstResolved = cow(aconstOriginal, aconstResolved, i,
                    aconstOriginal[i].widenEnumValueTypes());
        }

        return aconstResolved == aconstOriginal
                ? this
                : getConstantPool().ensureParameterizedTypeConstant(m_constType, aconstResolved);
    }

    // ----- type comparison support --------------------------------------------------------------

    @Override
    protected Set<SignatureConstant> isInterfaceAssignableFrom(TypeConstant typeRight, Access accessLeft,
                                                               List<TypeConstant> listLeft) {
        assert listLeft.isEmpty();
        return super.isInterfaceAssignableFrom(typeRight, accessLeft, getParamTypes());
    }

    @Override
    public Usage checkConsumption(String sTypeName, Access access, List<TypeConstant> listParams) {
        assert listParams.isEmpty();

        ConstantPool pool = getConstantPool();
        if (m_constType.equals(pool.typeFunction())) {
            // function is special; we can disregard the Tuple holder
            TypeConstant[] atypeParams = pool.extractFunctionParams(this);
            if (atypeParams != null) {
                for (TypeConstant typeParam : atypeParams) {
                    if (typeParam.producesFormalType(sTypeName, access)) {
                        return Usage.YES;
                    }
                }
            }

            TypeConstant[] atypeReturns = pool.extractFunctionReturns(this);
            if (atypeReturns != null) {
                for (TypeConstant typeReturn : atypeReturns) {
                    if (typeReturn.consumesFormalType(sTypeName, access)) {
                        return Usage.YES;
                    }
                }
            }
            return Usage.NO;
        }
        return super.checkConsumption(sTypeName, access, getParamTypes());
    }

    @Override
    public Usage checkProduction(String sTypeName, Access access, List<TypeConstant> listParams) {
        assert listParams.isEmpty();

        ConstantPool pool = getConstantPool();
        if (m_constType.equals(pool.typeFunction())) {
            // function is special; we can disregard the Tuple holder
            TypeConstant[] atypeParams = pool.extractFunctionParams(this);
            if (atypeParams != null) {
                for (TypeConstant typeParam : atypeParams) {
                    if (typeParam.consumesFormalType(sTypeName, access)) {
                        return Usage.YES;
                    }
                }
            }

            TypeConstant[] atypeReturns = pool.extractFunctionReturns(this);
            if (atypeReturns != null) {
                for (TypeConstant typeReturn : atypeReturns) {
                    if (typeReturn.producesFormalType(sTypeName, access)) {
                        return Usage.YES;
                    }
                }
                return Usage.NO;
            }
        }
        return super.checkProduction(sTypeName, access, getParamTypes());
    }

    @Override
    public boolean containsSubstitutableMethod(SignatureConstant signature, Access access,
                                               boolean fFunction, List<TypeConstant> listParams) {
        assert listParams.isEmpty();
        return super.containsSubstitutableMethod(signature, access, fFunction, getParamTypes());
    }

    @Override
    public boolean isNullable() {
        assert !m_constType.isNullable();
        return false;
    }

    // ----- JIT support ---------------------------------------------------------------------------

    @Override
    public ModuleConstant peekJitModuleOwner() {
        ModuleConstant owner = m_constType.peekJitModuleOwner();
        if (owner != null) {
            for (TypeConstant typeParam : m_atypeParams) {
                if (owner != typeParam.peekJitModuleOwner()) {
                    return null;
                }
            }
        }
        return owner;
    }

    @Override
    public Set<ModuleConstant> collectJitModuleOwners(Set<ModuleConstant> modules) {
        m_constType.collectJitModuleOwners(modules);
        for (TypeConstant typeParam : m_atypeParams) {
            typeParam.collectJitModuleOwners(modules);
        }
        return modules;
    }

    @Override
    protected JitInfo buildJitInfo(ModuleLoader loader) {
        TypeSystem   ts   = loader.typeSystem;
        ConstantPool pool = loader.module.getConstantPool();

        if (isTuple()) {
            // Tuple has a variable number of parameters; every specialization uses nTuple
            return new JitInfo(loader, pool.typeTuple(), false);
        }

        TypeConstant typeOrig = m_constType;
        // TODO: REMOVE - compensation for Array handling in TypeConstant#buildJitClassName
        if (typeOrig.isArray() && !getParamType(0).isJitPrimitive()) {
            return new JitInfo(loader, pool.ensureArrayType(pool.typeObject()), true);
        }

        boolean fFunction;
        if ((fFunction = typeOrig.isFunction()) || typeOrig.isMethod()) {
            // functions are special; we need to canonicalize the params and return types

            TypeConstant[] atypeParams  = pool.extractFunctionParams(this);
            TypeConstant[] atypeReturns = pool.extractFunctionReturns(this);
            boolean        fDiff        = false;

            TypeConstant[] atypeCanon = toCallableTypes(ts, atypeParams);
            if (atypeCanon != null) {
                atypeParams = atypeCanon;
                fDiff       = true;
            }
            atypeCanon = toCallableTypes(ts, atypeReturns);
            if (atypeCanon != null) {
                atypeReturns = atypeCanon;
                fDiff        = true;
            }

            TypeConstant typeJit;
            if (fFunction) {
                typeJit = fDiff ? pool.buildFunctionType(atypeParams, atypeReturns) : this;
            } else {
                // the shared Method interface accepts Object for every target
                typeJit = pool.buildMethodType(pool.typeObject(), atypeParams, atypeReturns);
            }
            return new JitInfo(loader, typeJit, false, false);
        }

        // TODO GG a formal parameterization keeps its unspecialized callable class
        ClassStructure clz     = getSingleUnderlyingClass(true).getClassStructure();
        boolean        fFormal = containsFormalType(true);

        // we need to normalize the parameters, since omitted defaults must produce the same JCC as
        // the normalized type; take for example MapCollector's declaration:
        //      MapCollector<Key, Value, Result extends Map<Key, Value>>
        // naturally JCC for MC<Int, Object> must be identical to MC<Int, Object, Map<Int, Object>>
        TypeConstant   typeL1          = getCanonicalType().normalizeParameters();
        TypeConstant[] aconstOriginal  = normalizeParameters().getParamTypesArray();
        TypeConstant[] aconstL1        = typeL1.getParamTypesArray();
        TypeConstant[] aconstCanonical = specializeParameters(pool, clz, aconstL1, aconstOriginal);

        // canonicalize the parent type even when the child's arguments are already canonical;
        // calling getJitType() on terminal type would recurse
        TypeConstant typeBase = typeOrig instanceof TerminalTypeConstant
                ? typeOrig
                : typeOrig.getJitType(ts);
        TypeConstant typeJit = aconstCanonical == aconstL1 && typeBase == typeL1.getUnderlyingType()
                ? typeL1
                : pool.ensureParameterizedTypeConstant(typeBase, aconstCanonical);

        boolean fNativeRef = isNativeRef();
        boolean fNewable   = fNativeRef ||
                     !clz.getIdentityConstant().equals(pool.clzClass())
                  && ensureTypeInfo().isNewable(false, silent(PROBE));

        // a newable type with unresolved formals can use a central call type; for example,
        // Bag<Element> calls through Bag and selects its JIC at runtime from Element
        // TODO re-evaluate the instance-child and L2 specialization checks for dynamic JICs
        // once the rest of the long-arm changes are in place
        boolean fDynamic = fFormal && fNewable && !fNativeRef;

        // erasing type arguments can change the owning loader or how the type is instantiated
        if (typeJit != this) {
            JitInfo info = typeJit.ensureJitInfo(ts);
            if (info.loader() == loader && info.jitType() == typeJit
                    && info.isNewable() == fNewable && info.isDynamic() == fDynamic) {
                return info;
            }
        }

        // Bag<Object> can hold a Bag<Int>, so it uses the central Bag for calls
        return new JitInfo(loader, typeJit, fNewable, fDynamic);
    }

    /**
     * Apply primitive arguments to an L1 composition, including their effect on dependent bounds.
     */
    static TypeConstant[] specializeParameters(ConstantPool pool, ClassStructure clz,
            TypeConstant[] aconstL1, TypeConstant[] aconstOriginal) {
        TypeConstant[] aconstCanonical = aconstL1;
        var            listTypeParams  = clz.getTypeParamsAsList();

        // start with the L1 composition and retain primitive arguments for L2
        for (int i = 0, c = aconstOriginal.length; i < c; ++i) {
            TypeConstant typeParam = aconstOriginal[i];
            if (typeParam.isJitPrimitive() && !typeParam.isNullable()) {
                aconstCanonical = cow(aconstL1, aconstCanonical, i, typeParam);
            } else {
                TypeConstant typeConstraint = listTypeParams.get(i).getValue();
                if (typeConstraint.isFormalTypeSequence()) {
                    aconstCanonical = cow(aconstL1, aconstCanonical, i, pool.typeObject());
                } else if (aconstCanonical != aconstL1 && typeConstraint.containsFormalType(true)) {
                    // an earlier primitive argument can narrow a dependent bound such as Result
                    TypeConstant typeBound = typeConstraint.resolveGenerics(pool,
                            clz.new SimpleTypeResolver(pool, Arrays.asList(aconstCanonical)));
                    aconstCanonical = cow(aconstL1, aconstCanonical, i,
                            aconstL1[i].combine(pool, typeBound));
                }
            }
        }
        return aconstCanonical;
    }

    /**
     * @return an array of converted callable JIT types; null if no changes were made
     */
    private TypeConstant[] toCallableTypes(TypeSystem ts, TypeConstant[] atype) {
        TypeConstant[] atypeCanonical = atype;
        for (int i = 0, c = atype.length; i < c; ++i) {
            atypeCanonical = cow(atype, atypeCanonical, i, atype[i].getJitType(ts));
        }
        return atypeCanonical;
    }

    // ----- Constant methods ----------------------------------------------------------------------

    @Override
    public Format getFormat() {
        return Format.ParameterizedType;
    }

    @Override
    public boolean containsUnresolved() {
        if (isHashCached()) {
            return false;
        }

        if (m_constType.containsUnresolved()) {
            return true;
        }

        for (Constant param : m_atypeParams) {
            if (param.containsUnresolved()) {
                return true;
            }
        }

        return false;
    }

    @Override
    public void forEachUnderlying(Consumer<Constant> visitor) {
        visitor.accept(m_constType);
        for (Constant param : m_atypeParams) {
            visitor.accept(param);
        }
    }

    @Override
    protected Object getLocator() {
        return m_atypeParams.length == 0
                ? m_constType
                : null;
    }

    @Override
    protected int compareDetails(Constant obj) {
        if (!(obj instanceof ParameterizedTypeConstant that)) {
            return -1;
        }

        int n = this.m_constType.compareTo(that.m_constType);
        if (n == 0) {
            TypeConstant[] atypeThis = this.m_atypeParams;
            TypeConstant[] atypeThat = that.m_atypeParams;
            for (int i = 0, c = Math.min(atypeThis.length, atypeThat.length); i < c; ++i) {
                n = atypeThis[i].compareTo(atypeThat[i]);
                if (n != 0) {
                    return n;
                }
            }
            n = atypeThis.length - atypeThat.length;
        }
        return n;
    }

    @Override
    public String getValueString() {
        var sb = new StringBuilder();

        ConstantPool pool = getConstantPool();
        if (m_constType.isA(pool.typeFunction())) {
            sb.append("function ");

            TypeConstant[] atypeParams  = pool.extractFunctionParams(this);
            TypeConstant[] atypeReturns = pool.extractFunctionReturns(this);
            int            cParams      = atypeParams.length;
            int            cReturns     = atypeReturns.length;

            switch (cReturns) {
            case 0:
                sb.append("void");
                break;

            case 1:
                sb.append(atypeReturns[0].getValueString());
                break;

            default:
                sb.append('(');
                for (int i = 0; i < cReturns; i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(atypeReturns[i].getValueString());
                }
                sb.append(')');
                break;
            }

            sb.append('(');
            switch (cParams) {
            case 0:
                break;

            case 1:
                sb.append(atypeParams[0].getValueString());
                break;

            default:
                for (int i = 0; i < cParams; i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(atypeParams[i].getValueString());
                }
                break;
            }
            sb.append(')');
        } else {
            sb.append(m_constType.getValueString())
              .append('<')
              .append(Arrays.stream(m_atypeParams)
                      .map(TypeConstant::getValueString)
                      .collect(Collectors.joining(", ")))
              .append('>');
        }

        return sb.toString();
    }

    // ----- XvmStructure methods ------------------------------------------------------------------

    @Override
    protected void registerConstants(ConstantPool pool) {
        m_constType   = pool.register(m_constType);
        m_atypeParams = registerTypeConstants(pool, m_atypeParams);

        // invalidate cached types
        long stamp = m_lockPrev.writeLock();
        m_typeResolverPrev = null;
        m_typeResolvedPrev = null;
        m_lockPrev.unlockWrite(stamp);
    }

    @Override
    protected void assemble(DataOutput out)
            throws IOException {
        out.writeByte(getFormat().ordinal());
        writePackedLong(out, indexOf(m_constType));
        writePackedLong(out, m_atypeParams.length);
        for (TypeConstant constType : m_atypeParams) {
            writeMagnitude(out, constType.getPosition());
        }
    }

    @Override
    public boolean validate(ErrorListener errs) {
        if (!isValidated()) {
            boolean fHalt = super.validate(errs);

            // a parameterized type constant has to be followed by a terminal type constant
            // specifying a class/interface identity
            if (!fHalt && !m_constType.isExplicitClassIdentity(false)) {
                log(errs, Severity.ERROR, VE_PARAM_TYPE_ILLEGAL, m_constType.getValueString());
                fHalt = true;
            }

            for (TypeConstant type : m_atypeParams) {
                fHalt |= type.validate(errs);
            }

            return fHalt;
        }

        return false;
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    protected int computeHashCode() {
        return Hash.of(m_constType,
               Hash.of(m_atypeParams));
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * During disassembly, this holds the index of the underlying TypeConstant.
     */
    private transient int m_iType;

    /**
     * During disassembly, this holds the index of the type parameters.
     */
    private transient int[] m_aiTypeParams;

    /**
     * The underlying TypeConstant.
     */
    private TypeConstant m_constType;

    /**
     * The type parameters.
     */
    private TypeConstant[] m_atypeParams;

    /**
     * Lock protecting {@link #m_typeResolverPrev} and {@link #m_typeResolvedPrev}
     */
    private final StampedLock m_lockPrev = new StampedLock();

    /**
     * Cached conversion target.
     */
    private transient TypeConstant m_typeResolverPrev;

    /**
     * Cached conversion result.
     */
    private transient TypeConstant m_typeResolvedPrev;
}
