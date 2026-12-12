package org.xvm.asm.constants;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import java.util.function.Predicate;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Component;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Constants;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Parameter;
import org.xvm.asm.PropertyStructure;

import org.xvm.asm.constants.MethodBody.Existence;
import org.xvm.asm.constants.MethodBody.Implementation;
import org.xvm.asm.constants.TypeInfo.MethodKind;

import org.xvm.javajit.Builder;
import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.NativeNames;
import org.xvm.javajit.TypeSystem;

import org.xvm.util.Handy;
import org.xvm.util.Severity;

import static org.xvm.util.Handy.appendList;
import static org.xvm.util.Handy.startList;

/**
 * Represents all the information about a method (or function). For methods, this includes a method
 * chain, which is a sequence of method bodies representing implementations of the method.
 */
public final class MethodInfo
        implements Constants {
    /**
     * Construct a MethodInfo for a method body.
     *
     * @param body   the initial method body
     * @param nRank  the rank of the method
     */
    public MethodInfo(MethodBody body, int nRank) {
        this(new MethodBody[] {body}, nRank);
    }

    /**
     * Internal: Construct a MethodInfo.
     *
     * @param aBody  the array of method bodies that make up the method chain
     * @param nRank  the rank of the method
     */
    protected MethodInfo(MethodBody[] aBody, int nRank) {
        this(null, aBody, nRank);
    }

    /**
     * Internal: Construct a MethodInfo owned by the specified TypeInfo.
     *
     * @param infoType  the containing TypeInfo, or null while the MethodInfo is being assembled
     * @param aBody     the array of method bodies that make up the method chain
     * @param nRank     the rank of the method
     */
    private MethodInfo(TypeInfo infoType, MethodBody[] aBody, int nRank) {
        assert aBody != null && aBody.length >= 1;

        int          cBodies = aBody.length;
        MethodBody[] aOwned  = new MethodBody[cBodies];
        for (int i = 0; i < cBodies; ++i) {
            MethodBody body = aBody[i];
            assert body != null;
            aOwned[i] = body.forMethod(this);
        }

        m_infoType = infoType;
        m_aBody    = aOwned;
        f_nRank    = nRank;
    }

    /**
     * Internal: Associate this MethodInfo with the specified TypeInfo, copying it if it already
     * belongs to a different TypeInfo.
     */
    synchronized MethodInfo forType(TypeInfo infoType) {
        assert infoType != null;

        if (m_infoType == null) {
            m_infoType = infoType;
            return this;
        }

        return m_infoType == infoType
                ? this
                : new MethodInfo(infoType, m_aBody, f_nRank);
    }

    /**
     * Cap this method chain with a redirection to a narrowed method chain. Error checking is the
     * responsibility of the caller.
     *
     * @param idThis   the id of this MethodInfo being capped
     * @param nidThat  the "target" to use in the resulting cap
     * @param that     the target MethodInfo (containing the method chain to redirect to), which is
     *                 the narrowed form of this MethodInfo
     *
     * @return a capped version of this MethodInfo
     */
    MethodInfo capWith(MethodConstant idThis, Object nidThat, MethodInfo that) {
        // both method chains must be virtual, and neither can already be capped
        assert this.isOverridable() || this.containsVirtualConstructor();
        assert that.isOverridable() || that.isPotentialPropertyOverlay()
                                    || that.containsVirtualConstructor();

        // create a MethodConstant for the cap that will sit next to the method body that caused the
        // narrowing to occur
        SignatureConstant sigThis = this.getSignature();
        SignatureConstant sigThat = that.getSignature();
        MethodConstant    idThat  = null;
        for (MethodBody bodyThat : that.getChain()) {
            if (bodyThat.getSignature().equals(sigThat)) {
                idThat = bodyThat.getIdentity();
            } else {
                assert idThat != null;
                break;
            }
        }

        MethodBody[] aOld = m_aBody;
        int          cOld = aOld.length;
        MethodBody[] aNew = new MethodBody[cOld + 1];

        aNew[0] = new MethodBody(idThis, sigThis, Implementation.Capped, nidThat);
        System.arraycopy(aOld, 0, aNew, 1, cOld);

        return new MethodInfo(aNew, f_nRank);
    }

    /**
     * In terms of the "glass planes" metaphor, the glass planes from "that" are to be layered on to
     * the glass planes of "this", with the resulting combination of glass planes returned as a
     * MethodInfo.
     *
     * @param that   the "contribution" MethodInfo to layer onto this MethodInfo
     * @param fSelf  true if the layer being added represents the "Equals" contribution of the type
     * @param errs   the error list to log any conflicts to
     *
     * @return the resulting MethodInfo
     */
    public MethodInfo layerOn(MethodInfo that, boolean fSelf, ErrorListener errs) {
        if (!this.getAccess().isAsAccessibleAs(Access.PROTECTED) ||
            !that.getAccess().isAsAccessibleAs(Access.PROTECTED) ||
            (this.isCtorOrValidator() && !this.containsVirtualConstructor()) ||
            (that.isCtorOrValidator() && !that.isVirtualConstructor())) {
            MethodConstant id = getIdentity();
            id.log(errs, Severity.ERROR, Constants.VE_METHOD_OVERRIDE_ILLEGAL,
                    that.getIdentity().getNamespace().getValueString(),
                    id.getSignature().getValueString(),
                    id.getNamespace().getValueString());
            return this;
        }

        if (this.equals(that) || this.containsAllBodies(that)) {
            return this;
        }

        MethodBody[] aBase = this.m_aBody;
        MethodBody[] aAdd  = that.m_aBody;
        int          cBase = aBase.length;
        int          cAdd  = aAdd.length;

        if (fSelf) {
            // should only have one layer (or zero layers, in which case we wouldn't have been
            // called) of method body for the "self" layer
            assert cAdd == 1;

            // check @Override
            MethodBody bodyAdd  = aAdd[0];
            MethodBody bodyHead = aBase[0];
            if (!bodyAdd.isOverride()
                    // the body to add could already be present in the chain, so layerOn is a no-op
                    && !this.containsBody(bodyAdd.getIdentity())
                    // avoid mixin circularity: class C incorporates mixin M into C
                    && !(bodyHead.isInto() && bodyHead.getIntoMethodInfo().containsBody(bodyAdd.getIdentity()))) {
                MethodConstant id = getIdentity();
                id.log(errs, Severity.ERROR, VE_METHOD_OVERRIDE_REQUIRED,
                        that.getIdentity().getNamespace().getValueString(),
                        id.getSignature().getValueString(),
                        id.getNamespace().getValueString());
            }

            if (!that.getAccess().isAsAccessibleAs(this.getAccess())) {
                IdentityConstant idThat = that.getIdentity();
                idThat.log(errs, Severity.ERROR, VE_METHOD_ACCESS_LESSENED,
                        idThat.getNamespace().getValueString(),
                        idThat.getValueString());
                return that;
            }

            MethodStructure methodThat = bodyAdd.getMethodStructure();
            MethodStructure methodThis = aBase[cBase - 1].getMethodStructure();
            if (methodThis != null && methodThat != null) {
                int cParamsAll  = methodThis.getVisibleParamCount();
                int cParamsReq  = methodThis.getRequiredParamCount();
                int cParamsThat = methodThat.getRequiredParamCount();
                if (cParamsReq < cParamsThat && cParamsThat <= cParamsAll) {
                    Parameter      param  = methodThat.getParam(cParamsReq);
                    MethodConstant idThat = that.getIdentity();
                    idThat.log(errs, Severity.ERROR, Constants.VE_DEFAULT_VALUE_MISSING,
                            idThat.getClassIdentity().getValueString(),
                            idThat.getValueString(),
                            param.getName());
                }
            }
        }

        MethodBody tailAdd = aAdd[cAdd - 1];
        if (tailAdd.isInto()) {
            MethodBody tailBase = aBase[cBase - 1];
            if (cAdd == 2 && aAdd[0].getImplementation() == Implementation.Capped) {
                // the "into" is capped in the mixin but nothing else is in the chain, which implies
                // that there is some other method signature in the mixin that did (and thus, will)
                // cause the cap to occur; instead of trying to resolve the cap here, we need to
                // simply ignore the cap, because re-evaluating the narrowing method (but within the
                // context of the TypeInfo that we're building) will create a correct cap, which may
                // be even "more correct" than the cap we have found in the mixin (which didn't know
                // exactly what class(es) it would be incorporated into)
                return this;
            } else  if (tailBase.isInto() && !tailAdd.equals(tailBase)) {
                // the "into" from the add narrows the "into" from the base, so use it instead of
                // the "into" from the base
                aBase = aBase.clone();
                aBase[cBase - 1] = tailAdd;
                --cAdd;
            } else if (cAdd == 1) {
                // discard the duplicate "into" from the add, and since it's the only thing to add,
                // that means that the result of layering on is the base (no change)
                return this;
            } else {
                // discard the duplicate "into" from the add
                --cAdd;
            }
        }

        ArrayList<MethodBody> listMerge = null;
        NextLayer: for (int iThat = 0; iThat < cAdd; ++iThat) {
            MethodBody bodyThat = aAdd[iThat];
            // allow duplicate interface methods to survive (we need the correct "default" to be on
            // top, and we don't want to yank its duplicate from underneath), except when the
            // equivalent bodies would sit next to each other; since Object is present on every
            // single type, exclude it from this check
            boolean fAllowDuplicate = bodyThat.getIdentity().getNamespace() != pool().clzObject() &&
                    bodyThat.getImplementation().EXISTS == Existence.Interface &&
                    !containsBody(b -> b.getImplementation().EXISTS == Existence.Class);

            for (int iThis = 0; iThis < cBase; ++iThis) {
                // discard duplicate "into" and class methods
                if (bodyThat.equals(aBase[iThis])) {
                    if (fAllowDuplicate && !(iThis == 0 && iThat == cAdd - 1)) {
                        continue;
                    }

                    // we found a duplicate, so we can ignore it (it'll get added when we add
                    // all the bodies from this)
                    if (cBase == 1) {
                        // the duplicate was the only body at the base
                        return that;
                    }
                    continue NextLayer;
                }
            }
            if (listMerge == null) {
                listMerge = new ArrayList<>();
            }
            listMerge.add(bodyThat);
        }

        if (listMerge == null) {
            // all the bodies in "that" were duplicates of bodies in "this"
            return this;
        }

        if (!isOverridable()) {
            // it is not possible to override the base method
            if (fSelf) {
                // each type is responsible for reporting the errors only at the "self" level
                MethodConstant id = getIdentity();
                id.log(errs, Severity.ERROR, VE_METHOD_OVERRIDE_ILLEGAL,
                        that.getIdentity().getNamespace().getValueString(),
                        id.getSignature().getValueString(),
                        id.getNamespace().getValueString());
            }
            return this;
        }

        Collections.addAll(listMerge, aBase);
        return new MethodInfo(listMerge.toArray(MethodBody.NO_BODIES), f_nRank);
    }

    /**
     * Layer the MethodInfo for the validator.
     *
     * <p>This method is different from the "layerOn" method above since the validator is quite special:
     * it is not virtual (not callable directly), but the runtime needs to have the full list
     * of the validators to perform the post-construction validation.
     *
     * @param that  the "contribution" MethodInfo to layer onto this MethodInfo
     *
     * @return the resulting MethodInfo
     */
    public MethodInfo layerOnValidator(MethodInfo that) {
        assert this.isValidator() && that.isValidator();

        MethodBody[] aBase = this.m_aBody;
        MethodBody[] aAdd  = that.m_aBody;

        ArrayList<MethodBody> listMerge = null;
        NextLayer: for (MethodBody bodyThat : aAdd) {
            for (MethodBody methodBody : aBase) {
                if (bodyThat.equals(methodBody)) {
                    // ignore a duplicate
                    continue NextLayer;
                }
            }
            if (listMerge == null) {
                listMerge = new ArrayList<>();
            }
            listMerge.add(bodyThat);
        }

        if (listMerge == null) {
            return this;
        }

        Collections.addAll(listMerge, aBase);
        return new MethodInfo(listMerge.toArray(MethodBody.NO_BODIES), f_nRank);
    }

    /**
     * Layer the MethodInfo for the virtual constructor.
     *
     * <p>This method is different from the "layerOn" method above since the virtual constructors are
     * quite special: they are not virtual (not callable directly), but the compiler and validator
     * need this information to enforce the virtual constructor's contract.
     *
     * @param that  the "contribution" MethodInfo to layer onto this MethodInfo
     *
     * @return the resulting MethodInfo
     */
    public MethodInfo layerOnVirtualConstructor(MethodInfo that) {
        MethodBody[] aThis = m_aBody;
        int          cThis = -1;
        for (int i = aThis.length - 1; i >= 0; --i) {
            if (aThis[i].isVirtualConstructor()) {
                // keep all on top of the first virtual
                cThis = i + 1;
                break;
            }
        }
        assert cThis > 0;

        // add the base virtual constructor at the bottom
        MethodBody[] aThat = that.m_aBody;
        int          cThat = aThat.length;
        MethodBody[] aNew  = new MethodBody[cThat + cThis];

        System.arraycopy(aThat, 0, aNew, 0, cThat);
        System.arraycopy(aThis, 0, aNew, cThat, cThis);

        return new MethodInfo(aNew, f_nRank);
    }

    /**
     * Find the base constructor that defines a virtual child's constructor signature.
     *
     * TODO CP: this should be a part of the MethodInfo already; unlike the virtual constructors
     *          we seem to discard the virtual child constructors from the chains
     *
     * @return the base MethodInfo
     */
    public MethodInfo getChildConstructorOrigin() {
        assert isConstructor() &&
                getHead().getMethodStructure().getContainingClass().isVirtualChild();

        MethodInfo ctor      = this;
        TypeInfo   childInfo = getTypeInfo();
        while (childInfo.getType().isPhantom() ||
                childInfo.getClassStructure().isExplicitlyOverride()) {
            TypeConstant typeChild = childInfo.getType();
            boolean      isPhantom = typeChild.isPhantom();

            // an undeclared inherited child has no constructor contract of its own;
            // it can occur at any level of the enclosing hierarchy
            TypeConstant superType = isPhantom
                    ? typeChild.dropOriginParent(typeChild.getConstantPool())
                    : childInfo.getExtends();
            assert superType != null && superType.isVirtualChild();

            TypeInfo superInfo = superType
                    .ensureAccess(isPhantom ? Access.PRIVATE : Access.PROTECTED).ensureTypeInfo();
            MethodInfo superCtor = superInfo.getMethodBySignature(ctor.getSignature());
            if (superCtor == null) {
                assert !isPhantom;
                break;
            }
            ctor      = superCtor;
            childInfo = superInfo;
        }
        return ctor;
    }

    /**
     * In terms of the "glass planes" metaphor, the glass plane from "this" (contribution) is to
     * replace the glass plane of "that" (base), with the resulting combination of glass planes
     * returned as a MethodInfo.
     *
     * <p>Note, that unlike the virtual method scenario above, the contribution is going to
     * completely replace the base, collecting the replaced information only in order to handle
     * (ignore) repetitive contributions.
     *
     * @param that  the "base" MethodInfo to layer this "contribution" MethodInfo onto
     *
     * @return the resulting MethodInfo
     */
    public MethodInfo subsumeFunction(MethodInfo that) {
        assert this.isFunction();
        assert that.isFunction();

        MethodBody[] aBase = that.m_aBody;
        MethodBody[] aAdd  = this.m_aBody;

        ArrayList<MethodBody> listMerge = null;
        NextLayer: for (MethodBody bodyAdd : aAdd) {
            for (MethodBody bodyBase : aBase) {
                // discard duplicates or an abstract replacing a non-abstract
                if (bodyAdd.equals(bodyBase) ||
                    (bodyAdd.isAbstract() && !bodyBase.isAbstract())) {
                    continue NextLayer;
                }
            }

            if (listMerge == null) {
                listMerge = new ArrayList<>();
            }
            listMerge.add(bodyAdd);
        }

        if (listMerge == null) {
            // all the bodies in "this" were duplicates of bodies in "base"
            return that;
        }

        Collections.addAll(listMerge, aBase);
        return new MethodInfo(listMerge.toArray(MethodBody.NO_BODIES), f_nRank);
    }

    /**
     * When a method on a class originates on an interface which is then implemented by (or
     * otherwise picked up by) a native rebase class, the method isn't marked as native naturally if
     * nothing on the rebase class overrode (or otherwise declared) the method.
     *
     * @param fNative  true iff the type being assembled is a native rebase class
     * @param errs     the error list to log any errors to
     *
     * @return a MethodInfo to use in place of this
     */
    public MethodInfo finishAdoption(boolean fNative, ErrorListener errs) {
        // param retained only to match PropertyInfo
        assert fNative;

        if (isFunction() || isCtorOrValidator()) {
            return this;
        }

        MethodBody bodyFirstNonDefault = null;
        for (MethodBody body : m_aBody) {
            switch (body.getImplementation()) {
            case Implicit:
            case Declared:
            case Abstract:
            case SansCode:
                // methods that are declared but have no bodies (not even a default body) will
                // automatically be marked as native
                if (bodyFirstNonDefault == null) {
                    bodyFirstNonDefault = body;
                }
                break;

            case Default:
            case Native:
            case Explicit:
            case Capped:
                return this;

            default:
                // it's not that this is a problem; it's just that it's unexpected, so this
                // acts as an assertion to flag any occurrences
                throw new IllegalStateException("Unexpected native class declaration: "
                        + body.getSignature());
            }
        }

        MethodBody bodyResult = new MethodBody(bodyFirstNonDefault.getIdentity(),
                bodyFirstNonDefault.getSignature(), Implementation.Native);
        return layerOn(new MethodInfo(bodyResult, f_nRank), true, errs);
    }

    /**
     * For a capped method info, "indent" the narrowing identity with the nested identity of the
     * specified property.
     *
     * @param pool    the ConstantPool to use
     * @param idProp  the property id
     *
     * @return a new MethodInfo
     */
    public MethodInfo nestNarrowingIdentity(ConstantPool pool, PropertyConstant idProp) {
        assert isCapped();

        MethodBody   bodyCap   = getHead();
        Object       nidTarget = idProp.appendNestedIdentity(pool, bodyCap.getNarrowingNestedIdentity()).
                                    resolveNestedIdentity(pool, null);
        MethodBody[] chainNew  = getChain().clone();
        chainNew[0] = new MethodBody(bodyCap.getIdentity(), bodyCap.getSignature(),
                                     Implementation.Capped, nidTarget);
        return new MethodInfo(chainNew, f_nRank);
    }

    /**
     * @param setFromInto  the pre-calculated graph of identity nodes that form the "into" and omit
     *                     the mixin (preventing circularity)
     *
     * @return the contents of this MethodInfo, but excluding bodies from classes in the passed set,
     *         or null if all bodies are excluded
     */
    public MethodInfo excluding(Set<IdentityConstant> setFromInto) {
        MethodBody[]     aBodyOld = m_aBody;
        int              cBodies  = aBodyOld.length;
        List<MethodBody> listNew  = null;
        for (int iBody = 0; iBody < cBodies; iBody++) {
            MethodBody body = aBodyOld[iBody];
            if (setFromInto.contains(body.getIdentity().getClassIdentity())) {
                if (listNew == null) {
                    listNew = cBodies == 1 ? Collections.emptyList() : new ArrayList<>(cBodies - 1);
                    for (int iCopy = 0; iCopy < iBody; ++iCopy) {
                        listNew.add(aBodyOld[iCopy]);
                    }
                }
            } else {
                if (listNew != null) {
                    listNew.add(body);
                }
            }
        }

        return listNew == null ? this
                : listNew.isEmpty() ? null
                : new MethodInfo(listNew.toArray(MethodBody.NO_BODIES), f_nRank);
    }

    /**
     * @param infoBefore  this method chain as it was before more bodies were layered on top of it
     *
     * @return the contents of this MethodInfo, but with the bodies that are not in the passed
     *         MethodInfo moved beneath the ones that are, each in their order; this MethodInfo if
     *         that changes nothing
     */
    public MethodInfo sinkingNewBodies(MethodInfo infoBefore) {
        List<MethodBody> listBefore = new ArrayList<>(m_aBody.length);
        List<MethodBody> listNew    = new ArrayList<>();
        for (MethodBody body : m_aBody) {
            (infoBefore.containsBody(body) ? listBefore : listNew).add(body);
        }
        if (listBefore.isEmpty() || listNew.isEmpty()) {
            return this;
        }

        listBefore.addAll(listNew);
        MethodBody[] aBody = listBefore.toArray(MethodBody.NO_BODIES);
        return Arrays.equals(aBody, m_aBody) ? this : new MethodInfo(aBody, f_nRank);
    }

    /**
     * @param setFromInto  the pre-calculated graph of identity nodes that form the "into" and omit
     *                     the mixin (preventing circularity), or null to include everything
     *
     * @return the "into" version of this MethodInfo, or null to exclude from the "into"
     */
    public MethodInfo asInto(Set<IdentityConstant> setFromInto) {
        // functions in the "into" are visible to the mixin, as-is
        if (isFunction()) {
            return this;
        }

        if (isCtorOrValidator()) {
            return null;
        }

        if (m_aBody.length == 1) {
            MethodBody head = m_aBody[0];
            if (head.isInto()) {
                return setFromInto == null || setFromInto.contains(m_aBody[0].getIdentity().getClassIdentity())
                        ? this
                        : null;
            }

            if (head.isUnion()) {
                MethodBody into = new MethodBody(head.getIdentity(), head.getSignature(), Implementation.FromInto, this);
                return new MethodInfo(new MethodBody[]{into}, f_nRank);
            }
        }

        for (MethodBody body : m_aBody) {
            MethodConstant idBody = body.getIdentity();
            if (setFromInto == null || setFromInto.contains(idBody.getClassIdentity())) {

                MethodBody into = new MethodBody(idBody, body.getSignature(), Implementation.FromInto, this);
// TODO CP either remove or complete
//
//                if (isCapped()) {
//                    getHead().g
//                    MethodBody cap = new MethodBody()
//                    return new MethodInfo(new MethodBody[]{into}, f_nRank);
//                }
                return new MethodInfo(new MethodBody[]{into}, f_nRank);
            }
        }
        return null;
    }

    /**
     * Replace the tail "into" body with an implicit body. This is used when a MethodInfo represents
     * a method on an exploded property being layered on top of a property that never had a reason
     * to be exploded.
     */
    public MethodInfo rebaseInto() {
        MethodBody[] aBodyNew = m_aBody.clone();
        int          cBodies  = aBodyNew.length;
        MethodBody   tail     = aBodyNew[cBodies - 1];
        assert tail.isInto();
        aBodyNew[cBodies - 1] = new MethodBody(tail.getIdentity(), tail.getSignature(), Implementation.SansCode);
        return new MethodInfo(aBodyNew, f_nRank);
    }

    /**
     * @return true iff this MethodInfo comes from an "into"
     */
    public boolean hasInto() {
        for (MethodBody body : m_aBody) {
            if (body.isInto()) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the MethodInfo that marks this constructor as "implicit"
     */
    public MethodInfo markImplicitConstructor() {
        assert getHead().isConstructor();
        MethodBody bodyOld = m_aBody[0];
        MethodBody bodyNew = new MethodBody(bodyOld.getIdentity(), bodyOld.getSignature(), Implementation.Implicit, this);
        return new MethodInfo(new MethodBody[] {bodyNew}, f_nRank);
    }

    /**
     * @return the identity of the call chain, which is the MethodConstant that identifies the first
     *         body (which may <i>or may not</i> refer to an actual MethodStructure)
     */
    public MethodConstant getIdentity() {
        return getHead().getIdentity();
    }

    /**
     * @return the containing TypeInfo, or null while this MethodInfo is being assembled
     */
    public TypeInfo getTypeInfo() {
        return m_infoType;
    }

    /**
     * @return true iff any MethodBody of this info has the specified method id
     */
    public boolean containsBody(MethodConstant id) {
        for (MethodBody body : m_aBody) {
            if (id.equals(body.getIdentity())) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return true iff any MethodBody of this MethodInfo is equal to the passed MethodBody
     */
    public boolean containsBody(MethodBody that) {
        for (MethodBody body : m_aBody) {
            if (body.equals(that)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param match  the predicate to match a MethodInfo
     *
     * @return true iff any MethodBody of this MethodInfo matches
     */
    public boolean containsBody(Predicate<MethodBody> match) {
        for (MethodBody body : m_aBody) {
            if (match.test(body)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param that  another MethodInfo
     *
     * @return true iff this MethodInfo contains any MethodBody from that MethodInfo
     */
    public boolean containsAnyBodies(MethodInfo that) {
        for (MethodBody bodyThat : that.getChain()) {
            if (containsBody(bodyThat)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param that  another MethodInfo
     *
     * @return true iff this MethodInfo contains every MethodBody from that MethodInfo
     */
    public boolean containsAllBodies(MethodInfo that) {
        return Handy.containsAll(this.m_aBody, that.m_aBody);
    }

    /**
     * @return the <i>resolved</i> method signature represented by the call chain; all method bodies
     *         in the call chain have this method signature, or a signature which was narrowed by
     *         this MethodInfo (and so on)
     */
    public SignatureConstant getSignature() {
        return getHead().getSignature();
    }

    /**
     * @return the number of total parameters (including type parameters) that the method takes
     */
    public int getTotalParamCount() {
        return getSignature().getParamCount();
    }

    /**
     * @return the number of type parameters
     */
    public int getTypeParamCount(TypeInfo typeInfo) {
        return getTopmostMethodStructure(typeInfo).getTypeParamCount();
    }

    /**
     * @return the number of method parameters excluding the type parameters
     */
    public int getVisibleParamCount(TypeInfo typeInfo) {
        return getTopmostMethodStructure(typeInfo).getVisibleParamCount();
    }

    /**
     * @return the number of parameters with default values
     */
    public int getDefaultParamCount(TypeInfo typeInfo) {
        return getTopmostMethodStructure(typeInfo).getDefaultParamCount();
    }

    /**
     * @return the number of method parameters that are required to invoke the method
     */
    public int getRequiredParamCount(TypeInfo typeInfo) {
        MethodStructure structure = getTopmostMethodStructure(typeInfo);
        int cTypeParams = structure.getTypeParamCount();
        int cDefaults   = structure.getDefaultParamCount();
        return getTotalParamCount() - cTypeParams - cDefaults;
    }

    /**
     * @return the number of return values from the method
     */
    public int getReturnCount() {
        return getSignature().getReturnCount();
    }

    /**
     * @return true iff this method has a conditional return
     */
    public boolean isConditionalReturn(TypeInfo infoType) {
        MethodStructure method = getOptionalTopmostMethodStructure(infoType);
        return method != null && method.isConditionalReturn();
    }

    /**
     * Get the topmost MethodStructure for the call chain represented by this MethodInfo.
     * Note, that the TypeInfo is necessary to be passed only if this method can be a "capped" one.
     *
     * @param infoType  the enclosing TypeInfo
     *
     * @return the first non-null MethodStructure for bodies in the call chain
     */
    public MethodStructure getTopmostMethodStructure(TypeInfo infoType) {
        MethodStructure method = getOptionalTopmostMethodStructure(infoType);
        if (method != null) {
            return method;
        }

        throw new IllegalStateException("no MethodStructure for MethodInfo: " + this);
    }

    /**
     * @return the first non-null MethodStructure for bodies in the call chain, or null
     */
    public MethodStructure getOptionalTopmostMethodStructure(TypeInfo infoType) {
        for (MethodBody body : m_aBody) {
            if (body.getImplementation() == Implementation.Capped) {
                MethodInfo methodNarrowing = infoType.getNarrowingMethod(this);
                return methodNarrowing == null || methodNarrowing == this
                        ? null
                        : methodNarrowing.getOptionalTopmostMethodStructure(infoType);
            }

            if (body.getImplementation() == Implementation.FromInto) {
                MethodInfo infoInto = body.getIntoMethodInfo();
                if (infoInto != null) {
                    MethodStructure method = infoInto.getOptionalTopmostMethodStructure(infoType);
                    if (method != null) {
                        return method;
                    }
                }
                continue;
            }

            if (body.getImplementation() == Implementation.Union) {
                MethodStructure method = body.getUnionLeft().getOptionalTopmostMethodStructure(infoType);
                if (method != null) {
                    return method;
                }
                method = body.getUnionRight().getOptionalTopmostMethodStructure(infoType);
                if (method != null) {
                    return method;
                }
                continue;
            }

            MethodStructure structMethod = body.getMethodStructure();
            if (structMethod != null) {
                return structMethod;
            }
        }

        return null;
    }

    /**
     * Get an id of the method that this capped method is narrowed by.
     *
     * <p>Note: this method if very similar to {@link TypeInfo#getNarrowingMethod}, except it only
     *       chooses the narrowing methods from the specified map.
     *
     * @param mapVirtMethods  a map of methods keyed by their nids
     *
     * @return the id of the narrowing method or null if it cannot be found
     */
    public Object getNarrowingMethod(Map<Object, MethodInfo> mapVirtMethods) {
        assert isCapped();

        Object nidNarrowing = getHead().getNarrowingNestedIdentity();
        for (int i = 0; i < 32; i++) {
            MethodInfo methodCapped = mapVirtMethods.get(nidNarrowing);
            if (methodCapped == null || !methodCapped.isCapped()) {
                break;
            }
            nidNarrowing = methodCapped.getHead().getNarrowingNestedIdentity();
        }
        return nidNarrowing;
    }

    /**
     * @return the first MethodBody in the call chain
     */
    public MethodBody getHead() {
        return m_aBody[0];
    }

    /**
     * @return the last MethodBody in the call chain
     */
    public MethodBody getTail() {
        return m_aBody[m_aBody.length - 1];
    }

    /**
     * Determine if the method is abstract, which means that its chain must not begin with an
     * abstract method body.
     *
     * @return true iff this is an abstract method
     */
    public boolean isAbstract() {
        boolean fIgnoreAbstract = false;
        int     cDeclParams     = -1;
        int     cDeclReturns    = -1;
        for (MethodBody body : m_aBody) {
            switch (body.getImplementation()) {
            case Implicit:
                if (body.isCtorOrValidator()) {
                    // constructors can only be marked as implicit on virtual child classes
                    // by TypeConstant#layerOnMethods (see an extended explanation there)
                    return false;
                }
                break;

            case Union:
                return body.getUnionLeft().isAbstract() || body.getUnionRight().isAbstract();

            case Declared:
                cDeclParams  = Math.max(cDeclParams, body.getSignature().getParamCount());
                cDeclReturns = Math.max(cDeclReturns, body.getSignature().getReturnCount());
                break;

            case Abstract:
                if (fIgnoreAbstract) {
                    break;
                }
                return true;

            case SansCode:
                fIgnoreAbstract = true;
                break;

            case Capped:
            case Default:
            case Delegating:
            case Field:
            case Native:
            case Explicit:
                if (cDeclParams != -1) {
                    // a non-abstract implementation must have at least as many parameters and
                    // return values as the narrowest declaration
                    if (body.getSignature().getParamCount() < cDeclParams ||
                        body.getSignature().getReturnCount() < cDeclReturns) {
                        break;
                    }
                }
                return false;
            }
        }

        return true;
    }

    /**
     * @return true iff this method is native
     */
    public boolean isNative() {
        return getHead().isNative();
    }

    /**
     * @return true iff this is a function (not a method)
     */
    public boolean isFunction() {
        return getHead().isFunction();
    }

    /**
     * @return true iff this is a constructor
     */
    public boolean isConstructor() {
        // virtual constructor could be capped
        return getTail().isConstructor();
    }

    /**
     * @return true iff this is a constructor, excluding property initializers
     */
    public boolean isConstructorOnly() {
        return getTail().isConstructorOnly();
    }

    /**
     * @return true iff this is a validator
     */
    public boolean isValidator() {
        return getHead().isValidator();
    }

    /**
     * @return true iff this is a constructor or validator (not a method or function)
     */
    public boolean isCtorOrValidator() {
        // virtual constructor could be capped
        return getTail().isCtorOrValidator();
    }

    /**
     * @return true iff the method can exist across multiple "glass panes" of the type's composition
     */
    public boolean isVirtual() {
        if (getHead().isVirtualConstructor()) {
            return true;
        }

        // it can only be virtual if it is non-private and non-function, and if it is not contained
        // within a method or a private property
        if (isFunction() || isCtorOrValidator() || getAccess() == Access.PRIVATE) {
            return false;
        }

        IdentityConstant id = getIdentity();
        for (int i = 1, c = id.getNestedDepth(); i < c; ++i) {
            id = id.getParentConstant();

            if (id instanceof MethodConstant) {
                return false;
            }

            if (id instanceof PropertyConstant) {
                PropertyStructure prop = (PropertyStructure) id.getComponent();

                // absence of the component indicates that the property was created as "synthetic"
                // via "PropertyConstant.appendNestedIdentity", which means it's not private;
                // a non-simple property may expend into a class-like structure, which may require
                // virtuality
                if (prop != null && prop.getAccess() == Access.PRIVATE && prop.isSimple()) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * <b>Note: </b>this method only checks for constructors declared on interfaces. To check
     * whether or not a constructor is a part of a virtual construction chain use
     * {@link #containsVirtualConstructor()} method.
     *
     * @return true iff the method represents a constructor that must be overridden by
     *         all extending classes
     */
    public boolean isVirtualConstructor() {
        return getHead().isVirtualConstructor();
    }

    /**
     * @return true iff the method covers a virtual constructor
     */
    public boolean containsVirtualConstructor() {
        return getVirtualConstructor() != null;
    }

    /**
     * @return the body that represents a virtual constructor
     */
    public MethodBody getVirtualConstructor() {
        for (MethodBody body : getChain()) {
            if (body.isVirtualConstructor()) {
                return body;
            }
        }
        return null;
    }

    /**
     * @return true iff this method is a virtual constructor that <b>is not implemented</b>
     *         by the class represented by the specified TypeInfo
     */
    public boolean isUncoveredVirtualConstructor(TypeInfo info) {
        return containsVirtualConstructor() && !isCapped() &&
            getTopmostMethodStructure(info).getContainingClass() != info.getClassStructure();
    }

    /**
     * @return true iff this is an abstract function (declared on a funky interface) that must be
     *         overridden by all extending classes
     */
    public boolean isAbstractFunction() {
        return getHead().isAbstractFunction();
    }

    /**
     * @return true iff the method covers a funky interface abstract function
     */
    public boolean containsAbstractFunction() {
        return getAbstractFunction() != null;
    }

    /**
     * @return the body that represents an abstract function
     */
    public MethodBody getAbstractFunction() {
        for (MethodBody body : getChain()) {
            if (body.isAbstractFunction()) {
                return body;
            }
        }
        return null;
    }

    /**
     * @return true iff this non-virtual method may be a part of non-trivial call chain
     */
    public boolean isPotentialPropertyOverlay() {
        assert !isVirtual();
        return getIdentity().getNamespace() instanceof PropertyConstant;
    }

    /**
     * @return true iff the method chain is capped
     */
    public boolean isCapped() {
        MethodBody     head = getHead();
        Implementation impl = head.getImplementation();
        if (impl == Implementation.Capped) {
            return true;
        }

        // special handling for mixins: if the "from into" MethodInfo is capped, then this is
        // capped, unless we find the "POV body" in the FromInto, which means there's circular
        // recursion that we're in the process of determining and eliminating (as part of the
        // "layer on" processing during TypeInfo creation)
        if (impl == Implementation.FromInto) {
            MethodInfo infoInto = head.getIntoMethodInfo();
            return infoInto != null && infoInto.isCapped();
        }

        if (impl == Implementation.Union) {
            return head.getUnionLeft().isCapped() || head.getUnionRight().isCapped();
        }

        return false;
    }

    /**
     * @return true iff the method chain is delegating
     */
    public boolean isDelegating() {
        MethodBody head = getHead();
        if (head.getImplementation() == Implementation.Union) {
            return head.getUnionLeft().isDelegating() && head.getUnionRight().isDelegating();
        }

        return getHead().getImplementation() == Implementation.Delegating;
    }

    /**
     * Determine if the method can be overridden.
     *
     * @return true iff the method is virtual and not capped
     */
    public boolean isOverridable() {
        return isVirtual() && !isCapped();
    }

    /**
     * Pre-populate the "info by id" and "info by nid" lookup caches. The caches may contain many
     * entries for the same MethodInfo.
     *
     * @param mapMethods      lookup cache by id
     * @param mapVirtMethods  lookup cache by nid
     */
    public void populateCache(
            MethodConstant                  idMethod,
            Map<MethodConstant, MethodInfo> mapMethods,
            Map<Object, MethodInfo>         mapVirtMethods) {
        MethodConstant id = getHead().getIdentity();
        if (id.getNestedDepth() == idMethod.getNestedDepth()) {
            mapMethods.putIfAbsent(id, this);
            // TODO GG: there is some unpredictability in what MethodInfo gets into the cache first,
            //          which could change the result of the compilation; need to figure out the
            //          best way making it deterministic; after that we may want to restore the
            //          old logic of priming the cache using **all bodies**, not just the head

//            MethodInfo infoOld = mapMethods.putIfAbsent(id, this);
//            if (infoOld != null && !infoOld.equals(this))
//                {
//                System.err.println("*** choose best info for " + idMethod.getValueString());
//            }
            if (isVirtual()) {
                mapVirtMethods.putIfAbsent(id.getNestedIdentity(), this);
            }
        }
    }

    /**
     * @return the method chain
     */
    public MethodBody[] getChain() {
        return m_aBody;
    }

    /**
     * Obtain the optimized (resolved) call chain for the method. An optimized chain contains the
     * method bodies in the order that they should be invoked, and ending with the first encountered
     * default method. An optimized chain contains only method bodies with the implementation types
     * of: Explicit, Native, Delegating, Field, and Default.
     *
     * @param infoType  the TypeInfo that contains this method
     *
     * @return a chain of bodies, each representing functionality to invoke, in their "super" order
     */
    public MethodBody[] ensureOptimizedMethodChain(TypeInfo infoType) {
        MethodBody[] chain = m_aBodyResolved;
        if (chain == null) {
            // grab the "raw" (unoptimized) chain
            chain = getChain();

            MethodBody bodyHead = chain[0];

            // first, see if this chain was capped, which means that it (virtually) redirects to
            // a different method chain, which (somewhere at the bottom of that chain) will contain
            // the method bodies that are "hidden" under this chain's cap
            if (bodyHead.getImplementation() == Implementation.Capped) {
                // note: turtles
                return infoType.getOptimizedMethodChain(bodyHead.getNarrowingNestedIdentity());
            }

            boolean fAnno  = infoType.getFormat() == Component.Format.ANNOTATION;
            boolean fMixin = infoType.getFormat() == Component.Format.MIXIN;

            // see if the chain will work as-is
            ArrayList<MethodBody> listNew     = null;
            ArrayList<MethodBody> listDefault = null;
            forAll:
            for (int i = 0, c = chain.length; i < c; ++i) {
                MethodBody     body = chain[i];
                Implementation impl = body.getImplementation();
                if (impl != Implementation.Native) {
                    MethodStructure method = body.getMethodStructure();
                    if (method != null && method.isNative()) {
                        body.markNative();
                        impl = Implementation.Native;
                    }
                }
                switch (impl) {
                case FromInto:
                    if (fAnno || fMixin) {
                        // since annotations and mixins themselves are not concrete
                        // (instantiatable) we cannot discard the FromInto body; it will be done
                        // by the concrete types
                        if (listNew != null) {
                            listNew.add(body);
                        }
                        break;
                    }
                    // fall through
                case Capped:
                    // TODO CP: similarly to the comment in computeJitDesc(), this shouldn't happen
                    //          remove this case when the other is fixed
                case Implicit:
                case Declared:
                case Abstract:
                case SansCode:
                    // this body will be discarded (no code to run), so that alters the chain,
                    // so start building the optimized chain (if it has not already started)
                    if (listNew == null) {
                        listNew = startList(chain, i);
                    }
                    break;

                case Default:
                    // all defaults should be placed below any explicit or delegating methods
                    if (listDefault == null) {
                        // check if there's anything else below this point
                        boolean fAllDefaults = true;
                        for (int j = i + 1; j < c; j++) {
                            if (chain[j].getImplementation().EXISTS == Existence.Class) {
                                fAllDefaults = false;
                                break;
                            }
                        }
                        if (fAllDefaults) {
                            if (listNew != null) {
                                appendList(listNew, chain, i, c - i);
                            }
                            break forAll;
                        }
                        listDefault = new ArrayList<>();
                    }
                    // ignore dupes
                    if (!listDefault.contains(body)) {
                        listDefault.add(body);
                    }
                    if (listNew == null) {
                        listNew = startList(chain, i);
                    }
                    break;

                case Delegating:
                case Field:
                case Explicit:
                    MethodStructure method = body.getMethodStructure();
                    if (method == null) {
                        assert impl == Implementation.Delegating;

                        IdentityConstant idHost  = body.getIdentity().getNamespace();
                        ClassStructure   clzHost = (ClassStructure) idHost.getComponent();
                        method = clzHost.ensureMethodDelegation(
                                getTopmostMethodStructure(infoType),
                                body.getPropertyConstant().getName());
                        body.setMethodStructure(method);
                    }
                    // it's possible the method was marked as "native" after the body
                    // was constructed; re-check it
                    else if (method.isNative()) {
                        if (listNew == null) {
                            listNew = startList(chain, i);
                        }
                        body = new MethodBody(body, Implementation.Native).forMethod(this);
                    }
                    if (listNew != null) {
                        listNew.add(body);
                    }
                    break;

                case Native:
                    // interfaces cannot "super" to native implementations; if there are any
                    // default implementations (interface), we can ignore the native one;
                    // moreover, native never "supers" either, so it must be the last one
                    if (listDefault == null && listNew != null) {
                        listNew.add(body);
                        break forAll;
                    }
                    break;

                default:
                    throw new IllegalStateException();
                }
            }

            // see if any changes were made to the chain, which will have been collected in listNew
            if (listNew != null) {
                if (listDefault != null) {
                    listNew.addAll(listDefault);
                }
                chain = listNew.isEmpty()
                        ? MethodBody.NO_BODIES
                        : listNew.toArray(MethodBody.NO_BODIES);
            }

            // cache the optimized chain (no worries about race conditions, as the result is
            // idempotent)
            m_aBodyResolved = chain;
        }

        return chain;
    }

    /**
     * @return true iff the method has a super for the specified type
     */
    public boolean hasSuper(TypeInfo infoType) {
        return getSuper(infoType) != null;
    }

    /**
     * The written method body selected by super dispatch, when there is one. Field, native,
     * delegation and into-constraint bodies have no source method target. Inspection uses the
     * same chain selection as getSuper(), without generating or optimizing forwarding code.
     *
     * @param infoType  the enclosing type information used to locate the inherited method
     *
     * @return the written super-dispatch target, or empty when no source method represents it
     */
    public Optional<MethodConstant> getSuperMethod(TypeInfo infoType) {
        MethodStructure method = getTopmostMethodStructure(infoType);
        if (method.getParent().getParent() instanceof PropertyStructure property &&
                (method == property.getGetter() || method == property.getSetter()) &&
                infoType.findProperty(property.getIdentityConstant()).hasField()) {
            return Optional.empty();
        }
        MethodBody[] chain = m_aBodyResolved;
        MethodBody body = chain == null ? findSuper(infoType, getChain())
                : chain.length > 1 ? chain[1] : null;
        return Optional.ofNullable(body)
                .filter(candidate -> candidate.getImplementation() == Implementation.Explicit ||
                        candidate.getImplementation() == Implementation.Default)
                .map(MethodBody::getMethodStructure)
                .filter(target -> !target.isSynthetic())
                .map(MethodStructure::getIdentityConstant);
    }

    /**
     * @return the "super" signature
     */
    public SignatureConstant getSuper(TypeInfo infoType) {
        MethodBody[] chain = m_aBodyResolved;
        if (chain != null) {
            return chain.length > 1 ? chain[1].getSignature() : null;
        }

        // the logic below is a specialized version of the ensureOptimizedMethodChain() method
        chain = getChain();

        // an accessor for a property with a field always has super()
        MethodStructure method    = getTopmostMethodStructure(infoType);
        Component       container = method.getParent().getParent();
        if (container instanceof PropertyStructure property) {
            if (method == property.getGetter() || method == property.getSetter()) {
                PropertyInfo infoProp = infoType.findProperty(property.getIdentityConstant());
                if (infoProp.hasField()) {
                    return method.getIdentityConstant().getSignature();
                }
            }
        }

        MethodBody bodySuper = findSuper(infoType, chain);
        if (bodySuper == null) {
            return null;
        }

        SignatureConstant sigSuper = bodySuper.getSignature();

        // if the "head" is auto-narrowing, we need to adjust the "super()" signature as well
        MethodBody bodyHead = chain[0];
        if (bodyHead.getSignature().containsAutoNarrowing(false)) {
            sigSuper = sigSuper.resolveAutoNarrowing(pool(), infoType.getType(), null);
        }
        if (sigSuper.containsTypeParameters()) {
            // formal type parameters need to be resolved by the "head"
            sigSuper = sigSuper.resolveGenericTypes(pool(), bodyHead.getIdentity());
        }

        return sigSuper;
    }

    private MethodBody findSuper(TypeInfo infoType, MethodBody[] chain) {
        boolean    fAnno     = infoType.getFormat() == Component.Format.ANNOTATION;
        boolean    fMixin    = infoType.getFormat() == Component.Format.MIXIN;
        MethodBody bodySuper = null;
        for (int i = 0, cMethods = 0, cAll = chain.length; i < cAll; ++i) {
            MethodBody body = chain[i];
            switch (body.getImplementation()) {
            case FromInto:
                if (fAnno || fMixin) {
                    cMethods++;
                }
                break;

            case Implicit:
            case Declared:
            case Abstract:
            case SansCode:
            case Capped:
                break;

            case Default:
            case Delegating:
                // only the first one is kept; so our count could be a bit off
                cMethods++;
                break;

            case Field:
            case Native:
            case Explicit:
                if (cMethods > 0 && !fAnno && !fMixin) {
                    // some of the bodies could represent an annotation or mixin methods
                    // (e.g. @M class C {}, where both C and M have this method),
                    // in which case we need to restart the count at "this type" level
                    TypeConstant typeThis = infoType.getType();
                    if (typeThis.isSingleDefiningConstant() &&
                        typeThis.getDefiningConstant().equals(body.getIdentity().getNamespace())) {
                        cMethods  = 0;
                        bodySuper = null;
                    }
                }
                cMethods++;
                break;

            default:
                throw new IllegalStateException();
            }
            if (cMethods == 2 && bodySuper == null) {
                bodySuper = body;
            }
        }
        return bodySuper;
    }

    /**
     * TODO CP this needs to be fixed to return correct information!!!
     *
     * @return the access of the first method in the chain; Public if there are no "real" bodies
     */
    public Access getAccess() {
        for (MethodBody body : m_aBody) {
            if (body.isUnion()) {
                return body.getUnionLeft().getAccess().minOf(body.getUnionRight().getAccess());
            }

            MethodStructure struct = body.getMethodStructure();
            if (struct != null) {
                return struct.getAccess();
            } else if (body.isInto()) {
                // this works for "into" bodies, but not for delegating
                Access access = body.getAccess();
                if (access != null) {
                    return access;
                }
            }
        }

        return Access.PUBLIC;
    }

    /**
     * @return true iff this method is accessible in the context of the specified class
     */
    public boolean isVisible(IdentityConstant idClz) {
        if (getAccess() == Access.PUBLIC) {
            return true;
        }

        for (MethodBody body : m_aBody) {
            if (body.getIdentity().getClassIdentity().isNestMateOf(idClz)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return true iff this MethodInfo represents an "@Auto" auto-conversion method
     */
    public boolean isAuto() {
        return getHead().isAuto();
    }

    /**
     * @return true iff this MethodInfo represents an "@Op" operator method
     */
    public boolean isOp() {
        return getHead().isOp();
    }

    /**
     * @return true iff this MethodInfo represents the specified "@Op" operator method
     */
    public boolean isOp(String sName, String sOp, int cParams) {
        return getHead().isOp(sName, sOp, cParams);
    }

    /**
     * @return the current rank
     */
    public int getRank() {
        return f_nRank;
    }

    /**
     * @return the ConstantPool
     */
    private ConstantPool pool() {
        return ConstantPool.getCurrentPool();
    }

    // ----- JIT support ---------------------------------------------------------------------------

    /**
     * @return the identity of the method to be used by the JIT compiler
     */
    public MethodConstant getJitIdentity() {
        return getJitIdentity(m_aBody, 0);
    }

    /**
     * @return the identity of the method to be used by the JIT compiler, starting at the specified
     *         position in the method chain
     */
    public static MethodConstant getJitIdentity(MethodBody[] aBody, int iBody) {
        // for methods   -  get the body which is the closest to the tail with the same signature;
        //                  ignore implicits (unless it's the only body) and caps
        // for functions -  get the body which is the closest to the head
        MethodConstant    id  = null;
        SignatureConstant sig = null;
        for (int cBodies = aBody.length; iBody < cBodies; iBody++) {
            MethodBody     body = aBody[iBody];
            Implementation impl = body.getImplementation();
            if (impl == Implementation.Capped) {
                // the cap is never the JIT identity; go lower
                continue;
            }
            if (id == null) {
                id = body.getIdentity();
                if (body.isFunction() || body.isVirtualConstructor()) {
                    break;
                }
                sig = body.getSignature();
            } else if (body.getImplementation() == Implementation.FromInto
                    || body.getImplementation() == Implementation.Implicit) {
                // ignore
            } else if (isJitEquivalent(body.getSignature(), sig)) {
                id = body.getIdentity();
            } else {
                break;
            }
        }
        return id;
    }

    private static boolean isJitEquivalent(SignatureConstant sig1, SignatureConstant sig2) {
        return sig1.equals(sig2);
    }

    /**
     * Ensure a unique name for this method at the specified TypeSystem.
     */
    public String ensureJitMethodName(TypeSystem ts) {
        String name = getJitIdentity().ensureJitMethodName(ts);
        return isDelegating()
            ? name + Builder.DELEGATE
            : name;
    }

    /**
     * @return the JitMethodDesc for this method within the builder's type
     */
    public JitMethodDesc getJitDesc(Builder builder) {
        return getJitDesc(builder, builder.getThisType());
    }

    /**
     * @return the JitMethodDesc for this method within the specified container type
     */
    public JitMethodDesc getJitDesc(Builder builder, TypeConstant typeContainer) {
        ConstantPool pool = builder.pool();
        if (typeContainer.isA(pool.typeRef()) &&
                builder.typeSystem.findReservedJitName(getJitIdentity()) != null) {
            // all Ref and Var specializations share the native interfaces' erased signatures
            TypeConstant typeBase = typeContainer.isA(pool.typeVar())
                    ? pool.typeVar()
                    : pool.typeRef();
            TypeInfo   infoBase     = typeBase.ensureTypeInfo();
            MethodInfo methodNative = infoBase.getMethodById(infoBase.findMethods(
                    getJitIdentity().getName(), getSignature().getParamCount(), MethodKind.Method).
                    iterator().next());

            return methodNative.computeJitDesc(builder, typeBase);
        }

        return computeJitDesc(builder, typeContainer);
    }

    private JitMethodDesc computeJitDesc(Builder builder, TypeConstant typeContainer) {
        MethodBody head = getHead();
        return switch (head.getImplementation()) {
            case Capped -> {
                // TODO CP: quite unexpectedly we produce a capped cap:
                // void construct(this:class(Duplicable))
                //    [0] maps.HashMap.construct(this:class(Duplicable)) {sig=void construct(this:class(Duplicable)), impl=Capped, target=void construct(this:class(HashMap)<Int, Object>)}
                //    [1] maps.HasherMap.construct(this:class(Duplicable)) {sig=void construct(this:class(Duplicable)), impl=Capped, target=void construct(this:class(ecstasy:maps.HasherMap)<Int, Object>)}
                //    [*] Duplicable.construct(this:class(Duplicable)) {sig=void construct(this:class(Duplicable)), impl=Declared}

                // successive subclasses can cap the same declaration more than once;
                // retain its wider signature by skipping all synthetic caps
                MethodBody[] aBody = getChain();
                int          iBody = 1;
                while (aBody[iBody].getImplementation() == Implementation.Capped) {
                    iBody++;
                }
                MethodBody target = aBody[iBody];
                if (target.getImplementation() != Implementation.Delegating ||
                        target.getMethodStructure() != null) {
                    yield target.getJitDesc(builder, typeContainer);
                }

                TypeInfo        infoType = typeContainer.ensureTypeInfo();
                MethodStructure method   = getTopmostMethodStructure(infoType);

                // a capped chain can redirect through a synthetic delegating body with no
                // MethodStructure; its signature is nevertheless fully resolved and belongs to
                // the capped method, while the narrowing method supplies its classification and
                // default-parameter count
                SignatureConstant sig = getSignature();
                yield JitMethodDesc.of(builder, typeContainer, JitMethodDesc.flagsFor(method),
                        sig.getRawParams(), sig.getRawReturns(),
                        method.getTypeParamCount() + getRequiredParamCount(infoType));
            }

            case Delegating -> {
                // there could be multiple delegates; take the first "real" one
                for (MethodBody body : getChain()) {
                    if (body.getImplementation() != Implementation.Delegating) {
                        yield body.getJitDesc(builder, typeContainer);
                    }
                }
                throw new IllegalStateException();
            }

            default -> head.getJitDesc(builder, typeContainer);
        };
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int hashCode() {
        return getSignature().hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }

        if (!(obj instanceof MethodInfo that)) {
            return false;
        }

        return Arrays.equals(this.m_aBody, that.m_aBody);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        if (isOp()) {
            sb.append("@Op ");
        }
        sb.append(getSignature().getValueString());

        int i = 0;
        for (MethodBody body : m_aBody) {
            sb.append("\n    [")
              .append(body.isConcrete() ? String.valueOf(i++) : "*")
              .append("] ")
              .append(body);
        }
        return sb.toString();
    }

    // ----- constants and fields ------------------------------------------------------------------

    /**
     * Rank comparator for {@code Map.Entry<MethodConstant, MethodInfo>} objects.
     */
    public static final Comparator<Map.Entry<MethodConstant, MethodInfo>> RANKER =
            Comparator.comparingInt(e -> e.getValue().getRank());

    /**
     * The method chain.
     */
    private final MethodBody[] m_aBody;

    /**
     * The TypeInfo that contains this MethodInfo, or null while the MethodInfo is being assembled.
     */
    private TypeInfo m_infoType;

    /**
     * This value represents a relative order of method's appearance in the containing class. It's
     * used only to preserve a natural (in the order of introduction) enumeration of methods by the
     * reflection API (e.g. Type.methods, Type.multimethods).
     */
    private final int f_nRank;

    /**
     * The "optimized" (resolved) method chain.
     */
    private transient MethodBody[] m_aBodyResolved;
}
