package org.xvm.javajit;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;

import java.lang.constant.ClassDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.MethodTypeDesc;

import java.math.BigInteger;

import java.util.Collection;

import java.util.function.Consumer;

import org.xvm.asm.Component.Contribution;
import org.xvm.asm.Component.Format;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Constants.Access;
import org.xvm.asm.GenericTypeResolver;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.*;
import org.xvm.asm.constants.MethodBody.Implementation;

import org.xvm.javajit.TypeSystem.Artifact;
import org.xvm.javajit.TypeSystem.ClassfileShape;

import org.xvm.javajit.builders.AnnotationHelper;
import org.xvm.javajit.builders.PropertyHosting;
import org.xvm.javajit.builders.VirtualChildBuilder;

import org.xvm.javajit.registers.ExtendedSlot;
import org.xvm.javajit.registers.MultiSlot;
import org.xvm.javajit.registers.SingleSlot;

import org.xvm.type.Decimal128;
import org.xvm.type.Decimal32;
import org.xvm.type.Decimal64;

import org.xvm.util.PackedInteger;

import static java.lang.constant.ConstantDescs.CD_MethodHandle;
import static java.lang.constant.ConstantDescs.CD_Throwable;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_byte;
import static java.lang.constant.ConstantDescs.CD_double;
import static java.lang.constant.ConstantDescs.CD_float;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;
import static java.lang.constant.ConstantDescs.CD_short;
import static java.lang.constant.ConstantDescs.CD_void;
import static java.lang.constant.ConstantDescs.INIT_NAME;

import static org.xvm.asm.Constant.Format.Int128;
import static org.xvm.asm.Constant.Format.Tuple;

import static org.xvm.javajit.JitFlavor.AlwaysNull;
import static org.xvm.javajit.JitFlavor.NullableXvmPrimitive;
import static org.xvm.javajit.JitFlavor.XvmPrimitive;
import static org.xvm.javajit.JitFlavor.Primitive;
import static org.xvm.javajit.JitFlavor.Specific;

import static org.xvm.javajit.TypeSystem.addJitSuffix;

/**
 * Base class for JIT class builders.
 */
public abstract class Builder {
    public Builder(TypeSystem typeSystem, Artifact art) {
        this.typeSystem = typeSystem;
        this.art        = art;
    }

    public final TypeSystem typeSystem;
    public final Artifact   art;

    /**
     * Constant synchronous calling-convention flags.
     **/
    public static final int ASYNC_FALSE = -1;
    public static final int ASYNC_TRUE  = -2;

    /**
     * Assemble the java class for the "impl" shape.
     */
    public void build(ClassBuilder classBuilder) {
        throw new UnsupportedOperationException("assemble: " + art);
    }

    /**
     * Assemble the java class for the "class" shape.
     */
    public void buildClassOfClass(ClassBuilder classBuilder) {
        throw new UnsupportedOperationException();
    }

    /**
     * Assemble the Java interface that represents static abstract functions or virtual-child
     * constructors as instance methods on the class-of-class.
     */
    public void buildFunkyInterface(ClassBuilder classBuilder) {
        throw new UnsupportedOperationException();
    }

    /**
     * @return TypeConstant for "this" type
     */
    public TypeConstant getThisType() {
        return art.type();
    }

    /**
     * Obtain the JVM receiver descriptor for a generated Ecstasy body.
     */
    public ClassDesc getThisCD(BuildContext bctx) {
        return art.CD();
    }

    /**
     * Compute the type supplying the Java superclass implementation.
     */
    public TypeConstant getSuperType() {
        return getThisType().ensureTypeInfo().getExtends();
    }

    /**
     * Compute the ClassDesc for the super class of the class built by this builder.
     */
    public ClassDesc getSuperCD() {
        TypeConstant thisType  = getThisType();
        TypeConstant superType = getSuperType();
        return superType == null
                ? thisType.isConst() ? CD_nConst : CD_nObject
                : getImplDesc(superType);
    }

    /**
     * @return true iff the property's Ref annotations are implemented on its containing class
     */
    public boolean isHostedProperty(PropertyInfo property) {
        return property.isJitRefAnnotated() && !property.isJitInflated();
    }

    /**
     * Resolve a CONSTR_* call target after its declaring contribution and JIT name have been
     * selected.
     *
     * <p>While trivial for simple classes, this becomes more complex for virtual children.
     */
    public JitCallDesc resolveConstructorCall(MethodInfo constructor, TypeConstant targetType,
                                              ClassDesc targetCD, String name) {
        return JitCallDesc.static_(targetCD, name, constructor.getJitDesc(this, targetType), false);
    }

    /**
     * Obtain the call descriptor to be used by super calls from the specified method context.
     */
    public JitCallDesc resolveSuperCall(BuildContext bctx) {
        int        depth = bctx.callDepth + 1;
        MethodBody body  = bctx.callChain[depth];

        if (body.getImplementation() == Implementation.Field) {
            return ensureFieldAccessor(body);
        }

        MethodConstant   methodId = body.getIdentity();
        IdentityConstant owner    = methodId.getNamespace();
        ClassDesc        cd;
        String           methodName;
        boolean          isIface;

        // super() always targets this, so check the caller's format
        Format format = owner.getComponent().getFormat();
        if (isEmbedded(format) || format == Format.INTERFACE && !getThisType().isInterfaceType()) {
            // a class routes interface super calls through its superclass or a synthetic body
            TypeConstant superType = getSuperType();
            if (superType != null) {
                TypeInfo   superInfo   = superType.ensureAccess(Access.PRIVATE).ensureTypeInfo();
                MethodInfo superMethod = superInfo.getMethodById(methodId);

                if (superMethod != null && superMethod.getIdentity().getNamespace().equals(owner)) {
                    // superclass implementation belongs to the required owner - use invokespecial
                    return JitCallDesc.special(getSuperCD(),
                            superMethod.ensureJitMethodName(typeSystem),
                            superMethod.getJitDesc(this, superType), false);
                }
            }

            // we need to generate a synthetic super
            cd         = getThisCD(bctx);
            isIface    = false;
            methodName = bctx.propertyHosting instanceof PropertyHosting hosting
                    ? hosting.methodName(MethodInfo.getJitIdentity(bctx.callChain, 0))
                    : MethodInfo.getJitIdentity(bctx.callChain, 0).ensureJitMethodName(typeSystem);
            methodName = addJitSuffix(methodName, depth);
            bctx.buildSuper(methodName, depth);
        } else {
            TypeConstant type = bctx.isSpecialized
                    ? owner.getFormalType().resolveGenerics(pool(), bctx.thisType)
                    : owner.getType();

            cd         = getCCDesc(type);
            isIface    = type.isJitCCInterface(typeSystem);
            methodName = MethodInfo.getJitIdentity(bctx.callChain, depth).ensureJitMethodName(typeSystem);
        }
        return JitCallDesc.special(cd, methodName,
                body.getJitDesc(this, bctx.getMethodTargetType()), isIface);
    }

    /**
     * Resolve a private child method to its detached body on the declaring child's Impl class if
     * applicable.
     *
     * @return the detached-body call descriptor, or null if the receiver is not a virtual child
     *         class or the method is not a private instance method declared directly on a class
     */
    public JitCallDesc resolvePrivateDetachedCall(MethodInfo method, TypeConstant receiverType) {
        if (receiverType.isVirtualChildClass() &&
                !method.isFunction() && !method.isCtorOrValidator()) {

            MethodBody head = method.getHead();
            if (head.getIdentity().getNamespace() instanceof ClassConstant &&
                    head.getMethodStructure() instanceof MethodStructure structure &&
                    structure.getAccess() == Access.PRIVATE) {

                return VirtualChildBuilder.resolveChildMethodCall(this, head, receiverType);
            }
        }
        return null;
    }

    /**
     * Ensure the backing-field target used by an accessor super call.
     *
     * @param body  the Field implementation of a property getter or setter
     *
     * @return the call descriptor for accessing the backing field without re-entering
     *         the custom accessor
     */
    public JitCallDesc ensureFieldAccessor(MethodBody body) {
        throw new UnsupportedOperationException("Field super: " + body);
    }

    /**
     * Load a backing field without invoking an Ecstasy property getter. Virtual-child contracts
     * expose raw accessors because the declaring JIC need not be a Java ancestor of the receiver.
     */
    public void loadField(CodeBuilder code, TypeConstant owner, String name, ClassDesc cd) {
        if (shouldInvokeFieldAccessor(owner)) {
            code.invokeinterface(getCCDesc(owner), FieldGet + name, md(cd));
        } else {
            code.getfield(getImplDesc(owner), name, cd);
        }
    }

    /**
     * Store a backing field without invoking an Ecstasy property setter or its mutability check.
     */
    public void storeField(CodeBuilder code, TypeConstant owner, String name, ClassDesc cd) {
        if (shouldInvokeFieldAccessor(owner)) {
            code.invokeinterface(getCCDesc(owner), FieldSet + name, md(CD_void, cd));
        } else {
            code.putfield(getImplDesc(owner), name, cd);
        }
    }

    /**
     * @return true iff backing fields owned by the specified type should be accessed through
     *         synthetic virtual calls instead of JVM getfield/putfield instructions
     */
    protected boolean shouldInvokeFieldAccessor(TypeConstant owner) {
        return owner.isDerivedVirtualChildClass();
    }

    /**
     * @return true iff the code for the specified method or property accessors should be generated
     *         inside this class
     */
    public boolean shouldGenerate(IdentityConstant id) {
        IdentityConstant containerId = id instanceof PropertyConstant
                ? id.getClassIdentity()
                : id.getNamespace();

        IdentityConstant thisId = (IdentityConstant) getThisType().getDefiningConstant();
        return containerId.equals(thisId) || isEmbedded(containerId.getComponent().getFormat());
    }

    /**
     * Add the Java interfaces contributed by Ecstasy annotations and type composition clauses.
     *
     * @param isInterface  true iff the generated Java artifact is an interface
     */
    protected void addContributionInterfaces(TypeInfo typeInfo, Collection<ClassDesc> interfaces,
                                             boolean isInterface) {
        for (Contribution contrib : typeInfo.getContributionList()) {
            TypeConstant contribType = contrib.getTypeConstant().removeAccess();

            if (!shouldAddInterface(contribType)) {
                continue;
            }

            switch (contrib.getComposition()) {
                case Extends: {
                    if (isInterface) {
                        interfaces.add(isEmbedded(contribType.getExplicitClassFormat())
                            ? getCCDesc(contribType)
                            : ClassDesc.of(TypeSystem.pureInterface(getCCName(contribType))));
                    }
                    break;
                }

                case Annotation, Delegates, Implements, Incorporates:
                    interfaces.add(getCCDesc(contribType));
                    break;

                case Into:
                    if (isInterface && contribType.isJitCCInterface(typeSystem)) {
                        interfaces.add(getCCDesc(contribType));
                    }
                    break;
            }
        }
    }

    /**
     * @return true iff we should add the specified type to the list of interfaces
     *         implemented/extended by this class
     */
    protected boolean shouldAddInterface(TypeConstant type) {
        // ignore "implements Object" for classes and "implements Comparable" for everyone
        return (getThisType().isInterfaceType() || !type.equals(pool().typeObject()))
                && !type.equals(pool().typeComparable());
    }

    /**
     * Declare the standard and optimized abstract method signatures.
     */
    protected void addAbstractMethod(ClassBuilder classBuilder, String name, JitMethodDesc jmd) {
        int flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT;

        classBuilder.withMethod(name, jmd.standardMD, flags, _ -> {});
        if (jmd.isOptimized) {
            classBuilder.withMethod(name + OPT, jmd.optimizedMD, flags, _ -> {});
        }
    }

    // ----- helper methods ------------------------------------------------------------------------

    /**
     * @return the ConstantPool used by this {@link Builder}.
     */
    public ConstantPool pool() {
        return typeSystem.pool();
    }

    /**
     * Obtain the ClassDesc that represents the "JIT Call Class Name" for this type.
     */
    public ClassDesc getCCDesc(TypeConstant type) {
        return type.getJitCCDesc(typeSystem);
    }

    /**
     * Obtain the ClassDesc that represents the "JIT Instance Class Name" for this type.
     */
    public ClassDesc getICDesc(TypeConstant type) {
        return type.getJitICDesc(typeSystem);
    }

    /**
     * Obtain the ClassDesc that represents the specified type's implementation (Impl) shape.
     */
    public ClassDesc getImplDesc(TypeConstant type) {
        return type.getJitImplDesc(typeSystem);
    }

    /**
     * Obtain the ClassDesc that represents the Pure interface corresponding to the specified type's
     * Impl shape.
     */
    public ClassDesc getPureImplDesc(TypeConstant type) {
        return ClassDesc.of(TypeSystem.pureInterface(type.getJitImplName(typeSystem)));
    }

    /**
     * Obtain a unique Java class that represents a "JIT Call Class Name" for the specified type in
     * this builder's TypeSystem.
     *
     * @see "doc/jit_class_names.txt"
     */
    public String getCCName(TypeConstant type) {
        return type.getJitCCName(typeSystem);
    }

    /**
     * Obtain a unique Java class that represents a "JIT Instance Class Name" for the specified type
     * in this builder's TypeSystem.
     *
     * @see "doc/jit_class_names.txt"
     */
    public String getICName(TypeConstant type) {
        return type.getJitICName(typeSystem);
    }

    /**
     * Generate a load of the specified TypeConstant, without performing any formal type resolution.
     * In other words, if this Builder is building {@code List<Int>} and this method is told to load
     * the TypeConstant for {@code Array<Element>}, then it will load the TypeConstant
     * {@code Array<Element>}.
     *
     * <p>This method never resolves formal types.
     *
     * <p>Out: TypeConstant on Java stack
     */
    public void loadTypeConstant(CodeBuilder code, TypeConstant type) {
        throw new UnsupportedOperationException();
    }

    /**
     * Generate a load of the specified TypeConstant, resolving formal types if possible when the
     * build context indicates that resolution is applicable. In other words, if a method on
     * {@code List<Int>} is being compiled, and it loads the TypeConstant for
     * {@code Array<Element>}, then the TypeConstant {@code Array<Int>} will be loaded.
     *
     * <p>If no build context is supplied, the TypeConstant is loaded without performing any formal
     * type resolution.
     *
     * <p>Out: TypeConstant on Java stack
     */
    protected void loadTypeConstant(BuildContext bctx, CodeBuilder code, TypeConstant type) {
        if (bctx == null) {
            loadTypeConstant(code, type);
        } else {
            bctx.loadTypeConstant(code, type);
        }
    }

    /**
     * Load the {@code nType} for the specified represented type, with Ctx as parameter 0.
     */
    public CodeBuilder loadType(CodeBuilder code, TypeConstant type) {
        loadCtx(code);
        loadTypeConstant(code, type);
        return code.invokestatic(CD_nType, "$ensureType", MD_EnsureType);
    }

    /**
     * Build the code to load a value for a constant on the Java stack.
     *
     * <p>We **always** load a primitive value if possible.
     */
    public RegisterInfo loadConstant(CodeBuilder code, Constant constant) {
        return loadConstant(null, code, constant);
    }

