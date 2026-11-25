package org.xvm.asm.constants;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import java.util.function.Consumer;

import org.xvm.asm.Annotation;
import org.xvm.asm.ClassStructure;
import org.xvm.asm.ComponentResolver.ResolutionCollector;
import org.xvm.asm.ComponentResolver.ResolutionResult;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.GenericTypeResolver;
import org.xvm.asm.PropertyStructure;

import org.xvm.compiler.Compiler;

import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.TypeSystem;

import org.xvm.runtime.ClassTemplate;
import org.xvm.runtime.Container;

import org.xvm.util.Hash;
import org.xvm.util.ListMap;
import org.xvm.util.Severity;

import static org.xvm.util.Handy.readIndex;
import static org.xvm.util.Handy.writeMagnitude;

/**
 * A synthetic TypeConstant that represents a custom property; for example:
 *
 * <pre><code>
 * class Outer
 *     {
 *     &#64;Lazy String prop.calc()
 *         {
 *         return "hello";
 *     }
 *     static void test()
 *         {
 *         Outer o = new Outer();
 *         Ref&lt;String> ref = o.&amp;p;
 *         ...
 *     }
 * }
 * </code></pre>
 *
 * The run-time type of the variable ref above is {@code PropertyClassType(T1, "prop")}, where T1
 * is TerminalTypeConstant(Outer).
 */