    /**
     * Build the code to load a value for a constant on the Java stack.
     *
     * <p>We **always** load a primitive value if possible.
     */
    public RegisterInfo loadConstant(BuildContext bctx, CodeBuilder code, Constant constant) {
        // see NativeContainer#getConstType()

        switch (constant) {
        case StringConstant stringConst:
            loadString(code, stringConst.getValue(),
                    bctx == null ? code.parameterSlot(0) : bctx.ctxSlot(code));
            return new SingleSlot(stringConst.getType(), Specific, CD_String, "");

        case IntConstant intConstant:
            return switch (intConstant.getFormat()) {
                case Int16, UInt16, Int32 -> {
                    code.ldc(intConstant.getValue().getInt());
                    yield new SingleSlot(constant.getType(), Primitive, CD_int, "");
                }
                case UInt32 -> {
                    code.ldc((int) (intConstant.getValue().getLong() & 0xFFFFFFFFL));
                    yield new SingleSlot(constant.getType(), Primitive, CD_int, "");
                }
                case Int64, UInt64 -> {
                    code.ldc(intConstant.getValue().getLong());
                    yield new SingleSlot(constant.getType(), Primitive, CD_long, "");
                }
                case Int128, UInt128 -> {
                    TypeConstant  type   = intConstant.getType();
                    PackedInteger packed = intConstant.getValue();
                    if (packed.isBig()) {
                        BigInteger big = packed.getBigInteger();
                        code.ldc(big.longValue());
                        code.ldc(big.shiftRight(64).longValue());
                    } else {
                        long n = packed.getLong();
                        code.ldc(n);
                        code.ldc(n < 0 ? -1L : 0L);
                    }
                    yield intConstant.getFormat() == Int128
                            ? new MultiSlot(XvmPrimitive, type, CD_Int128, CDs_LongLong)
                            : new MultiSlot(XvmPrimitive, type, CD_UInt128, CDs_LongLong);
                }
                case IntN, UIntN -> {
                    TypeConstant type  = intConstant.getType();
                    ClassDesc    cd    = getCCDesc(type);
                    String       value = intConstant.getIntValue().getBigInteger().toString();
                    ClassDesc    biCD  = ClassDesc.of(BigInteger.class.getName());

                    code.new_(biCD)
                        .dup()
                        .ldc(value)
                        .invokespecial(biCD, INIT_NAME, md(CD_void, CD_JavaString))
                        .invokestatic(cd, "$box", md(cd, biCD));
                    yield new SingleSlot(type, Specific, cd, "");
                }
                default ->
                    throw new IllegalStateException("Unsupported IntConstant type "
                            + intConstant.getFormat());
            };

        case DecimalConstant decConstant:
            return switch (decConstant.getFormat()) {
                case Dec32 -> {
                    TypeConstant type = decConstant.getType();
                    Decimal32    dec  = (Decimal32) decConstant.getValue();
                    code.ldc(dec.toIntBits());
                    yield new MultiSlot(XvmPrimitive, type, CD_Dec32, CDs_Int);
                }
                case Dec64 -> {
                    TypeConstant type = decConstant.getType();
                    Decimal64    dec  = (Decimal64) decConstant.getValue();
                    code.ldc(dec.toLongBits());
                    yield new MultiSlot(XvmPrimitive, type, CD_Dec64, CDs_Long);
                }
                case Dec128 -> {
                    TypeConstant type = decConstant.getType();
                    Decimal128   dec  = (Decimal128) decConstant.getValue();
                    code.ldc(dec.getLowBits());
                    code.ldc(dec.getHighBits());
                    yield new MultiSlot(XvmPrimitive, type, CD_Dec128, CDs_LongLong);
                }
                default ->
                    throw new IllegalStateException("Unsupported IntConstant type "
                            + decConstant.getFormat());
            };

        case BFloat16Constant bfloatConstant:
            code.loadConstant(bfloatConstant.getValue().floatValue());
            return new SingleSlot(constant.getType(), Primitive, CD_float, "");

        case FloatConstant floatConstant:
            return switch (floatConstant.getFormat()) {
                case Float16, Float32 -> {
                    code.loadConstant(floatConstant.getValue().floatValue());
                    yield new SingleSlot(constant.getType(), Primitive, CD_float, "");
                }
                case Float8e4 -> {
                    // an FP8 value is carried as its 8-bit encoding, not as a Java float
                    code.loadConstant(Float8e4Constant.toBits(floatConstant.getValue()));
                    yield new SingleSlot(constant.getType(), Primitive, CD_int, "");
                }
                case Float8e5 -> {
                    code.loadConstant(Float8e5Constant.toBits(floatConstant.getValue()));
                    yield new SingleSlot(constant.getType(), Primitive, CD_int, "");
                }
                default ->
                        throw new IllegalStateException("Unsupported FloatConstant type "
                                + floatConstant.getFormat());
            };

        case Float64Constant float64Constant:
            return switch (float64Constant.getFormat()) {
                case Float64 -> {
                    code.loadConstant(float64Constant.getValue().doubleValue());
                    yield new SingleSlot(constant.getType(), Primitive, CD_double, "");
                }
                default ->
                        throw new IllegalStateException("Unsupported Float64Constant type "
                                + float64Constant.getFormat());
            };

        case ByteConstant byteConstant:
            code.ldc(byteConstant.getValue());
            return new SingleSlot(constant.getType(), Primitive, CD_int, "");

        case SingletonConstant singleton: {
            if (singleton.getClassConstant() instanceof PropertyConstant propId) {
                TypeConstant ownerType = propId.getClassIdentity().getType();
                PropertyInfo propInfo  = propId.getPropertyInfo(ownerType);

                if (!propInfo.isConstant()) {
                    // an instance property on a runtime constant (e.g. singleton)
                    RegisterInfo targetReg = loadConstant(bctx, code,
                            pool().ensureSingletonConstConstant(propId.getClassIdentity()));
                    return loadPropertyValue(code, targetReg, propId, bctx.ctxSlot(code));
                }

                TypeConstant propType     = singleton.getType();
                JitTypeDesc  jtd          = propType.getJitDesc(this);
                RegisterInfo singletonReg = new SingleSlot(propType, jtd.flavor, jtd.cd, "");

                if (propInfo.isJitInflated()) {
                    int ctxSlot = bctx == null ? code.parameterSlot(0) : bctx.ctxSlot(code);

                    loadStaticRef(code, propInfo, ctxSlot);
                    code.aload(ctxSlot)
                        .iconst_0()
                        .invokevirtual(CD_nRef, "get", MD_xvmObject)
                        .checkcast(getCCDesc(propType));

                    if (jtd.flavor.isOptimized) {
                        if (propType.isNullable()) {
                            unboxNullable(code, propType, getCCDesc(propType.removeNullable()));
                        } else {
                            unbox(code, propType);
                        }
                    }

                    return switch (jtd.flavor) {
                        case NullablePrimitive ->
                            new ExtendedSlot(Op.A_STACK, 0, 0, jtd.flavor, propType, jtd.cd, "");

                        case XvmPrimitive, NullableXvmPrimitive ->
                            new MultiSlot(jtd.flavor, propType, jtd.cd,
                                    JitTypeDesc.getXvmPrimitiveClasses(propType));

                        default ->
                            singletonReg;
                    };
                }

                if (isContainerScoped(propInfo)) {
                    assert !jtd.flavor.isOptimized;

                    // instead of holding the value, the field contains a container-independent
                    // MethodHandle used to compute the value and cache it at the container
                    code.aload(bctx.ctxSlot(code))
                        .getstatic(getCCDesc(ownerType),
                                propId.ensureJitPropertyName(typeSystem), CD_MethodHandle)
                        .invokevirtual(CD_Ctx, "getStatic", Ctx.MD_getStatic);
                    code.checkcast(jtd.cd);
                    return singletonReg;
                }

                switch (jtd.flavor) {
                case Primitive:
                    code.getstatic(getCCDesc(ownerType),
                            propId.ensureJitPropertyName(typeSystem),
                            JitTypeDesc.requirePrimitiveFieldClass(propType));
                    normalizePrimitiveField(code, propType);
                    return singletonReg;

                case Specific, Widened:
                    code.getstatic(getCCDesc(propId.getClassIdentity().getType()),
                        propId.ensureJitPropertyName(typeSystem), jtd.cd);
                    return singletonReg;

                case XvmPrimitive:
                    ClassDesc[] cds  = JitTypeDesc.getXvmPrimitiveClasses(propType);
                    String      name = propId.ensureJitPropertyName(typeSystem) + "$";
                    for (int i = 0; i < cds.length; i++) {
                        code.getstatic(jtd.cd, name + i, cds[i]);
                    }
                    return new MultiSlot(jtd.flavor, propType, jtd.cd, cds);

                default:
                    throw new UnsupportedOperationException("Load property singleton " +
                        propId.getValueString());
                }
            }

            if (singleton instanceof EnumValueConstant enumConstant) {
                ConstantPool pool = constant.getConstantPool();
                if (enumConstant.getType().isOnlyNullable()) {
                    loadNull(code);
                    return new SingleSlot(pool.typeNullable(), Specific, CD_Null, "");
                }
                else if (enumConstant.getType().isA(pool.typeBoolean())) {
                    if (enumConstant.getIntValue().getInt() == 0) {
                        code.iconst_0();
                    }
                    else {
                        code.iconst_1();
                    }
                    return new SingleSlot(pool.typeBoolean(), Primitive, CD_boolean, "");
                }
            }

            TypeConstant type = singleton.getType();
            JitTypeDesc  jtd  = type.getJitDesc(this);
            assert jtd.flavor == Specific;

            // retrieve from Singleton.$INSTANCE (see CommonBuilder.assembleCLInit)
            ClassDesc cd = jtd.cd;
            if (isContainerScoped(type)) {
                code.aload(bctx.ctxSlot(code))
                    .getstatic(cd, Instance, CD_MethodHandle)
                    .invokevirtual(CD_Ctx, "getStatic", Ctx.MD_getStatic)
                    .checkcast(cd);
            } else {
                code.getstatic(cd, Instance, cd);
            }
            return new SingleSlot(type, Specific, cd, "");
        }

        case CharConstant ch:
            code.loadConstant(ch.getValue());
            return new SingleSlot(constant.getConstantPool().typeChar(), Primitive, CD_int, "");

        case TypeConstant type:
            assert type.isTypeOfType();
            if (bctx == null) {
                loadType(code, type.getParamType(0));
                return new SingleSlot(type, Specific, CD_nType, "");
            } else {
                return bctx.loadDataType(code, type);
            }

        case ClassConstant _:
        case DecoratedClassConstant _: {
            IdentityConstant constId = (IdentityConstant) constant;
            ConstantPool     pool    = typeSystem.pool();
            TypeConstant     type    = constId.getValueType(pool, null);

            if (type.isA(pool.typeEnumeration())) {
                // the enum's class-of-class holds the singleton, not the generalized Enumeration
                String    name = TypeSystem.enumerationClass(
                        getCCName(type.getParamType(0)));
                ClassDesc cd   = ClassDesc.of(name);
                code.getstatic(cd, Instance, cd);
                return new SingleSlot(type, Specific, cd, "");
            }

            assert type.isA(pool.typeClass());

            if (bctx == null) {
                loadType(code, type.getParamType(0));
                loadCtx(code);
            } else {
                bctx.loadType(code, type.getParamType(0));
                loadCtx(bctx, code);
            }
            code.invokevirtual(CD_nType, "$xvmClass", MD_xvmClass);
            return new SingleSlot(type, Specific, CD_Class, "");
        }

        case PropertyConstant propId: {
            // support for the "local property" mode
            RegisterInfo regThis = bctx.loadThis(code);
            return loadPropertyValue(code, regThis, propId, bctx.ctxSlot(code));
        }

        case MethodConstant methodId:
            return loadMethod(bctx, code, methodId, null,
                    bctx == null ? code.parameterSlot(0) : bctx.ctxSlot(code));

        case UInt8ArrayConstant bytesConstant:
            return loadUInt8Array(bctx, code, bytesConstant);

        case ArrayConstant arrayConst: {
            // a generic literal must use this compilation's element type
            TypeConstant arrayType = arrayConst.getType().resolveGenerics(pool(), getThisType());
            Constant[]   values    = arrayConst.getValue();
            return arrayConst.getFormat() == Tuple
                    ? loadTuple(bctx, code, arrayType, values)
                    : loadArray(bctx, code, arrayType, values);
        }

        case MapConstant mapConstant: {
            ConstantPool pool     = pool();
            TypeConstant mapType  = mapConstant.getType();
            TypeConstant keyType  = mapType.getParamType(0);
            TypeConstant valType  = mapType.getParamType(1);
            TypeConstant keysType = pool.ensureArrayType(keyType);
            TypeConstant valsType = pool.ensureArrayType(valType);
            var          constMap = mapConstant.getValue();

            // actual implementation is the ListMap
            mapType = pool.ensureParameterizedTypeConstant(pool.typeListMap(), keyType, valType);

            TypeInfo       typeInfo = mapType.ensureTypeInfo();
            MethodConstant ctorId   = typeInfo.findConstructor(keysType, valsType.freeze(), pool.typeBoolean());
            MethodInfo     ctorInfo = typeInfo.getMethodById(ctorId);
            JitCtorDesc    ctorJmd  = (JitCtorDesc) ctorInfo.getJitDesc(this, mapType);
            String         ctorName = ctorInfo.ensureJitMethodName(typeSystem).replace("construct", NEW);
            String         clzName  = getICName(mapType);
            ClassDesc      mapCd    = ClassDesc.of(clzName);
            JitMethodDesc  newJmd   = convertConstructToNew(typeInfo, mapCd, ctorJmd);

            assert newJmd.isOptimized;

            // call construct(Key[] keys, Value[]? vals, Boolean inPlace = False)
            loadCtx(bctx, code);
            loadTypeConstant(bctx, code, mapType);
            loadArray(bctx, code, keysType, constMap.keySet().toArray(Constant.NO_CONSTS));
            loadArray(bctx, code, valsType, constMap.values().toArray(Constant.NO_CONSTS));

            code.iconst_1() // inPlace = True
                .iconst_0() // dflt = False
                .invokestatic(mapCd, ctorName + OPT, newJmd.optimizedMD);

            return new SingleSlot(mapType, Specific, mapCd, "");
        }

        case RangeConstant rangeConst: {
            return loadRange(bctx, code, rangeConst);
        }

        default:
            break;
        }

        throw new UnsupportedOperationException(constant.toString());
    }

    /**
     * Load a function or method constant, optionally binding its receiver.
     *
     * @param bctx            the method context, or null if deferred bodies are already assembled
     * @param methodId        the function, method or lambda to load
     * @param receiverLoader  loads the receiver once for an instance method; null leaves it unbound;
     *                        ignored for static functions
     * @param ctxSlot         the local slot containing the current context
     *
     * @return register information describing the nFunction or unbound nMethod on the stack
     */
    public RegisterInfo loadMethod(BuildContext bctx, CodeBuilder code, MethodConstant methodId,
                                   Loader receiverLoader, int ctxSlot) {
        // 1) ensure the method exists
        TypeConstant containerType = bctx == null ? getThisType() : bctx.thisType;
        ClassDesc    containerCD   = art.CD();
        boolean      isDeferred    = methodId.isLambda();
        JitCallDesc  call          = null;
        String       jitName;
        MethodBody   body;
        TypeConstant sigType; // function or method type

        if (methodId.isLambda()) {
            MethodStructure lambda = (MethodStructure) methodId.getComponent();
            jitName = methodId.ensureJitMethodName(typeSystem).replace("->", LAMBDA);
            body    = new MethodBody(lambda);
            sigType = body.asJitFunctionType(pool(), typeSystem, containerType);

            // generate the method itself
            if (bctx != null) {
                bctx.buildMethod(jitName, body);
            }
        } else {
            IdentityConstant containerId   = methodId.getClassIdentity();
            TypeInfo         containerInfo = bctx == null
                    ? containerType.ensureTypeInfo()
                    : bctx.typeInfo;

            boolean alias = !containerId.equals(containerInfo.getIdentity());
            if (alias) {
                // an alias can refer to a method on another type, e.g. FPConvertible.toDec
                containerType = containerId.getType();
                containerCD   = getCCDesc(containerType);
                containerInfo = bctx == null
                        ? containerType.ensureTypeInfo() : bctx.getTypeInfo(containerType);
            }

            MethodInfo method = containerInfo.getMethodById(methodId);
            assert method != null;

            call    = resolvePrivateDetachedCall(method, containerType);
            jitName = method.ensureJitMethodName(typeSystem);
            body    = method.getHead();
            sigType = body.getIdentity().getType();

            if (!alias && body.getIdentity().getNestedDepth() > 2) {
                // private detached calls are never nested
                assert call == null;

                // methods nested inside properties or methods are not visible otherwise and
                // need to be built on-the-spot
                if (bctx != null) {
                    bctx.buildMethod(jitName, body);
                }
                isDeferred = true;
            }
        }

        // 2) create the MethodHandle(s)
        boolean isFunction = body.getMethodStructure().isFunction();
        if (!isDeferred && containerType.isVirtualChildClass()) {
            // functions live on their declaring implementation; ordinary bound methods
            // dispatch through the callable contract, not the body host
            containerCD = isFunction
                    ? getImplDesc(body.resolveDeclaringType(pool(), containerType))
                    : getCCDesc(containerType);
        }

        JitMethodDesc jmd = call == null ? body.getJitDesc(this, containerType) : call.jmd();
        boolean isInterface = isDeferred || isFunction
                ? containerType.isJitImplInterface(typeSystem)
                : containerType.isJitCCInterface(typeSystem);

        if (isDeferred && !isFunction && bctx != null &&
                bctx.methodDesc instanceof JitDetachedBodyDesc detached) {
            // a nested method is static on the body owner, with its enclosing receiver type
            call = new JitCallDesc(containerCD, DetachedBody + jitName, jmd,
                    JitCallDesc.Kind.Static, false, detached.receiverCD);
        }

        if (call == null) {
            call = new JitCallDesc(containerCD, jitName, jmd,
                    isFunction ? JitCallDesc.Kind.Static : JitCallDesc.Kind.Virtual,
                    isInterface, null);
        }

        DirectMethodHandleDesc stdMD   = call.toMethodHandle(false);
        DirectMethodHandleDesc optMD   = call.jmd().isOptimized ? call.toMethodHandle(true) : null;
        boolean                isBound = !isFunction && receiverLoader != null;

        int receiverSlot = -1;
        if (isBound) {
            RegisterInfo receiver = receiverLoader.load();
            if (receiver.flavor().isOptimized) {
                if (receiver.flavor().isNullablePrimitive()) {
                    boxNullable(code, receiver.type());
                } else {
                    box(code, receiver);
                }
            }
            receiverSlot = code.allocateLocal(TypeKind.REFERENCE);
            code.checkcast(CD_nObject).astore(receiverSlot);
            sigType = pool().bindMethodTarget(body.asJitFunctionType(pool(), typeSystem, containerType));
        }

        // 3) instantiate a function object or an unbound nMethod object
        //      new nFunction(ctx, type, stdHandle, optHandle, immutable);
        //      new nMethod(ctx, type, stdHandle, optHandle);
        ClassDesc cd = isFunction || isBound ? CD_nFunction : CD_nMethod;
        assert cd.equals(CD_nFunction) ? sigType.isFunction() : sigType.isMethod();

        code.new_(cd)
            .dup()
            .aload(ctxSlot);
        loadTypeConstant(bctx, code, sigType);
        code.ldc(stdMD);

        if (isBound) {
            code.aload(receiverSlot)
                .invokevirtual(CD_MethodHandle, "bindTo", md(CD_MethodHandle, CD_JavaObject));
        }

        if (optMD == null) {
            code.aconst_null();
        } else {
            code.ldc(optMD);
            if (isBound) {
                code.aload(receiverSlot)
                    .invokevirtual(CD_MethodHandle, "bindTo", md(CD_MethodHandle, CD_JavaObject));
            }
        }

        if (isFunction || isBound) {
            if (isBound) {
                code.aload(receiverSlot).invokevirtual(CD_nObject, "$isImmut", md(CD_boolean));
            } else {
                code.iconst_1(); // immutable = true
            }
            code.invokespecial(cd, INIT_NAME, md(CD_void, CD_Ctx, CD_TypeConstant,
                    CD_MethodHandle, CD_MethodHandle, CD_boolean));
        } else {
            code.invokespecial(cd, INIT_NAME, md(CD_void, CD_Ctx, CD_TypeConstant,
                    CD_MethodHandle, CD_MethodHandle));
        }
        return new SingleSlot(sigType, Specific, cd, "");
    }

    /**
     * Load a property value. The target is already on the Java stack.
     *
     * @return the register description of the value on the stack
     */
    private RegisterInfo loadPropertyValue(CodeBuilder code, RegisterInfo targetReg,
                                           PropertyConstant propId, int ctxSlot) {
        PropertyInfo info = isPrimitivePseudoField(targetReg.type(), propId)
                ? loadPrimitivePseudoField(code, targetReg, propId, ctxSlot)
                : loadProperty(code, targetReg.type(), propId, true, ctxSlot);

        TypeConstant type = info.getType();
        JitTypeDesc  jtd  = type.getJitDesc(this);
        switch (jtd.flavor) {
        case NullablePrimitive:
            // load the null flag value from the context to the stack
            loadFromContext(code, CD_boolean, 0, ctxSlot);
            return new ExtendedSlot(Op.A_STACK, 0, 0, jtd.flavor, type, jtd.cd, "");

        case XvmPrimitive, NullableXvmPrimitive:
            // for XVM primitives, the first value is on the stack, but we need to load any
            // remaining values from the context onto the stack
            ClassDesc[] cds  = JitTypeDesc.getXvmPrimitiveClasses(type);
            int         slot = 0;
            for (int i = 1; i < cds.length; i++) {
                loadFromContext(code, cds[i], slot++, ctxSlot);
            }
            if (jtd.flavor == NullableXvmPrimitive) {
                // load the boolean Null flag from the context
                loadFromContext(code, CD_boolean, slot, ctxSlot);
            }
            return new MultiSlot(jtd.flavor, type, jtd.cd, cds);

        case Specific, Primitive, Widened:
            // single property value is on the stack
            return new SingleSlot(type, jtd.flavor, jtd.cd, "");

        default:
            throw new IllegalStateException("TODO Unsupported flavor: " + jtd.flavor);
        }
    }

    /**
     * Determine whether the value of the specified static property must be scoped to a Container.
     * An injected value is always container-specific. An initializer can produce either a const or
     * a service; unless its declared type guarantees a const result, the value must be assumed to be
     * a service and initialized separately for each Container.
     *
     * Static properties with declaration site Ref annotations retain their Ref instance and
     * annotation state separately for each Container as well.
     *
     * @return true iff the static field holds a computation handle instead of the property value
     */
    protected boolean isContainerScoped(PropertyInfo prop) {
        return prop.isConstant() &&
                (prop.isJitInflated() || prop.isInjected() ||
                 prop.getInitializer() != null && !prop.getType().isConst());
    }

    /**
     * Load the container's shared Ref instance for an inflated static property.
     */
    public void loadStaticRef(CodeBuilder code, PropertyInfo prop, int ctxSlot) {
        TypeConstant ownerType = prop.getIdentity().getClassIdentity().getType();
        code.aload(ctxSlot)
            .getstatic(getCCDesc(ownerType), prop.ensureJitName(typeSystem), CD_MethodHandle)
            .invokevirtual(CD_Ctx, "getStatic", Ctx.MD_getStatic)
            .checkcast(CD_nRef);
    }

    /**
     * Determine whether the instance value of the specified singleton type must be scoped to a
     * container. Singleton services are always container-specific. A singleton const is also
     * container-specific if one of its stored properties can contain a service.
     *
     * @return true iff {@code $INSTANCE} holds a computation handle instead of the singleton value
     */
    protected boolean isContainerScoped(TypeConstant type) {
        TypeInfo info = type.ensureTypeInfo();
        if (info.isSingleton()) {
            if (type.isService()) {
                return true;
            }

            if (type.getExplicitClassFormat() != Format.CONST) {
                return false;
            }

            for (PropertyInfo prop : info.getProperties().values()) {
                if (!prop.isConstant() && (prop.hasField() || prop.isInjected()) &&
                        !prop.getType().isConst()) {
                    return true;
                }
            }
        }
        return false;
    }

    private SingleSlot loadUInt8Array(BuildContext bctx, CodeBuilder code,
                                      UInt8ArrayConstant bytesConstant) {
        byte[] bytes  = bytesConstant.getValue();
        long[] values = new long[(bytes.length + 7) >>> 3];
        for (int i = 0; i < bytes.length; i++) {
            values[i >>> 3] |= (long) (bytes[i] & 0xFF) << ((7 - (i & 7)) << 3);
        }

        loadCtx(bctx, code);
        code.loadConstant((long) bytes.length) // size in bytes
            .loadConstant(values.length)
            .newarray(TypeKind.LONG);

        for (int i = 0; i < values.length; i++) {
            code.dup()
                .loadConstant(i)
                .loadConstant(values[i])
                .lastore();
        }

        code.invokestatic(CD_ArrayUInt8, "$fromLongs",
                mdx(CD_ArrayUInt8, CD_long, CD_long.arrayType()));
        return new SingleSlot(bytesConstant.getType(), Specific, CD_ArrayUInt8, "");
    }

    private SingleSlot loadTuple(BuildContext bctx, CodeBuilder code, TypeConstant type,
                                 Constant[] values) {
        code.new_(CD_nTuple)
            .dup();
        if (bctx == null) {
            loadCtxOnly(code);
        } else {
            bctx.loadCtxOnly(code);
        }
        loadTypeConstant(bctx, code, type);
        code.loadConstant(values.length)
            .anewarray(CD_nObject);

        for (int i = 0; i < values.length; i++) {
            code.dup()
                .loadConstant(i);

            RegisterInfo valueReg = loadConstant(bctx, code, values[i]);
            if (valueReg.flavor().isOptimized) {
                box(code, valueReg);
            } else if (valueReg.type().isJitCCInterface(typeSystem)) {
                code.checkcast(CD_nObject);
            }
            code.aastore();
        }

        code.invokespecial(CD_nTuple, INIT_NAME,
                md(CD_void, CD_Ctx, CD_TypeConstant, CD_nObject.arrayType()));
        return new SingleSlot(type, Specific, CD_nTuple, "");
    }

    private SingleSlot loadArray(BuildContext bctx, CodeBuilder code, TypeConstant arrayType,
                                 Constant[] values) {
        TypeConstant   elType = arrayType.getParamType(0);
        ClassDesc      cdArray;
        String         addMethod;
        MethodTypeDesc mdAdd;

        // TODO: how/where to cache the result
        if (elType.isJitPrimitive()) {
            addMethod = "add$p";

            switch (elType.getSingleUnderlyingClass(false).getName()) {
            case "Bit":
                // ArrayᐸBitᐳ array = ArrayᐸBitᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayBit;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "Boolean":
                // ArrayᐸBooleanᐳ array = ArrayᐸBooleanᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayBoolean;
                mdAdd   = mdx(cdArray, CD_boolean);
                break;

            case "Char":
                // ArrayᐸCharᐳ array = ArrayᐸCharᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayChar;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "Dec32":
                // ArrayᐸDec32ᐳ array = ArrayᐸDec32ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayDec32;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "Dec64":
                // ArrayᐸDec64ᐳ array = ArrayᐸDec64ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayDec64;
                mdAdd   = mdx(cdArray, CD_long);
                break;

            case "Dec128":
                // ArrayᐸDec128ᐳ array = ArrayᐸDec128ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayDec128;
                mdAdd   = mdx(cdArray, CD_long, CD_long);
                break;

            case "Float8e4":
                cdArray = CD_ArrayFloat8e4;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "Float8e5":
                cdArray = CD_ArrayFloat8e5;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "BFloat16":
                cdArray = CD_ArrayBFloat16;
                mdAdd   = mdx(cdArray, CD_float);
                break;

            case "Float32":
                // ArrayᐸFloat32ᐳ array = ArrayᐸFloat32ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayFloat32;
                mdAdd   = mdx(cdArray, CD_float);
                break;

            case "Float64":
                // ArrayᐸFloat64ᐳ array = ArrayᐸFloat64ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayFloat64;
                mdAdd   = mdx(cdArray, CD_double);
                break;

            case "Int8":
                // ArrayᐸInt8ᐳ array = ArrayᐸInt8ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayInt8;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "Int16":
                // ArrayᐸInt16ᐳ array = ArrayᐸInt16ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayInt16;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "Int32":
                // ArrayᐸInt32ᐳ array = ArrayᐸInt32ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayInt32;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "Int64":
                // ArrayᐸIntᐳ array = ArrayᐸIntᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayInt64;
                mdAdd   = mdx(cdArray, CD_long);
                break;

            case "Int128":
                // ArrayᐸInt128ᐳ array = ArrayᐸInt128ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayInt128;
                mdAdd   = mdx(cdArray, CD_long, CD_long);
                break;

            case "Nibble":
                // ArrayᐸNibbleᐳ array = ArrayᐸNibbleᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayNibble;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "UInt8":
                // ArrayᐸUInt8ᐳ array = ArrayᐸUInt8ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayUInt8;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "UInt16":
                // ArrayᐸUInt16ᐳ array = ArrayᐸUInt16ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayUInt16;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "UInt32":
                // ArrayᐸUInt32ᐳ array = ArrayᐸUInt32ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayUInt32;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "UInt64":
                // ArrayᐸUIntᐳ array = ArrayᐸUIntᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayUInt64;
                mdAdd   = mdx(cdArray, CD_long);
                break;

            case "UInt128":
                // ArrayᐸUInt128ᐳ array = ArrayᐸUInt128ᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayUInt128;
                mdAdd   = mdx(cdArray, CD_long, CD_long);
                break;

            case "Date":
                // array = ArrayᐸDateᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayDate;
                mdAdd   = mdx(cdArray, CD_int);
                break;

            case "Duration":
                // array = ArrayᐸDurationᐳ.$new$p(ctx, false, type, capacity, false);
                cdArray = CD_ArrayDuration;
                mdAdd   = mdx(cdArray, CD_long, CD_long);
                break;

            default:
                throw new UnsupportedOperationException("TODO");
            }
        } else {
            // ArrayᐸObjectᐳ array = ArrayᐸObjectᐳ.$new$p(ctx, false, type, capacity, false);
            cdArray   = CD_ArrayObj;
            addMethod = "add";
            mdAdd     = mdx(cdArray, CD_Object);
        }

        // Note: we remove the immutability here; it will be added back upon "$makeImmut"
        loadCtx(bctx, code);
        loadTypeConstant(bctx, code, arrayType.removeImmutable());
        code.loadConstant((long) values.length)
            .iconst_0()
            .invokestatic(cdArray, "$new$p", mdx(cdArray, CD_TypeConstant, CD_long, CD_boolean));

        for (Constant value : values) {
            // array.add(ctx, false, loadConstant(constValue));
            code.dup();
            loadCtx(bctx, code);
            loadConstant(bctx, code, value);
            code.invokevirtual(cdArray, addMethod, mdAdd)
                .pop();
        }

        // array.makeImmutable();
        code.dup();
        loadCtx(bctx, code);
        code.invokevirtual(cdArray, "$makeImmut", MD_xvmVoid);
        return new SingleSlot(arrayType, Specific, getCCDesc(arrayType), "");
    }

    private SingleSlot loadRange(BuildContext bctx, CodeBuilder code, RangeConstant rangeConst) {
        TypeConstant   rangeType = rangeConst.getType();
        TypeConstant   elType    = rangeType.getParamType(0);
        Constant[]     values    = rangeConst.getValue();
        MethodConstant idCtor    = rangeType.ensureTypeInfo().findConstructor(
                elType, elType, pool().typeBoolean(), pool().typeBoolean());

        bctx.buildNew(code, rangeType, idCtor, jmdNew -> {
            assert jmdNew.isOptimized;

            loadConstant(bctx, code, values[0]);
            loadConstant(bctx, code, values[1]);
            code.loadConstant(rangeConst.isFirstExcluded() ? 1 : 0);
            code.iconst_0();
            code.loadConstant(rangeConst.isLastExcluded() ? 1 : 0);
            code.iconst_0();
        });

        return new SingleSlot(rangeType, Specific, getCCDesc(rangeType), "");
    }

    /**
     * Build the code to load an XTC String value on the Java stack. Note that String.of() is
     * tolerant to the absence of Ctx argument.
     */
    public static CodeBuilder loadString(CodeBuilder code, String value, int ctxSlot) {
        if (ctxSlot >= 0) {
            code.aload(ctxSlot);
        } else {
            code.aconst_null();
        }
        code.iconst_0()
            .ldc(value)
            .invokestatic(CD_String, "of", MD_StringOf);
        return code;
    }

    /**
     * Build the code to load a local property on the Java stack.
     *
     * <p>This method assumes the "owner" ref is loaded on Java stack and the owner is not
     * primitive, which means that the Ctx is always the parameter 0.
     *
     * @param allowUnboxing  if true, allow property access optimization
     *
     * @return the PropertyInfo for the property
     */
    public PropertyInfo loadProperty(CodeBuilder code, TypeConstant typeContainer,
                                     PropertyConstant propId, boolean allowUnboxing) {
        return loadProperty(code, typeContainer, propId, allowUnboxing, code.parameterSlot(0));
    }