public class PropertyClassTypeConstant
        extends AbstractDependantTypeConstant {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct a constant whose value is a data type.
     *
     * @param pool        the ConstantPool that will contain this Constant
     * @param typeParent  the parent's type
     * @param idProp      the property id
     */
    public PropertyClassTypeConstant(ConstantPool pool, TypeConstant typeParent, PropertyConstant idProp) {
        this(pool, typeParent, idProp, false);
    }

    /**
     * Internal constructor.
     */
    private PropertyClassTypeConstant(ConstantPool pool, TypeConstant typeParent,
                                      PropertyConstant idProp, boolean fNativeRebase) {
        super(pool, typeParent);

        // unlike VirtualChildConstant, it's never unresolved
        if (typeParent.containsUnresolved()) {
            throw new IllegalArgumentException("parent must be a resolved type");
        }
        if (idProp == null) {
            throw new IllegalArgumentException("property is required");
        }

        m_idProp        = idProp;
        f_fNativeRebase = fNativeRebase;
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
    public PropertyClassTypeConstant(ConstantPool pool, Format format, DataInput in)
            throws IOException {
        super(pool, format, in);

        m_iProp         = readIndex(in);
        f_fNativeRebase = false;
    }

    @Override
    protected void resolveConstants() {
        super.resolveConstants();

        m_idProp = getConstantPool().getConstant(m_iProp, PropertyConstant.class);
    }

    /**
     * @return the property id
     */
    public PropertyConstant getProperty() {
        return m_idProp;
    }

    /**
     * @return the PropertyInfo associated with this type
     */
    public PropertyInfo getPropertyInfo() {
        PropertyInfo info = m_info;
        if (info == null) {
            TypeConstant typeParent = m_typeParent;
            if (typeParent.isSingleDefiningConstant() && !typeParent.isFormalType()) {
                typeParent = typeParent.ensureAccess(Access.PRIVATE);
            }
            m_info = info = typeParent.ensureTypeInfo().findProperty(m_idProp);
            assert info != null;
        }
        return info;
    }

    /**
     * @return the property ref type
     */
    public TypeConstant getRefType() {
        PropertyInfo info = getPropertyInfo();
        TypeConstant type = info.getBaseRefType();

        return f_fNativeRebase
                ? info.getType().asNativeRef(getConstantPool(), info.isVar())
                        .adoptAnnotations(getConstantPool(), type)
                : type;
    }

    /**
     * @return the runtime-only property type based on the native Ref/Var implementation
     */
    public PropertyClassTypeConstant asNativeRebase() {
        return f_fNativeRebase
                ? this
                : getConstantPool().register(new PropertyClassTypeConstant(
                        getConstantPool(), m_typeParent, m_idProp, true));
    }

    /**
     * @return the property type based on the ordinary Ref/Var interface
     */
    public PropertyClassTypeConstant asStandardRef() {
        return f_fNativeRebase
                ? getConstantPool().register(new PropertyClassTypeConstant(
                        getConstantPool(), m_typeParent, m_idProp, false))
                : this;
    }

    /**
     * @return true iff the property type is a "native rebase" (runtime only)
     */
    boolean isNativeRebase() {
        return f_fNativeRebase;
    }

    // ----- TypeConstant methods ------------------------------------------------------------------

    @Override
    public boolean isShared(ConstantPool poolOther) {
        return super.isShared(poolOther) && m_idProp.isShared(poolOther);
    }

    @Override
    public int getMaxParamsCount() {
        return 0;
    }

    @Override
    public Constant getDefiningConstant() {
        return getPropertyInfo().getIdentity();
    }

    @Override
    protected TypeConstant cloneSingle(ConstantPool pool, TypeConstant type) {
        PropertyClassTypeConstant typeClone = (PropertyClassTypeConstant)
                pool.ensurePropertyClassTypeConstant(type, m_idProp);
        return f_fNativeRebase ? typeClone.asNativeRebase() : typeClone;
    }

    @Override
    public ResolutionResult resolveContributedName(
            String sName, Access access, MethodConstant idMethod, ResolutionCollector collector) {
        return ResolutionResult.UNKNOWN;
    }

    @Override
    public TypeConstant resolveTypedefs() {
        return this;
    }

    @Override
    public TypeConstant resolveGenerics(ConstantPool pool, GenericTypeResolver resolver) {
        return this;
    }

    @Override
    public TypeConstant resolveFormalType(FormalConstant constFormal) {
        if (constFormal.getFormat() == Format.Property) {
            // ideally we need to check if the property's namespace aligns
            TypeConstant typeResolved = getRefType().resolveFormalType(constFormal);
            return typeResolved == null
                    ? getParentType().resolveFormalType(constFormal)
                    : typeResolved;
        }
        return null;

    }

    @Override
    public TypeConstant adoptParameters(ConstantPool pool, TypeConstant[] atypeParams) {
        return this;
    }

    @Override
    public TypeConstant[] collectGenericParameters() {
        // property class type is not formalizable
        return null;
    }

    @Override
    public boolean extendsClass(IdentityConstant constClass) {
        PropertyConstant idProp = (PropertyConstant) getDefiningConstant();
        return idProp.getType().extendsClass(constClass);
    }

    @Override
    public Category getCategory() {
        return Category.OTHER;
    }

    @Override
    public boolean isSingleUnderlyingClass(boolean fAllowInterface) {
        return false;
    }

    @Override
    public boolean containsGenericParam(String sName) {
        return "Referent".equals(sName)
            || m_typeParent.containsGenericParam(sName);
    }

    @Override
    protected TypeConstant getGenericParamType(String sName, List<TypeConstant> listParams) {
        TypeConstant type = "Referent".equals(sName) && listParams.isEmpty()
                ? m_idProp.getType()
                : null;
        return type == null
                // the passed in list represents the "child" and should not be used by the parent
                ? m_typeParent.getGenericParamType(sName, Collections.emptyList())
                : type.containsGenericType(true)
                    ? type.resolveGenerics(getConstantPool(), m_typeParent)
                    : type;
    }

    @Override
    public boolean isConst() {
        return false;
    }

    @Override
    protected Relation calculateRelationToLeft(TypeConstant typeLeft) {
        return getRefType().calculateRelationToLeft(typeLeft);
    }

    @Override
    protected Relation calculateRelationToRight(TypeConstant typeRight) {
        return getRefType().calculateRelationToRight(typeRight);
    }

    @Override
    public boolean containsSubstitutableMethod(SignatureConstant signature, Access access,
                                               boolean fFunction, List<TypeConstant> listParams) {
        return getRefType().containsSubstitutableMethod(signature, access, fFunction, listParams);
    }

    @Override
    protected Usage checkConsumption(String sTypeName, Access access, List<TypeConstant> listParams) {
        return Usage.NO;
    }

    @Override
    protected Usage checkProduction(String sTypeName, Access access, List<TypeConstant> listParams) {
        return Usage.NO;
    }

    // ----- TypeInfo support ----------------------------------------------------------------------

    /**
     * @return the private TypeInfo for this property class
     */
    protected TypeInfo buildPrivateInfo(ErrorListener errs) {
        ConstantPool   pool     = getConstantPool();
        int            cInvals  = pool.getInvalidationCount();
        PropertyInfo   infoProp = getPropertyInfo();
        PropertyBody[] aBody    = infoProp.getPropertyBodies();

        Map<Object          , ParamInfo   > mapTypeParams  = new HashMap<>();
        Map<PropertyConstant, PropertyInfo> mapProps       = new HashMap<>();
        Map<MethodConstant  , MethodInfo  > mapMethods     = new HashMap<>();
        Map<Object          , PropertyInfo> mapVirtProps   = new HashMap<>();
        Map<Object          , MethodInfo  > mapVirtMethods = new ListMap<>();
        ListMap<String      , ChildInfo   > mapChildren    = new ListMap<>();

        TypeInfo         infoBase = null;
        IdentityConstant idBase   = null;
        TypeConstant     typeBase = null;
        for (int i = aBody.length - 1; i >= 0; i--) {
            PropertyBody body = aBody[i];

            if (i != 0 && body.getExistence() != MethodBody.Existence.Class) {
                continue;
            }

            if (infoBase == null) {
                TypeConstant typeRef = getRefType().removeAutoNarrowing();

                typeBase = pool.ensureAccessTypeConstant(typeRef, Access.PROTECTED);
                infoBase = typeBase.ensureTypeInfoInternal(errs);
                if (!isComplete(infoBase)) {
                    return null;
                }
                idBase = (IdentityConstant) typeRef.getDefiningConstant();

                mapTypeParams .putAll(infoBase.getTypeParams());
                mapProps      .putAll(infoBase.getProperties());
                mapMethods    .putAll(infoBase.getMethods());
                mapVirtProps  .putAll(infoBase.getVirtProperties());
                mapVirtMethods.putAll(infoBase.getVirtMethods());
            }

            TypeConstant                        typeContrib;
            Map<PropertyConstant, PropertyInfo> mapContribProps;
            Map<MethodConstant  , MethodInfo  > mapContribMethods;
            ListMap<String      , ChildInfo   > mapContribChildren;

            boolean fSelf = i == 0;
            if (fSelf) {
                typeContrib        = this;
                mapContribProps    = new HashMap<>();
                mapContribMethods  = new HashMap<>();
                mapContribChildren = new ListMap<>();

                ArrayList<PropertyConstant> listExplode = new ArrayList<>();
                PropertyStructure           structProp  = infoProp.getHead().getStructure();

                // collect the property's own members as ordinary Ref/Var declarations
                IdentityConstant idRef = idBase instanceof NativeRebaseConstant idNative
                        ? idNative.getClassConstant()
                        : idBase;
                collectChildInfo(idRef, false, structProp, mapTypeParams, mapContribProps,
                        mapContribMethods, mapContribChildren, listExplode, mapVirtProps, 0, 0, errs);

                for (PropertyConstant idProp : listExplode) {
                    PropertyInfo propExplode = mapContribProps.remove(idProp);
                    assert propExplode != null;

                    PropertyConstant idReplace = pool.ensurePropertyConstant(idBase, idProp.getName());
                    propExplode = layerOnProp(idBase, ContribSource.Self, null, mapProps,
                            mapVirtProps, typeContrib, idReplace, propExplode, errs);

                    if (idBase.getComponent() instanceof ClassStructure clzBase &&
                            !explodeProperty(idBase, clzBase, idReplace, propExplode, mapProps,
                                    mapVirtProps, mapMethods, mapVirtMethods, errs)) {
                        return null;
                    }
                }

                if (mapContribProps.isEmpty() && mapContribMethods.isEmpty() &&
                        mapContribChildren.isEmpty()) {
                    // nothing has been added
                    continue;
                }

                if (!mapContribProps.isEmpty()) {
                    // process properties by moving them to the base ref level
                    Map<PropertyConstant, PropertyInfo> mapContrib = new HashMap<>(mapContribProps.size());
                    for (Map.Entry<PropertyConstant, PropertyInfo> entry : mapContribProps.entrySet()) {
                        PropertyConstant idContrib = entry.getKey();
                        PropertyConstant idReplace = pool.ensurePropertyConstant(idBase, idContrib.getName());
                        mapContrib.put(idReplace, entry.getValue());
                    }
                    mapContribProps = mapContrib;
                }

                if (!mapContribMethods.isEmpty()) {
                    // process methods by moving them to the base ref level
                    Map<MethodConstant, MethodInfo> mapContrib = new HashMap<>(mapContribMethods.size());
                    for (Map.Entry<MethodConstant, MethodInfo> entry : mapContribMethods.entrySet()) {
                        MethodConstant idContrib = entry.getKey();
                        MethodConstant idReplace = pool.ensureMethodConstant(idBase, idContrib.getSignature());
                        mapContrib.put(idReplace, entry.getValue());
                    }
                    mapContribMethods = mapContrib;
                }
            } else {
                typeContrib = body.getIdentity().getRefType(null);
                if (!(typeContrib instanceof PropertyClassTypeConstant)) {
                    continue;
                }
                TypeInfo infoContrib = typeContrib.ensureTypeInfoInternal(errs);
                if (!isComplete(infoContrib)) {
                    return null;
                }

                mapContribProps    = infoContrib.getProperties();
                mapContribMethods  = infoContrib.getMethods();
                mapContribChildren = infoContrib.getChildInfosByName();
            }

            if (!mapContribProps.isEmpty()) {
// TODO is there ever a ContribSource for annotations, mixins, conditional mixins, ...
                layerOnProps(idBase, fSelf ? ContribSource.Self : ContribSource.Regular, null,
                        mapProps, mapVirtProps, typeContrib, mapContribProps, errs);
            }

            if (!mapContribMethods.isEmpty()) {
// TODO is there ever a ContribSource for annotations, mixins, conditional mixins, ...
                layerOnMethods(idBase, fSelf ? ContribSource.Self : ContribSource.Regular, null,
                        mapMethods, mapVirtMethods, null, mapContribMethods, errs);
            }

            if (!mapContribChildren.isEmpty()) {
                // TODO process children
                log(errs, Severity.WARNING, Compiler.NOT_IMPLEMENTED,
                        "TypeInfo generation for {\"" + mapContribChildren.keySet() + "\"} on " + idBase);
            }
        }

        return new TypeInfoReal(ensureAccess(Access.PRIVATE), cInvals, infoBase.getClassStructure(),
                idBase.getNestedDepth() + 1, false, mapTypeParams,
                Annotation.NO_ANNOTATIONS, infoBase.getMixinAnnotations(), typeBase, null, null,
                infoBase.getContributionList(), infoBase.getClassChain(), infoBase.getDefaultChain(),
                mapProps, mapMethods, mapVirtProps, mapVirtMethods, mapChildren,
                null, TypeInfo.Progress.Complete);
    }

    // ----- JIT support ---------------------------------------------------------------------------

    @Override
    public ModuleConstant peekJitModuleOwner() {
        ModuleConstant module1 = getParentType().peekJitModuleOwner();
        ModuleConstant module2 = m_idProp.getModuleConstant();
        return module1 == module2 ? module1 : null;
    }

    @Override
    public Set<ModuleConstant> collectJitModuleOwners(Set<ModuleConstant> modules) {
        getParentType().collectJitModuleOwners(modules);
        modules.add(m_idProp.getModuleConstant());
        return modules;
    }

    @Override
    protected JitInfo buildJitInfo(ModuleLoader loader) {
        return new JitInfo(loader, this, true);
    }

    @Override
    protected String computeJccName(JitInfo jitInfo) {
        return isNativeRebase()
                ? jitInfo.jicName()
                : getRefType().getJitCCName(jitInfo.typeSystem());
    }

    @Override
    protected String computeJicName(JitInfo jitInfo) {
        ModuleLoader  loader = jitInfo.loader();
        TypeConstant  type   = loader.module.getConstantPool().register(asStandardRef());
        StringBuilder name   = new StringBuilder(getProperty().getClassJitName(loader.typeSystem));
        TypeSystem.appendJitSuffix(name, type.getPosition());
        return loader.prefix + TypeSystem.escapeJitName(name.toString(), true);
    }

    @Override
    protected String computeJImplName(JitInfo jitInfo) {
        return jitInfo.jicName();
    }

    @Override
    public boolean isJitPrimitiveL2Specialized(TypeSystem ts) {
        return getRefType().isJitPrimitiveL2Specialized(ts);
    }

    @Override
    public boolean isJitAnnotatedRef(TypeSystem ts) {
        return getRefType().isJitAnnotatedRef(ts);
    }

    @Override
    public boolean isJitImplInterface(TypeSystem ts) {
        return false;
    }

    // ----- run-time support ----------------------------------------------------------------------

    @Override
    public ClassTemplate getTemplate(Container container) {
        return getRefType().getTemplate(container);
    }

    // ----- Constant methods ----------------------------------------------------------------------

    @Override
    public Format getFormat() {
        return Format.PropertyClassType;
    }

    @Override
    public void forEachUnderlying(Consumer<Constant> visitor) {
        super.forEachUnderlying(visitor);

        visitor.accept(m_idProp);
    }

    @Override
    protected int compareDetails(Constant obj) {
        int n = super.compareDetails(obj);
        if (n == 0) {
            if (!(obj instanceof PropertyClassTypeConstant that)) {
                return -1;
            }

            n = this.m_idProp.compareTo(that.m_idProp);
            if (n == 0) {
                n = Boolean.compare(this.f_fNativeRebase, that.f_fNativeRebase);
            }
        }
        return n;
    }

    @Override
    public String getValueString() {
        return getRefType().getValueString();
    }

    // ----- XvmStructure methods ------------------------------------------------------------------

    @Override
    protected void registerConstants(ConstantPool pool) {
        super.registerConstants(pool);

        m_idProp = pool.register(m_idProp);
    }

    @Override
    protected void assemble(DataOutput out)
            throws IOException {
        if (f_fNativeRebase) {
            throw new IllegalStateException("Native property class types cannot be serialized");
        }
        super.assemble(out);

        writeMagnitude(out, m_idProp.getPosition());
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    protected int computeHashCode() {
        return Hash.of(m_typeParent,
               Hash.of(m_idProp,
               Hash.of(f_fNativeRebase)));
    }

    // ----- data fields ---------------------------------------------------------------------------

    /**
     * The PropertyConstant representing the property.
     */
    protected PropertyConstant m_idProp;

    /**
     * During disassembly, this holds the index of the PropertyConstant.
     */
    private transient int m_iProp;

    /**
     * Cached property info.
     */
    private transient PropertyInfo m_info;

    /**
     * Indicates that the property type uses the native Ref/Var implementation at runtime.
     */
    private final transient boolean f_fNativeRebase;
}