    /**
     * Build the code to load a local property on the Java stack.
     *
     * <p>This method assumes the "owner" ref is loaded on Java stack.
     *
     * @param allowUnboxing  if true, allow property access optimization
     * @param ctxSlot        the Java slot containing the current context
     *
     * @return the PropertyInfo for the property
     */
    public PropertyInfo loadProperty(CodeBuilder code, TypeConstant typeContainer,
                                     PropertyConstant propId, boolean allowUnboxing, int ctxSlot) {
        TypeConstant typeReceiver = typeContainer;
        if (typeContainer.containsFormalType(true)) {
            typeContainer = typeContainer.resolveConstraints().ensureAccess(Access.PRIVATE);
        }

        PropertyInfo xvmInfo = propId.getPropertyInfo(typeContainer);
        TypeConstant typeJit = typeContainer.getJitType(typeSystem).ensureAccess(Access.PRIVATE);
        PropertyInfo jitInfo = typeJit.ensureTypeInfo().findProperty(propId, true);
        if (jitInfo == null) {
            // a relational type can collapse to Object, which may not expose the property
            jitInfo = xvmInfo;
        }

        TypeConstant  typeOwner    = typeJit;
        JitMethodDesc jmdGet       = jitInfo.getGetterJitDesc(this, typeContainer);
        boolean       invokeStatic = jmdGet.isOptimizedStatic && allowUnboxing;

        if (!invokeStatic) {
            // resolve the descriptor against the implementation owner
            typeOwner = jitInfo.getCallableOwnerType(this, typeContainer);
            typeOwner = typeOwner.getJitType(typeSystem);
            jitInfo   = propId.getPropertyInfo(typeOwner);
            jmdGet    = jitInfo.getGetterJitDesc(this, typeOwner);
        }

        String    getterName = jitInfo.ensureGetterJitMethodName(typeSystem);
        ClassDesc ownerCD    = getCCDesc(typeOwner);
        if (!invokeStatic && !typeReceiver.isJitAssignableTo(typeSystem, typeOwner)) {
            // the resolved property owner may be narrower than the receiver's JVM type
            code.checkcast(ownerCD);
        }

        MethodTypeDesc md;
        if (jmdGet.isOptimized && allowUnboxing) {
            md          = jmdGet.optimizedMD;
            getterName += OPT;
        } else {
            md = jmdGet.standardMD;
        }

        // an optimized static getter is used only when the caller allows unboxing
        code.aload(ctxSlot)
            .iconst_0();
        if (invokeStatic) {
            code.invokestatic(ownerCD, getterName, md);
        } else if (typeOwner.isJitCCInterface(typeSystem)) {
            code.invokeinterface(ownerCD, getterName, md);
        } else {
            code.invokevirtual(ownerCD, getterName, md);
        }

        TypeConstant jitType = jitInfo.getType();
        TypeConstant xvmType = xvmInfo.getType();
        if (!jitType.isJitAssignableTo(typeSystem, xvmType)) {
            code.checkcast(getCCDesc(xvmType));
        }
        return xvmInfo;
    }

    public static CodeBuilder loadOptimizedReturnsToStack(CodeBuilder code, JitMethodDesc md) {
        loadOptimizedReturnsToStack(code, md, code.parameterSlot(0));
        return code;
    }

    public static CodeBuilder loadOptimizedReturnsToStack(CodeBuilder code, JitMethodDesc md, int ctxSlot) {
        // if the return type is Nullable, the caller should have already processed the extension
        // flag
        JitParamDesc[] params = md.optimizedReturns;
        int            count  = md.standardReturns[0].type.isNullable()
                                        ? params.length - 1 : params.length;
        // the first return should be on the stack, so we need to load the remainder
        for (int i = 1; i < count; i++) {
            loadFromContext(code, params[i].cd, params[i].altIndex, ctxSlot);
        }
        return code;
    }

    /**
     * Shorthand for {@link MethodTypeDesc#of}. A descriptor is the bulkiest part of an
     * {@code invokestatic} in a fluent code sequence, and spelling it out tends to push the call
     * onto a second line; most of them cannot be constants because they close over a local
     * {@link ClassDesc}.
     *
     * @param cdReturn  the return type
     * @param cdParams  the parameter types
     *
     * @return the corresponding {@link MethodTypeDesc}
     */
    public static MethodTypeDesc md(ClassDesc cdReturn, ClassDesc... cdParams) {
        return MethodTypeDesc.of(cdReturn, cdParams);
    }

    /**
     * Create a method descriptor with explicit arguments after the implicit {@link Ctx} and
     * asynchronous calling-convention flag.
     */
    public static MethodTypeDesc mdx(ClassDesc returnCD, ClassDesc... argCDs) {
        MethodTypeDesc md = md(returnCD, CD_Ctx, CD_boolean);
        return argCDs.length == 0 ? md : md.insertParameterTypes(2, argCDs);
    }

    /**
     * @return the {@link Class} represented by the specified {@link ClassDesc}
     */
    public static <C> Class<? extends C> toClass(ClassDesc cd) {
        return toClass(cd, null);
    }

    /**
     * @return the {@link Class} represented by the specified {@link ClassDesc}
     */
    @SuppressWarnings("unchecked")
    public static <C> Class<? extends C> toClass(ClassDesc cd, Class<C> clz) {
        try {
            String name = cd.packageName() + "." + cd.displayName();
            return (Class<? extends C>) Class.forName(name);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Generate a value "load" for the specified Java class.
     */
    public static CodeBuilder load(CodeBuilder code, ClassDesc cd, int slot) {
        if (!cd.isPrimitive()) {
            return code.aload(slot);
        }
        return switch (cd.descriptorString()) {
            case "I", "S", "B", "Z" -> code.iload(slot);
            case "J"                -> code.lload(slot);
            case "F"                -> code.fload(slot);
            case "D"                -> code.dload(slot);
            default -> throw new IllegalStateException("Unsupported carrier: " + cd.descriptorString());
        };
    }

    /**
     * Generate a value "store" for the specified Java class.
     */
    public static CodeBuilder store(CodeBuilder code, ClassDesc cd, int slot) {
        if (cd.isPrimitive()) {
            switch (cd.descriptorString()) {
            case "I", "S", "B", "Z":
                code.istore(slot);
                break;
            case "J":
                code.lstore(slot);
                break;
            case "F":
                code.fstore(slot);
                break;
            case "D":
                code.dstore(slot);
                break;
            default:
                throw new IllegalStateException();
            }
        } else {
            code.astore(slot);
        }
        return code;
    }

    /**
     * Generate a default value "load" for the specified Java class.
     */
    public static CodeBuilder defaultLoad(CodeBuilder code, ClassDesc cd) {
        if (cd.isPrimitive()) {
            switch (cd.descriptorString()) {
            case "I", "S", "B", "Z":
                code.iconst_0();
                break;
            case "J":
                code.lconst_0();
                break;
            case "F":
                code.fconst_0();
                break;
            case "D":
                code.dconst_0();
                break;
            case "V":
                break;
            }
        } else {
            code.aconst_null();
        }
        return code;
    }

    /**
     * Generate stores of default Java values into all slots for the specified register.
     */
    public static CodeBuilder defaultStore(CodeBuilder code, RegisterInfo reg) {
        if (reg instanceof ExtendedSlot ext) {
            defaultLoad(code, ext.cd());
            store(code, ext.cd(), ext.slot());
            code.iconst_1() // 'true' represents 'Null'
                .istore(ext.extSlot());
        } else if (reg instanceof MultiSlot multi) {
            int[]       slots = multi.slots();
            ClassDesc[] cds   = multi.slotCds();
            for (int i = 0; i < slots.length; i++) {
                defaultLoad(code, cds[i]);
                store(code, cds[i], slots[i]);
            }

            if (multi.extSlot() != MultiSlot.NO_EXT) {
                code.iconst_1()
                    .istore(multi.extSlot());
            }
        } else {
            defaultLoad(code, reg.cd());
            store(code, reg.cd(), reg.slot());
        }
        return code;
    }

    /**
     * Generate a "Null" check for the specified register.
     *
     * @param code     the {@link CodeBuilder} to use
     * @param reg      the register containing the vale to check
     * @param lblNull  the label to jump to if the register is "Null".
     */
    public static CodeBuilder checkNull(CodeBuilder code, RegisterInfo reg, Label lblNull) {
        if (reg instanceof ExtendedSlot extSlot) {
            assert reg.cd().isPrimitive();

            code.iload(extSlot.extSlot())
                .ifne(lblNull);
        } else if (reg instanceof MultiSlot multiSlot) {
            assert reg.type().removeNullable().isXvmPrimitive();

            code.iload(multiSlot.extSlot())
                .ifne(lblNull);
        } else {
            assert !reg.cd().isPrimitive();

            reg.load(code);
            loadNull(code);
            code.if_acmpeq(lblNull);
        }
        return code;
    }

    /**
     * Generate a "not Null" check for the specified register.
     *
     * @param lblNotNull  the label to jump to if the register is "not Null".
     */
    public static CodeBuilder checkNotNull(CodeBuilder code, RegisterInfo reg, Label lblNotNull) {
        if (reg instanceof ExtendedSlot extSlot) {
            assert reg.cd().isPrimitive();

            code.iload(extSlot.extSlot())
                .ifeq(lblNotNull);
        } else if (reg instanceof MultiSlot multiSlot) {
            assert reg.flavor() == NullableXvmPrimitive;

            code.iload(multiSlot.extSlot())
                .ifeq(lblNotNull);
        } else {
            assert !reg.cd().isPrimitive();

            reg.load(code);
            loadNull(code);
            code.if_acmpne(lblNotNull);
        }
        return code;
    }

    /**
     * Generate a "load" for the XTC `Null` value.
     */
    public static CodeBuilder loadNull(CodeBuilder code) {
        code.getstatic(CD_Null, Instance, CD_Null);
        return code;
    }

    /**
     * Generate a "load" for a boolean value
     */
    public static CodeBuilder loadBoolean(CodeBuilder code, boolean value) {
        if (value) {
            code.iconst_1();
        } else {
            code.iconst_0();
        }
        return code;
    }

    /**
     * Resolve a named generic parameter on the object already on the Java stack.
     */
    public static CodeBuilder loadTypeForName(CodeBuilder code, String name, int ctxSlot) {
        return code.aload(ctxSlot)
                   .iconst_0()
                   .ldc(name)
                   .invokevirtual(CD_nObject, "$typeForName", mdx(CD_nType, CD_JavaString));
    }

    /**
     * Invoke the specified method with the opcode required by the property's JVM owner
     * representation.
     */
   public CodeBuilder invoke(CodeBuilder code, TypeConstant targetType, ClassDesc cd,
                               String methodName, MethodTypeDesc md) {
        if (targetType.isJitCCInterface(typeSystem)) {
            code.invokeinterface(cd, methodName, md);
        } else {
            code.invokevirtual(cd, methodName, md);
        }
       return code;
    }

    /**
     * Generate a default return for the specified Java class assuming the corresponding value
     * is already on java stack.
     */
    public static CodeBuilder addReturn(CodeBuilder code, ClassDesc cd) {
        if (cd.isPrimitive()) {
            switch (cd.descriptorString()) {
            case "I", "S", "B", "Z":
                code.ireturn();
                break;
            case "J":
                code.lreturn();
                break;
            case "F":
                code.freturn();
                break;
            case "D":
                code.dreturn();
                break;
            case "V":
                code.return_();
                break;
            default:
                throw new IllegalStateException();
            }
        } else {
            code.areturn();
        }
        return code;
    }

    /**
     * Call the default constructor for the target class using the Ctx in the specified slot,
     * optionally supplying an instance child's outer object.
     *
     * @param cd         the target ClassDesc
     * @param ctxSlot    the slot containing the Ctx
     * @param outerSlot  the slot containing the outer object, or -1 for a non-child
     */
    public static CodeBuilder invokeDefaultConstructor(CodeBuilder code, ClassDesc cd,
                                                       int ctxSlot, int outerSlot) {
        code.new_(cd)
            .dup()
            .aload(ctxSlot);
        if (outerSlot >= 0) {
            code.aload(outerSlot);
            code.invokespecial(cd, INIT_NAME, MD_xvmOuterVoid);
        } else {
            code.invokespecial(cd, INIT_NAME, MD_xvmInit);
        }
        return code;
    }

    /**
     * Generate a "pop()" opcode for a type, assuming the corresponding value is already on the Java
     * stack.
     */
    public static CodeBuilder pop(CodeBuilder code, Builder builder, TypeConstant type) {
        TypeConstant baseType = type.removeNullable();
        if (baseType.isXvmPrimitive()) {
            for (ClassDesc cd : JitTypeDesc.getXvmPrimitiveClasses(baseType)) {
                pop(code, cd);
            }
        } else {
            pop(code, JitTypeDesc.getJitClass(builder, baseType));
        }
        return code;
    }

    /**
     * Generate a "pop()" opcode for Java class assuming the corresponding value is already on java
     * stack.
     */
    public static CodeBuilder pop(CodeBuilder code, ClassDesc cd) {
        if (cd.isPrimitive()) {
            switch (cd.descriptorString()) {
            case "J", "D":
                code.pop2();
                break;
            default:
                code.pop();
            }
        } else {
            code.pop();
        }
        return code;
    }

    /**
     * Generate code to perform a null check and unbox the JIT primitive reference that is on
     * the top of the stack.
     *
     * <p>In: a boxed JIT primitive reference, or Null<br>
     * Out: the unboxed primitive value or its null representation
     *
     * @param type  the primitive type for the boxed value
     */
    public static CodeBuilder unboxNullable(CodeBuilder code, TypeConstant type, ClassDesc cd) {
        Label        lblNotNull   = code.newLabel();
        Label        lblDone      = code.newLabel();
        TypeConstant typeSansNull = type.removeNullable();
        ClassDesc[]  primitiveCds = typeSansNull.isXvmPrimitive()
                ? JitTypeDesc.getXvmPrimitiveClasses(typeSansNull)
                : new ClassDesc[]{JitTypeDesc.requireJavaPrimitive(typeSansNull)};

        code.dup();
        loadNull(code)
            .if_acmpne(lblNotNull)
            .pop();
        for (ClassDesc primitiveCd : primitiveCds) {
            defaultLoad(code, primitiveCd);
        }
        code.iconst_1()
            .goto_(lblDone)
            .labelBinding(lblNotNull)
            .checkcast(cd);
        unbox(code, type)
            .iconst_0()
            .labelBinding(lblDone);
        return code;
    }

    /**
     * Generate boxing opcodes for a nullable JIT primitive on the Java stack.
     *
     * <p>In: the primitive components followed by the "is Null" extension flag<br>
     * Out: the boxed reference, or Ecstasy {@code Null} when that flag was set
     *
     * <p>This is the inverse of {@link #unboxNullable}. Both {@code NullablePrimitive} and
     * {@code NullableXvmPrimitive} carry an additional flag, so they cannot simply be boxed the
     * way a plain primitive can: the extension flag decides whether there is a value to box at all.
     *
     * @param type  the nullable primitive type of the value on the stack
     */
    public static CodeBuilder boxNullable(CodeBuilder code, TypeConstant type) {
        TypeConstant sansNull = type.removeNullable();
        Label        lblNull  = code.newLabel();
        Label        lblDone  = code.newLabel();

        code.ifne(lblNull);
        box(code, sansNull)
            .goto_(lblDone)
            .labelBinding(lblNull);
        ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(sansNull);
        for (int i = cds.length - 1; i >= 0; i--) {
            pop(code, cds[i]);
        }
        loadNull(code)
            .labelBinding(lblDone);
        return code;
    }

    /**
     * Generate unboxing opcodes for a wrapper reference on the Java stack.
     *
     * <p>In: a boxed Java reference<br>
     * Out: the unboxed primitive value
     *
     * @param reg  the RegisterInfo for the unboxed value
     */
    public static CodeBuilder unbox(CodeBuilder code, RegisterInfo reg) {
        unbox(code, reg.type());
        return code;
    }

    /**
     * Generate unboxing opcodes for a wrapper reference on the Java stack.
     *
     * <p>In: a boxed Java reference<br>
     * Out: the unboxed primitive value
     *
     * @param type  the primitive type for the boxed value
     */
    public static CodeBuilder unbox(CodeBuilder code, TypeConstant type) {
        String name = type.removeNullable()
                .getSingleUnderlyingClass(false)
                .getName();

        switch (name) {
            case "Bit"     -> code.getfield(CD_Bit,     "$value",    CD_int);
            case "Boolean" -> code.getfield(CD_Boolean, "$value",    CD_boolean);
            case "True"    -> code.iconst_1();
            case "False"   -> code.iconst_0();
            case "Char"    -> code.getfield(CD_Char,    "codepoint", CD_int);
            case "Dec32"   -> code.getfield(CD_Dec32,   "$bits",     CD_int);
            case "Dec64"   -> code.getfield(CD_Dec64,   "$bits",     CD_long);
            case "Dec128"  -> {
                // stack is Dec128
                code.dup();
                // stack is (Dec128, Dec128)
                code.getfield(CD_Dec128, "$lowBits", CD_long);
                // stack is (Dec128, long, long_2)
                code.dup2_x1().pop2();
                // stack is (long, long_2, Dec128)
                code.getfield(CD_Dec128, "$highBits", CD_long);
                // stack is (long, long_2, long, long_2)
            }
            case "Float8e4" -> code.getfield(CD_Float8e4, "$value", CD_byte).ldc(0xFF).iand();
            case "Float8e5" -> code.getfield(CD_Float8e5, "$value", CD_byte).ldc(0xFF).iand();
            case "BFloat16" -> code.getfield(CD_BFloat16, "$value", CD_float);
            case "Float16" -> code.getfield(CD_Float16, "$value", CD_float);
            case "Float32" -> code.getfield(CD_Float32, "$value", CD_float);
            case "Float64" -> code.getfield(CD_Float64, "$value", CD_double);
            case "Int8"    -> code.getfield(CD_Int8,    "$value", CD_int);
            case "Int16"   -> code.getfield(CD_Int16,   "$value", CD_int);
            case "Int32"   -> code.getfield(CD_Int32,   "$value", CD_int);
            case "Int64"   -> code.getfield(CD_Int64,   "$value", CD_long);
            case "Int128"  -> {
                // stack is Int128
                code.dup();
                // stack is (Int128, Int128)
                code.getfield(CD_Int128, "$lowValue", CD_long);
                // stack is (Int128, long)
                code.dup2_x1().pop2();
                // stack is (long, Int128)
                code.getfield(CD_Int128, "$highValue", CD_long);
                // stack is (long, long_2)
            }
            case "Nibble"  -> code.getfield(CD_Nibble, "$value", CD_int);
            case "UInt8"   -> code.getfield(CD_UInt8,  "$value", CD_int);
            case "UInt16"  -> code.getfield(CD_UInt16, "$value", CD_int);
            case "UInt32"  -> code.getfield(CD_UInt32, "$value", CD_int);
            case "UInt64"  -> code.getfield(CD_UInt64, "$value", CD_long);
            case "UInt128" -> {
                // stack is UInt128
                code.dup();
                // stack is (UInt128, UInt128)
                code.getfield(CD_UInt128, "$lowValue", CD_long);
                // stack is (UInt128, long)
                code.dup2_x1().pop2();
                // stack is (long, UInt128)
                code.getfield(CD_UInt128, "$highValue", CD_long);
                // stack is (long, long_2)
            }
            case "Date"     -> code.getfield(CD_Date,   "epochDay", CD_int);
            case "Duration" -> {
                // stack is Duration
                code.dup();
                // stack is (Duration, Duration)
                code.getfield(CD_Duration, "picoseconds$0", CD_long);
                // stack is (Duration, long)
                code.dup2_x1().pop2();
                // stack is (long, Duration)
                code.getfield(CD_Duration, "picoseconds$1", CD_long);
                // stack is (long, long_2)
            }
            default -> throw new UnsupportedOperationException("Cannot unbox " + name);
        }
        return code;
    }

    /**
     * Generate boxing opcodes for a primitive value of the specified primitive class on the stack.
     *
     * <p>In: an unboxed primitive value<br>
     * Out: the boxed Java reference
     *
     * @param reg  the RegisterInfo for the unboxed value
     */
    public static CodeBuilder box(CodeBuilder code, RegisterInfo reg) {
        box(code, reg.type());
        return code;
    }

    /**
     * Generate boxing opcodes to box one or more values from the stack into a Java or XVM
     * primitive type.
     *
     * <p>In: an unboxed primitive value<br>
     * Out: the boxed Java reference
     *
     * @param code  the {@link CodeBuilder} to use to generate byte codes
     * @param type  the type to box the values from the stack into
     */
    public static CodeBuilder box(CodeBuilder code, TypeConstant type) {
        String name = type.removeNullable()
                          .getSingleUnderlyingClass(false)
                          .getName();

        switch (name) {
            case "Bit"      -> code.invokestatic(CD_Bit,      "$box", MD_Bit_box);
            case "Boolean"  -> code.invokestatic(CD_Boolean,  "$box", MD_Boolean_box);
            case "Char"     -> code.invokestatic(CD_Char,     "$box", MD_Char_box);
            case "Dec32"    -> code.invokestatic(CD_Dec32,    "$box", MD_Dec32_box);
            case "Dec64"    -> code.invokestatic(CD_Dec64,    "$box", MD_Dec64_box);
            case "Dec128"   -> code.invokestatic(CD_Dec128,   "$box", MD_Dec128_box);
            case "Float8e4" -> code.invokestatic(CD_Float8e4, "$box", MD_Float8e4_box);
            case "Float8e5" -> code.invokestatic(CD_Float8e5, "$box", MD_Float8e5_box);
            case "BFloat16" -> code.invokestatic(CD_BFloat16, "$box", MD_BFloat16_box);
            case "Float16"  -> code.invokestatic(CD_Float16,  "$box", MD_Float16_box);
            case "Float32"  -> code.invokestatic(CD_Float32,  "$box", MD_Float32_box);
            case "Float64"  -> code.invokestatic(CD_Float64,  "$box", MD_Float64_box);
            case "Int8"     -> code.invokestatic(CD_Int8,     "$box", MD_Int8_box);
            case "Int16"    -> code.invokestatic(CD_Int16,    "$box", MD_Int16_box);
            case "Int32"    -> code.invokestatic(CD_Int32,    "$box", MD_Int32_box);
            case "Int64"    -> code.invokestatic(CD_Int64,    "$box", MD_Int64_box);
            case "Int128"   -> code.invokestatic(CD_Int128,   "$box", MD_Int128_box);
            case "Nibble"   -> code.invokestatic(CD_Nibble,   "$box", MD_Nibble_box);
            case "UInt8"    -> code.invokestatic(CD_UInt8,    "$box", MD_UInt8_box);
            case "UInt16"   -> code.invokestatic(CD_UInt16,   "$box", MD_UInt16_box);
            case "UInt32"   -> code.invokestatic(CD_UInt32,   "$box", MD_UInt32_box);
            case "UInt64"   -> code.invokestatic(CD_UInt64,   "$box", MD_UInt64_box);
            case "UInt128"  -> code.invokestatic(CD_UInt128,  "$box", MD_UInt128_box);
            case "Date"     -> code.invokestatic(CD_Date,     "$box", MD_Date_box);
            case "Duration" -> code.invokestatic(CD_Duration, "$box", MD_Duration_box);
            default         -> throw new UnsupportedOperationException("Cannot box " + name);
        }
        return code;
    }

    /**
     * Generate Java boxing opcodes for a primitive value of the specified primitive class on the
     * stack.
     *
     * <p>In: an unboxed primitive value<br>
     * Out: the boxed Java reference
     */
    public static CodeBuilder boxJava(CodeBuilder code, ClassDesc cd) {
        assert cd.isPrimitive();

        switch (cd.descriptorString()) {
        case "B": // byte
            code.invokestatic(CD_JavaByte, "valueOf", md(CD_JavaByte, CD_byte));
            break;

        case "Z": // boolean
            code.invokestatic(CD_JavaBoolean, "valueOf", md(CD_JavaBoolean, CD_boolean));
            break;

        case "J": // long
            code.invokestatic(CD_JavaLong, "valueOf", md(CD_JavaLong, CD_long));
            break;

        case "I": // int
            code.invokestatic(CD_JavaInteger, "valueOf", md(CD_JavaInteger, CD_int));
            break;

        case "F": // float
            code.invokestatic(CD_JavaFloat, "valueOf", md(CD_JavaFloat, CD_float));
            break;

        case "D": // double
            code.invokestatic(CD_JavaDouble, "valueOf", md(CD_JavaDouble, CD_double));
            break;

        case "S": // short
            code.invokestatic(CD_JavaShort, "valueOf", md(CD_JavaShort, CD_short));
            break;

        default:
            throw new UnsupportedOperationException();
        }
        return code;
    }

    /**
     * Compute the TypeKind based on the ClassDesc.
     */
    public static TypeKind toTypeKind(ClassDesc cd) {
        return switch (cd.descriptorString()) {
            case "B" -> TypeKind.BYTE;
            case "C" -> TypeKind.CHAR;
            case "D" -> TypeKind.DOUBLE;
            case "F" -> TypeKind.FLOAT;
            case "I" -> TypeKind.INT;
            case "J" -> TypeKind.LONG;
            case "S" -> TypeKind.SHORT;
            case "Z" -> TypeKind.BOOLEAN;
            case "V" -> TypeKind.VOID;
            default  -> TypeKind.REFERENCE;
        };
    }

    /**
     * Load the context and a synchronous calling-convention flag onto the Java stack.
     */
    public static CodeBuilder loadCtx(CodeBuilder code) {
        return loadCtx(code, ASYNC_FALSE);
    }

    /**
     * Load the context and asynchronous calling-convention flag onto the Java stack.
     *
     * @param asyncSlot  the Java slot holding the flag, or {@link #ASYNC_FALSE}/{@link #ASYNC_TRUE}
     *                   for a constant flag
     */
    public static CodeBuilder loadCtx(CodeBuilder code, int asyncSlot) {
        loadCtxOnly(code);
        return loadAsync(code, asyncSlot);
    }

    /**
     * Load only the context, for Java constructors and helpers without the Ecstasy calling
     * convention.
     */
    public static CodeBuilder loadCtxOnly(CodeBuilder code) {
        code.aload(code.parameterSlot(0));
        return code;
    }

    /**
     * Load an asynchronous calling-convention flag from a Java slot or a constant sentinel.
     *
     * @param asyncSlot  the Java slot holding the flag, or {@link #ASYNC_FALSE}/{@link #ASYNC_TRUE}
     *                   for a constant flag
     */
    public static CodeBuilder loadAsync(CodeBuilder code, int asyncSlot) {
        if (asyncSlot >= 0) {
            code.iload(asyncSlot);
        } else {
            assert asyncSlot == ASYNC_FALSE || asyncSlot == ASYNC_TRUE;
            loadBoolean(code, asyncSlot == ASYNC_TRUE);
        }
        return code;
    }

    private static CodeBuilder loadCtx(BuildContext bctx, CodeBuilder code) {
        return bctx == null
                ? loadCtx(code)
                : bctx.loadCtx(code);
    }

    /**
     * Generate a "load the return value from the context" for the specified Java class. Out: The
     * loaded value is at the java stack top.
     *
     * @param returnIndex the index of the value in the Ctx object
     */
    public static CodeBuilder loadFromContext(CodeBuilder code, ClassDesc cd, int returnIndex) {
        loadFromContext(code, cd, returnIndex, code.parameterSlot(0));
        return code;
    }

    /**
     * Generate a load of a return value from the specified context slot.
     */
    public static CodeBuilder loadFromContext(CodeBuilder code, ClassDesc cd, int returnIndex, int ctxSlot) {
        assert returnIndex >= 0;

        code.aload(ctxSlot);
        if (cd.isPrimitive()) {
            if (returnIndex < 8) {
                code // r = $ctx.i"returnIndex"
                    .getfield(CD_Ctx, "i" + returnIndex, CD_long);
            } else {
                code // r = $ctx.iN[returnIndex-8]
                    .getfield(CD_Ctx, "iN", CD_long.arrayType())
                    .loadConstant(returnIndex - 8)
                    .laload();
            }

            // convert the long to the corresponding Java primitive
            switch (cd.descriptorString()) {
            case "I", "S", "B", "Z":
                code.l2i();
                break;
            case "J":
                break;
            case "F":
                code.l2i().invokestatic(CD_JavaFloat, "intBitsToFloat", MD_I2F);
                break;
            case "D":
                code.invokestatic(CD_JavaDouble, "longBitsToDouble", MD_L2D);
                break;
            default:
                throw new IllegalStateException();
            }
        } else {
            if (returnIndex < 8) {
                code // r = $ctx.o"returnIndex"
                    .getfield(CD_Ctx, "o" + returnIndex, CD_JavaObject);
            } else {
                code // r = $ctx.oN[returnIndex-8]
                    .getfield(CD_Ctx, "oN", CD_JavaObject.arrayType())
                    .loadConstant(returnIndex - 8)
                    .aaload();
            }
            if (!cd.equals(CD_Object)) {
                code.checkcast(cd);
            }
        }
        return code;
    }

    /**
     * Generate a "store the return value to the context" for the specified Java class.
     * In: The value to store is at the java stack top.
     */
    public static CodeBuilder storeToContext(CodeBuilder code, ClassDesc cd, int returnIndex) {
        storeToContext(code, cd, returnIndex, code.parameterSlot(0));
        return code;
    }

    /**
     * Generate a store of a return value into the specified context slot.
     */
    public static CodeBuilder storeToContext(CodeBuilder code, ClassDesc cd, int returnIndex, int ctxSlot) {
        assert returnIndex >= 0;

        code.aload(ctxSlot);

        String descriptor = cd.descriptorString();
        if (cd.isPrimitive() && (descriptor.equals("J") || descriptor.equals("D"))) {
             // the value is a "long" or "double" that occupies two slots
             // stack (lvalue, lvalue2, $ctx) -> ($ctx, lvalue, lvalue2)
            code.dup_x2().pop();
        } else {
            // stack (value, $ctx) -> ($ctx, value)
            code.swap();
        }

        if (cd.isPrimitive()) {
            // all primitives are stored into "long" fields; convert
            switch (descriptor) {
            case "I", "S", "B", "Z":
                code.i2l();
                break;
            case "J":
                break;
            case "F":
                code.invokestatic(CD_JavaFloat, "floatToRawIntBits", MD_F2I).i2l();
                break;
            case "D":
                code.invokestatic(CD_JavaDouble, "doubleToRawLongBits", MD_D2L);
                break;
            default:
                throw new IllegalStateException();
            }

            if (returnIndex < 8) {
                code // $ctx.i"returnIndex" = r
                    .putfield(CD_Ctx, "i" + returnIndex, CD_long);
            } else {
                code // $ctx.storeLong(r, returnIndex-8)
                    .loadConstant(returnIndex - 8)
                    .invokevirtual(CD_Ctx, "storeLong", md(CD_void, CD_long, CD_int));
            }
        } else {
            if (returnIndex < 8) {
                code // $ctx.o"returnIndex" = r
                    .putfield(CD_Ctx, "o" + returnIndex, CD_JavaObject);
            } else {
                code // $ctx.storeRef(r, returnIndex-8)
                    .loadConstant(returnIndex - 8)
                    .invokevirtual(CD_Ctx, "storeRef", md(CD_void, CD_JavaObject, CD_int));
            }
        }
        return code;
    }

    /**
     * Load the Future for the specified Ecstasy return from the calling context.
     *
     * @param returnIndex  the zero-based Ecstasy return index, including the primary return
     */
    public static CodeBuilder loadFuture(CodeBuilder code, int returnIndex, int ctxSlot) {
        code.aload(ctxSlot);
        if (returnIndex < 8) {
            code.getfield(CD_Ctx, "f" + returnIndex, CD_JavaObject);
        } else {
            code.getfield(CD_Ctx, "fN", CD_JavaObject.arrayType())
                .loadConstant(returnIndex - 8)
                .aaload();
        }
        return code.checkcast(CD_nFuture);
    }

    /**
     * Store the Future on the Java stack into the specified Ecstasy return's context slot.
     *
     * @param returnIndex  the zero-based Ecstasy return index, including the primary return
     */
    public static CodeBuilder storeFuture(CodeBuilder code, int returnIndex, int ctxSlot) {
        if (returnIndex < 8) {
            code.aload(ctxSlot)
                .swap()
                .putfield(CD_Ctx, "f" + returnIndex, CD_JavaObject);
        } else {
            int valueSlot = code.allocateLocal(TypeKind.REFERENCE);
            code.astore(valueSlot)
                .aload(ctxSlot)
                .loadConstant(returnIndex - 8)
                .aload(valueSlot)
                .invokevirtual(CD_Ctx, "storeFuture", md(CD_void, CD_int, CD_JavaObject));
        }
        return code;
    }

    /**
     * Generate a "checkcast" that transforms a potential CCE into a TypeMismatch.
     */
    public void generateCheckCast(CodeBuilder code, TypeConstant typeTo) {
        generateCheckCast(code, typeTo, code.parameterSlot(0));
    }

    /**
     * Generate a "checkcast" using the Ctx in the specified slot for a potential TypeMismatch.
     */
    public void generateCheckCast(CodeBuilder code, TypeConstant typeTo, int ctxSlot) {
        Label startLabel   = code.newLabel();
        Label endLabel     = code.newLabel();
        Label successLabel = code.newLabel();

        ClassDesc cd = getCCDesc(typeTo);
        code.labelBinding(startLabel)
            .checkcast(cd)
            .goto_(successLabel)
            .labelBinding(endLabel);
        throwTypeMismatch(code, cd.descriptorString(), ctxSlot);

        code.labelBinding(successLabel)
            .exceptionCatch(startLabel, endLabel, endLabel,
                ClassDesc.of("java.lang.ClassCastException"));
    }

    /**
     * Add the code to throw an Ecstasy exception. The code we produce is equivalent to:
     * {@code throw new Exception(ctx).$init(ctx, false, text, null);}
     */
    public static CodeBuilder throwException(CodeBuilder code, ClassDesc exCD, String text) {
        throwException(code, exCD, text, code.parameterSlot(0));
        return code;
    }

    /**
     * Add the code to throw an Ecstasy exception using the Ctx in the specified slot.
     */
    public static CodeBuilder throwException(CodeBuilder code, ClassDesc exCD, String text, int ctxSlot) {
        invokeDefaultConstructor(code, exCD, ctxSlot, -1);
        code.aload(ctxSlot)
            .iconst_0();
        code.loadConstant(text)
            .aconst_null()
            .invokevirtual(exCD, "$init", mdx(
                CD_nException, CD_JavaString, CD_Throwable))
            .athrow();
        return code;
    }

    /**
     * Add the code to throw a "TypeMismatch" exception.
     */
    public static CodeBuilder throwTypeMismatch(CodeBuilder code, String text, int ctxSlot) {
        throwException(code, ClassDesc.of(N_TypeMismatch), text, ctxSlot);
        return code;
    }

    /**
     * Add the code to throw an "OutOfBounds" exception.
     */
    public static CodeBuilder throwOutOfBounds(CodeBuilder code, String text, int ctxSlot) {
        throwException(code, ClassDesc.of(N_OutOfBounds), text, ctxSlot);
        return code;
    }

    /**
     * Add the code to throw an "IllegalState" exception.
     */
    public static CodeBuilder throwIllegalState(CodeBuilder code, String text, int ctxSlot) {
        throwException(code, ClassDesc.of(N_IllegalState), text, ctxSlot);
        return code;
    }

    /**
     * Add the code to throw an "ReadOnly" exception.
     */
    public static CodeBuilder throwReadOnly(CodeBuilder code, String text, int ctxSlot) {
        throwException(code, ClassDesc.of(N_ReadOnly), text, ctxSlot);
        return code;
    }

    /**
     * Convert the "void construct$17(...)" specified by jmdCtor to a new MethodDesc for
     * "This new$17(...)".
     */
    public static JitMethodDesc convertConstructToNew(TypeInfo typeInfo, ClassDesc cd,
                                                      JitCtorDesc jmdCtor) {
        JitParamDesc retDesc = new JitParamDesc(typeInfo.getType(), Specific, cd, 0, -1, false);

        JitParamDesc[] standardReturns  = new JitParamDesc[] {retDesc};
        JitParamDesc[] optimizedReturns = jmdCtor.isOptimized ? standardReturns : null;
        boolean        hasType          = typeInfo.getType().hasJitRuntimeType();
        boolean        hasOuter         = typeInfo.getClassStructure().isInstanceChild();
        return hasType || hasOuter
            ? new JitCtorDesc(typeInfo.getType(),
                    /*targetCD*/ null, /*addCtorCtx*/ false, hasType, hasOuter,
                    standardReturns,  jmdCtor.standardParams,
                    optimizedReturns, jmdCtor.optimizedParams)
            : new JitMethodDesc(typeInfo.getType(),
                    standardReturns, jmdCtor.standardParams,
                    optimizedReturns, jmdCtor.optimizedParams, true);
    }

    /**
     * Obtain a virtual child's instantiator-router descriptor for class-of-class dispatch.
     * The instantiator interface declares this router with the resolved type and outer object,
     * even when the corresponding static instantiator does not need a TypeConstant argument.
     * The original child supplies the return contract; the target supplies its annotations.
     *
     * @param constructor  the original virtual-child constructor
     * @param targetType   the child type being constructed
     */
    public JitCtorDesc getChildConstructorDesc(MethodInfo constructor, TypeConstant targetType) {
        TypeInfo     info = constructor.getTypeInfo();
        TypeConstant type = info.getType().removeAnnotations().getJitType(typeSystem);

        if (targetType.isAnnotated()) {
            type = type.adoptAnnotations(pool(), targetType.getJitType(typeSystem));
        }

        JitMethodDesc jmd = convertConstructToNew(info, getCCDesc(type),
                (JitCtorDesc) constructor.getJitDesc(this, type));
        return new JitCtorDesc(type, null, false, true, true,
                jmd.standardReturns, jmd.standardParams, jmd.optimizedReturns, jmd.optimizedParams);
    }

    /**
     * Call the "new$" [static] method.
     *
     * @param argsLoader the function (consumer) that is responsible for loading the arguments
     *                   on the Java stack
     */
    public JitMethodDesc callNew(BuildContext bctx, CodeBuilder code, TypeConstant typeTarget,
                                 MethodConstant idCtor, Consumer<JitMethodDesc> argsLoader,
                                 int ctxSlot) {
        return callNew(bctx, code, typeTarget, idCtor, null, argsLoader, ctxSlot);
    }

    /**
     * Call the "$new" (instantiator) static method, optionally supplying the outer (parent) object.
     * Virtual children resolve against their runtime parent and call an instantiator router on
     * the child's class-of-class through its instantiator interface; other classes use the
     * instantiator directly.
     *
     * @see "doc/jit_class_names.txt"
     */
    public JitMethodDesc callNew(BuildContext bctx, CodeBuilder code, TypeConstant targetType,
                                 MethodConstant ctorId, RegisterInfo outer,
                                 Consumer<JitMethodDesc> argsLoader, int ctxSlot) {
        TypeInfo   targetInfo = targetType.ensureTypeInfo();
        MethodInfo ctor       = targetInfo.getMethodById(ctorId);

        if (ctor == null) {
            targetInfo = targetType.ensureAccess(Access.PRIVATE).ensureTypeInfo();
            ctor       = targetInfo.getMethodById(ctorId);
        }

        if (ctor == null) {
            throw new RuntimeException("Unresolvable constructor \"" +
                    ctorId.getValueString() + "\" for " + targetType.getValueString());
        }

        ClassDesc targetCD = targetType.isVirtualChild()
                ? getCCDesc(targetType)
                : getICDesc(targetType);

        if (targetType.isVirtualChild()) {
            assert outer != null : "Virtual child without an outer";
            assert bctx  != null : "Out of context";

            MethodInfo    origin       = ctor.getChildConstructorOrigin();
            JitCtorDesc   instorRouter = getChildConstructorDesc(origin, targetType);
            String        targetName   = instorRouter.typeTarget.getJitImplName(typeSystem);
            ClassDesc     instorIface  = ClassDesc.of(TypeSystem.funkyInterface(targetName));
            String        instorName   = origin.ensureJitMethodName(typeSystem).replace("construct", NEW);
            JitMethodDesc instorMD     = convertConstructToNew(targetInfo, targetCD,
                                                (JitCtorDesc) ctor.getJitDesc(this, targetType));

            JitMethodDesc callMD = instorRouter;
            if (targetType.isAnnotated()) {
                JitCallDesc call = AnnotationHelper.getInstantiatorCall(bctx, targetType, instorName, instorRouter);
                instorName = call.name();
                callMD     = call.jmd();
            }

            MethodTypeDesc md;
            if (callMD.isOptimized) {
                md          = callMD.optimizedMD;
                instorName += OPT;
            } else {
                md = callMD.standardMD;
            }

            // evaluate the outer once; its runtime type selects both the child override and JIC
            RegisterInfo outerReg = outer.load(code);
            if (outerReg.type().isJitCCInterface(typeSystem)) {
                code.checkcast(CD_nObject);
            }

            // childType   = outer.$childType(ctx, false, targetType);
            // instorIface = (InstorIface) nType.$ensureType(ctx, false, childType)
            //         .$xvmClass(ctx, false);
            // target      = (Target) instorIface.$new(ctx, false, childType, outer, args...);
            // or $new$p
            int outerSlot = bctx.storeTempValue(code, CD_nObject);
            code.aload(outerSlot)
                .aload(ctxSlot)
                .iconst_0();
            loadTypeConstant(bctx, code, targetType);
            code.invokevirtual(CD_nObject, "$childType", MD_xvmChildType);

            int typeSlot = bctx.storeTempValue(code, CD_TypeConstant);
            code.aload(ctxSlot)
                .iconst_0()
                .aload(typeSlot)
                .invokestatic(CD_nType, "$ensureType", MD_EnsureType)
                .aload(ctxSlot)
                .iconst_0()
                .invokevirtual(CD_nType, "$xvmClass", MD_xvmClass)
                .checkcast(instorIface)
                .aload(ctxSlot)
                .iconst_0()
                .aload(typeSlot)
                .aload(outerSlot);
            argsLoader.accept(instorRouter);

            if (targetType.isAnnotated()) {
                AnnotationHelper.loadAnnotationConstructorArgs(bctx, code, targetType);
            }
            code.invokeinterface(instorIface, instorName, md);

            if (!md.returnType().equals(targetCD)) {
                // every override returns the base child type in its Java descriptor
                code.checkcast(targetCD);
            }
            return instorMD;
        } else {
            String        instorName = ctor.ensureJitMethodName(typeSystem).replace("construct", NEW);
            JitMethodDesc instorMD   = convertConstructToNew(targetInfo, targetCD,
                                        (JitCtorDesc) ctor.getJitDesc(this, targetType));

            JitMethodDesc callMD = instorMD;
            if (targetType.isAnnotated()) {
                assert bctx  != null : "Out of context";

                JitCallDesc call = AnnotationHelper.getInstantiatorCall(
                        bctx, targetType, instorName, (JitCtorDesc) instorMD);
                instorName = call.name();
                callMD     = call.jmd();
            }

            MethodTypeDesc md;
            if (callMD.isOptimized) {
                md          = callMD.optimizedMD;
                instorName += OPT;
            } else {
                md = callMD.standardMD;
            }

            // target = Target.$new(ctx, false, [type], [outer], args...); // or $new$p
            code.aload(ctxSlot)
                .iconst_0();
            if (targetType.hasJitRuntimeType()) {
                loadTypeConstant(bctx, code, targetType);
            }
            if (outer != null) {
                outer.load(code);
                if (outer.type().isJitCCInterface(typeSystem)) {
                    code.checkcast(CD_nObject);
                }
            }
            argsLoader.accept(instorMD);

            if (targetType.isAnnotated()) {
                AnnotationHelper.loadAnnotationConstructorArgs(bctx, code, targetType);
            }
            code.invokestatic(targetCD, instorName, md);
            return callMD;
        }
    }

    /**
     * Convert a supplied argument on the Java stack to the parameter's calling convention.
     *
     * @param argIndex  the zero-based explicit argument index
     * @param srcReg    the description of the value already loaded on the Java stack
     * @param ctxSlot   the local slot containing Ctx
     */
    public void convertCallArgument(CodeBuilder code, JitMethodDesc jmd, int argIndex,
                                    RegisterInfo srcReg, int ctxSlot) {
        JitParamDesc pd        = jmd.getParam(argIndex);
        JitFlavor    dstFlavor = pd.flavor;
        JitFlavor    srcFlavor = srcReg.flavor();

        if (srcFlavor == AlwaysNull) {
            // a narrowed Null is loaded as the boxed singleton, just like a Null constant
            srcFlavor = Specific;
        }
        if (srcFlavor == dstFlavor) {
            if (srcFlavor == Specific && !srcReg.cd().equals(pd.cd) &&
                    !srcReg.type().isJitAssignableTo(typeSystem, pd.type)) {
                generateCheckCast(code, pd.type, ctxSlot);
            }
            return;
        }

        // possible transformations are:
        //  - Specific  -> Specific           (String s; f(s) with f(Stringable))
        //  - Specific  -> Widened            (String s; f(s) with f(Int|String))
        //  - Specific  -> NullablePrimitive  (f(Null) with f(Int?))
        //  - Primitive -> Widened            (Int n; f(n) with f(Int|String))
        //  - Primitive -> NullablePrimitive  (Int n; f(n) with f(Int?))
        //  - NullablePrimitive -> Specific   (Int? n; f(n) with f(Object)
        //  - Widened -> Primitive            (Int|String n narrowed to Int; f(n) with f(Int))
        //  - Widened -> NullablePrimitive    (Int?|String n narrowed to Int?; f(n) with f(Int?))
        switch (srcFlavor.name() + "->" + dstFlavor.name()) {
        case "Specific->SpecificWithDefault":
            if (!srcReg.cd().equals(pd.cd) &&
                    !srcReg.type().isJitAssignableTo(typeSystem, pd.type)) {
                generateCheckCast(code, pd.type, ctxSlot);
            }
            return;

        case "Widened->Specific",
             "Widened->SpecificWithDefault":
            if (!srcReg.cd().equals(pd.cd)) {
                generateCheckCast(code, pd.type, ctxSlot);
            }
            return;

        case "Widened->WidenedWithDefault":
            return;

        case "Widened->Primitive",
             "Widened->XvmPrimitive":
            if (!srcReg.cd().equals(getCCDesc(pd.type))) {
                generateCheckCast(code, pd.type, ctxSlot);
            }
            unbox(code, pd.type);
            return;

        case "Widened->NullablePrimitive",
             "Widened->NullableXvmPrimitive":
            unboxNullable(code, pd.type, getCCDesc(pd.type.removeNullable()));
            return;

        case "Specific->Widened",
             "Specific->WidenedWithDefault":
            if (srcReg.type().isJitCCInterface(typeSystem)) {
                code.checkcast(CD_nObject);
            }
            return;

        case "Specific->NullablePrimitive",
             "Specific->NullablePrimitiveWithDefault":
            assert srcReg.type().isOnlyNullable();
            code.pop(); // throw away Null; load the default value and "true"
            defaultLoad(code, pd.cd);
            code.iconst_1();
            return;

        case "Specific->NullableXvmPrimitive",
             "Specific->NullableXvmPrimitiveWithDefault": {
            assert srcReg.type().isOnlyNullable();
            code.pop(); // throw away Null; load the default primitive values and "true"
            assert pd.index != -1;
            int[] anIndexes = jmd.getAllOptimizedParamIndexes(pd.index);
            // the last opt arg will be the boolean flag, fill the others with the default
            for (int nIndex = 0; nIndex < anIndexes.length - 1; nIndex++) {
                defaultLoad(code, jmd.optimizedParams[anIndexes[nIndex]].cd);
            }
            // add the boolean "true" (same as int "1") to indicate Null
            code.iconst_1();
            return;
        }

        case "Primitive->Specific",
             "Primitive->SpecificWithDefault",
             "Primitive->Widened",
             "Primitive->WidenedWithDefault",
             "XvmPrimitive->Specific",
             "XvmPrimitive->SpecificWithDefault",
             "XvmPrimitive->Widened",
             "XvmPrimitive->WidenedWithDefault":
            assert srcReg.type().isJitAssignableTo(typeSystem, pd.type);
            box(code, srcReg.type());
            return;

        case "Primitive->NullablePrimitive",
             "Primitive->PrimitiveWithDefault",
             "Primitive->NullablePrimitiveWithDefault",
             "XvmPrimitive->NullableXvmPrimitive",
             "XvmPrimitive->XvmPrimitiveWithDefault",
             "XvmPrimitive->NullableXvmPrimitiveWithDefault":
            // loadArgument() has already loaded the value; just load "false"
            code.iconst_0();
            return;

        case "NullablePrimitive->Specific",
             "NullablePrimitive->SpecificWithDefault",
             "NullablePrimitive->Widened",
             "NullablePrimitive->WidenedWithDefault": {
            // loadArgument() has already loaded the value and the boolean
            Label ifTrue = code.newLabel();
            Label endIf  = code.newLabel();

            code.ifne(ifTrue);
            box(code, srcReg.type().removeNullable());
            code.goto_(endIf)
                    .labelBinding(ifTrue);
            pop(code, srcReg.cd());
            loadNull(code);
            code.labelBinding(endIf);
            return;
        }

        case "NullablePrimitive->Primitive",
             "NullableXvmPrimitive->XvmPrimitive":
            assert !srcReg.type().isOnlyNullable();
            // pop the nullable flag
            code.pop();
            return;

        case "NullablePrimitive->NullablePrimitiveWithDefault":
            // loadArgument() has already loaded an int representing a boolean value; both
            // 0 and 1 will work as expected (-1 representing a default is never coming in)
            return;

        case "NullableXvmPrimitive->Specific",
             "NullableXvmPrimitive->SpecificWithDefault",
             "NullableXvmPrimitive->Widened",
             "NullableXvmPrimitive->WidenedWithDefault": {
            // loadArgument() has already loaded the value and the boolean
            Label ifTrue = code.newLabel();
            Label endIf  = code.newLabel();

            code.ifne(ifTrue);
            box(code, srcReg.type().removeNullable());
            code.goto_(endIf)
                    .labelBinding(ifTrue);
            for (ClassDesc cd : JitTypeDesc.getXvmPrimitiveClasses(srcReg.type())) {
                pop(code, cd);
            }
            loadNull(code);
            code.labelBinding(endIf);
            return;
        }

        default:
            throw new UnsupportedOperationException("Not implemented: src=" + srcFlavor +
                    "; dst=" + dstFlavor);
        }
    }

    /**
     * For a given class name create a name for an associated class of the specified shape.
     */
    public static String getShapeName(String className, ClassfileShape shape) {
        int simpleOffset = Math.max(className.lastIndexOf('.'), className.lastIndexOf('$'));
        assert simpleOffset > 0;
        String simpleName = className.substring(simpleOffset + 1);
        return className.substring(0, simpleOffset + 1) + shape.prefix + simpleName;
    }

    /**
     * For a given class name create a ClassDesc for an associated class of the specified shape.
     */
    public static ClassDesc getShapeDesc(String className, ClassfileShape shape) {
        return ClassDesc.of(getShapeName(className, shape));
    }

    /**
     * Primitive classes don't have fields; Char#codepoint and Bit#literal are represented by
     * pseudo-fields.
     */
    public boolean isPrimitivePseudoField(TypeConstant typeContainer, PropertyConstant propId) {
        if (typeContainer.getAccess() != Access.STRUCT) {
            return false;
        }

        TypeConstant type = typeContainer.removeAccess();
        String       name = propId.getName();
        return type.equals(pool().typeChar()) && name.equals("codepoint") ||
               type.equals(pool().typeBit())  && name.equals("literal");
    }

    /**
     * Load a primitive pseudo-field. The primitive target is already on the Java stack.
     */
    public PropertyInfo loadPrimitivePseudoField(CodeBuilder code, RegisterInfo targetReg,
                                                 PropertyConstant propId, int ctxSlot) {
        TypeConstant typeContainer = targetReg.type();
        assert isPrimitivePseudoField(typeContainer, propId);

        if (!targetReg.flavor().isOptimized) {
            unbox(code, typeContainer);
        }

        return typeContainer.removeAccess().equals(pool().typeBit())
            ? loadProperty(code, typeContainer, propId, true, ctxSlot) // "literal"
            : propId.getPropertyInfo(targetReg.type());                // "codepoint"
    }

    /**
     * Adjust the int value on the stack according to its type.
     */
    public static CodeBuilder adjustIntValue(CodeBuilder code, TypeConstant type) {
        switch (type.getSingleUnderlyingClass(false).getName()) {
            case "Bit"    -> code.i2b().ldc(0x01).iand();
            case "Nibble" -> code.ldc(0x0F).iand();
            case "Int8"   -> code.i2b();
            case "UInt8"  -> code.ldc(0xFF).iand();
            case "Int16"  -> code.i2s();
            case "UInt16" -> code.ldc(0xFFFF).iand();
            case "Int32",
                 "UInt32",
                 "Char"   -> {}
            default       -> throw new IllegalStateException();
        }
        return code;
    }

    /**
     * Normalize a value that has just been loaded from a primitive backing field.
     *
     * <p>In: the raw result of the {@code getfield}/{@code getstatic}, i.e. the field's declared
     * carrier as the JVM widens it to a computational type; {@code boolean}, {@code byte} and
     * {@code short} fields all arrive as an {@code int}, sign-extended for the signed ones.<br>
     * Out: that same single value in the register form the rest of the generated code expects.
     * The stack depth never changes.
     *
     * <p>The types that need normalizing are the ones whose register form is unsigned but whose
     * field carrier is a signed {@code byte} or {@code short}: {@code Byte}/{@code UInt8} and
     * {@code Float8e4}/{@code Float8e5} in a {@code byte}, {@code UInt16} in a {@code short}. For
     * those the field load sign-extends, so the high bits have to be masked off again to get back
     * the unsigned register form, exactly as {@link #adjustIntValue} does after arithmetic.
     *
     * <p>Everything else is taken as is: the signed types want the sign extension, {@code Nibble}
     * holds 0 to 15 and so is always positive in its {@code byte}, {@code Bit} and {@code Boolean}
     * load as 0 or 1, and the remaining carriers are not narrowed at all.
     *
     * @param code  the code builder
     * @param type  the type of the field that was just loaded; a nullable form is accepted
     */
    public static CodeBuilder normalizePrimitiveField(CodeBuilder code, TypeConstant type) {
        TypeConstant baseType = type.removeNullable();
        if (baseType.isJavaPrimitive()) {
            switch (baseType.getSingleUnderlyingClass(false).getName()) {
                case "Byte", "UInt8", "Float8e4", "Float8e5" -> code.ldc(0xFF).iand();
                case "UInt16"                                -> code.ldc(0xFFFF).iand();
            }
        }
        return code;
    }

    /**
     * @return true iff code from the component of the specified format is embedded in an
     *         incorporating class
     */
    public static boolean isEmbedded(Format format) {
        return format == Format.MIXIN || format == Format.ANNOTATION;
    }

    // ----- TEMPORARY: debugging support ----------------------------------------------------------

    /**
     * Adds a log message generation (this also allows to break in the debugger).
     */
    public static CodeBuilder addLog(CodeBuilder code, int ctxSlot, String message) {
        code.aload(ctxSlot)
            .loadConstant(message)
            .invokevirtual(CD_Ctx, "log", md(CD_void, CD_JavaString));
        return code;
    }

    /**
     * TODO: replace with more configurable
     *
     * @return true to generate the debug info into the bytecode
     */
    public boolean isDebugInfo() {
        return true;
    }

    /**
     * Represents an operation that loads a value onto the Java stack.
     */
    @FunctionalInterface
    public interface Loader {
        /**
         * Load a value onto the Java stack.
         *
         * @return the register information describing the loaded value
         */
        RegisterInfo load();
    }

    /**
     * Represents an operation that loads an explicit call argument onto the Java stack.
     */
    @FunctionalInterface
    public interface ArgLoader {
        /**
         * Load an explicit call argument onto the Java stack.
         *
         * @param argIndex  the zero-based explicit argument index
         *
         * @return the register information describing the loaded value, or {@code null} for an
         *         omitted argument or explicit default marker, leaving the stack unchanged
         */
        RegisterInfo load(int argIndex);
    }

    // ----- native class names --------------------------------------------------------------------

    public static final String N_Array        = "org.xtclang.ecstasy.collections.Array";
    public static final String N_ArrayBit     = "org.xtclang.ecstasy.collections.ArrayᐸBitᐳ";
    public static final String N_ArrayBoolean = "org.xtclang.ecstasy.collections.ArrayᐸBooleanᐳ";
    public static final String N_ArrayChar    = "org.xtclang.ecstasy.collections.ArrayᐸCharᐳ";
    public static final String N_ArrayDec32   = "org.xtclang.ecstasy.collections.ArrayᐸDec32ᐳ";
    public static final String N_ArrayDec64   = "org.xtclang.ecstasy.collections.ArrayᐸDec64ᐳ";
    public static final String N_ArrayDec128  = "org.xtclang.ecstasy.collections.ArrayᐸDec128ᐳ";
    public static final String N_ArrayFloat8e4 = "org.xtclang.ecstasy.collections.ArrayᐸFloat8e4ᐳ";
    public static final String N_ArrayFloat8e5 = "org.xtclang.ecstasy.collections.ArrayᐸFloat8e5ᐳ";
    public static final String N_ArrayBFloat16 = "org.xtclang.ecstasy.collections.ArrayᐸBFloat16ᐳ";
    public static final String N_ArrayFloat16 = "org.xtclang.ecstasy.collections.ArrayᐸFloat16ᐳ";
    public static final String N_ArrayFloat32 = "org.xtclang.ecstasy.collections.ArrayᐸFloat32ᐳ";
    public static final String N_ArrayFloat64 = "org.xtclang.ecstasy.collections.ArrayᐸFloat64ᐳ";
    public static final String N_ArrayNibble  = "org.xtclang.ecstasy.collections.ArrayᐸNibbleᐳ";
    public static final String N_ArrayInt8    = "org.xtclang.ecstasy.collections.ArrayᐸInt8ᐳ";
    public static final String N_ArrayInt16   = "org.xtclang.ecstasy.collections.ArrayᐸInt16ᐳ";
    public static final String N_ArrayInt32   = "org.xtclang.ecstasy.collections.ArrayᐸInt32ᐳ";
    public static final String N_ArrayInt64   = "org.xtclang.ecstasy.collections.ArrayᐸInt64ᐳ";
    public static final String N_ArrayInt128  = "org.xtclang.ecstasy.collections.ArrayᐸInt128ᐳ";
    public static final String N_ArrayUInt8   = "org.xtclang.ecstasy.collections.ArrayᐸUInt8ᐳ";
    public static final String N_ArrayUInt16  = "org.xtclang.ecstasy.collections.ArrayᐸUInt16ᐳ";
    public static final String N_ArrayUInt32  = "org.xtclang.ecstasy.collections.ArrayᐸUInt32ᐳ";
    public static final String N_ArrayUInt64  = "org.xtclang.ecstasy.collections.ArrayᐸUInt64ᐳ";
    public static final String N_ArrayUInt128 = "org.xtclang.ecstasy.collections.ArrayᐸUInt128ᐳ";
    public static final String N_ArrayDate    = "org.xtclang.ecstasy.collections.ArrayᐸDateᐳ";
    public static final String N_ArrayDuration = "org.xtclang.ecstasy.collections.ArrayᐸDurationᐳ";
    public static final String N_ArrayObj     = "org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ";
    public static final String N_Bit          = "org.xtclang.ecstasy.numbers.Bit";
    public static final String N_Boolean      = "org.xtclang.ecstasy.Boolean";
    public static final String N_Char         = "org.xtclang.ecstasy.text.Char";
    public static final String N_Class        = "org.xtclang.ecstasy.reflect.Class";
    public static final String N_Dec32        = "org.xtclang.ecstasy.numbers.Dec32";
    public static final String N_Dec64        = "org.xtclang.ecstasy.numbers.Dec64";
    public static final String N_Dec128       = "org.xtclang.ecstasy.numbers.Dec128";
    public static final String N_Function     = "org.xtclang.ecstasy.reflect.Function";
    public static final String N_Enumeration  = "org.xtclang.ecstasy.reflect.Enumeration";
    public static final String N_Exception    = "org.xtclang.ecstasy.Exception";
    public static final String N_Hashable     = "org.xtclang.ecstasy.collections.Hashable";
    public static final String N_Float8e4     = "org.xtclang.ecstasy.numbers.Float8e4";
    public static final String N_Float8e5     = "org.xtclang.ecstasy.numbers.Float8e5";
    public static final String N_BFloat16     = "org.xtclang.ecstasy.numbers.BFloat16";
    public static final String N_Float16      = "org.xtclang.ecstasy.numbers.Float16";
    public static final String N_Float32      = "org.xtclang.ecstasy.numbers.Float32";
    public static final String N_Float64      = "org.xtclang.ecstasy.numbers.Float64";
    public static final String N_FPNumber     = "org.xtclang.ecstasy.numbers.FPNumber";
    public static final String N_IntLiteral   = "org.xtclang.ecstasy.numbers.IntLiteral";
    public static final String N_Int8         = "org.xtclang.ecstasy.numbers.Int8";
    public static final String N_Int16        = "org.xtclang.ecstasy.numbers.Int16";
    public static final String N_Int32        = "org.xtclang.ecstasy.numbers.Int32";
    public static final String N_Int64        = "org.xtclang.ecstasy.numbers.Int64";
    public static final String N_Int128       = "org.xtclang.ecstasy.numbers.Int128";
    public static final String N_IllegalState = "org.xtclang.ecstasy.IllegalState";
    public static final String N_IterableChar = "org.xtclang.ecstasy.IterableᐸCharᐳ";
    public static final String N_Nibble       = "org.xtclang.ecstasy.numbers.Nibble";
    public static final String N_Null         = "org.xtclang.ecstasy.Nullable$Null";
    public static final String N_Number       = "org.xtclang.ecstasy.numbers.Number";
    public static final String N_Object       = "org.xtclang.ecstasy.Object";
    public static final String N_Ordered      = "org.xtclang.ecstasy.Ordered";
    public static final String N_OutOfBounds  = "org.xtclang.ecstasy.OutOfBounds";
    public static final String N_RangeInt64   = "org.xtclang.ecstasy.RangeᐸInt64ᐳ";
    public static final String N_ReadOnly     = "org.xtclang.ecstasy.ReadOnly";
    public static final String N_Ref          = "org.xtclang.ecstasy.reflect.Ref";
    public static final String N_String       = "org.xtclang.ecstasy.text.String";
    public static final String N_TypeMismatch = "org.xtclang.ecstasy.TypeMismatch";
    public static final String N_UInt8        = "org.xtclang.ecstasy.numbers.UInt8";
    public static final String N_UInt16       = "org.xtclang.ecstasy.numbers.UInt16";
    public static final String N_UInt32       = "org.xtclang.ecstasy.numbers.UInt32";
    public static final String N_UInt64       = "org.xtclang.ecstasy.numbers.UInt64";
    public static final String N_UInt128      = "org.xtclang.ecstasy.numbers.UInt128";
    public static final String N_Var          = "org.xtclang.ecstasy.reflect.Var";
    public static final String N_Date         = "org.xtclang.ecstasy.temporal.Date";
    public static final String N_Duration     = "org.xtclang.ecstasy.temporal.Duration";
    public static final String N_AppenderChar = "org.xtclang.ecstasy.AppenderᐸCharᐳ";

    public static final String N_nConst       = "org.xtclang.ecstasy.nConst";
    public static final String N_nEnum        = "org.xtclang.ecstasy.nEnum";
    public static final String N_nException   = "org.xtclang.ecstasy.nException";
    public static final String N_nFunction    = "org.xtclang.ecstasy.nFunction";
    public static final String N_nFuture      = "org.xtclang.ecstasy.nFuture";
    public static final String N_nMethod      = "org.xtclang.ecstasy.nMethod";
    public static final String N_nModule      = "org.xtclang.ecstasy.nModule";
    public static final String N_nObj         = "org.xtclang.ecstasy.nObject";
    public static final String N_nPackage     = "org.xtclang.ecstasy.nPackage";
    public static final String N_nRef         = "org.xtclang.ecstasy.reflect.nRef";
    public static final String N_nRefProp     = "org.xtclang.ecstasy.reflect.nRefProp";
    public static final String N_nService     = "org.xtclang.ecstasy.nService";
    public static final String N_nTuple       = "org.xtclang.ecstasy.nTuple";
    public static final String N_nType        = "org.xtclang.ecstasy.nType";
    public static final String N_nUtil        = "org.xtclang.ecstasy.nUtil";

    // ----- well-known method names ---------------------------------------------------------------

    /**
     * The name of the internal equals method expected to be present on XVM primitive types.
     * The signature should be:
     * <pre>{@code
     *     public boolean $equals(primitive p1, primitive p2 ...)
     * }</pre>
     *
     * <p>Where the method returns a boolean and takes as parameters two sets of the primitive
     * types that make up the XVM primitive type.
     * For example, an Int128 type is made up of two Java long values, so its equals signature
     * would be:
     * <pre>{@code
     *     public boolean $equals(long low1, long high1, long low2, long high2)
     * }</pre>
     */
    public static final String XVM_PRIMITIVE_EQUALS = "$equals";

    /**
     * The name of the internal compare method expected to be present on XVM primitive types.
     * The signature should be:
     * <pre>{@code
     *     public int $compare(primitive p1, primitive p2 ...)
     * }</pre>
     *
     * <p>Where the method returns an int and takes as parameters two sets of the primitive
     * types that make up the XVM primitive type.
     * For example, an Int128 type is made up of two Java long values, so its compare signature
     * would be:
     * <pre>{@code
     *     public int $compare(long low1, long high1, long low2, long high2)
     * }</pre>
     */
    public static final String XVM_PRIMITIVE_COMPARE = "$compare";

    // ----- well-known suffixes -------------------------------------------------------------------

    public static final String MODULE     = "¤module"; // the main module class name
    public static final String LAMBDA     = "lambda¤"; // the base of the lambda function name
    public static final String EXT        = "$ext";    // a multi-slot extension field of a primitive field
    public static final String INIT       = "$init";   // the singleton initialization instance method
    public static final String NEW        = "$new";    // the instance creation static method (i.e. instantiator)
    public static final String OPT        = "$p";      // methods that contains primitive types
    public static final String DELEGATE   = "$d";      // methods that delegates to an underlying property

    // ----- well-known class descriptors ----------------------------------------------------------

    public static final ClassDesc CD_Array               = ClassDesc.of(N_Array);
    public static final ClassDesc CD_ArrayBit            = ClassDesc.of(N_ArrayBit);
    public static final ClassDesc CD_ArrayBoolean        = ClassDesc.of(N_ArrayBoolean);
    public static final ClassDesc CD_ArrayChar           = ClassDesc.of(N_ArrayChar);
    public static final ClassDesc CD_ArrayDec32          = ClassDesc.of(N_ArrayDec32);
    public static final ClassDesc CD_ArrayDec64          = ClassDesc.of(N_ArrayDec64);
    public static final ClassDesc CD_ArrayDec128         = ClassDesc.of(N_ArrayDec128);
    public static final ClassDesc CD_ArrayFloat8e4        = ClassDesc.of(N_ArrayFloat8e4);
    public static final ClassDesc CD_ArrayFloat8e5        = ClassDesc.of(N_ArrayFloat8e5);
    public static final ClassDesc CD_ArrayBFloat16        = ClassDesc.of(N_ArrayBFloat16);
    public static final ClassDesc CD_ArrayFloat32        = ClassDesc.of(N_ArrayFloat32);
    public static final ClassDesc CD_ArrayFloat64        = ClassDesc.of(N_ArrayFloat64);
    public static final ClassDesc CD_ArrayInt8           = ClassDesc.of(N_ArrayInt8);
    public static final ClassDesc CD_ArrayInt16          = ClassDesc.of(N_ArrayInt16);
    public static final ClassDesc CD_ArrayInt32          = ClassDesc.of(N_ArrayInt32);
    public static final ClassDesc CD_ArrayInt64          = ClassDesc.of(N_ArrayInt64);
    public static final ClassDesc CD_ArrayInt128         = ClassDesc.of(N_ArrayInt128);
    public static final ClassDesc CD_ArrayNibble         = ClassDesc.of(N_ArrayNibble);
    public static final ClassDesc CD_ArrayUInt8          = ClassDesc.of(N_ArrayUInt8);
    public static final ClassDesc CD_ArrayUInt16         = ClassDesc.of(N_ArrayUInt16);
    public static final ClassDesc CD_ArrayUInt32         = ClassDesc.of(N_ArrayUInt32);
    public static final ClassDesc CD_ArrayUInt64         = ClassDesc.of(N_ArrayUInt64);
    public static final ClassDesc CD_ArrayUInt128        = ClassDesc.of(N_ArrayUInt128);
    public static final ClassDesc CD_ArrayDate           = ClassDesc.of(N_ArrayDate);
    public static final ClassDesc CD_ArrayDuration       = ClassDesc.of(N_ArrayDuration);
    public static final ClassDesc CD_ArrayObj            = ClassDesc.of(N_ArrayObj);
    public static final ClassDesc CD_Class               = ClassDesc.of(N_Class);
    public static final ClassDesc CD_Enumeration         = ClassDesc.of(N_Enumeration);
    public static final ClassDesc CD_Exception           = ClassDesc.of(N_Exception);
    public static final ClassDesc CD_Hashable            = ClassDesc.of(N_Hashable);
    public static final ClassDesc CD_nFunction           = ClassDesc.of(N_nFunction);
    public static final ClassDesc CD_nMethod             = ClassDesc.of(N_nMethod);
    public static final ClassDesc CD_nModule             = ClassDesc.of(N_nModule);
    public static final ClassDesc CD_nPackage            = ClassDesc.of(N_nPackage);

    public static final ClassDesc CD_nConst              = ClassDesc.of(N_nConst);
    public static final ClassDesc CD_nEnum               = ClassDesc.of(N_nEnum);
    public static final ClassDesc CD_nException          = ClassDesc.of(N_nException);
    public static final ClassDesc CD_nFuture             = ClassDesc.of(N_nFuture);
    public static final ClassDesc CD_nObject             = ClassDesc.of(N_nObj);
    public static final ClassDesc CD_nRef                = ClassDesc.of(N_nRef);
    public static final ClassDesc CD_nRefProp            = ClassDesc.of(N_nRefProp);
    public static final ClassDesc CD_nTuple              = ClassDesc.of(N_nTuple);
    public static final ClassDesc CD_nType               = ClassDesc.of(N_nType);
    public static final ClassDesc CD_nUtil               = ClassDesc.of(N_nUtil);

    public static final ClassDesc CD_Bit                 = ClassDesc.of(N_Bit);
    public static final ClassDesc CD_Boolean             = ClassDesc.of(N_Boolean);
    public static final ClassDesc CD_Char                = ClassDesc.of(N_Char);
    public static final ClassDesc CD_Dec32               = ClassDesc.of(N_Dec32);
    public static final ClassDesc CD_Dec64               = ClassDesc.of(N_Dec64);
    public static final ClassDesc CD_Dec128              = ClassDesc.of(N_Dec128);
    public static final ClassDesc CD_Float8e4            = ClassDesc.of(N_Float8e4);
    public static final ClassDesc CD_Float8e5            = ClassDesc.of(N_Float8e5);
    public static final ClassDesc CD_BFloat16            = ClassDesc.of(N_BFloat16);
    public static final ClassDesc CD_Float16             = ClassDesc.of(N_Float16);
    public static final ClassDesc CD_Float32             = ClassDesc.of(N_Float32);
    public static final ClassDesc CD_Float64             = ClassDesc.of(N_Float64);
    public static final ClassDesc CD_Int8                = ClassDesc.of(N_Int8);
    public static final ClassDesc CD_Int16               = ClassDesc.of(N_Int16);
    public static final ClassDesc CD_Int32               = ClassDesc.of(N_Int32);
    public static final ClassDesc CD_Int64               = ClassDesc.of(N_Int64);
    public static final ClassDesc CD_Int128              = ClassDesc.of(N_Int128);
    public static final ClassDesc CD_IntLiteral          = ClassDesc.of(N_IntLiteral);
    public static final ClassDesc CD_Nibble              = ClassDesc.of(N_Nibble);
    public static final ClassDesc CD_Null                = ClassDesc.of(N_Null);
    public static final ClassDesc CD_Object              = ClassDesc.of(N_Object);
    public static final ClassDesc CD_Ordered             = ClassDesc.of(N_Ordered);
    public static final ClassDesc CD_String              = ClassDesc.of(N_String);
    public static final ClassDesc CD_UInt8               = ClassDesc.of(N_UInt8);
    public static final ClassDesc CD_UInt16              = ClassDesc.of(N_UInt16);
    public static final ClassDesc CD_UInt32              = ClassDesc.of(N_UInt32);
    public static final ClassDesc CD_UInt64              = ClassDesc.of(N_UInt64);
    public static final ClassDesc CD_UInt128             = ClassDesc.of(N_UInt128);
    public static final ClassDesc CD_Date                = ClassDesc.of(N_Date);
    public static final ClassDesc CD_Duration            = ClassDesc.of(N_Duration);
    public static final ClassDesc CD_AppenderChar        = ClassDesc.of(N_AppenderChar);

    public static final ClassDesc CD_Container           = ClassDesc.of(Container.class.getName());
    public static final ClassDesc CD_ConstantPool        = ClassDesc.of(ConstantPool.class.getName());
    public static final ClassDesc CD_Ctx                 = ClassDesc.of(Ctx.class.getName());
    public static final ClassDesc CD_CtorCtx             = ClassDesc.of(Ctx.CtorCtx.class.getName());
    public static final ClassDesc CD_GenericTypeResolver = ClassDesc.of(GenericTypeResolver.class.getName());
    public static final ClassDesc CD_TypeConstant        = ClassDesc.of(TypeConstant.class.getName());

    public static final ClassDesc CD_JavaSystem          = ClassDesc.of(java.lang.System.class.getName());
    public static final ClassDesc CD_JavaByte            = ClassDesc.of(java.lang.Byte.class.getName());
    public static final ClassDesc CD_JavaBoolean         = ClassDesc.of(java.lang.Boolean.class.getName());
    public static final ClassDesc CD_JavaDouble          = ClassDesc.of(java.lang.Double.class.getName());
    public static final ClassDesc CD_JavaFloat           = ClassDesc.of(java.lang.Float.class.getName());
    public static final ClassDesc CD_JavaInteger         = ClassDesc.of(java.lang.Integer.class.getName());
    public static final ClassDesc CD_JavaLong            = ClassDesc.of(java.lang.Long.class.getName());
    public static final ClassDesc CD_JavaShort           = ClassDesc.of(java.lang.Short.class.getName());
    public static final ClassDesc CD_JavaMath            = ClassDesc.of(java.lang.Math.class.getName());
    public static final ClassDesc CD_JavaObject          = ClassDesc.of(java.lang.Object.class.getName());
    public static final ClassDesc CD_JavaString          = ClassDesc.of(java.lang.String.class.getName());

    // ----- well-known custom primitives ----------------------------------------------------------

    public static final ClassDesc[] CDs_Int              = new ClassDesc[]{CD_int};
    public static final ClassDesc[] CDs_Long             = new ClassDesc[]{CD_long};
    public static final ClassDesc[] CDs_LongLong         = new ClassDesc[]{CD_long, CD_long};

    // ----- well-known methods --------------------------------------------------------------------

    /**
     * The name of the static field holding either an instance reference or a container-independent
     * computation handle for singleton types.
     */
    public static final String Instance = "$INSTANCE";

    /**
     * The name of the field on nType object holding the underlying TypeConstant.
     */
    public static final String DataType = "$dataType";

    /**
     * The name of the field holding an instance child's enclosing object.
     */
    public static final String Outer = "$outer";

    /**
     * The prefix for a virtual child's detached implementation body.
     */
    public static final String DetachedBody = "s$";

    /**
     * Prefix for synthetic getters of individual JVM backing fields, e.g. "$get$value() -> T".
     * Virtual-child Pure interfaces declare these methods and Impl classes implement them, allowing
     * field access through an interface receiver without invoking Ecstasy property getters.
     * The signature uses the field's JVM type and has no Ctx parameter.
     */
    public static final String FieldGet = "$get$";

    /**
     * Prefix for synthetic setters of individual JVM backing fields, e.g. "$set$value(T) -> void".
     * These correspond to {@link #FieldGet} and, like putfield, bypass Ecstasy property setters and
     * their mutability checks for struct access.
     */
    public static final String FieldSet = "$set$";

    /**
     * Suffix for generated boolean getters reporting property storage assignment.
     */
    public static final String AssignedGet = "$assigned$get$p";

    /**
     * Suffix for the assignment bit of an unassigned inline primitive property.
     */
    public static final String Assigned = "$assigned";

    // various commonly used MethodDesc constants
    public static final MethodTypeDesc MD_Bit_box      = md(CD_Bit, CD_int);
    public static final MethodTypeDesc MD_Boolean_box  = md(CD_Boolean, CD_boolean);
    public static final MethodTypeDesc MD_Char_box     = md(CD_Char, CD_int);
    public static final MethodTypeDesc MD_Char_addInt  = md(CD_int, CD_int, CD_Ctx, CD_boolean, CD_long);
    public static final MethodTypeDesc MD_Char_subInt  = md(CD_int, CD_int, CD_Ctx, CD_boolean, CD_long);
    public static final MethodTypeDesc MD_Dec32_box    = md(CD_Dec32, CD_int);
    public static final MethodTypeDesc MD_Dec64_box    = md(CD_Dec64, CD_long);
    public static final MethodTypeDesc MD_Dec128_box   = md(CD_Dec128, CD_long, CD_long);
    public static final MethodTypeDesc MD_Float8e4_box = md(CD_Float8e4, CD_int);
    public static final MethodTypeDesc MD_Float8e5_box = md(CD_Float8e5, CD_int);
    public static final MethodTypeDesc MD_BFloat16_box = md(CD_BFloat16, CD_float);
    public static final MethodTypeDesc MD_Float16_box  = md(CD_Float16, CD_float);
    public static final MethodTypeDesc MD_Float32_box  = md(CD_Float32, CD_float);
    public static final MethodTypeDesc MD_Float64_box  = md(CD_Float64, CD_double);
    public static final MethodTypeDesc MD_Nibble_box   = md(CD_Nibble, CD_int);
    public static final MethodTypeDesc MD_Int8_box     = md(CD_Int8, CD_int);
    public static final MethodTypeDesc MD_Int16_box    = md(CD_Int16, CD_int);
    public static final MethodTypeDesc MD_Int32_box    = md(CD_Int32, CD_int);
    public static final MethodTypeDesc MD_Int64_box    = md(CD_Int64, CD_long);
    public static final MethodTypeDesc MD_Int128_box   = md(CD_Int128, CD_long, CD_long);
    public static final MethodTypeDesc MD_UInt8_box    = md(CD_UInt8, CD_int);
    public static final MethodTypeDesc MD_UInt16_box   = md(CD_UInt16, CD_int);
    public static final MethodTypeDesc MD_UInt32_box   = md(CD_UInt32, CD_int);
    public static final MethodTypeDesc MD_UInt64_box   = md(CD_UInt64, CD_long);
    public static final MethodTypeDesc MD_UInt128_box  = md(CD_UInt128, CD_long, CD_long);
    public static final MethodTypeDesc MD_Date_box     = md(CD_Date, CD_int);
    public static final MethodTypeDesc MD_Duration_box = md(CD_Duration, CD_long, CD_long);
    public static final MethodTypeDesc MD_StringOf     = mdx(CD_String, CD_JavaString);
    public static final MethodTypeDesc MD_TypeIsA      = md(CD_boolean, CD_TypeConstant);
    public static final MethodTypeDesc MD_EnsureType   = mdx(CD_nType, CD_TypeConstant);
    public static final MethodTypeDesc MD_FloorModI    = md(CD_int, CD_int, CD_int);
    public static final MethodTypeDesc MD_FloorModJ    = md(CD_long, CD_long, CD_long);
    public static final MethodTypeDesc MD_UDivInt      = md(CD_int, CD_int, CD_int);
    public static final MethodTypeDesc MD_UDivLong     = md(CD_long, CD_long, CD_long);
    public static final MethodTypeDesc MD_FP8Binary    = md(CD_int, CD_int, CD_int);
    public static final MethodTypeDesc MD_FP8Predicate = md(CD_boolean, CD_int);
    public static final MethodTypeDesc MD_D2L          = md(CD_long, CD_double);
    public static final MethodTypeDesc MD_L2D          = md(CD_double, CD_long);
    public static final MethodTypeDesc MD_F2I          = md(CD_int, CD_float);
    public static final MethodTypeDesc MD_I2F          = md(CD_float, CD_int);
    public static final MethodTypeDesc MD_xvmBoolean   = mdx(CD_boolean);
    public static final MethodTypeDesc MD_xvmClass     = mdx(CD_Class);
    public static final MethodTypeDesc MD_xvmLong      = mdx(CD_long);
    public static final MethodTypeDesc MD_xvmObject    = mdx(CD_Object);
    public static final MethodTypeDesc MD_xvmType      = mdx(CD_TypeConstant);
    public static final MethodTypeDesc MD_xvmVoid      = mdx(CD_void);
    public static final MethodTypeDesc MD_xvmInit      = md(CD_void, CD_Ctx);
    public static final MethodTypeDesc MD_xvmOuterVoid = md(CD_void, CD_Ctx, CD_nObject);
    public static final MethodTypeDesc MD_xvmInitType  = md(CD_void, CD_Ctx, CD_TypeConstant);
    public static final MethodTypeDesc MD_xvmChildType = mdx(CD_TypeConstant, CD_TypeConstant);
}
