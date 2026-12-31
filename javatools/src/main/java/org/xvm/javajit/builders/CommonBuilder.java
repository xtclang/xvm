package org.xvm.javajit.builders;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc.Kind;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import java.util.function.Consumer;
import java.util.function.Function;

import org.xvm.asm.Annotation;
import org.xvm.asm.ClassStructure;
import org.xvm.asm.Component.Contribution;
import org.xvm.asm.Component.Format;
import org.xvm.asm.Constant;
import org.xvm.asm.Constants.Access;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.FormalConstant;
import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.JitInfo;
import org.xvm.asm.constants.LiteralConstant;
import org.xvm.asm.constants.MethodBindingConstant;
import org.xvm.asm.constants.MethodBody;
import org.xvm.asm.constants.MethodBody.Implementation;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.PropertyConstant;
import org.xvm.asm.constants.PropertyInfo;
import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.RegisterConstant;
import org.xvm.asm.constants.StringConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.TypeInfo;
import org.xvm.asm.constants.TypeInfo.MethodKind;
import org.xvm.asm.constants.UnionTypeConstant;

import org.xvm.javajit.BuildContext;
import org.xvm.javajit.Builder;
import org.xvm.javajit.Ctx;
import org.xvm.javajit.JitCallDesc;
import org.xvm.javajit.JitCtorDesc;
import org.xvm.javajit.JitDetachedBodyDesc;
import org.xvm.javajit.JitFlavor;
import org.xvm.javajit.JitMethodDesc;
import org.xvm.javajit.JitParamDesc;
import org.xvm.javajit.JitTypeDesc;
import org.xvm.javajit.ModuleLoader;
import org.xvm.javajit.RegisterInfo;
import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.TypeSystem.Artifact;
import org.xvm.javajit.TypeSystem.ClassfileShape;

import org.xvm.javajit.builders.AnnotationHelper.AnnotationConstructor;
import org.xvm.javajit.builders.AnnotationHelper.AnnotationVariant;

import org.xvm.javajit.registers.ExtendedSlot;
import org.xvm.javajit.registers.MultiSlot;
import org.xvm.javajit.registers.SingleSlot;

import org.xvm.util.ByteHashCollector;
import org.xvm.util.ShallowSizeOf;

import static java.lang.constant.ConstantDescs.CD_MethodHandle;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;
import static java.lang.constant.ConstantDescs.CD_void;
import static java.lang.constant.ConstantDescs.INIT_NAME;
import static java.lang.constant.ConstantDescs.MTD_void;

import static org.xvm.javajit.JitFlavor.NullablePrimitive;
import static org.xvm.javajit.JitFlavor.NullableXvmPrimitive;
import static org.xvm.javajit.JitFlavor.Primitive;
import static org.xvm.javajit.JitFlavor.Specific;
import static org.xvm.javajit.JitFlavor.XvmPrimitive;

import static org.xvm.javajit.TypeSystem.addJitSuffix;
import static org.xvm.javajit.TypeSystem.removeJitSuffix;

import static org.xvm.util.Handy.lazyAdd;
import static org.xvm.util.Handy.lazyList;

/**
 * Generic Java class builder.
 */
public class CommonBuilder
        extends Builder {
    public CommonBuilder(TypeSystem typeSystem, Artifact art) {
        super(typeSystem, art);

        TypeConstant type = art.type();
        assert !type.isAccessSpecified();

        this.thisType    = type.ensureAccess(Access.PRIVATE);
        this.typeInfo    = thisType.ensureTypeInfo();
        this.classStruct = typeInfo.getClassStructure();

        // a parameterized declaration requires explicit arguments, whether formal or canonical
        // e.g. Bag<Element>, Bag<Object> or Bag<Int>
        assert !type.isSingleUnderlyingClass(true) ||
                classStruct.isParameterized() == type.isParamsSpecified();

        this.structInfo  = thisType.ensureAccess(Access.STRUCT).ensureTypeInfo();
        this.thisId      = classStruct.getIdentityConstant();
        this.jitType     = thisType.getJitType(typeSystem);
        this.isPrimitive = type.isJitPrimitive();

        Annotation[] annotations = typeInfo.getMixinAnnotations();
        this.annotated = annotations.length == 0
                ? null
                : new AnnotationHelper(this, annotations, thisType.isAnnotated());

        for (PropertyInfo prop : typeInfo.getProperties().values()) {
            if (isHostedProperty(prop)) {
                hostedProperties.put(prop.getIdentity(), new PropertyHosting(this, prop));
            }
        }
    }

    public final ClassStructure   classStruct;
    public final TypeConstant     thisType;      // PRIVATE
    public final TypeInfo         typeInfo;      // PRIVATE
    public final TypeConstant     jitType;       // PUBLIC
    public final TypeInfo         structInfo;
    public final IdentityConstant thisId;
    public final boolean          isPrimitive;
    public final AnnotationHelper annotated;     // not null if composition contains annotations

    /**
     * The shallow size of object in bytes.
     */
    protected long implSize;

    /**
     * List of constant properties for every class name this builder assembles.
     *
     * <p>Note: a vast majority of builders assemble one and only one class.
     */
    protected List<PropertyInfo> constProperties;

    /**
     * Registry of Constant objects used by the code generator. For each, the key represents the
     * Constant whose Java value will be initialized by {@code <clinit>()}, and the Integer is the
     * suffix that will be added to "$sc" (static constant prefix).
     */
    protected Map<Constant, Integer> constants = new HashMap<>();

    /**
     * Methods that were added during the compilation. They are either nested in properties/methods
     * or methods declared on the mixins or annotations that were added to the "impl" class.
     */
    protected final Set<IdentityConstant> extraMethods = new HashSet<>();

    /**
     * Backing-field entries reached by accessor super calls, separate from the custom accessors.
     */
    private final Map<String, MethodBody> fieldSupers = new HashMap<>();

    /**
     * Hosting information for hosted properties, indexed by property identity. Their logical
     * Ref/Var implementations use {@link #getThisCD(BuildContext)} as their Java receiver type.
     */
    private final Map<PropertyConstant, PropertyHosting> hostedProperties = new HashMap<>();

    /**
     * Static constant field prefix (e.g. "$sc0", "$sc1")
     */
    protected static final String CONST_PROP = "$sc";

    @Override
    public void build(ClassBuilder classBuilder) {
        implSize = ShallowSizeOf.align(computeInstanceSize());

        // prime the type registry with "this" type
        constants.put(jitType, 0);

        if (assembleClass(classBuilder)) {
            assembleProperties(classBuilder);
            assembleMethods(classBuilder);
            assembleSpecializationRouters(classBuilder);

            // emit the backing-field accessors requested while compiling direct or bound super calls
            for (Map.Entry<String, MethodBody> entry : fieldSupers.entrySet()) {
                MethodBody   body = entry.getValue();
                PropertyInfo prop = body.getPropertyConstant().getPropertyInfo(thisType);
                if (body.getIdentity().getName().equals("get")) {
                    generateTrivialGetter(classBuilder, prop, entry.getKey());
                } else {
                    generateTrivialSetter(classBuilder, prop, entry.getKey());
                }
            }

            // static initializer must be assembled at the very end, after all potentially used
            // TypeConstants have been collected
            assembleCLInit(classBuilder);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>For example, in "Int get() = super() + 10", super() reads the stored value
     * without re-entering the custom getter. This "Field" body has no MethodStructure
     * and therefore no ordinary Java method to call.
     *
     * <p>Register a synthetic accessor and return its call descriptor. Generation is
     * deferred until after the regular methods have been assembled, so repeated requests
     * share one generated accessor.
     *
     * <p>The synthetic name is the property's resolved JIT getter/setter name followed
     * by "$field", preserving any existing name disambiguation. The trivial accessor
     * generator then adds "$p" for the optimized form:
     *
     *     accessorName + "$field"       // standard
     *     accessorName + "$field$p"     // optimized
     *
     * The distinct name prevents calls from re-entering the custom accessor; it does
     * not rename the backing field. It also serves as the registry key, so repeated
     * requests for the same accessor generate only one method.
     */
    @Override
    public JitCallDesc ensureFieldAccessor(MethodBody body) {
        assert body.getImplementation() == Implementation.Field;

        // an accessor's terminal super has no MethodStructure; generate a distinct field entry
        // so both direct calls and bound super handles bypass the custom accessor
        PropertyInfo  prop   = body.getPropertyConstant().getPropertyInfo(thisType);
        boolean       getter = body.getIdentity().getName().equals("get");
        String        name   = (getter ? prop.ensureGetterJitMethodName(typeSystem)
                                       : prop.ensureSetterJitMethodName(typeSystem)) + "$field";
        JitMethodDesc jmd    =  getter ? prop.getGetterJitDesc(typeSystem, thisType)
                                       : prop.getSetterJitDesc(typeSystem, thisType);
        fieldSupers.putIfAbsent(name, body);

        return JitCallDesc.special(art.CD(), name, jmd, false);
    }

    @Override
    public void buildClassOfClass(ClassBuilder classBuilder) {
        // generated code example:
        //      class cPerson extends Class implements sReplicable {
        //          public cPerson(Ctx ctx, TypeConstant publicType) {
        //              super(ctx, publicType);
        //          }
        //      }
        //
        classBuilder.withSuperclass(CD_Class);

        // the class-of-class implements the interfaces for static abstract functions, virtual
        // constructors, virtual children and generic specializations selected at runtime

        Set<ClassDesc>   interfaces = new HashSet<>();
        Set<MethodInfo>  virtCtors  = new HashSet<>();
        List<MethodInfo> funkyImpls = new ArrayList<>();
        List<MethodInfo> instors    = new ArrayList<>();

        for (MethodInfo method : typeInfo.getMethods().values()) {
            if (method.getVirtualConstructor() instanceof MethodBody virtCtor) {
                // the cache contains both a capped declaration and its narrowing implementation
                if (method.isCapped()) {
                    method = typeInfo.getNarrowingMethod(method);
                    assert method != null;
                    virtCtor = method.getVirtualConstructor();
                    assert virtCtor != null;
                }
                IdentityConstant ifaceId = virtCtor.getIdentity().getNamespace();
                interfaces.add(getCCDesc(ifaceId.getType()));
                virtCtors.add(method);
            } else if (method.getAbstractFunction() instanceof MethodBody funkyBody) {
                IdentityConstant ifaceId = funkyBody.getIdentity().getNamespace();
                interfaces.add(ClassDesc.of(
                    TypeSystem.funkyInterface(ifaceId.getType().getJitCCName(typeSystem))));
                funkyImpls.add(method);
            }
        }

        if (classStruct.isVirtualChild() && !typeInfo.isAbstract()) {
            for (MethodConstant ctorId : typeInfo.findMethods("construct", -1, MethodKind.Constructor)) {
                MethodInfo    ctor         = typeInfo.getMethodById(ctorId);
                JitMethodDesc instorRouter = getChildConstructorDesc(ctor.getChildConstructorOrigin(), thisType);
                String        targetName   = instorRouter.typeTarget.getJitImplName(typeSystem);

                interfaces.add(ClassDesc.of(TypeSystem.funkyInterface(targetName)));
                instors.add(ctor);
            }
        } else if (!typeInfo.isAbstract() && hasSpecializationInstantiator(thisType)) {
            assert !isCentralColumn() : thisType.getValueString();

            // cBag<Int> implements sBag so new Bag<Element> can select Bag<Int> at runtime
            interfaces.add(thisType.getJitInstantiatorDesc(typeSystem));
            for (MethodConstant id : typeInfo.findMethods("construct", -1, MethodKind.Constructor)) {
                instors.add(typeInfo.getMethodById(id));
            }
        }

        if (!interfaces.isEmpty()) {
            classBuilder.withInterfaceSymbols(interfaces.toArray(new ClassDesc[0]));
        }

        // add the constructor
        classBuilder.withMethodBody(INIT_NAME, MD_xvmInitType, ClassFile.ACC_PUBLIC, code ->
            code.aload(0)
                .aload(1)
                .aload(2)
                .invokespecial(CD_Class, INIT_NAME, MD_xvmInitType)
                .return_());

        TypeConstant targetType = typeInfo.getType();
        ClassDesc    targetCD   = getImplDesc(targetType);

        for (MethodInfo method : funkyImpls) {
            // method contains an implementation of an abstract static (funky) declaration;
            // the class of class needs to create a method with that declaration signature
            // and route it to the "head" of the call chain
            MethodBody     funkyBody = method.getAbstractFunction();
            MethodConstant funkyId   = funkyBody.getIdentity();
            TypeConstant   ifaceType = funkyId.getNamespace().getType();

            String        funkyName = funkyId.ensureJitMethodName(typeSystem);
            JitMethodDesc funkyJmd  = funkyBody.getJitDesc(typeSystem, ifaceType);

            String        targetName = method.ensureJitMethodName(typeSystem);
            JitMethodDesc targetJmd  = method.getJitDesc(typeSystem, targetType);
            ClassDesc     implCD     = targetType.isVirtualChildClass()
                    ? getImplDesc(method.getHead().resolveDeclaringType(pool(), targetType))
                    : targetCD;

            assembleFunkyRouting(
                    classBuilder, funkyName, funkyJmd.standardMD, funkyJmd.standardParams,
                    implCD, targetName, targetJmd.standardMD, targetJmd.standardParams,
                    targetJmd.standardReturns, funkyJmd.standardCtx());

            if (funkyJmd.isOptimized) {
                assert targetJmd.isOptimized;
                assembleFunkyRouting(
                        classBuilder, funkyName + OPT, funkyJmd.optimizedMD, funkyJmd.optimizedParams,
                        implCD, targetName + OPT, targetJmd.optimizedMD, targetJmd.optimizedParams,
                        targetJmd.optimizedReturns, funkyJmd.optimizedCtx());
            }
        }

        for (MethodInfo method : virtCtors) {
            // generate a routing implementation; for example for a "Person" class:
            //      class Person implements Replicable {}
            // we need to add a method on "cPerson" class:
            //      Person $new() {return new Person();}
            MethodBody     ctorBody  = method.getVirtualConstructor();
            MethodConstant ctorId    = ctorBody.getIdentity();
            TypeConstant   ifaceType = ctorId.getNamespace().getType();
            ClassDesc      cdIface   = getCCDesc(ifaceType);

            String        ctorName = ctorId.ensureJitMethodName(typeSystem).replace("construct", NEW);
            JitMethodDesc ctorJmd  = Builder.convertConstructToNew(ifaceType.ensureTypeInfo(), cdIface,
                    (JitCtorDesc) ctorBody.getJitDesc(typeSystem, ifaceType));

            String        targetName = method.ensureJitMethodName(typeSystem).replace("construct", NEW);
            JitMethodDesc targetJmd  = Builder.convertConstructToNew(typeInfo, targetCD,
                    (JitCtorDesc) method.getJitDesc(typeSystem, targetType));

            assembleVirtualConstructorRouting(
                    classBuilder, ctorName, ctorJmd.standardMD, ctorJmd.standardParams,
                    targetCD, targetName, targetJmd.standardMD, targetJmd.standardParams,
                    ctorJmd.standardCtx());

            if (ctorJmd.isOptimized) {
                assert targetJmd.isOptimized;
                assembleVirtualConstructorRouting(
                        classBuilder, ctorName + OPT, ctorJmd.optimizedMD, ctorJmd.optimizedParams,
                        targetCD, targetName + OPT, targetJmd.optimizedMD, targetJmd.optimizedParams,
                        ctorJmd.optimizedCtx());
            }
        }

        for (MethodInfo ctor : instors) {
            MethodInfo    origin       = classStruct.isVirtualChild() ? ctor.getChildConstructorOrigin() : ctor;
            JitCtorDesc   instorRouter = getInstantiatorDesc(origin);
            JitMethodDesc targetJmd    = convertConstructToNew(typeInfo, targetCD,
                    (JitCtorDesc) ctor.getJitDesc(typeSystem, targetType));

            String name       = origin.ensureJitMethodName(typeSystem).replace("construct", NEW);
            String targetName = ctor.ensureJitMethodName(typeSystem).replace("construct", NEW);

            for (AnnotationVariant variant : collectVariants(targetJmd)) {
                JitCtorDesc routerDesc = instorRouter;

                for (AnnotationConstructor annotation : variant.constructors()) {
                    if (annotation.isConstructionSite()) {
                        routerDesc = routerDesc.appendParams(annotation.desc());
                    }
                }

                JitMethodDesc targetDesc = variant.desc();
                String        routerName = name + variant.suffix();
                String        staticName = targetName + variant.suffix();

                assembleVirtualConstructorRouting(classBuilder, routerName,
                        routerDesc.standardMD, routerDesc.standardParams,
                        targetCD, staticName, targetDesc.standardMD, targetDesc.standardParams,
                        routerDesc.standardCtx());
                if (routerDesc.isOptimized) {
                    assert targetDesc.isOptimized;
                    assembleVirtualConstructorRouting(classBuilder, routerName + OPT,
                            routerDesc.optimizedMD, routerDesc.optimizedParams,
                            targetCD, staticName + OPT, targetDesc.optimizedMD,
                            targetDesc.optimizedParams, routerDesc.optimizedCtx());
                }
            }
        }
    }

    /**
     * Assemble an instance method on the class-of-class that routes to the corresponding funky
     * method on the target class. Note that the target signature could be different from the
     * funky signature. For example String has a concrete implementation for Hashable:
     *      hashCode$p(Ctx, nType, String) -> long
     * while the class of class cString has:
     *      hashCode$p(Ctx, nType, Hashable) -> long
     */
    private void assembleFunkyRouting(ClassBuilder classBuilder,
                String funkyName, MethodTypeDesc funkyMD, JitParamDesc[] funkyParams,
                ClassDesc targetCD, String targetName, MethodTypeDesc targetMD,
                JitParamDesc[] targetParams, JitParamDesc[] targetReturns, int ctxIndex) {

        int extraCount = funkyMD.parameterCount() - funkyParams.length;
        assert extraCount == targetMD.parameterCount() - targetParams.length;

        classBuilder.withMethodBody(funkyName, funkyMD, ClassFile.ACC_PUBLIC, code -> {
            for (int i = 0; i < extraCount; i++) {
                load(code, funkyMD.parameterType(i), code.parameterSlot(i));
            }

            int funkyIndex  = 0;
            int targetIndex = 0;
            int ctxSlot     = code.parameterSlot(ctxIndex);

            while (funkyIndex < funkyParams.length) {
                JitParamDesc funkyParam  = funkyParams[funkyIndex];
                JitParamDesc targetParam = targetParams[targetIndex];
                int          funkySlot   = code.parameterSlot(extraCount + funkyIndex);

                if (funkyParam.flavor == targetParam.flavor) {
                    load(code, funkyParam.cd, funkySlot);
                    if (!funkyParam.type.equals(targetParam.type) &&
                            !targetParam.cd.isPrimitive()) {
                        generateCheckCast(code, targetParam.type, ctxSlot);
                    }
                    funkyIndex++;
                    targetIndex++;
                } else {
                    switch (funkyParam.flavor.name() + "->" + targetParam.flavor.name()) {
                    case "Specific->Primitive",
                         "Specific->XvmPrimitive":
                        code.aload(funkySlot);
                        generateCheckCast(code, targetParam.type, ctxSlot);
                        unbox(code, targetParam.type);

                        int paramIndex = funkyParam.index;
                        while (funkyIndex < funkyParams.length &&
                                funkyParams[funkyIndex].index == paramIndex) {
                            funkyIndex++;
                        }
                        while (targetIndex < targetParams.length &&
                                targetParams[targetIndex].index == paramIndex) {
                            targetIndex++;
                        }
                        break;

                    default:
                        throw new UnsupportedOperationException(
                                "Unsupported funky parameter conversion: " +
                                funkyParam.flavor + "->" + targetParam.flavor);
                    }
                }
            }

            code.invokestatic(targetCD, targetName, targetMD, thisType.isJitImplInterface(typeSystem));

            ClassDesc funkyRetCD  = funkyMD.returnType();
            ClassDesc targetRetCD = targetMD.returnType();
            if (funkyRetCD.equals(targetRetCD)) {
                addReturn(code, funkyRetCD);
            } else if (!funkyRetCD.isPrimitive()) {
                // the concrete implementation may have a covariant return type
                if (targetRetCD.isPrimitive()) {
                    box(code, targetReturns[0].type);
                }
                code.areturn();
            } else {
                throw new UnsupportedOperationException(
                        "Unsupported funky return conversion: " + targetRetCD + "->" + funkyRetCD);
            }
        });
    }

    /**
     * Generate an instance method on the class-of-class that forwards a virtual constructor,
     * virtual-child instantiator or generic instantiator call to the corresponding static method.
     * For example, {@code cBag<Int>} implements {@code sBag.$new} by calling {@code Bag<Int>.$new}.
     */
    private void assembleVirtualConstructorRouting(ClassBuilder classBuilder,
            String ctorName, MethodTypeDesc ctorMD, JitParamDesc[] ctorParams,
            ClassDesc targetCD, String targetName, MethodTypeDesc targetMD,
            JitParamDesc[] targetParams, int ctxIndex) {

        int     ctorExtra = ctorMD.parameterCount() - ctorParams.length;
        boolean hasType   = hasRuntimeType();
        boolean hasOuter  = classStruct.isInstanceChild();

        assert ctorParams.length <= targetParams.length;
        assert targetMD.parameterCount() - targetParams.length ==
                1 + (hasType ? 1 : 0) + (hasOuter ? 1 : 0);

        classBuilder.withMethodBody(ctorName, ctorMD, ClassFile.ACC_PUBLIC, code -> {
            int ctxSlot = code.parameterSlot(ctxIndex);
            code.aload(ctxSlot);
            if (hasType) {
                if (ctorExtra > 1) {
                    // virtual-child and generic instantiators pass the resolved type after the context
                    code.aload(code.parameterSlot(1));
                } else {
                    // generic virtual constructors use the type held by the class-of-class
                    code.aload(0)
                        .getfield(CD_Class, "$publicType", CD_TypeConstant);
                }
            }
            if (hasOuter) {
                // virtual-child instantiator routers receive (Ctx, TypeConstant, outer) before
                // the explicit arguments
                assert ctorExtra == 3;
                code.aload(code.parameterSlot(2));
            }

            for (int i = 0, count = ctorParams.length; i < count; i++) {
                JitParamDesc ctorParam   = ctorParams[i];
                JitParamDesc targetParam = targetParams[i];

                load(code, ctorParam.cd, code.parameterSlot(ctorExtra + i));
                if (!ctorParam.cd.equals(targetParam.cd)) {
                    assert !targetParam.cd.isPrimitive();
                    generateCheckCast(code, targetParam.type, ctxSlot);
                }
            }

            // a virtual constructor can be implemented with trailing default parameters;
            // e.g. Replicable.construct() routes to ListSet.construct(Int initCapacity = 0)
            for (int i = ctorParams.length; i < targetParams.length; i++) {
                JitParamDesc param = targetParams[i];
                assert param.flavor.baseFlavor != null;
                if (param.extension) {
                    code.loadConstant(param.flavor.isNullablePrimitive() ? -1 : 1);
                } else {
                    defaultLoad(code, param.cd);
                }
            }

            code.invokestatic(targetCD, targetName, targetMD)
                .areturn();
        });
    }

    /**
     * The instantiator interface and its routers must agree on the signature before specialization.
     */
    private JitCtorDesc getInstantiatorDesc(MethodInfo origin) {
        return classStruct.isVirtualChild()
                ? getChildConstructorDesc(origin, thisType)
                : getSpecializationConstructorDesc(thisId, origin);
    }

    @Override
    public void buildFunkyInterface(ClassBuilder classBuilder) {
        int flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT;

        classBuilder.withFlags(flags | ClassFile.ACC_INTERFACE);

        if (!isInterface() &&
                (classStruct.isVirtualChild() || hasSpecializationInstantiator(thisType))) {
            for (MethodConstant ctorId : typeInfo.findMethods("construct", -1, MethodKind.Constructor)) {
                MethodInfo    ctor   = typeInfo.getMethodById(ctorId);
                MethodInfo    origin = classStruct.isVirtualChild() ? ctor.getChildConstructorOrigin() : ctor;
                JitMethodDesc jmd    = getInstantiatorDesc(origin);
                String        name   = origin.ensureJitMethodName(typeSystem).replace("construct", NEW);

                for (AnnotationVariant variant : collectVariants(jmd)) {
                    JitMethodDesc desc       = variant.desc();
                    String        instorName = name + variant.suffix();

                    classBuilder.withMethod(instorName, desc.standardMD, flags, _ -> {});
                    if (desc.isOptimized) {
                        classBuilder.withMethod(instorName + OPT, desc.optimizedMD, flags, _ -> {});
                    }
                }
            }
            return;
        }

        assert isInterface();

        for (MethodInfo method : typeInfo.getMethods().values()) {
            if (method.getAbstractFunction() instanceof MethodBody funkyBody) {
                String        jitName = funkyBody.getIdentity().ensureJitMethodName(typeSystem);
                JitMethodDesc jmd     = funkyBody.getJitDesc(typeSystem, null);

                classBuilder.withMethod(jitName, jmd.standardMD, flags, _ -> {});
                if (jmd.isOptimized) {
                    classBuilder.withMethod(jitName + OPT, jmd.optimizedMD, flags, _ -> {});
                }
            }
        }
    }

    @Override
    public TypeConstant getThisType() {
        return thisType;
    }

    @Override
    public TypeConstant getSuperType() {
        return hasConstructionSiteAnnotations()
                ? annotated.getBaseType()
                : super.getSuperType();
    }

    /**
     * Return the JVM superclass of the class being emitted. At the initial specialization level,
     * {@code Bag<Object>} and {@code Bag<Int>} both extend central {@code Bag}. At a continued
     * level, {@code HBag<Int>} extends the corresponding {@code Bag<Int>} implementation.
     */
    @Override
    public ClassDesc getSuperCD() {
        return isShoulderClass()
                ? getCCDesc(thisId.getType())
                : super.getSuperCD();
    }

    /**
     * @return true if the JIT type has narrower type arguments than the normalized declaration;
     *         for example, true for {@code Bag<Int>} but false for {@code Bag<Object>}
     */
    public boolean isSpecialized() {
        return thisType.ensureJitInfo(typeSystem).specialization().isSpecialized();
    }

    /**
     * Determine whether this builder emits a class at the shoulder of the long-arm hierarchy,
     * where layer-two specialization begins. For example, the central class {@code Bag} and
     * its variants {@code Bag<Object>} and {@code Bag<Int>} are all at the shoulder level.
     * {@code HBag<Int>} continues the specialization along the arm.
     */
    public boolean isShoulderLevel() {
        // a construction-site annotation extends the unannotated base, one level below it
        return !hasConstructionSiteAnnotations() &&
                thisType.ensureJitInfo(typeSystem).specialization().hasCentralClass();
    }

    /**
     * @return {@code true} if the Java class being emitted is within the long-arms design and
     *         belongs to the central column
     */
    public boolean isCentralColumn() {
        // if the ClassStructure for which the CommonBuilder is operating is parameterizable, then
        // the thisType will either be "JIT canonical" e.g. Bag<Int> or Bag<Object>, or generic
        // e.g. Bag<Element> (and never just Bag), so if we are in the domain of L2 specialization
        // (i.e. in the domain of the long-arms design), we are in the central column iff the type
        // contains a formal type
        return thisType.containsFormalType(true) && thisType.jitHasCenterColumn(typeSystem);
    }

    /**
     * @return true iff this builder is emitting one of the Java interfaces for the central column;
     *         for example, {@code Bagged}, {@code iBag}, {@code iHBag}
     */
    protected boolean isCentralInterface() {
        return isCentralColumn() && isInterface();
    }

    /**
     * @return true iff this builder is emitting the abstract Java class for the central column;
     *         for example, {@code Bag}
     */
    protected boolean isCentralClass() {
        return isShoulderLevel() && isCentralColumn();
    }

    /**
     * @return true iff this builder is emitting a specialized class (NOT in the central column) at
     *         the shoulders level; for example, {@code Bag<Object>} or {@code Bag<Int>}
     */
    protected boolean isShoulderClass() {
        return isShoulderLevel() && !isCentralColumn();
    }

    /**
     * @return true iff this builder is emitting a specialized class (NOT in the central column)
     *         below the shoulders level; for example, {@code HBag<Object>} or {@code HBag<Int>}
     */
    protected boolean isLongArmClass() {
        return thisId.getType().isClassType() && thisType.jitHasCenterColumn(typeSystem)
                && !isShoulderLevel() && !isCentralColumn();
    }

    /**
     * @return true iff this builder is emitting a specialized interface (NOT in the central column)
     *         at any level; for example, {@code Bagged<Object>}, {@code iBag<Object>},
     *         {@code iHBag<Object>}, {@code Bagged<Int>}, {@code iBag<Int>} and {@code iHBag<Int>}
     */
    protected boolean isSpecializedInterface() {
        return isInterface() && jitType.jitHasCenterColumn(typeSystem) && !isCentralColumn();
    }

    /**
     * Determine whether the central class should declare accessors and leave field storage to its
     * specialized implementations. A field type that refers to a formal type cannot be placed on
     * the center class because its JVM representation depends on the resolved formal type.
     *
     * @param prop the property whose field is being considered
     */
    protected boolean isCentralShapeDependentField(PropertyInfo prop) {
        return isCentralClass() && prop.hasField() && prop.getType().containsFormalType(true);
    }

    @Override
    public boolean shouldGenerate(IdentityConstant id) {
        return (annotated == null || !annotated.isInherited(id)) && super.shouldGenerate(id);
    }

    @Override
    protected boolean shouldInvokeFieldAccessor(TypeConstant owner) {
        // an annotated implementation's struct receiver includes the annotation fields
        return !(thisType.isAnnotated() && owner.removeAccess().equals(thisType.removeAccess())) &&
                super.shouldInvokeFieldAccessor(owner);
    }

    /**
     * @return the {@link PropertyHosting} for annotated properties hosted on the containing class,
     *         or null for ordinary properties
     */
    protected PropertyHosting getPropertyHosting(PropertyInfo prop) {
        return hostedProperties.get(prop.getIdentity());
    }

    /**
     * @return true iff the Java class can represent different Ecstasy types and each instance must
     *         retain its actual Ecstasy type
     */
    protected boolean hasRuntimeType() {
        return thisType.hasJitRuntimeType();
    }

    /**
     * @return true iff this builder emits a Java interface for the Impl shape
     */
    protected boolean isInterface() {
        return classStruct.getFormat() == Format.INTERFACE;
    }

    /**
     * @return true iff this type has construction site annotations that contribute to its instances
     */
    protected boolean hasConstructionSiteAnnotations() {
        return annotated != null && annotated.isConstructionSite;
    }

    @Override
    public void loadPoolConstant(CodeBuilder code, Constant constant) {
        if (!(constant instanceof TypeConstant || constant instanceof IdentityConstant)) {
            throw new UnsupportedOperationException("unsupported constant: " + constant.getValueString());
        }
        // see assembleCLInit()
        int index = constants.computeIfAbsent(constant, _ -> constants.size());
        code.getstatic(art.CD(), CONST_PROP + index, constantClassDesc(constant));
    }

    @Override
    public RegisterInfo loadConstant(BuildContext bctx, CodeBuilder code, Constant constant) {
        // with the separation of CommonBuilder from Builder, this code has to exist on
        // CommonBuilder because the knowledge of creating static fields to hold Ecstasy constants
        // is not present on Builder; TODO address this in a subsequent change
        switch (constant) {
        case LiteralConstant literal
                when literal.getFormat() == Constant.Format.IntLiteral: {
            Integer      index = constants.computeIfAbsent(literal, _ -> constants.size());
            TypeConstant type  = literal.getType();
            ClassDesc    cd    = getCCDesc(type);
            code.getstatic(art.CD(), CONST_PROP + index, cd);
            return new SingleSlot(type, Specific, cd, "");
        }

        case LiteralConstant literal
                when literal.getFormat() == Constant.Format.Duration: {
            Integer      index = constants.computeIfAbsent(literal, _ -> constants.size());
            TypeConstant type  = literal.getType();
            ClassDesc    cd    = getCCDesc(type);
            ClassDesc[]  cds   = JitTypeDesc.getXvmPrimitiveClasses(type);
            code.getstatic(art.CD(), CONST_PROP + index, cd);
            unbox(code, type);
            return new MultiSlot(XvmPrimitive, type, cd, cds);
        }

        default:
            return super.loadConstant(bctx, code, constant);
        }
    }

    /**
     * Compute the instance size of the generated class(es). If more than one class gets generated,
     * the return value reflects the total size of all instantiated objects. Specialized builders
     * should override this method augmenting the memory requirement accordingly.
     */
    protected int computeInstanceSize() {
        if (isInterface()) {
            return 0;
        }
        int size = classStruct.isInstanceChild()
                ? ShallowSizeOf.fieldOf(Object.class)
                : 0;
        for (Map.Entry<PropertyConstant, PropertyInfo> entry :
                    structInfo.getProperties().entrySet()) {
            PropertyInfo infoProp = entry.getValue();

            // see ClassComposition.ensureFieldLayoutImpl()
            if (infoProp.hasField()) {
                PropertyConstant idProp = entry.getKey();
                if (!idProp.isTopLevel()) {
                    IdentityConstant idParent = idProp.getParentConstant();
                    switch (idParent.getFormat()) {
                    case Property:
                        if (!structInfo.getClassChain().
                                containsKey(infoProp.getIdentity().getClassIdentity())) {
                            // the property is defined by the underlying type; currently those
                            // nested properties are stored in the corresponding Ref "box"
                            continue;
                        }
                        break;

                    case Method:
                        break;
                    }
                }
               size += computePropertySize(infoProp);
            }
        }
        return size;
    }

    /**
     * Compute the size of the property field.
     */
    protected int computePropertySize(PropertyInfo prop) {
        if (prop.isJitInflated()) {
            // TODO
            return ShallowSizeOf.fieldOf(Object.class);
        }
        TypeConstant type = prop.getType();
        ClassDesc    cd   = JitTypeDesc.getPrimitiveFieldClass(type);
        int          size = cd == null
            ? ShallowSizeOf.fieldOf(Object.class)
            : ShallowSizeOf.fieldOf(cd);
        if (prop.requiresJitAssignedBit()) {
            size++; // assume an extra boolean
        }
        return size;
    }

    /**
     * Assemble the class specific info for the "Impl" shape.
     *
     * @return false iff no more assembly required for this class
     */
    protected boolean assembleClass(ClassBuilder classBuilder) {
        int     flags  = ClassFile.ACC_PUBLIC;
        boolean done   = false;
        Format  format = classStruct.getFormat();

        if (format == Format.INTERFACE && !isInterface()) {
            // some Ecstasy interfaces have concrete JIT implementations;
            // e.g. RefBuilder emits annotated Ref/Var types as Java subclasses of nRef
            format = Format.CLASS;
        }

        switch (format) {
            case CLASS, CONST, SERVICE, ENUMVALUE, MODULE, PACKAGE:
                flags |= ClassFile.ACC_SUPER; // see JLS 4.1
                if (isCentralClass()) {
                    flags |= ClassFile.ACC_ABSTRACT;
                }
                classBuilder.withSuperclass(getSuperCD());
                break;

            case INTERFACE, ENUM:
                flags |= ClassFile.ACC_INTERFACE | ClassFile.ACC_ABSTRACT;
                break;

            case ANNOTATION, MIXIN:
                // annotations and mixins are incorporated (copied) into every class that
                // annotates the annotation or incorporates the mixin; all naturally inherit Object
                flags |= ClassFile.ACC_INTERFACE | ClassFile.ACC_ABSTRACT;
                done   = true;
                break;

            default:
                throw new RuntimeException("Not implemented " + thisType);
        }
        classBuilder.withFlags(flags);

        assembleInterfaces(classBuilder);
        return !done;
    }

    /**
     * Assemble interfaces for the "Impl" shape.
     */
    protected void assembleInterfaces(ClassBuilder classBuilder) {
        List<ClassDesc> interfaces = new ArrayList<>();

        // only Ecstasy classes have a corresponding Pure interface in each column
        if (isCentralClass()) {
            interfaces.add(getCentralInterfaceDesc(thisType));
        } else if (isInterface()) {
            addSpecializationInterfaces(interfaces);
        } else if (isShoulderClass() || isLongArmClass() ||
                thisType.isJitL1Specializable(typeSystem)) {
            interfaces.add(getPureImplDesc(thisType));
        }

        // mixins and annotations are represented as Java interfaces
        boolean isJitInterface = isInterface() || classStruct.isJitEmbedded();
        addContributionInterfaces(typeInfo, interfaces, isJitInterface);

        if (interfaces.isEmpty()) {
            if (isJitInterface && !jitType.equals(pool().typeComparable())) {
                // everything extends Object except Comparable, which is extended by Object
                classBuilder.withInterfaceSymbols(CD_Object);
            }
        } else {
            classBuilder.withInterfaceSymbols(interfaces);
        }
    }

    /**
     * Extend the central interface (if any) and the nearest wider variants of the same
     * declaration. Ecstasy interfaces use their Impl shape; classes use the Pure shape.
     */
    protected void addSpecializationInterfaces(List<ClassDesc> interfaces) {
        if (isSpecializedInterface()) {
            // both iHBag<Object> and iHBag<Int> extend iHBag
            interfaces.add(getCentralInterfaceDesc(thisType));
        }

        if (isCentralColumn()) {
            return;
        }

        for (TypeConstant type : thisType.ensureJitInfo(typeSystem).specialization().supertypes()) {
            ClassDesc cd = art.shape() == ClassfileShape.Pure
                    ? getPureImplDesc(type)
                    : getImplDesc(type);
            if (!cd.equals(art.CD()) && !interfaces.contains(cd)) {
                interfaces.add(cd);
            }
        }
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
                        // iHBag extends iBag, while iHBag<Int> extends iBag<Int>
                        if (contribType.getExplicitClassFormat().mixesIn()) {
                            interfaces.add(getCCDesc(contribType));
                        } else if (isCentralInterface() && contribType.jitHasCenterColumn(typeSystem)) {
                            interfaces.add(getCentralInterfaceDesc(contribType));
                        } else {
                            interfaces.add(getPureImplDesc(contribType));
                        }
                    }
                    break;
                }

                case Implements, Delegates: {
                    JitInfo   info   = contribType.ensureJitInfo(typeSystem);
                    ClassDesc cdCall = info.jccDesc();
                    if (isInterface && isSpecializedInterface() &&
                            contribType.jitUsesCenterColumn(typeSystem)) {
                        // iBag<Object> extends Bagged<Object>. A default method such as
                        // Collection<Object>.toArray also needs Iterable as a direct parent
                        // for invokespecial
                        ClassDesc cdImpl = info.jImplDesc();
                        interfaces.add(cdImpl);
                        if (art.shape() == ClassfileShape.Impl && !cdCall.equals(cdImpl)) {
                            interfaces.add(cdCall);
                        }
                    } else {
                        interfaces.add(cdCall);
                    }
                    break;
                }

                case Annotation, Incorporates:
                    interfaces.add(getCCDesc(contribType));
                    break;

                case Into:
                    // only extend the "into" type if its Impl shape is an interface; extending a
                    // class's Pure interface could introduce circular inheritance
                    if (isInterface && contribType.isJitImplInterface(typeSystem)) {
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
     * Assemble properties for the "Impl" shape.
     */
    protected void assembleProperties(ClassBuilder classBuilder) {
        List<PropertyInfo> initProps       = null;
        boolean            isInstanceChild = !isInterface() && classStruct.isInstanceChild();

        if (isInstanceChild) {
            classBuilder.withField(Outer, CD_nObject, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
        }

        for (PropertyInfo prop : structInfo.getProperties().values()) {
            if (isCentralShapeDependentField(prop)) {
                continue;
            }

            MethodConstant initializer = prop.getInitializer();
            if (!prop.hasField() && !prop.isInjected() && !prop.isJitInflated() &&
                    // initializers for static properties still need to be generated
                    !(prop.isConstant() && initializer != null)) {

                // no field is necessary
                continue;
            }

            IdentityConstant id = prop.hasField()
                ? prop.getFieldIdentity()
                : prop.getIdentity(); // injected

            if (!shouldGenerate(id)) {
                // not our responsibility
                continue;
            }

            assembleField(classBuilder, prop);
            if (prop.isJitPotentiallyUnassigned()) {
                assembleAssignedGetter(classBuilder, prop);
            }

            if (initializer != null && extraMethods.add(initializer)) {
                MethodInfo methodInfo = getPropertyInitializer(initializer);
                assert methodInfo != null;
                assembleMethod(classBuilder, methodInfo,
                        initializer.ensureJitMethodName(typeSystem), methodInfo.getJitDesc(this));
            }

            if (prop.isConstant()) {
                constProperties = lazyAdd(constProperties, prop);
                if (initializer != null && !isContainerScoped(prop)) {
                    // compile-time constants are available directly from PropertyInfo;
                    // container-scoped fields hold a MethodHandle, not the property value
                    assembleConstantPropertyGetter(classBuilder, prop);
                }
            } else if (prop.isJitInflated() || prop.requiresJitInitialization()) {
                initProps = lazyAdd(initProps, prop);
            }
        }

        if (typeInfo.isSingleton() && !isDeclaredNativeField(Instance)) {
            // public static final $INSTANCE;
            ClassDesc cd = isContainerScoped(thisType) ? CD_MethodHandle : art.CD();
            classBuilder.withField(Instance, cd,
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL);
        }

        for (PropertyHosting hosting : hostedProperties.values()) {
            if (shouldGenerate(hosting.property.getIdentity())) {
                hosting.assembleFields(classBuilder);
            }
        }

        if (!isInterface()) {
            assembleInit(classBuilder, lazyList(initProps));
        }

        for (PropertyInfo prop : typeInfo.getProperties().values()) {
            if (prop.isFormalType()) {
                // processed below
                continue;
            }

            if (isInstanceChild && prop.getName().equals("outer")) {
                assembleOuterGetter(classBuilder, prop);
            } else if (shouldGenerate(prop.getIdentity())) {
                assembleProperty(classBuilder, prop);
            }
        }

        if (!isInterface() && hasRuntimeType()) {
            for (var entry : typeInfo.getTypeParams().entrySet()) {
                if (entry.getKey() instanceof String name) {
                    assembleGenericProperty(classBuilder, name);
                }
            }
        }
    }

    /**
     * Assemble the field(s) for the specified Ecstasy property.
     */
    protected void assembleField(ClassBuilder classBuilder, PropertyInfo prop) {
        int flags = ClassFile.ACC_PUBLIC;
        if (prop.isConstant()) {
            flags |= ClassFile.ACC_STATIC;
            if (isInterface()) {
                // interface fields must be "public static final"
                flags |= ClassFile.ACC_FINAL;
            }
        }

        assembleField(classBuilder, prop, prop.ensureJitName(typeSystem), flags);
    }

    /**
     * Assemble fields using a name scoped to the containing property.
     */
    protected void assembleField(ClassBuilder classBuilder, PropertyInfo prop, String jitName,
                                 int flags) {
        if (isContainerScoped(prop)) {
            // the generated class can be shared by containers, so store the computation means
            classBuilder.withField(jitName, CD_MethodHandle, flags);

            if (prop.isJitInflated()) {
                assert prop.isConstant();
                // generate the custom Ref class initializer; it will be linked to the MethodHandle
                // by assembleCLInit()
                assembleStaticRefInitializer(classBuilder, prop);
            }
            return;
        }

        if (prop.isJitInflated()) {
            classBuilder.withField(jitName, CD_nRef, flags);
            assemblePropertyLambdas(classBuilder, prop);
            return;
        }

        if (prop.requiresJitAssignedBit()) {
            classBuilder.withField(jitName + Assigned, CD_boolean, flags);
        }

        JitTypeDesc jtd = prop.getType().getJitDesc(typeSystem);
        switch (jtd.flavor) {
        case Specific, Widened:
            classBuilder.withField(jitName, jtd.cd, flags);
            break;

        case Primitive:
            classBuilder.withField(jitName, JitTypeDesc.requirePrimitiveFieldClass(prop.getType()), flags);
            break;

        case NullablePrimitive:
            classBuilder.withField(jitName, JitTypeDesc.requirePrimitiveFieldClass(prop.getType()), flags);
            classBuilder.withField(jitName + EXT, CD_boolean, flags);
            break;

        case XvmPrimitive:
        case NullableXvmPrimitive:
            ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(prop.getType());
            assert cds != null && cds.length > 0;
            for (int i = 0; i < cds.length; i++) {
                classBuilder.withField(jitName + "$" + i, cds[i], flags);
            }
            if (jtd.flavor == NullableXvmPrimitive) {
                classBuilder.withField(jitName + EXT, CD_boolean, flags);
            }
            break;

        default:
            throw new IllegalStateException("Unsupported property flavor: " + jtd.flavor);
        }
    }

    /**
     * Assemble a boolean getter reporting storage assignment without evaluating the property getter.
     */
    protected void assembleAssignedGetter(ClassBuilder classBuilder, PropertyInfo prop) {

        String  fieldName   = prop.ensureJitName(typeSystem);
        boolean hasAssigned = prop.requiresJitAssignedBit();
        boolean isInflated  = prop.isJitInflated();

        classBuilder.withMethodBody(fieldName + AssignedGet, MD_xvmBoolean,
                ClassFile.ACC_PUBLIC, code -> {

            if (hasAssigned) {
                code.aload(0)
                    .getfield(art.CD(), fieldName + Assigned, CD_boolean)
                    .ireturn();
            } else {
                ClassDesc fieldCD = isInflated
                        ? CD_nRef
                        : prop.getType().getJitDesc(typeSystem).cd;
                code.aload(0)
                    .getfield(art.CD(), fieldName, fieldCD);

                if (isInflated) {
                    code.aload(code.parameterSlot(0))
                        .invokevirtual(CD_nRef, "assigned$get$p", MD_xvmBoolean)
                        .ireturn();
                } else {
                    // return v != null
                    Label unassigned = code.newLabel();
                    code.ifnull(unassigned)
                        .iconst_1()
                        .ireturn()
                        .labelBinding(unassigned)
                        .iconst_0()
                        .ireturn();
                }
            }
        });
    }

    /**
     * Generate a static getter method for a constant initialized property.
     * <p>
     * Only the standard getter method is generated, this method is only called by reflection code
     * in Property.x method {@code conditional Referent isConstant()}.
     */
    protected void assembleConstantPropertyGetter(ClassBuilder classBuilder, PropertyInfo prop) {
        String         fieldName = prop.ensureJitName(typeSystem);
        String         jitName   = fieldName + "$get";
        int            flags     = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC;
        TypeConstant   type      = prop.getType();
        JitMethodDesc  jmd       = prop.getGetterJitDesc(typeSystem, type);
        MethodTypeDesc md        = jmd.standardMD;

        classBuilder.withMethodBody(jitName, md, flags, code -> {
            ClassDesc   thisCD = art.CD();
            JitTypeDesc jtd    = prop.getType().getJitDesc(typeSystem);
            switch (jtd.flavor) {
                case Primitive:
                    code.getstatic(thisCD, fieldName, JitTypeDesc.requirePrimitiveFieldClass(prop.getType()));
                    box(code, type);
                    break;

                case NullablePrimitive:
                    code.getstatic(thisCD, fieldName, JitTypeDesc.requirePrimitiveFieldClass(prop.getType()));
                    code.getstatic(thisCD, fieldName + EXT, CD_boolean);
                    boxNullable(code, type);
                    break;

                case XvmPrimitive:
                case NullableXvmPrimitive:
                    ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(prop.getType());
                    assert cds != null && cds.length > 0;
                    for (int i = 0; i < cds.length; i++) {
                        code.getstatic(thisCD, fieldName + "$" + i, cds[i]);
                    }
                    if (jtd.flavor == NullableXvmPrimitive) {
                        code.getstatic(thisCD, fieldName + EXT, CD_boolean);
                        boxNullable(code, type);
                    } else {
                        box(code, type);
                    }
                    break;

                default:
                    code.getstatic(thisCD, fieldName, jtd.cd);
            }
            code.areturn();
        });
    }

    /**
     * Assemble lambdas supplied as property annotation arguments.
     */
    protected void assemblePropertyLambdas(ClassBuilder classBuilder, PropertyInfo prop) {
        TypeConstant refType = getPropertyRefType(prop);

        // make sure that all lambdas the annotations refer to get assembled
        for (Annotation annotation : refType.getAnnotations()) {
            for (Constant arg : annotation.getParams()) {
                MethodConstant methodId;
                if (arg instanceof MethodConstant id) {
                    methodId = id;
                } else if (arg instanceof MethodBindingConstant binding) {
                    methodId = binding.getMethodConstant();
                } else {
                    continue;
                }

                if (methodId.isLambda() && extraMethods.add(methodId)) {
                    MethodBody body = new MethodBody((MethodStructure) methodId.getComponent());

                    assembleMethod(classBuilder, new MethodInfo(body, 0),
                            methodId.ensureJitMethodName(typeSystem).replace("->", LAMBDA),
                            body.getJitDesc(typeSystem, thisType));
                }
            }
        }
    }

    /**
     * Add constant fields (including synthetic TypeConstant fields) initialization to the static
     * initializer.
     */
    protected void assembleCLInit(ClassBuilder classBuilder) {
        List<PropertyInfo>     props     = lazyList(constProperties);
        Map<Constant, Integer> constants = this.constants;
        boolean                isScoped  = isContainerScoped(thisType);

        if (isScoped) {
            assembleSingletonInitializer(classBuilder);
        }

        // ensure all injection types are added before we generate the TypeConstant fields
        for (PropertyInfo prop : props) {
            if (prop.isInjected()) {
                constants.computeIfAbsent(prop.getType(), _ -> constants.size());
            }
        }

        ClassDesc      CD_this        = art.CD();
        ClassDesc      cdClassLoader  = ClassDesc.of(ClassLoader.class.getName());
        ClassDesc      cdModuleLoader = ClassDesc.of(ModuleLoader.class.getName());
        MethodTypeDesc mdGetConstant  = md(ClassDesc.of(Constant.class.getName()), CD_int);

        classBuilder.withMethodBody(ConstantDescs.CLASS_INIT_NAME, MTD_void,
                ClassFile.ACC_STATIC | ClassFile.ACC_PUBLIC, code -> {
            prependCLInit(code);

            Label startScope = code.newLabel();
            Label endScope   = code.newLabel();
            code.labelBinding(startScope);

            int ctxSlot = code.allocateLocal(TypeKind.REFERENCE);
            if (isDebugInfo()) {
                code.localVariable(ctxSlot, "ctx", CD_Ctx, startScope, endScope);
            }

            int loaderSlot = code.allocateLocal(TypeKind.REFERENCE);
            if (isDebugInfo()) {
                code.localVariable(loaderSlot, "loader", cdModuleLoader, startScope, endScope);
            }

            // use the fact that this class is loaded by the corresponding ModuleLoader
            code.ldc(CD_this)
                .invokevirtual(ConstantDescs.CD_Class, "getClassLoader", md(cdClassLoader))
                .checkcast(cdModuleLoader)
                .astore(loaderSlot);

            code.aload(loaderSlot)
                .invokevirtual(cdModuleLoader, "getCtx", md(CD_Ctx))
                .astore(ctxSlot);

            // initialize synthetic "TypeConstant" and other static "Constant" fields; to make the
            // jasm look neater generate the assignments in the lexicographical order; additionally,
            // handle the case where new constants keep getting added as a side-effect of doing this
            // work
            TypeSystem   ts      = typeSystem;
            ModuleLoader loader  = ts.findOwnerLoader(art.className());
            ConstantPool pool    = loader.module.getConstantPool();
            int          emitted = 0;
            while (emitted < constants.size()) {
                // create a snapshot of the work to do RIGHT AT THIS MOMENT IN TIME so that if other
                // things get appended to the map in the process, we don't accidentally trigger a
                // CME etc.
                List<Map.Entry<Constant, Integer>> entries =
                        constants.entrySet().stream().sorted(Map.Entry.comparingByValue())
                                                     .toList();
                for (int size = entries.size(); emitted < size; ++emitted) {
                    Map.Entry<Constant, Integer> entry = entries.get(emitted);
                    Constant constant = entry.getKey();
                    String   name     = CONST_PROP + entry.getValue();
                    if (constant instanceof TypeConstant || constant instanceof IdentityConstant) {
                        assert constant instanceof TypeConstant type
                                ? type.isShared(pool) : ((IdentityConstant) constant).isShared(pool);
                        ClassDesc cd = constantClassDesc(constant);

                        code.aload(loaderSlot)
                            .loadConstant(pool.register(constant).getPosition())
                            .invokevirtual(cdModuleLoader, "getConstant", mdGetConstant)
                            .checkcast(cd)
                            .putstatic(CD_this, name, cd);
                    } else if (constant instanceof LiteralConstant literal &&
                            (literal.getFormat() == Constant.Format.IntLiteral ||
                             literal.getFormat() == Constant.Format.Duration)) {
                        // instantiate an IntLiteral or Duration using a String generated from a
                        // Java string from the LiteralConstant, and store into the static field
                        TypeConstant   type   = literal.getType();
                        ClassDesc      cd     = getCCDesc(type);
                        MethodConstant ctorId = type.ensureTypeInfo().findConstructor(pool.typeString());

                        callNew(null, code, type, ctorId,
                                (_) -> loadString(code, literal.getValue(), ctxSlot), ctxSlot);
                        code.putstatic(CD_this, name, cd);
                    } else {
                        throw new UnsupportedOperationException("unsupported constant: " + constant);
                    }
                }
            }

            // add static field initialization
            for (PropertyInfo prop : props) {
                if (prop.isInjected()) {
                    // compose the MethodHandle in <clinit>; the injected value is computed later
                    // through Ctx.getStatic() and cached by the container
                    String    jitName   = prop.ensureJitName(ts);
                    Injection injection = computeInjection(code, prop);
                    loadPoolConstant(code, injection.resourceType()); // resourceType
                    code.ldc(injection.resourceName());               // resourceName
                    injection.optsLoader.run();                       // opts
                    code.invokestatic(CD_Container, "createInjectionHandle",
                                md(CD_MethodHandle,
                                        CD_TypeConstant, CD_JavaString, CD_JavaObject))
                        .putstatic(CD_this, jitName, CD_MethodHandle);
                    continue;
                }

                String jitName = prop.ensureJitName(ts);
                if (isContainerScoped(prop)) {
                    // store the initializer as a container-independent computation; its result can
                    // be a service and therefore cannot be shared across containers using this class
                    MethodConstant initId = prop.getInitializer();
                    MethodTypeDesc initMD;
                    String         initName;

                    if (prop.isJitInflated()) {
                        assert prop.isConstant();

                        initMD   = mdx(CD_nRef);
                        initName = jitName + "$ref";
                    } else {
                        MethodBody body = new MethodBody((MethodStructure) initId.getComponent());
                        initMD   = body.getJitDesc(typeSystem, thisType).standardMD;
                        initName = initId.ensureJitMethodName(ts);
                    }

                    code.ldc(MethodHandleDesc.ofMethod(Kind.STATIC, CD_this, initName, initMD))
                        .invokestatic(CD_Container, "createInitializerHandle",
                                md(CD_MethodHandle, CD_MethodHandle))
                        .putstatic(CD_this, jitName, CD_MethodHandle);
                    continue;
                }

                if (prop.getInitializer() == null) {
                    RegisterInfo reg     = loadConstant(code, prop.getInitialValue());
                    ClassDesc    fieldCD = JitTypeDesc.getFieldClass(prop.getType(), reg.cd());
                    if (reg instanceof ExtendedSlot extSlot) {
                        assert extSlot.flavor() == NullablePrimitive;
                        // loadConstant() has already loaded the value and the boolean
                        Label ifTrue = code.newLabel();
                        Label endIf  = code.newLabel();
                        code.ifne(ifTrue)
                            .putstatic(CD_this, jitName + EXT, CD_boolean)
                            .goto_(endIf)
                            .labelBinding(ifTrue);
                        pop(code, extSlot.cd());
                        code.putstatic(CD_this, jitName, fieldCD);
                        code.labelBinding(endIf);
                    } else if (reg instanceof MultiSlot multiSlot) {
                        ClassDesc[] cds = multiSlot.slotCds();
                        for (int i = cds.length - 1; i >= 0; i--) {
                            code.putstatic(CD_this, jitName + "$" + i, cds[i]);
                        }
                        if (multiSlot.flavor() == NullableXvmPrimitive) {
                            Label ifTrue = code.newLabel();
                            Label endIf = code.newLabel();
                            code.ifne(ifTrue)
                                    .putstatic(CD_this, jitName + EXT, CD_boolean)
                                    .goto_(endIf)
                                    .labelBinding(ifTrue);
                            for (ClassDesc cd : cds) {
                                pop(code, cd);
                            }
                            code.putstatic(CD_this, jitName, fieldCD);
                            code.labelBinding(endIf);
                        }
                    } else {
                        assert reg.isSingle();
                        code.putstatic(CD_this, jitName, fieldCD);
                    }
                } else {
                    MethodConstant init = prop.getInitializer();
                    MethodBody     body = new MethodBody((MethodStructure) init.getComponent());
                    JitMethodDesc  jmd  = body.getJitDesc(typeSystem, thisType);
                    TypeConstant   type = prop.getType();
                    JitTypeDesc    jtd  = type.getJitDesc(typeSystem);

                    // TODO: use optimized method if possible
                    code.aload(ctxSlot)
                        .invokestatic(CD_this, init.ensureJitMethodName(ts), jmd.standardMD, isInterface());

                    switch (jtd.flavor) {
                    case Specific, Widened:
                        code.putstatic(CD_this, jitName, jtd.cd);
                        break;

                    case Primitive:
                        unbox(code, type);
                        code.putstatic(CD_this, jitName, JitTypeDesc.requirePrimitiveFieldClass(type));
                        break;

                    case XvmPrimitive:
                        unbox(code, type);
                        ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(type);
                        for (int i = cds.length - 1; i >= 0; i--) {
                            code.putstatic(CD_this, jitName + "$" + i, cds[i]);
                        }
                        break;

                    default:
                        throw new UnsupportedOperationException(
                                "Static field initializer for " +
                                prop.getIdentity().getValueString());
                    }
                }
            }

            if (typeInfo.isSingleton() && !isDeclaredNativeField(Instance)) {
                if (isScoped) {
                    // store the singleton construction handle; each container computes its instance
                    code.ldc(MethodHandleDesc.ofMethod(
                                Kind.STATIC, CD_this, InstanceInit, mdx(CD_this)))
                        .invokestatic(CD_Container, "createInitializerHandle",
                                md(CD_MethodHandle, CD_MethodHandle))
                        .putstatic(CD_this, Instance, CD_MethodHandle);
                } else {
                    // $INSTANCE = new Singleton($ctx);
                    // $ctx.allocated(implSize);
                    // $INSTANCE.$init($ctx);
                    invokeDefaultConstructor(code, CD_this, ctxSlot, -1);
                    code.dup()
                        .putstatic(CD_this, Instance, CD_this);
                    initializeSingleton(code, CD_this, ctxSlot);
                    code.pop();
                }
            }

            appendCLInit(code, ctxSlot);

            code.labelBinding(endScope)
                .return_();
        });

        // add synthetic constant fields (filled in by the above code); this comes last because
        // additional constants may have been requested as a side-effect from the clinit code
        // creation
        for (Map.Entry<Constant, Integer> entry : constants.entrySet()) {
            classBuilder.withField(CONST_PROP + entry.getValue(), constantClassDesc(entry.getKey()),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL);
        }
    }

    /**
     * Assemble the static factory method used to create a container-scoped singleton value.
     */
    private void assembleSingletonInitializer(ClassBuilder classBuilder) {
        ClassDesc CD_this = art.CD();

        classBuilder.withMethodBody(InstanceInit, mdx(CD_this),
                ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC, code -> {
            int ctxSlot = code.parameterSlot(0);

            invokeDefaultConstructor(code, CD_this, ctxSlot, -1);
            initializeSingleton(code, CD_this, ctxSlot);
            code.areturn();
        });
    }

    /**
     * Initialize the singleton at the top of the Java stack leaving it on stack.
     */
    private void initializeSingleton(CodeBuilder code, ClassDesc CD_this, int ctxSlot) {
        MethodConstant ctorId  = typeInfo.findConstructor();
        String         jitInit = ctorId.ensureJitMethodName(typeSystem).replace("construct", INIT);

        code.aload(ctxSlot)
            .ldc(implSize)
            .invokevirtual(CD_Ctx, "allocated", md(CD_void, CD_long))
            .aload(ctxSlot);
        if (hasRuntimeType()) {
            loadPoolConstant(code, jitType);
            code.invokevirtual(CD_this, jitInit, mdx(CD_this, CD_TypeConstant));
        } else {
            code.invokevirtual(CD_this, jitInit, mdx(CD_this));
        }
    }

    private ClassDesc constantClassDesc(Constant constant) {
        return switch (constant) {
            case TypeConstant _     -> CD_TypeConstant;
            case FormalConstant _   -> CD_FormalConstant;
            case IdentityConstant _ -> CD_IdentityConstant;
            case LiteralConstant literal
                    when literal.getFormat() == Constant.Format.IntLiteral ||
                         literal.getFormat() == Constant.Format.Duration ->
                    getCCDesc(literal.getType());
            default -> throw new UnsupportedOperationException("unsupported constant: " + constant);
        };
    }

    /**
     * Allow subclasses to prepend the {@code <clinit>} assembly.
     */
    protected void prependCLInit(CodeBuilder code) {}

    /**
     * Allow subclasses to append to the {@code <clinit>} assembly.
     */
    protected void appendCLInit(CodeBuilder code, int ctxSlot) {}

    /**
     * Add fields initialization to the Java constructor {@code void <init>(Ctx ctx)} or, for an
     * instance child, {@code void <init>(Ctx ctx, nObject outer)}.
     */
    protected void assembleInit(ClassBuilder classBuilder, List<PropertyInfo> props) {
        boolean hasOuter = classStruct.isInstanceChild();

        classBuilder.withMethodBody(INIT_NAME, hasOuter ? MD_xvmOuterVoid : MD_xvmVoid,
                ClassFile.ACC_PUBLIC, code -> {
            Label startScope = code.newLabel();
            Label endScope   = code.newLabel();
            code.labelBinding(startScope);

            if (isDebugInfo()) {
                code.localVariable(code.parameterSlot(0), "$ctx", CD_Ctx, startScope, endScope);
                if (hasOuter) {
                    code.localVariable(code.parameterSlot(1), "outer", CD_nObject, startScope, endScope);
                }
            }

            callSuperInitializer(code);
            if (hasOuter) {
                code.aload(0)
                    .aload(code.parameterSlot(1))
                    .putfield(art.CD(), Outer, CD_nObject);
            }

            initializeHostedProperties(code);
            initializeFields(code, props);

            code.labelBinding(endScope)
                .return_();
        });
    }

    /**
     * Initialize hosted annotation state, constructors and validators owned by this class.
     */
    protected void initializeHostedProperties(CodeBuilder code) {
        if (hostedProperties.isEmpty()) {
            return;
        }

        for (PropertyInfo prop : typeInfo.getProperties().values()) {
            PropertyHosting hosting = getPropertyHosting(prop);

            if (hosting != null && shouldGenerate(prop.getIdentity())) {
                hosting.initialize(code, code.parameterSlot(0));
            }
        }
    }

    /**
     * Add the initial values for the specified instance properties.
     */
    protected void initializeFields(CodeBuilder code, List<PropertyInfo> props) {
        initializeFields(code, props, prop -> prop.ensureJitName(typeSystem));
    }

    /**
     * Initialize fields with names scoped to the containing property.
     */
    protected void initializeFields(CodeBuilder code, List<PropertyInfo> props,
                                    Function<PropertyInfo, String> fieldName) {
        ClassDesc CD_this = art.CD();

        for (PropertyInfo prop : props) {
            if (prop.isJitInflated()) {
                initializeInflatedField(code, prop, code.parameterSlot(0));
                continue;
            }

            if (!prop.requiresJitInitialization()) {
                continue;
            }

            TypeConstant   type        = prop.getType();
            TypeConstant   baseType    = type.removeNullable();
            ClassDesc      cdProp      = getCCDesc(type);
            String         jitName     = fieldName.apply(prop);
            MethodConstant initializer = prop.getInitializer();
            Label          doneLbl     = null;
            RegisterInfo   valueReg;

            if (initializer == null) {
                Constant initValue = prop.getInitialValue();
                if (initValue == null) {
                    initValue = type.getDefaultValue();
                    assert initValue != null;
                }
                code.aload(0);
                valueReg = loadConstant(code, initValue);
            } else {
                // call the instance property initializer
                MethodInfo methodInfo = getPropertyInitializer(initializer);
                assert methodInfo != null;

                JitMethodDesc jmd = methodInfo.getJitDesc(this);
                assert !jmd.isStandardStatic;

                invokePropertyInitializer(code, methodInfo, jmd);

                JitFlavor flavor = type.getJitDesc(typeSystem).flavor;
                if (flavor == NullablePrimitive || flavor == NullableXvmPrimitive) {
                    Label nonNull = code.newLabel();
                    doneLbl = code.newLabel();

                    code.dup();
                    loadNull(code);
                    code.if_acmpne(nonNull)
                        .pop()
                        .iconst_1()
                        .putfield(CD_this, jitName + EXT, CD_boolean)
                        .goto_(doneLbl)
                        .labelBinding(nonNull);
                }

                if (baseType.isJitPrimitive()) {
                    ClassDesc baseCD = getCCDesc(baseType);

                    code.checkcast(baseCD);
                    unbox(code, baseType);
                    valueReg = baseType.isJavaPrimitive()
                            ? new SingleSlot(baseType, Primitive,
                                    JitTypeDesc.requireJavaPrimitive(baseType), "")
                            : new MultiSlot(XvmPrimitive, baseType,
                            baseCD, JitTypeDesc.getXvmPrimitiveClasses(baseType));
                } else {
                    valueReg = new SingleSlot(type, Specific, jmd.standardMD.returnType(), "");
                }
            }

            JitFlavor regFlavor  = valueReg.flavor();
            JitFlavor propFlavor = baseType.isJavaPrimitive() ? Primitive    :
                                   baseType.isXvmPrimitive()  ? XvmPrimitive :
                                                                Specific;

            // switch on the register flavor (the value being set into the property)
            // and then switch on the property flavor:
            //
            // Specific     -> Specific     e.g. String s = "Foo" or String? s = Null
            // Specific     -> Primitive    must be setting primitive property to Null
            // Specific     -> XvmPrimitive must be setting primitive property to Null
            // Primitive    -> Primitive    e.g. Int = 100
            // Primitive    -> Specific     e.g. Int | String is = 100
            // XvmPrimitive -> XvmPrimitive e.g. Int128 = 100
            // XvmPrimitive -> Specific     e.g. Int128 | String is = 100

            switch (regFlavor.name() + "->" + propFlavor.name()) {
            case "Specific->Specific" -> {
                // stack: (this, value)
                if (initializer != null && !valueReg.cd().equals(cdProp)) {
                    code.checkcast(cdProp);
                }
                code.putfield(CD_this, jitName, cdProp);
            }

            case "Specific->Primitive" -> {
                // stack: (this, Null)
                assert valueReg.type().isOnlyNullable();
                code.pop();
                ClassDesc cd = JitTypeDesc.requirePrimitiveFieldClass(baseType);
                Builder.defaultLoad(code, cd);
                code.putfield(CD_this, jitName, cd)
                    .aload(0)
                    .iconst_1()
                    .putfield(CD_this, jitName + EXT, CD_boolean);
            }

            case "Specific->XvmPrimitive" -> {
                // stack: (this, Null)
                assert valueReg.type().isOnlyNullable();
                code.pop();
                ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(baseType);
                for (int i = 0; i < cds.length; i++) {
                    Builder.defaultLoad(code, cds[i]);
                    code.putfield(CD_this, jitName + "$" + i, cds[i])
                        .aload(0);
                }
                code.iconst_1()
                    .putfield(CD_this, jitName + EXT, CD_boolean);
            }

            case "Primitive->Primitive" ->
                // stack: (this, primitive value)
                code.putfield(CD_this, jitName, JitTypeDesc.requirePrimitiveFieldClass(baseType));

            case "Primitive->Specific", "XvmPrimitive->Specific" -> {
                // stack: (this, primitive value) or (this, v0, ..., vN)
                Builder.box(code, valueReg);
                code.putfield(CD_this, jitName, cdProp);
            }

            case "XvmPrimitive->XvmPrimitive" -> {
                // stack: (this, v0, ..., vN)
                ClassDesc[] cds   = valueReg.slotCds();
                int[]       slots = new int[cds.length];
                for (int i = cds.length - 1; i >= 0; i--) {
                    slots[i] = code.allocateLocal(toTypeKind(cds[i]));
                    store(code, cds[i], slots[i]);
                }
                for (int i = 0; i < cds.length; i++) {
                    if (i > 0) {
                        code.aload(0);
                    }
                    load(code, cds[i], slots[i]);
                    code.putfield(CD_this, jitName + "$" + i, cds[i]);
                }
            }

            default ->
                throw new IllegalStateException("Invalid register flavor: " + regFlavor +
                    " for property: " + propFlavor);
            }

            if (doneLbl != null) {
                code.labelBinding(doneLbl);
            }

            if (prop.requiresJitAssignedBit()) {
                // prop$assigned = true;
                code.aload(0)
                    .iconst_1()
                    .putfield(CD_this, jitName + Assigned, CD_boolean);
            }
        }
    }

    /**
     * Initialize an inflated field with a new Ref object, constructing all annotations and
     * leaving its referent unassigned.
     */
    protected void initializeInflatedField(CodeBuilder code, PropertyInfo prop, int ctxSlot) {
        TypeConstant     refType      = getPropertyRefType(prop);
        Annotation[]     annotations  = refType.getAnnotations();
        List<MethodInfo> constructors = new ArrayList<>(annotations.length);

        for (Annotation annotation : annotations) {
            Constant[]     args  = annotation.getParams();
            int            count = args.length;
            TypeConstant[] types = new TypeConstant[count];

            for (int i = 0; i < count; i++) {
                if (args[i] instanceof MethodBindingConstant binding) {
                    MethodConstant methodId = binding.getMethodConstant();
                    MethodBody     body     = methodId.isLambda()
                            ? new MethodBody((MethodStructure) methodId.getComponent())
                            : typeInfo.getMethodById(methodId).getHead();

                    TypeConstant type = body.asJitFunctionType(pool(), typeSystem, thisType);
                    types[i] = type.isMethod() ? pool().bindMethodTarget(type) : type;
                } else {
                    types[i] = args[i].getType();
                }
            }
            constructors.add(AnnotationHelper.findAnnotationConstructor(annotation, types, refType));
        }

        JitCallDesc call = AnnotationHelper.getInstantiatorCall(typeSystem, refType, NEW,
                RefBuilder.getInstantiatorDesc(typeSystem, refType), constructors);

        code.aload(0)
            .aload(ctxSlot);
        loadPoolConstant(code, refType);

        Loader receiverLoader = () -> {
            code.aload(0);
            return new SingleSlot(thisType, Specific, art.CD(), "this");
        };

        int argIndex = 0;
        for (int i = 0; i < constructors.size(); i++) {
            MethodStructure constructor = constructors.get(i).getHead().getMethodStructure();
            Constant[]      args        = annotations[i].getParams();

            for (int j = 0; j < constructor.getParamCount(); j++) {
                Constant arg = j < args.length
                        ? args[j]
                        : constructor.getParam(j).getDefaultValue();

                RegisterInfo value =
                    arg instanceof MethodConstant methodId
                        ? loadMethod(null, code, methodId, receiverLoader, ctxSlot) :
                    arg instanceof MethodBindingConstant binding
                        ? loadMethod(null, code, binding.getMethodConstant(), receiverLoader, ctxSlot)
                        : loadConstant(code, arg);
                convertCallArgument(code, call.jmd(), argIndex++, value, ctxSlot);
            }
        }
        call.invoke(code, call.jmd().isOptimized);
        code.putfield(art.CD(), prop.ensureJitName(typeSystem), CD_nRef);
    }

    /**
     * Assemble the container-scoped factory for a static property's Ref implementation.
     */
    protected void assembleStaticRefInitializer(ClassBuilder classBuilder, PropertyInfo prop) {
        TypeConstant refType = pool().ensurePropertyClassTypeConstant(
                thisType.removeAccess(), prop.getIdentity());
        ClassDesc refCD = getICDesc(refType);

        classBuilder.withMethodBody(prop.ensureJitName(typeSystem) + "$ref", mdx(CD_nRef),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
            code.aload(code.parameterSlot(0));
            loadPoolConstant(code, refType);
            code.invokestatic(refCD, NEW, mdx(refCD, CD_TypeConstant))
                .areturn();
        });
    }

    /**
     * @return the property's native Ref/Var type, retaining runtime Ref annotations
     */
    protected TypeConstant getPropertyRefType(PropertyInfo prop) {
        ConstantPool pool       = pool();
        TypeConstant nativeType = prop.getType().asNativeRef(pool, prop.isVar());

        nativeType = pool.ensureAnnotatedTypeConstant(nativeType, prop.getRefAnnotations());
        return AnnotationHelper.filterAnnotations(nativeType);
    }

    /**
     * Find the instance property's initializer in the applicable declaration.
     */
    protected MethodInfo getPropertyInitializer(MethodConstant initializer) {
        return typeInfo.getMethodById(initializer);
    }

    /**
     * Invoke the specified property initializer.
     */
    protected void invokePropertyInitializer(CodeBuilder code, MethodInfo initializer, JitMethodDesc jmd) {
        code.aload(0)
            .dup()
            .aload(code.parameterSlot(0))
            .invokevirtual(art.CD(), initializer.ensureJitMethodName(typeSystem), jmd.standardMD);
    }

    /**
     * Assemble the super class constructor call.
     */
    protected void callSuperInitializer(CodeBuilder code) {
        // super($ctx) or super($ctx, outer)
        code.aload(0)
            .aload(code.parameterSlot(0));

        TypeConstant superType = getSuperType();
        boolean      hasOuter  = isShoulderClass()
                ? classStruct.isInstanceChild()
                : superType != null && superType.isInstanceChild();
        if (hasOuter) {
            code.aload(code.parameterSlot(1));
        }
        code.invokespecial(getSuperCD(), INIT_NAME, hasOuter ? MD_xvmOuterVoid : MD_xvmVoid);
    }

    /**
     * Assemble the property accessors for the "Impl" shape.
     */
    protected void assembleProperty(ClassBuilder classBuilder, PropertyInfo prop) {
        if (isCentralShapeDependentField(prop)) {
            addAbstractMethod(classBuilder, prop.ensureGetterJitMethodName(typeSystem),
                    prop.getGetterJitDesc(typeSystem, thisType));
            if (prop.isVar()) {
                addAbstractMethod(classBuilder, prop.ensureSetterJitMethodName(typeSystem),
                        prop.getSetterJitDesc(typeSystem, thisType));
            }
            if (prop.isJitPotentiallyUnassigned()) {
                classBuilder.withMethod(prop.ensureJitName(typeSystem) + AssignedGet,
                        MD_xvmBoolean, ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT, _ -> {});
            }
            return;
        }

        if (isContainerScoped(prop)) {
            // reads go directly through Ctx.getStatic(); no property getter is required
            return;
        }

        if (prop.isJitInflated()) {
            // at the moment, this can only be a "Future"
            assembleInflatedAccessors(classBuilder, prop);
            return;
        }

        MethodInfo getterInfo = typeInfo.getMethodById(prop.getGetterId());
        if (getterInfo == null) {
            if (prop.hasField() && shouldGenerate(prop.getFieldIdentity())) {
                if (prop.isInjected()) {
                    generateInjected(classBuilder, prop);
                } else {
                    generateTrivialGetter(classBuilder, prop);
                }
            } else if (prop.isAbstract()) {
                assemblePropertyGetter(classBuilder, prop);
            }
        } else {
            MethodBody[] chain = prop.ensureOptimizedGetChain(typeInfo, null);
            if (chain.length > 0) {
                MethodBody body = chain[0];
                // native accessors are supplied by the native class
                switch (body.getImplementation()) {
                case Field:
                    if (prop.hasField() && shouldGenerate(prop.getFieldIdentity())) {
                        if (prop.isInjected()) {
                            generateInjected(classBuilder, prop);
                        } else {
                            generateTrivialGetter(classBuilder, prop);
                        }
                    }
                    break;

                case Explicit, Default:
                    if (prop.getHead().hasGetter() || body.getIdentity().isJitEmbedded()) {
                        assemblePropertyGetter(classBuilder, prop);
                    }
                    break;
                }
            }
        }

        MethodInfo setterInfo = typeInfo.getMethodById(prop.getSetterId());
        if (setterInfo == null) {
            if (prop.hasField() && shouldGenerate(prop.getFieldIdentity())) {
                generateTrivialSetter(classBuilder, prop);
            } else if (prop.isAbstract()) {
                assemblePropertySetter(classBuilder, prop);
            }
        } else {
            MethodBody[] chain = prop.ensureOptimizedSetChain(typeInfo, null);
            if (chain.length > 0) {
                switch (chain[0].getImplementation()) {
                case Field:
                    generateTrivialSetter(classBuilder, prop);
                    break;

                case Explicit, Default:
                    assemblePropertySetter(classBuilder, prop);
                    break;
                }
            }
        }
    }

    /**
     * Assemble accessors that read and write the value held by the inflated property's Ref object.
     *
     * <p>For a String property {@code value}, the generated accessors are equivalent to:
     * <pre>{@code
     *      String value$get(Ctx ctx) {
     *          return (String) this.value.get(ctx);
     *      }
     *      void value$set(Ctx ctx, String value) {
     *          this.$checkImmut(ctx);
     *          this.value.set(ctx, value);
     *      }
     * }</pre>
     *
     * <p>For an Int property, the optimized bodies are equivalent to:
     * <pre>{@code
     *      long value$get$p(Ctx ctx) {
     *          return ((Int64) this.value.get(ctx)).$value;
     *      }
     *      void value$set$p(Ctx ctx, long value) {
     *          this.$checkImmut(ctx);
     *          this.value.set(ctx, Int64.$box(value));
     *      }
     * }</pre>
     *
     * Standard wrappers for optimized accessors are also generated. Nullable flags and additional
     * primitive return slots are passed through {@code ctx}. Setters on const classes throw a
     * read-only exception.
     */
    protected void assembleInflatedAccessors(ClassBuilder classBuilder, PropertyInfo prop) {
        if (prop.isConstant()) {
            throw new UnsupportedOperationException(
                    "Annotated static property: " + prop.getIdentity());
        }

        String        fieldName  = prop.ensureJitName(typeSystem);
        String        getterName = prop.ensureGetterJitMethodName(typeSystem);
        JitMethodDesc getterDesc = prop.getGetterJitDesc(typeSystem, thisType);

        classBuilder.withMethodBody(getterName + (getterDesc.isOptimized ? OPT : ""),
                getterDesc.isOptimized ? getterDesc.optimizedMD : getterDesc.standardMD,
                ClassFile.ACC_PUBLIC, code -> {
            int ctxSlot = code.parameterSlot(0);
            code.aload(0)
                .getfield(art.CD(), fieldName, CD_nRef)
                .aload(ctxSlot)
                .invokevirtual(CD_nRef, "get", MD_xvmObject);

            ClassDesc retCd = getterDesc.getReturn(0).cd;
            if (getterDesc.isOptimized) {
                TypeConstant type = prop.getType();
                ClassDesc    cd   = getCCDesc(type.removeNullable());
                if (type.isNullable()) {
                    unboxNullable(code, type, cd);
                } else {
                    code.checkcast(cd);
                    unbox(code, type);
                }

                for (int i = getterDesc.optimizedReturns.length - 1; i > 0; i--) {
                    JitParamDesc pd = getterDesc.optimizedReturns[i];
                    storeToContext(code, pd.cd, pd.altIndex, ctxSlot);
                }
                addReturn(code, retCd);
            } else {
                code.checkcast(retCd)
                    .areturn();
            }
        });

        if (getterDesc.isOptimized) {
            assembleMethodWrapper(classBuilder, getterName, getterDesc);
        }

        String        setterName = prop.ensureSetterJitMethodName(typeSystem);
        JitMethodDesc setterDesc = prop.getSetterJitDesc(typeSystem, thisType);

        classBuilder.withMethodBody(setterName + (setterDesc.isOptimized ? OPT : ""),
                setterDesc.isOptimized ? setterDesc.optimizedMD : setterDesc.standardMD,
                ClassFile.ACC_PUBLIC, code -> {

            int ctxSlot = code.parameterSlot(0);
            if (thisType.isConst()) {
                throwReadOnly(code, prop.getName(), ctxSlot);
                return;
            }

            code.aload(0)
                .aload(ctxSlot)
                .invokevirtual(CD_nObject, "$checkImmut", MD_xvmVoid)
                .aload(0)
                .getfield(art.CD(), fieldName, CD_nRef)
                .aload(ctxSlot);

            JitParamDesc[] params = setterDesc.isOptimized
                    ? setterDesc.optimizedParams : setterDesc.standardParams;
            for (int i = 0; i < params.length; i++) {
                load(code, params[i].cd, code.parameterSlot(i + 1));
            }

            if (setterDesc.isOptimized) {
                if (prop.getType().isNullable()) {
                    boxNullable(code, prop.getType());
                } else {
                    box(code, prop.getType());
                }
            }
            code.invokevirtual(CD_nRef, "set", mdx(CD_void, CD_Object))
                .return_();
        });

        if (setterDesc.isOptimized) {
            assembleMethodWrapper(classBuilder, setterName, setterDesc);
        }
    }

    private void assemblePropertyGetter(ClassBuilder classBuilder, PropertyInfo prop) {
        String        jitName = prop.ensureGetterJitMethodName(typeSystem);
        JitMethodDesc jmDesc  = prop.getGetterJitDesc(typeSystem, thisType);
        assemblePropertyAccessor(classBuilder, prop, jitName, jmDesc, true);
    }

    private void assemblePropertySetter(ClassBuilder classBuilder, PropertyInfo prop) {
        String        jitName = prop.ensureSetterJitMethodName(typeSystem);
        JitMethodDesc jmDesc  = prop.getSetterJitDesc(typeSystem, thisType);
        assemblePropertyAccessor(classBuilder, prop, jitName, jmDesc, false);
    }

    private void assembleOuterGetter(ClassBuilder classBuilder, PropertyInfo prop) {
        JitMethodDesc jmd = prop.getGetterJitDesc(typeSystem, thisType);
        assert !jmd.isOptimized && !jmd.isStandardStatic;

        MethodTypeDesc md = jmd.standardMD;
        classBuilder.withMethodBody(prop.ensureGetterJitMethodName(typeSystem), md,
                ClassFile.ACC_PUBLIC, code ->
            code.aload(0)
                .getfield(art.CD(), Outer, CD_nObject)
                .checkcast(md.returnType())
                .areturn()
        );
    }

    protected void generateTrivialGetter(ClassBuilder classBuilder, PropertyInfo prop) {
        generateTrivialGetter(classBuilder, prop, prop.ensureGetterJitMethodName(typeSystem));
    }

    private void generateTrivialGetter(ClassBuilder classBuilder, PropertyInfo prop, String getterName) {
        String        jitFieldName = prop.ensureJitName(typeSystem);
        ClassDesc     CD_this      = art.CD();
        int           flags        = ClassFile.ACC_PUBLIC;
        JitMethodDesc jmd          = prop.getGetterJitDesc(typeSystem, thisType);
        if (jmd.isOptimizedStatic) {
            flags |= ClassFile.ACC_STATIC;
        }
        boolean        isOpt   = jmd.isOptimized;
        MethodTypeDesc md      = isOpt ? jmd.optimizedMD : jmd.standardMD;
        String         jitName = isOpt ? getterName + OPT : getterName;

        classBuilder.withMethodBody(jitName, md, flags, code -> {
            int ctxSlot = code.parameterSlot(isOpt ? jmd.optimizedCtx() : jmd.standardCtx());
            if (isOpt) {
                JitParamDesc pdOpt   = jmd.getReturn(0);
                TypeConstant type    = prop.getType();
                ClassDesc    fieldCD = JitTypeDesc.getFieldClass(type, pdOpt.cd);
                switch (pdOpt.flavor) {
                case Specific, Widened, Primitive:
                    if (prop.isConstant()) {
                        code.getstatic(CD_this, jitFieldName, fieldCD);
                    } else {
                        loadPropertyOwner(code, jmd);
                        code.getfield(CD_this, jitFieldName, fieldCD);
                    }
                    normalizePrimitiveField(code, type);
                    addReturn(code, fieldCD);
                    break;

                case NullablePrimitive:
                    if (prop.isConstant()) {
                        code.getstatic(CD_this, jitFieldName, fieldCD)
                            .getstatic(CD_this, jitFieldName + EXT, CD_boolean);
                    } else {
                        loadPropertyOwner(code, jmd);
                        code.getfield(CD_this, jitFieldName, fieldCD);
                        loadPropertyOwner(code, jmd);
                        code.getfield(CD_this, jitFieldName + EXT, CD_boolean);
                    }
                    storeToContext(code, CD_boolean, jmd.optimizedReturns[1].altIndex, ctxSlot);
                    normalizePrimitiveField(code, type);
                    addReturn(code, fieldCD);
                    break;

                case XvmPrimitive:
                case NullableXvmPrimitive:
                    JitParamDesc[] optRets = jmd.optimizedReturns;
                    for (int i = 0; i < optRets.length; i++) {
                        String name = jitFieldName + (optRets[i].extension ? EXT : "$" + i);
                        if (prop.isConstant()) {
                            code.getstatic(CD_this, name, optRets[i].cd);
                        } else {
                            loadPropertyOwner(code, jmd);
                            code.getfield(CD_this, name, optRets[i].cd);
                        }

                        if (i > 0) {
                            storeToContext(code, optRets[i].cd, optRets[i].altIndex, ctxSlot);
                        }
                    }
                    addReturn(code, optRets[0].cd);
                    break;

                default:
                    throw new IllegalStateException("Unsupported property flavor: " + pdOpt.flavor);
                }
            } else {
                JitParamDesc pdStd = jmd.getReturn(0);
                if (prop.isConstant()) {
                    code.getstatic(CD_this, jitFieldName, pdStd.cd);
                } else {
                    loadPropertyOwner(code, jmd);
                    code.getfield(CD_this, jitFieldName, pdStd.cd);
                }
                code.areturn();
            }
        });

        if (isOpt) {
            // generate a wrapper
            assembleMethodWrapper(classBuilder, getterName, jmd);
        }
    }

    /**
     * Load the property owner, boxing an optimized primitive receiver when necessary.
     */
    private void loadPropertyOwner(CodeBuilder code, JitMethodDesc jmd) {
        if (jmd.isPrimitivized()) {
            int ctxIndex = jmd.optimizedCtx();
            for (int i = 0; i < ctxIndex; i++) {
                JitParamDesc pd = jmd.optimizedParams[i];
                load(code, pd.cd, code.parameterSlot(i));
            }
            box(code, thisType);
        } else {
            code.aload(0);
        }
    }

    protected void generateTrivialSetter(ClassBuilder classBuilder, PropertyInfo prop) {
        generateTrivialSetter(classBuilder, prop, prop.ensureSetterJitMethodName(typeSystem));
    }

    private void generateTrivialSetter(ClassBuilder classBuilder, PropertyInfo prop, String setterName) {
        String         jitFieldName = prop.ensureJitName(typeSystem);
        ClassDesc      CD_this      = art.CD();
        JitMethodDesc  jmd          = prop.getSetterJitDesc(typeSystem, thisType);
        boolean        isOpt        = jmd.isOptimized;
        MethodTypeDesc md           = isOpt ? jmd.optimizedMD : jmd.standardMD;
        String         jitName      = isOpt ? setterName + OPT : setterName;
        int            flags        = ClassFile.ACC_PUBLIC;

        if (jmd.isOptimizedStatic) {
            flags |= ClassFile.ACC_STATIC;
        }
        classBuilder.withMethodBody(jitName, md, flags, code -> {
            int ctxSlot = code.parameterSlot(isOpt ? jmd.optimizedCtx() : jmd.standardCtx());

            // skip the check for Unassigned annotations
            // TODO: Lazy's exemption needs one-time assignment and concurrency checks
            //       once services/fibers are implemented
            if (!prop.isJitPotentiallyUnassigned()) {
                if (getThisType().isConst() || prop.isConstant()) {
                    String propName = ((IdentityConstant) thisType.getDefiningConstant()).getName() +
                        '.' + prop.getName();
                    throwReadOnly(code, propName, ctxSlot);
                    return;
                }

                code.aload(0)
                    .aload(ctxSlot)
                    .invokevirtual(CD_nObject, "$checkImmut", MD_xvmVoid);
            }

            int argSlot = code.parameterSlot(isOpt ? jmd.getOptimizedParamIndex(0) + 1 : 1);
            if (isOpt) {
                JitParamDesc pdOpt   = jmd.optimizedParams[0];
                TypeConstant type    = prop.getType();
                ClassDesc    fieldCD = JitTypeDesc.getFieldClass(type, pdOpt.cd);
                int          extSlot = argSlot + toTypeKind(fieldCD).slotSize();

                switch (pdOpt.flavor) {
                case Specific, Widened, Primitive:
                    if (prop.isConstant()) {
                        load(code, fieldCD, argSlot);
                        code.putstatic(CD_this, jitFieldName, fieldCD);
                    } else {
                        code.aload(0);
                        load(code, fieldCD, argSlot);
                        code.putfield(CD_this, jitFieldName, fieldCD);
                    }
                    break;

                case NullablePrimitive:
                    if (prop.isConstant()) {
                        load(code, fieldCD, argSlot);
                        code.putstatic(CD_this, jitFieldName, fieldCD)
                            .iload(extSlot)
                            .putstatic(CD_this, jitFieldName + EXT, CD_boolean);
                    } else {
                        code.aload(0);
                        load(code, fieldCD, argSlot);
                        code.putfield(CD_this, jitFieldName, fieldCD)
                            .aload(0)
                            .iload(extSlot)
                            .putfield(CD_this, jitFieldName + EXT, CD_boolean);
                    }
                    break;

                case XvmPrimitive:
                    for (int i = 0; i < jmd.optimizedParams.length; i++) {
                        JitParamDesc param     = jmd.optimizedParams[i];
                        int          slotSize  = toTypeKind(param.cd).slotSize();
                        String       fieldName = jitFieldName + "$" + i;
                        if (prop.isConstant()) {
                            load(code, param.cd, argSlot);
                            code.putstatic(CD_this, fieldName, param.cd);
                        } else {
                            code.aload(0);
                            load(code, param.cd, argSlot);
                            code.putfield(CD_this, fieldName, param.cd);
                        }
                        argSlot += slotSize;
                    }
                    break;

                case NullableXvmPrimitive:
                    for (int i = 0; i < jmd.optimizedParams.length - 1; i++) {
                        JitParamDesc param     = jmd.optimizedParams[i];
                        int          slotSize  = toTypeKind(param.cd).slotSize();
                        String       fieldName = jitFieldName + "$" + i;
                        if (prop.isConstant()) {
                            load(code, param.cd, argSlot);
                            code.putstatic(CD_this, fieldName, param.cd);
                        } else {
                            code.aload(0);
                            load(code, param.cd, argSlot);
                            code.putfield(CD_this, fieldName, param.cd);
                        }
                        argSlot += slotSize;
                    }
                    if (prop.isConstant()) {
                        code.iload(argSlot)
                            .putstatic(CD_this, jitFieldName + EXT, CD_boolean);
                    } else {
                        code.aload(0)
                            .iload(argSlot)
                            .putfield(CD_this, jitFieldName + EXT, CD_boolean);
                    }
                    break;

                default:
                    throw new IllegalStateException("Unsupported property flavor: " + pdOpt.flavor);
                }
            } else {
                JitParamDesc pdStd = jmd.standardParams[0];

                if (prop.isConstant()) {
                    code.aload(argSlot)
                        .putstatic(CD_this, jitFieldName, pdStd.cd);
                } else {
                    code.aload(0)
                        .aload(argSlot)
                        .putfield(CD_this, jitFieldName, pdStd.cd);
                }
            }

            if (prop.requiresJitAssignedBit()) {
                // prop$assigned = true;
                code.aload(0)
                    .iconst_1()
                    .putfield(CD_this, jitFieldName + Assigned, CD_boolean);
            }
            code.return_();
        });

        if (isOpt) {
            // generate a wrapper
            assembleMethodWrapper(classBuilder, setterName, jmd);
        }
    }

    /**
     * Assemble the generic property accessors for the "Impl" shape.
     */
    protected void assembleGenericProperty(ClassBuilder classBuilder, String name) {
        classBuilder.withMethodBody(name + "$get", mdx(CD_nType),
            ClassFile.ACC_PUBLIC, code -> {
                // return this.$typeForName(ctx, name);
                code.aload(0);
                loadTypeForName(code, name, code.parameterSlot(0));
                code.areturn();
            });
    }

    private void generateInjected(ClassBuilder classBuilder, PropertyInfo prop) {
        assert !prop.isConstant();

        String jitGetterName = prop.ensureGetterJitMethodName(typeSystem);
        String jitFieldName  = prop.ensureJitName(typeSystem);

        ClassDesc CD_this = art.CD();
        int       flags   = ClassFile.ACC_PUBLIC;

        JitMethodDesc  jmd     = prop.getGetterJitDesc(typeSystem, thisType);
        boolean        isOpt   = jmd.isOptimized;
        MethodTypeDesc md      = isOpt ? jmd.optimizedMD : jmd.standardMD;
        String         jitName = isOpt ? jitGetterName + OPT : jitGetterName;

        classBuilder.withMethodBody(jitName, md, flags, code -> {
            // generate the following:
            // T value = this.prop;
            // if (value == null) { value = this.prop = $ctx.inject(type, name, opts);}
            // return value;

            Injection injection = computeInjection(code, prop);

            if (isOpt) {
                JitParamDesc pdOpt   = jmd.getReturn(0);
                ClassDesc    fieldCD = pdOpt.cd;
                switch (pdOpt.flavor) {
                case Primitive:
                    code.aload(0)
                        .getfield(CD_this, jitFieldName, fieldCD);
                    throw new UnsupportedOperationException("Primitive injection");

                case NullablePrimitive:
                    code.aload(0)
                        .getfield(CD_this, jitFieldName, fieldCD)
                        .getfield(CD_this, jitFieldName + EXT, CD_boolean);
                    throw new UnsupportedOperationException("MultiSlotPrimitive injection");

                case XvmPrimitive:
                case NullableXvmPrimitive:
                    throw new UnsupportedOperationException("XVM Primitive injection");

                default:
                    throw new IllegalStateException("Unsupported property flavor: " + pdOpt.flavor);
                }
            } else {
                JitParamDesc pdStd     = jmd.getReturn(0);
                Label        endLbl    = code.newLabel();
                int          valueSlot = code.allocateLocal(TypeKind.REFERENCE);
                code.aload(0)
                    .getfield(CD_this, jitFieldName, pdStd.cd)
                    .dup()
                    .astore(valueSlot)
                    .ifnonnull(endLbl)
                    .aload(1); // $ctx
                loadPoolConstant(code, injection.resourceType());
                code.ldc(injection.resourceName());
                injection.optsLoader.run();
                code.invokevirtual(CD_Ctx, "inject", Ctx.MD_inject)
                    .checkcast(pdStd.cd)
                    .dup()
                    .astore(valueSlot)
                    .aload(0)
                    .swap()
                    .putfield(CD_this, jitFieldName, pdStd.cd)
                    .labelBinding(endLbl)
                    .aload(valueSlot)
                    .areturn();
            }
        });

        if (isOpt) {
            // generate a wrapper
            assembleMethodWrapper(classBuilder, jitGetterName, jmd);
        }
    }

    /**
     * Compute the Injection record for the specified property.
     */
    protected Injection computeInjection(CodeBuilder code, PropertyInfo prop) {
        assert prop.isInjected();

        TypeConstant resourceType = prop.getType();
        Annotation   anno         = prop.getRefAnnotations()[0];
        Constant[]   params       = anno.getParams();
        int          paramCount   = params.length;

        Constant nameConst    = paramCount > 0 ? params[0] : null;
        Constant optsConst    = paramCount > 1 ? params[1] : null;
        String   resourceName = nameConst instanceof StringConstant stringConst
                        ? stringConst.getValue()
                        : prop.getName();
        Runnable optsLoader;
        if (optsConst == null || optsConst instanceof RegisterConstant constReg &&
                constReg.getRegisterIndex() == Op.A_DEFAULT) {
            optsLoader = code::aconst_null;
        } else if (optsConst != null && !(optsConst instanceof RegisterConstant)) {
            optsLoader = () -> {
                RegisterInfo reg = loadConstant(code, optsConst);
                if (reg.flavor().isOptimized) {
                    box(code, reg);
                }
            };
        } else {
            throw new UnsupportedOperationException("TODO: retrieve opts");
        }
        return new Injection(resourceType, resourceName, optsLoader);
    }

    protected record Injection(TypeConstant resourceType, String resourceName, Runnable optsLoader) {}

    /**
     * Assemble methods for the "Impl" shape.
     */
    protected void assembleMethods(ClassBuilder classBuilder) {
        // annotation constructors are not part of our TypeInfo and need to be assembled manually
        if (annotated != null) {
            annotated.assembleAnnotationConstructors(classBuilder);
        }

        for (PropertyHosting hosting : hostedProperties.values()) {
            if (shouldGenerate(hosting.property.getIdentity())) {
                hosting.assembleMethods(classBuilder);
            }
        }

        boolean assembleDeclared = !typeInfo.isAbstract();

        for (Map.Entry<MethodConstant, MethodInfo> entry : typeInfo.getMethods().entrySet()) {
            MethodConstant methodId = entry.getKey();
            MethodInfo     method   = entry.getValue();

            if (methodId.getNamespace() instanceof PropertyConstant propId &&
                    typeInfo.findProperty(propId) instanceof PropertyInfo prop) {

                if (getPropertyHosting(prop) instanceof PropertyHosting hosting) {
                    MethodConstant headId = method.getIdentity();

                    // emit methods supplied by this property's annotations:
                    // - accessors and constructors/validators have separate assembly paths;
                    // - native and inherited Ref/Var methods use their existing implementations
                    if (!method.isNative() && !method.isCtorOrValidator() &&
                            !methodId.getName().equals("get") &&
                            !methodId.getName().equals("set") &&
                            (headId.isJitEmbedded() || headId.getNamespace().equals(propId)) &&
                            extraMethods.add(hosting.nestedIdentity(headId))) {

                        JitCallDesc call = hosting.resolveCall(method);
                        assembleMethod(classBuilder, method, call.name(), call.jmd(), hosting);
                    }
                    continue;
                } else if (prop.isJitInflated()) {
                    // annotation bodies execute on the property's Ref implementation
                    continue;
                }
            }

            // skip native methods except virtual methods on primitive classes; assembleMethod()
            // below generates instance wrappers for their static implementations, e.g.:
            // Float64.estimateStringLength$p(Ctx) -> Float64.estimateStringLength$p(double, Ctx)
            if (method.isNative() && !(isPrimitive && method.isVirtual())) {
                // a method marked as native in TypeInfo is not necessarily declared by the Java
                // bridge interface; generate any missing declarations and wrappers
                if (isInterface() && !method.isFunction() && !method.isCtorOrValidator()
                        && shouldGenerate(method.getIdentity())) {
                    String         name = method.ensureJitMethodName(typeSystem);
                    JitMethodDesc  jmd  = method.getJitDesc(this);
                    MethodTypeDesc md   = jmd.standardMD;

                    if (jmd.isOptimized) {
                        if (!isNativeMethod(name, md)) {
                            assembleMethodWrapper(classBuilder, name, jmd);
                        }
                        name += OPT;
                        md    = jmd.optimizedMD;
                    }

                    if (!isNativeMethod(name, md)) {
                        classBuilder.withMethod(name, md,
                                ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT, ignored -> {});
                    }
                }
                continue; // the native body is supplied elsewhere
            }

            if (method.isCapped() && method.containsVirtualConstructor()) {
                // the class of class routes the virtual constructor to its narrowing implementation
                continue;
            }

            if (assembleDeclared &&
                    method.getHead().getImplementation() == Implementation.Declared) {
                assembleMethod(classBuilder, method);
            }

            if (shouldGenerate(method.getIdentity())) {
                assembleMethod(classBuilder, method);
            }
        }

        if (!isInterface()) {
            assembleXvmType(classBuilder);
        }

        if (typeInfo.getFormat() == Format.CONST) {
            assembleConstMethods(classBuilder);
        }
    }

    /**
     * Assemble the {@code public TypeConstant $xvmType(Ctx ctx)} method.
     *
     * <p>TODO: consider using a couple of bits of $meta value to indicate the ACCESS trait
     *       of the type (or at least a bit for STRUCT); it would be used by this method
     *       to at least answer "is(struct)" question
     */
    protected void assembleXvmType(ClassBuilder classBuilder) {
        boolean hasType = hasRuntimeType();

        if (hasType && !isDeclaredNativeField("$type")) {
            classBuilder.withField("$type", CD_TypeConstant, ClassFile.ACC_PUBLIC);
        }

        ClassDesc CD_this = art.CD();
        classBuilder.withMethodBody("$xvmType", MD_xvmType,
                ClassFile.ACC_PUBLIC, code -> {
            if (hasType) {
                // the field is initialized in assembleNew()
                code.aload(0)
                    .getfield(CD_this, "$type", CD_TypeConstant);
            } else {
                // the static <CONST_PROP + '0'> field is initialized in assembleCLInit()
                if (classStruct.isVirtualChild()) {
                    // this.$outer.$childType(ctx, $sc0)
                    code.aload(0)
                        .getfield(CD_this, Outer, CD_nObject)
                        .aload(code.parameterSlot(0));
                    loadPoolConstant(code, jitType);
                    code.invokevirtual(CD_nObject, "$childType", MD_xvmChildType);
                } else {
                    loadPoolConstant(code, jitType);
                }
            }
            code.areturn();
        });
    }

    /**
     * Assemble routers for method and property accessor signatures inherited from the central
     * class and from supertypes in the specialization graph.
     *
     * <p>For example, a {@code Bag<Int>} instance can be called through a {@code Bag<Object>}
     * reference, whose Java call class is {@code Bag}. The router forwards {@code Bag.set(Object)}
     * to {@code Bag<Int>.set(Int64)}.
     */
    private void assembleSpecializationRouters(ClassBuilder classBuilder) {
        if (isCentralColumn()) {
            return;
        }

        Set<RouterSignature> routers = new HashSet<>();
        if (isShoulderClass()) {
            assembleSpecializationRouters(classBuilder, classStruct.getFormalType(), routers);
        }

        // a wider Pure interface can also require a different signature, even without a
        // central class; for example, a getter with a narrower return type needs a router
        // because the JVM includes the return type in the method descriptor
        JitInfo.Specialization spec = thisType.ensureJitInfo(typeSystem).specialization();
        for (TypeConstant source : spec.allSupertypes(typeSystem)) {
            assembleSpecializationRouters(classBuilder, source, routers);
        }
    }

    private void assembleSpecializationRouters(ClassBuilder classBuilder, TypeConstant source,
                                               Set<RouterSignature> routers) {
        TypeConstant sourceType = source.ensureAccess(Access.PRIVATE);
        TypeInfo     sourceInfo = sourceType.ensureTypeInfo();
        for (MethodInfo method : sourceInfo.getMethods().values()) {
            MethodConstant id = method.getIdentity();
            if (!id.isTopLevel() || !method.isVirtual() || method.isCtorOrValidator()
                    || method.isCapped() || !shouldGenerate(id)) {
                continue;
            }

            MethodInfo target = typeInfo.getMethodById(id);
            if (target != null && !target.isCapped()) {
                assembleSpecializationRouter(classBuilder, routers,
                        method.ensureJitMethodName(typeSystem), target.ensureJitMethodName(typeSystem),
                        method.getJitDesc(typeSystem, sourceType),
                        target.getJitDesc(typeSystem, thisType),
                        method.isConditionalReturn(sourceInfo));
            }
        }

        for (PropertyInfo property : sourceInfo.getProperties().values()) {
            PropertyConstant id = property.getIdentity();
            if (!id.isTopLevel() || !property.isVirtual() || property.isFormalType()
                    || !shouldGenerate(id) || isContainerScoped(property)) {
                continue;
            }

            PropertyInfo target = typeInfo.findProperty(id);
            if (target != null) {
                TypeConstant targetType = thisType;
                if (target.hasField() && !shouldGenerate(target.getFieldIdentity())) {
                    // HBag<Hashable> inherits Bag<Object>'s getter, which returns Object.
                    targetType = target.getCallableOwnerType(typeSystem, thisType);
                    target     = target.getFieldIdentity().getPropertyInfo(targetType);
                }

                String getter = property.ensureGetterJitMethodName(typeSystem);
                assembleSpecializationRouter(classBuilder, routers, getter, getter,
                        property.getGetterJitDesc(typeSystem, sourceType),
                        target.getGetterJitDesc(typeSystem, targetType), false);
                if (property.isVar() && target.isVar()) {
                    String setter = property.ensureSetterJitMethodName(typeSystem);
                    assembleSpecializationRouter(classBuilder, routers, setter, setter,
                            property.getSetterJitDesc(typeSystem, sourceType),
                            target.getSetterJitDesc(typeSystem, targetType), false);
                }
            }
        }
    }

    // Several supertypes can declare the same JVM signature.
    private record RouterSignature(String name, MethodTypeDesc md) {}

    private void assembleSpecializationRouter(ClassBuilder builder, Set<RouterSignature> routers,
                                              String name, String targetName,
                                              JitMethodDesc source, JitMethodDesc target, boolean conditional) {
        // javac may already have emitted a covariant bridge, e.g. Array<Int>.getElement
        if (!source.standardMD.equals(target.standardMD)
                && routers.add(new RouterSignature(name, source.standardMD))
                && !isDeclaredNativeMethod(name, source.standardMD)) {
            assembleStandardCap(builder, name, targetName, source, target);
        }
        if (source.isOptimized && target.isOptimized
                && !source.optimizedMD.equals(target.optimizedMD)
                && routers.add(new RouterSignature(name + OPT, source.optimizedMD))
                && !isDeclaredNativeMethod(name + OPT, source.optimizedMD)) {
            assembleOptimizedCap(builder, name + OPT, targetName + OPT, source, target, conditional);
        }
    }

    /**
     * Assemble the method(s) for the "Impl" shape of the specified Ecstasy method.
     */
    protected void assembleMethod(ClassBuilder classBuilder, MethodInfo method) {
        if (isCentralClass() && method.isConstructorOnly()) {
            return;
        }

        if (method.isCapped()) {
            MethodInfo targetMethod = typeInfo.getNarrowingMethod(method);
            assert targetMethod != null;
            assembleCapRouting(classBuilder, method, targetMethod);
        } else if (method.isDelegating()) {
            String        jitName = method.ensureJitMethodName(typeSystem);
            JitMethodDesc jmd     = method.getJitDesc(this);
            if (jmd.isOptimized ? isNativeMethod(jitName + OPT, jmd.optimizedMD)
                                : isNativeMethod(jitName, jmd.standardMD)) {
                // a native implementation may still need generated wrappers
                assembleMethod(classBuilder, method, jitName, jmd);
                return;
            }

            PropertyConstant propDelegate = method.getHead().getPropertyConstant();
            assert propDelegate != null;
            assemblePropertyDelegation(classBuilder, method, propDelegate);
        } else {
            String        jitName = method.ensureJitMethodName(typeSystem);
            JitMethodDesc jmDesc  = method.getJitDesc(this);

            // skip the base constructor body for construction site annotations
            if (!(hasConstructionSiteAnnotations() && method.isConstructor())) {
                assembleMethod(classBuilder, method, jitName, jmDesc);
            }

            if (!typeInfo.isAbstract() && !isCentralClass() && method.isConstructorOnly() ||
                    isInterface() && method.isVirtualConstructor()) {
                String        newName = jitName.replace("construct", typeInfo.isSingleton() ? INIT : NEW);
                JitMethodDesc newDesc = Builder.convertConstructToNew(
                        typeInfo, art.CD(), (JitCtorDesc) jmDesc);

                for (AnnotationVariant variant : collectVariants(newDesc)) {
                    assembleNew(classBuilder, method, newName + variant.suffix(), variant.desc(),
                            variant.constructors());
                }
            }
        }
    }

    /**
     * Assemble a "standard" wrapper method for the optimized method.
     */
    protected void assembleMethodWrapper(ClassBuilder  classBuilder, String jitName, JitMethodDesc jmd) {
        ClassDesc CD_this = art.CD();

        // this method is "standard" and needs to call into the optimized one
        int flags = ClassFile.ACC_PUBLIC;
        if (jmd.isStandardStatic) {
            flags |= ClassFile.ACC_STATIC;
        }

        classBuilder.withMethodBody(jitName, jmd.standardMD, flags, code -> {

            int ctxSlot    = code.parameterSlot(jmd.standardCtx());
            int extraCount = jmd.getImplicitParamCount();
            JitParamDesc[] optParams = jmd.optimizedParams;
            int            firstParam;

            if (jmd.isPrimitivized()) {
                // load the optimized thi$ before the implicit parameters
                JitParamDesc thiDesc = optParams[0];
                assert thiDesc.index == -1;

                code.aload(0);
                unbox(code, thiDesc.type);
                firstParam = JitTypeDesc.getXvmPrimitiveSlotCount(thiDesc.type);
            } else {
                if (!jmd.isOptimizedStatic) {
                    code.aload(0); // stack: this
                }
                firstParam = 0;
            }

            for (int i = 0; i < extraCount; i++) {
                code.aload(code.parameterSlot(i));
            }

            for (int i = firstParam, c = optParams.length; i < c; i++) {
                JitParamDesc optParamDesc = optParams[i];
                TypeConstant stdParamType = optParamDesc.type;
                int          stdParamIx   = optParamDesc.index;
                int          stdParamSlot = stdParamIx == -1 ? 0 : code.parameterSlot(extraCount + stdParamIx);
                switch (optParamDesc.flavor) {
                    case Specific, Widened:
                        code.aload(stdParamSlot);
                        break;

                    case SpecificWithDefault, WidenedWithDefault:
                        // null indicates "default" value; pass it along regardless
                        code.aload(stdParamSlot);
                        break;

                    case Primitive:
                        code.aload(stdParamSlot);
                        unbox(code, stdParamType);
                        break;

                    case PrimitiveWithDefault: {
                        // if the argument is Java `null`, pass the default value for the type and
                        // `true`; otherwise the unboxed primitive value and `false`
                        Label ifNotNull = code.newLabel();
                        Label endIf     = code.newLabel();

                        code.aload(stdParamSlot)
                            .ifnonnull(ifNotNull);
                        // the value is `null`
                        Builder.defaultLoad(code, optParamDesc.cd); // default primitive
                        code.iconst_1();                            // true

                        code.goto_(endIf)
                            .labelBinding(ifNotNull)
                            .aload(stdParamSlot);
                        unbox(code, stdParamType); // unwrapped primitive
                        code.iconst_0();           // false

                        code.labelBinding(endIf);
                        i++; // skip over the next "that" parameter
                        break;
                    }

                    case NullablePrimitive: {
                        assert stdParamType.isNullable();
                        TypeConstant primitiveType = stdParamType.removeNullable();
                        // if the argument is Ecstasy `Null`, pass the default value for the type
                        // and `true`; otherwise the unboxed primitive value and `false`
                        Label ifNotNull = code.newLabel();
                        Label endIf     = code.newLabel();

                        code.aload(stdParamSlot);
                        Builder.loadNull(code);
                        code.if_acmpne(ifNotNull);
                        // the value is `Null`
                        Builder.defaultLoad(code, optParamDesc.cd);  // default primitive
                        code.iconst_1();                             // true

                        code.goto_(endIf)
                            .labelBinding(ifNotNull)
                            .aload(stdParamSlot)
                            .checkcast(getCCDesc(primitiveType));
                        unbox(code, primitiveType); // unboxed primitive
                        code.iconst_0();            // false

                        code.labelBinding(endIf);
                        i++; // skip over the next "that" parameter
                        break;
                    }

                    case NullablePrimitiveWithDefault: {
                        assert stdParamType.isNullable();
                        TypeConstant primitiveType = stdParamType.removeNullable();
                        // if the argument is Ecstasy `Null`, pass the default value for the type
                        // and `true`; otherwise the unboxed primitive value and `false`
                        Label ifNotJavaNull = code.newLabel();
                        Label ifNotXvmNull  = code.newLabel();
                        Label endIf         = code.newLabel();

                        code.aload(stdParamSlot)
                             .aconst_null()
                             .if_acmpne(ifNotJavaNull);
                        // the value is `null`
                        Builder.defaultLoad(code, optParamDesc.cd);  // default primitive
                        code.iconst_m1()                             // -1
                            .goto_(endIf)
                            .labelBinding(ifNotJavaNull);

                        code.aload(stdParamSlot);
                        Builder.loadNull(code);
                        code.if_acmpne(ifNotXvmNull);
                        // the value is `Null`
                        Builder.defaultLoad(code, optParamDesc.cd);  // default primitive
                        code.iconst_1()                              // +1
                            .goto_(endIf)
                            .labelBinding(ifNotXvmNull);

                        code.aload(stdParamSlot)
                            .checkcast(getCCDesc(primitiveType));
                        unbox(code, primitiveType); // unboxed primitive
                        code.iconst_0()             // false
                            .labelBinding(endIf);
                        i++; // skip over the next "that" parameter
                        break;
                    }

                    case XvmPrimitive: {
                        code.aload(stdParamSlot);
                        ClassDesc cd = JitTypeDesc.getXvmPrimitiveClass(stdParamType);
                        assert cd != null;
                        unbox(code, stdParamType);
                        // skip over the additional parameters that we have just loaded by unboxing
                        i += JitTypeDesc.getXvmPrimitiveSlotCount(stdParamType) - 1;
                        break;
                    }

                    case XvmPrimitiveWithDefault: {
                        // if the argument is Java `null`, pass the default value for the types and
                        // `true`; otherwise the unboxed primitive value and `false`
                        Label ifNotNull = code.newLabel();
                        Label endIf     = code.newLabel();

                        ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(stdParamType);

                        code.aload(stdParamSlot)
                            .ifnonnull(ifNotNull);
                        // the value is `null`
                        for (ClassDesc classDesc : cds) {
                            Builder.defaultLoad(code, classDesc);
                        }
                        code.iconst_1() // true
                            .goto_(endIf);

                        code.labelBinding(ifNotNull)
                            .aload(stdParamSlot);
                        unbox(code, stdParamType); // unwrapped primitives
                        code.iconst_0()            // false
                            .labelBinding(endIf);

                        // skip over the additional parameters that we have just loaded by unboxing
                        i += cds.length;
                        break;
                    }

                    case NullableXvmPrimitive: {
                        assert stdParamType.isNullable();

                        TypeConstant baseType = stdParamType.removeNullable();
                        ClassDesc[]  cds      = JitTypeDesc.getXvmPrimitiveClasses(baseType);

                        // if the argument is Ecstasy `Null`, pass the default value for the type
                        // and `true`; otherwise the unboxed primitive value and `false`
                        Label ifNotNull = code.newLabel();
                        Label endIf     = code.newLabel();

                        code.aload(stdParamSlot);
                        Builder.loadNull(code);
                        code.if_acmpne(ifNotNull);
                        // the value is `Null`
                        for (ClassDesc cd : cds) {
                            Builder.defaultLoad(code, cd);
                        }
                        code.iconst_1(); // true

                        code.goto_(endIf)
                            .labelBinding(ifNotNull)
                            .aload(stdParamSlot)
                            .checkcast(getCCDesc(baseType));

                        ClassDesc cd = JitTypeDesc.getXvmPrimitiveClass(baseType);
                        assert cd != null;
                        unbox(code, baseType); // unboxed primitives
                        code.iconst_0()        // false
                            .labelBinding(endIf);

                        // skip over the additional parameters that we have just loaded
                        i += cds.length;
                        break;
                    }

                    case NullableXvmPrimitiveWithDefault: {
                        TypeConstant baseType = stdParamType.removeNullable();
                        ClassDesc    baseCD   = getCCDesc(baseType);

                        // if the argument is Java `null`, pass default values and `-1`;
                        // if the argument is `Null`, pass default values and `+1`;
                        // otherwise the unboxed primitive value and `0`
                        Label ifNotJavaNull = code.newLabel();
                        Label ifNotXvmNull  = code.newLabel();
                        Label endIf         = code.newLabel();

                        ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(stdParamType);

                        code.aload(stdParamSlot)
                            .ifnonnull(ifNotJavaNull);
                        // the value is `null`
                        for (ClassDesc classDesc : cds) {
                            Builder.defaultLoad(code, classDesc);
                        }
                        code.iconst_m1() // -1
                            .goto_(endIf);

                        code.labelBinding(ifNotJavaNull);
                        code.aload(stdParamSlot);
                        Builder.loadNull(code);
                        code.if_acmpne(ifNotXvmNull);
                        // the value is `Null`
                        for (ClassDesc classDesc : cds) {
                            Builder.defaultLoad(code, classDesc);
                        }
                        code.iconst_1() // +1
                            .goto_(endIf);

                        code.labelBinding(ifNotXvmNull)
                            .aload(stdParamSlot)
                            .checkcast(baseCD);
                        unbox(code, baseType);
                        code.iconst_0() // false
                            .labelBinding(endIf);

                        // skip over the additional parameters that we have just loaded by unboxing
                        i += cds.length;
                        break;
                    }

                    default:
                        throw new UnsupportedOperationException("Not implemented: " + optParamDesc.flavor);
                }
            }

            // for primitive classes e.g. Int64, the "this" is actually a Java primitive, and thus
            // the "method" is not a method at all, but a function
            if (jmd.isOptimizedStatic) {
                code.invokestatic(CD_this, jitName + OPT, jmd.optimizedMD, isInterface());
            } else if (isInterface()) {
                code.invokeinterface(CD_this, jitName + OPT, jmd.optimizedMD);
            } else {
                code.invokevirtual(CD_this, jitName + OPT, jmd.optimizedMD);
            }

            JitParamDesc[] optReturns     = jmd.optimizedReturns;
            int            optReturnCount = optReturns.length;
            JitParamDesc[] stdReturns     = jmd.standardReturns;
            int            stdReturnCount = stdReturns.length;
            if (optReturnCount == 0) {
                code.return_();
                return;
            }

            // the natural return is at the top of the stack now; iterate returns in the inverse order
            for (int optIx = optReturnCount - 1, stdIx = stdReturnCount - 1; optIx >= 0; optIx--) {
                JitParamDesc optDesc = optReturns[optIx];
                if (optDesc.extension) {
                    // since we are in the reverse order, the "actual" return will use this value
                    continue;
                }
                ClassDesc    optCD    = optDesc.cd;
                TypeConstant optType  = optDesc.type;
                int          optRetIx = optDesc.altIndex;
                int          ix       = stdIx == 0 ? 0 : stdIx--;

                JitParamDesc stdDesc  = stdReturns[ix];
                ClassDesc    stdCD    = stdDesc.cd;
                TypeConstant stdType  = stdDesc.type;
                int          stdRetIx = stdDesc.altIndex;

                JitParamDesc optExt;
                int          idx;

                switch (optDesc.flavor) {
                case Specific, Widened:
                    if (optIx == 0) {
                        // natural return
                        code.areturn();
                    } else {
                        if (optRetIx != stdRetIx) {
                            loadFromContext(code, optCD, optRetIx, ctxSlot);
                            storeToContext(code, stdCD, stdRetIx, ctxSlot);
                        }
                    }
                    break;

                case Primitive:
                    if (optIx == 0) {
                        // natural return
                        box(code, optType);
                        code.areturn();
                    } else {
                        loadFromContext(code, optCD, optRetIx, ctxSlot);
                        box(code, optType);
                        storeToContext(code, stdCD, stdRetIx, ctxSlot);
                    }
                    break;

                case NullablePrimitive: {
                    assert stdType.isNullable();

                    // if the extension is 'true', the return value is "Null", otherwise the
                    // boxed primitive value
                    Label ifNull = code.newLabel();
                    Label endIf  = code.newLabel();

                    optExt = optReturns[optIx + 1];
                    loadFromContext(code, CD_boolean, optExt.altIndex, ctxSlot);
                    code.iconst_1()
                        .if_icmpeq(ifNull)  // if true, go to Null
                        ;

                    if (optIx == 0) {
                        // box the natural return
                        box(code, optType);
                        code.areturn();
                    } else {
                        // load the primitive to box from the context
                        loadFromContext(code, optDesc.cd, optDesc.altIndex, ctxSlot);
                        box(code, optType);
                        storeToContext(code, stdCD, stdIx, ctxSlot);
                        code.goto_(endIf);
                    }
                    code.labelBinding(ifNull);
                    Builder.loadNull(code);

                    if (optIx == 0) {
                        code.areturn();
                    } else {
                        storeToContext(code, stdCD, stdIx, ctxSlot);
                        code.labelBinding(endIf);
                    }
                    break;
                }

                case XvmPrimitive: {
                    assert optDesc.index != -1;
                    int[] optIndexes = jmd.getAllOptimizedReturnIndexes(optDesc.index);
                    optIx -= optIndexes.length - 1; // skip the Opt returns we will process
                    idx =  optDesc.index == 0 ? 1 : 0;
                    for (; idx < optIndexes.length; idx++) {
                        JitParamDesc optReturn = optReturns[optIndexes[idx]];
                        loadFromContext(code, optReturn.cd, optReturn.altIndex, ctxSlot);
                    }
                    box(code, optType);
                    if (optIx <= 0) {
                        code.areturn();
                    } else {
                        storeToContext(code, stdCD, stdRetIx, ctxSlot);
                    }
                    break;
                }

                case NullableXvmPrimitive: {
                    assert stdType.isNullable();
                    // if the extension is 'true', the return value is "Null", otherwise the
                    // boxed primitive value
                    Label ifNull = code.newLabel();
                    Label endIf  = code.newLabel();

                    assert optDesc.index != -1;
                    int[] optIndexes = jmd.getAllOptimizedReturnIndexes(optDesc.index);
                    optIx -= optIndexes.length - 2; // skip the Opt returns we will process
                    optExt = optReturns[optIndexes[optIndexes.length - 1]];
                    loadFromContext(code, CD_boolean, optExt.altIndex, ctxSlot);
                    code.iconst_1()
                        .if_icmpeq(ifNull);  // if true, go to Null

                    idx = optDesc.index == 0 ? 1 : 0;
                    for (; idx < optIndexes.length - 1; idx++) {
                        JitParamDesc optReturn = optReturns[optIndexes[idx]];
                        loadFromContext(code, optReturn.cd, optReturn.altIndex, ctxSlot);
                    }
                    box(code, optType);

                    if (optIx <= 0) {
                        code.areturn();
                    } else {
                        storeToContext(code, stdCD, stdIx, ctxSlot);
                        code.goto_(endIf);
                    }
                    code.labelBinding(ifNull);
                    Builder.loadNull(code);

                    if (optIx <= 0) {
                        code.areturn();
                    } else {
                        storeToContext(code, stdCD, stdIx, ctxSlot);
                        code.labelBinding(endIf);
                    }
                    break;
                }

                case SpecificWithDefault:
                case WidenedWithDefault:
                case PrimitiveWithDefault:
                case AlwaysNull:
                    throw new UnsupportedOperationException();
                }
            }
        });
    }

    /**
     * Assemble the necessary methods for a constant type in the provided class builder.
     *
     * @param classBuilder the class builder to which methods will be added
     */
    protected void assembleConstMethods(ClassBuilder classBuilder) {
        if (!thisType.isA(pool().typeNumber()) && !thisType.isJitPrimitive()) {
            // we only generate equals and compare for non-primitive types
            assembleConstEquals(classBuilder);
            assembleConstCompare(classBuilder);

            // despite the fact IntNumber and subclasses have natural implementations of these
            // methods, for now we use native implementations
            assembleConstStringable(classBuilder, pool().sigAppendTo(),
                    this::assembleConstAppendTo);
            assembleConstStringable(classBuilder, pool().sigEstimateStrLen(),
                    this::assembleConstEstimateStringLength);
        }
        // the reason we need to generate "hashCode" for primitive types is to produce
        // non-predictable implementations
        assembleConstHashCode(classBuilder);
    }

    /**
     * @return {@code true} if the class being augmented directly declares the specified
     *         native method
     */
    protected boolean isDeclaredNativeMethod(String jitName, MethodTypeDesc md) {
        return false;
    }

    /**
     * @return {@code true} if the class being augmented declares the specified native method
     *         or inherits it from a superclass
     */
    protected boolean isNativeMethod(String jitName, MethodTypeDesc md) {
        return false;
    }

    /**
     * @return {@code true} if the class being augmented directly declares the specified
     *         native field
     */
    protected boolean isDeclaredNativeField(String jitName) {
        return false;
    }

    /**
     * Look up a method the type is required to have, so that callers do not have to answer for a
     * null they cannot get: every Const has equals, compare, hashCode, appendTo and
     * estimateStringLength, and a property's type has whichever of those is being delegated to it.
     *
     * @param info  the type to look in
     * @param sig   the signature to find
     *
     * @return the method, never null
     *
     * @throws IllegalStateException  if the type does not have it after all
     */
    private static MethodInfo requireMethod(TypeInfo info, SignatureConstant sig) {
        MethodInfo method = info.getMethodBySignature(sig);
        if (method == null) {
            throw new IllegalStateException(
                    "No " + sig.getValueString() + " on " + info.getType());
        }
        return method;
    }

    /**
     * Generate the const implementation of:
     * <pre>{@code
     *     static <CompileType extends T> Boolean equals(T value1, T value2)
     * }</pre>
     *
     * <p>Generate the "equals", "equals$p" and possibly "$equals" methods for a const type if the
     * methods do not already exist.
     */
    protected void assembleConstEquals(ClassBuilder classBuilder) {
        if (isNoJitMethod("equals")) {
            return;
        }
        SignatureConstant eqSig    = pool().sigEquals();
        MethodInfo        eqMethod = requireMethod(typeInfo, eqSig);
        Implementation    impl     = eqMethod.getHead().getImplementation();
        IdentityConstant  targetId = eqMethod.getIdentity().getNamespace();

        // keep a local explicit implementation; an inherited implementation may not account for
        // properties added by this const
        if (impl != Implementation.Explicit || !thisId.equals(targetId)) {
            ClassDesc      cdThis      = art.CD();
            String         eqName      = eqSig.getName();
            String         eqOptName   = eqName + OPT;
            MethodTypeDesc mdWrapper   = mdx(CD_Boolean, CD_nType, cdThis, cdThis);
            MethodTypeDesc mdPrimitive = mdx(CD_boolean, CD_nType, cdThis, cdThis);

            if (!isNativeMethod(eqName, mdWrapper)) {
                // generate the standard "equals" wrapper that delegates to the optimized "equals$p"
                classBuilder.withMethodBody(eqName, mdWrapper,
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
                    loadCtx(code);
                    code.aload(1)
                        .aload(2)
                        .aload(3)
                        .invokestatic(cdThis, eqOptName, mdPrimitive);
                    Builder.box(code, pool().typeBoolean());
                    code.areturn();
                });

                // generate the optimized "equals$p" with the actual implementation
                if (!isNativeMethod(eqOptName, mdPrimitive)) {
                    classBuilder.withMethodBody(eqOptName, mdPrimitive,
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                        code -> assembleConstEquals(code, thisType, eqSig));
                }
            }
        }
    }

    /**
     * Generate the body of the "equals$p" method for a const type.
     *
     * <p>The generated method signature is:
     * <pre>{@code
     *     public static boolean equals$p(Ctx ctx, nType type, T value1, T value2)
     * }</pre>
     * where T is the const type being built.
     *
     * <p>Slot 0 = Ctx, Slot 1 = nType, Slot 2 = value1, Slot 3 = value2
     */
    private void assembleConstEquals(CodeBuilder code, TypeConstant type, SignatureConstant eqSig) {
        // all primitives must have a manually coded native implementation
        assert !type.isJitPrimitive();

        Label  returnFalse = code.newLabel();
        String eqOptName   = eqSig.getName() + OPT;

        TypeConstant baseType = getImplementationBase(eqSig);
        if (baseType != null) {
            // found super class with equals method, so call it first
            ClassDesc      cdBase  = getCCDesc(baseType);
            MethodTypeDesc mdSuper = mdx(CD_boolean, CD_nType, cdBase, cdBase);

            loadCtx(code);
            code.aload(1)
                .aload(2)
                .aload(3)
                .invokestatic(cdBase, eqOptName, mdSuper)
                .ifeq(returnFalse);
        }

        List<PropertyInfo> props = collectConstFormingProperties(baseType, false);

        int value1Slot    = 2;
        int value2Slot    = 3;
        int nullCheckSlot = 4; // we can use slot 4 to hold the result of the null check

        // iterate over all the properties needed to be compared, in rank order
        for (PropertyInfo prop : props) {
            PropertyConstant propId     = prop.getIdentity();
            TypeConstant     propType   = prop.getType();
            Label            skipProp   = code.newLabel();
            Label            checkProp  = code.newLabel();
            boolean          isNullable = propType.isNullable();

            if (isNullable) {
                // properties may be null, so assemble null check
                Label ifNull1    = code.newLabel();
                Label ifNull2    = code.newLabel();
                Label checkProp2 = code.newLabel();
                Label compare    = code.newLabel();
                Label notEqual   = code.newLabel();

                code.aload(value1Slot);
                loadProperty(code, type, propId, false);
                loadNull(code);
                code.if_acmpeq(ifNull1)
                    .iconst_1() // true on the stack if not null
                    .goto_(checkProp2)
                    .labelBinding(ifNull1)
                    .iconst_0(); // false on the stack if null

                code.labelBinding(checkProp2)
                    .istore(nullCheckSlot) // store the result of the null check in slot 4
                    .aload(value2Slot);
                loadProperty(code, type, propId, false);
                loadNull(code);
                code.if_acmpeq(ifNull2)
                    .iconst_1() // true on the stack if not null
                    .goto_(compare)
                    .labelBinding(ifNull2)
                    .iconst_0() // false on the stack if null
                    .labelBinding(compare)
                    .iload(nullCheckSlot) // reload the null check result
                    .if_icmpne(notEqual)  // if two booleans on the stack are not equal jump
                    .iload(nullCheckSlot) // reload the null check result
                    .ifeq(skipProp)       // if null skip
                    .goto_(checkProp)     // else props are not null, so we need to compare
                    .labelBinding(notEqual)
                    .goto_(returnFalse);

                propType = propType.removeNullable();
            }

            code.labelBinding(checkProp);
            if (propType.isJavaPrimitive()) {
                // Java primitive: load both property values as primitives and compare directly
                code.aload(value1Slot);
                loadProperty(code, type, propId, true);
                code.aload(value2Slot);
                loadProperty(code, type, propId, true);

                ClassDesc cdPrim = JitTypeDesc.requireJavaPrimitive(propType);
                switch (cdPrim.descriptorString()) {
                    case "I", "S", "B", "Z":
                        code.if_icmpne(returnFalse);
                        break;
                    case "J":
                        code.lcmp()
                            .ifne(returnFalse);
                        break;
                    case "F":
                        code.fcmpl()
                            .ifne(returnFalse);
                        break;
                    case "D":
                        code.dcmpl()
                            .ifne(returnFalse);
                        break;
                }
            } else if (propType.isXvmPrimitive()) {
                // XVM primitive: call static $equals(primitives1..., primitives2...)
                ClassDesc[]    cdParams = getJitPrimitivePairMethodParams(propType);
                MethodTypeDesc mdEquals = md(CD_boolean, cdParams);

                // load both property values as unboxed primitives onto the stack
                code.aload(value1Slot);
                PropertyInfo  info = loadProperty(code, type, propId, true);
                JitMethodDesc jmd  = info.getGetterJitDesc(typeSystem, type);
                loadOptimizedReturnsToStack(code, jmd);
                code.aload(value2Slot);
                loadProperty(code, type, propId, true);
                loadOptimizedReturnsToStack(code, jmd);

                code.invokestatic(getCCDesc(propType), XVM_PRIMITIVE_EQUALS, mdEquals)
                    .ifeq(returnFalse);
            } else if (propType.isA(pool().typeService())) {
                buildGetIdentityHashCode(code, prop, value1Slot);
                buildGetIdentityHashCode(code, prop, value2Slot);
                code.lcmp()
                    .ifne(returnFalse);
            } else {
                // Object type: call static equals$p(Ctx, nType, T, T) -> boolean
                MethodInfo     eqMethod = requireMethod(propType.ensureTypeInfo(), eqSig);
                MethodConstant eqTarget = eqMethod.getJitIdentity();

                assert eqTarget != null;

                TypeConstant  targetType = eqTarget.getNamespace().getType();
                JitMethodDesc eqJmd      = eqMethod.getJitDesc(typeSystem, propType);
                ClassDesc     cdProp     = getCCDesc(propType);
                ClassDesc     cdTarget   = getImplDesc(targetType);

                loadCtx(code);

                // load nType for the property type: nType.$ensureType(Ctx, TypeConstant)
                loadType(code, propType);

                // load the values
                code.aload(value1Slot);
                loadProperty(code, type, propId, false);
                if (isNullable) {
                    code.checkcast(cdProp);
                }
                code.aload(value2Slot);
                loadProperty(code, type, propId, false);
                if (isNullable) {
                    code.checkcast(cdProp);
                }

                code.invokestatic(cdTarget, eqOptName, eqJmd.optimizedMD, targetType.isJitImplInterface(typeSystem))
                    .ifeq(returnFalse);
            }
            // we jump here if the prop is nullable and the null check determined both were null
            code.labelBinding(skipProp);
        }

        // fall-through, all properties equal
        code.iconst_1()
            .ireturn();

        // at least one property is not equal
        code.labelBinding(returnFalse)
            .iconst_0()
            .ireturn();
    }

    /**
     * Generate the "compare" method if it does not already exist.
     * <pre>{@code
     *     static <CompileType extends T> Ordered compare(T value1, T value2)
     * }</pre>
     */
    protected void assembleConstCompare(ClassBuilder classBuilder) {
        if (isNoJitMethod("compare")) {
            return;
        }
        SignatureConstant cmpSig    = pool().sigCompare();
        MethodInfo        cmpMethod = requireMethod(typeInfo, cmpSig);
        Implementation    impl      = cmpMethod.getHead().getImplementation();
        IdentityConstant  targetId  = cmpMethod.getIdentity().getNamespace();

        // keep a local explicit implementation; an inherited implementation may not account for
        // properties added by this const
        if (impl != Implementation.Explicit || !thisId.equals(targetId)) {
            ClassDesc      cdThis    = art.CD();
            String         cmpName   = cmpSig.getName();
            MethodTypeDesc mdCompare = mdx(CD_Ordered, CD_nType, cdThis, cdThis);

            if (!isNativeMethod(cmpName, mdCompare)) {
                // generate the standard "compare" method
                classBuilder.withMethodBody(cmpName, mdCompare,
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                        code -> assembleConstCompare(code, thisType, cmpSig));
            }
        }
    }

    /**
     * Generate the body of the "compare" method for a const type.
     *
     * <p>The generated method signature is:
     * <pre>{@code
     *     public static Ordered compare(Ctx ctx, nType CompileType, T value1, T value2)
     * }</pre>
     * where T is the const type being built.
     *
     * <p>Slot 0 = Ctx, Slot 1 = nType, Slot 2 = value1, Slot 3 = value2
     */
    private void assembleConstCompare(CodeBuilder code, TypeConstant type, SignatureConstant cmpSig) {
        // all primitives must have a manually coded native implementation
        assert !type.isJitPrimitive();

        ConstantPool       pool          = pool();
        TypeConstant       typeOrderable = pool.typeOrderable();
        TypeConstant       baseType      = getImplementationBase(cmpSig);
        List<PropertyInfo> props         = collectConstFormingProperties(baseType, false);

        if (baseType != null) {
            // found super class with compare method, so call it first
            ClassDesc      cdExt   = getCCDesc(baseType);
            MethodTypeDesc mdSuper = mdx(CD_Ordered, CD_nType, cdExt, cdExt);

            loadCtx(code);
            code.aload(1)
                    .aload(2)
                    .aload(3)
                    .invokestatic(cdExt, cmpSig.getName(), mdSuper)
                    .dup();
            loadConstant(code, pool.valEqual());
            Label propEqual = code.newLabel();
            code.if_acmpeq(propEqual)
                    .areturn();
            code.labelBinding(propEqual)
                    .pop();
        }

        int value1Slot    = 2;
        int value2Slot    = 3;
        int nullCheckSlot = 4; // we can use slot 4 to hold the result of the null check

        // iterate over all the properties needed to be compared, in rank order
        for (PropertyInfo prop : props) {
            PropertyConstant propId     = prop.getIdentity();
            TypeConstant     propType   = prop.getType();
            Label            skipProp   = code.newLabel();
            Label            checkProp  = code.newLabel();
            boolean          isNullable = propType.isNullable();

            if (isNullable) {
                // properties may be null, so assemble null check
                Label ifNull1    = code.newLabel();
                Label ifNull2    = code.newLabel();
                Label checkProp2 = code.newLabel();
                Label compare    = code.newLabel();

                code.aload(value1Slot);
                loadProperty(code, type, propId, false);
                loadNull(code);
                code.if_acmpeq(ifNull1)
                    .iconst_1() // true on the stack if not null
                    .goto_(checkProp2)
                    .labelBinding(ifNull1)
                    .iconst_0(); // false on the stack if null

                code.labelBinding(checkProp2)
                    .istore(nullCheckSlot) // store the result of the null check in slot 4
                    .aload(value2Slot);
                loadProperty(code, type, propId, false);
                loadNull(code);
                code.if_acmpeq(ifNull2)
                    .iconst_1() // true on the stack if not null
                    .goto_(compare)
                    .labelBinding(ifNull2)
                    .iconst_0() // false on the stack if null
                    .labelBinding(compare)
                    .iload(nullCheckSlot) // reload the prop1 null check result
                    .isub().ineg(); // two booleans (ints) on the stack, subtract to get an "order"
                                    // (then negate as they are the wrong way around)
                convertIntToOrdered(code);
                // to get here must be Equal
                code.iload(nullCheckSlot) // reload the prop1 null check result
                    .ifeq(skipProp);      // if it is zero, both props were null so jump to skip

                propType = propType.removeNullable();
            }

            code.labelBinding(checkProp);
            if (propType.isJavaPrimitive()) {
                // Java primitive: load both values, compare directly, convert int to Ordered
                ClassDesc cdPrim = JitTypeDesc.requireJavaPrimitive(propType);

                code.aload(value1Slot);
                loadProperty(code, type, propId, true);
                convertIfUnsignedPrimitive(code, propType);
                code.aload(value2Slot);
                loadProperty(code, type, propId, true);
                convertIfUnsignedPrimitive(code, propType);

                // produce an int comparison result on the stack
                switch (cdPrim.descriptorString()) {
                    case "I", "S", "B", "Z":
                        code.isub();
                        break;
                    case "J":
                        code.lcmp();
                        break;
                    case "F":
                        code.fcmpl();
                        break;
                    case "D":
                        code.dcmpl();
                        break;
                }

                // int result on stack: if zero, this property is equal; continue to next
                // otherwise convert to an Ordered and return
                convertIntToOrdered(code);
            } else if (propType.isXvmPrimitive()) {
                // XVM primitive: call static $compare(primitives1..., primitives2...)
                ClassDesc[]    cdParams  = getJitPrimitivePairMethodParams(propType);
                MethodTypeDesc mdCompare = md(CD_int, cdParams);

                code.aload(value1Slot);
                PropertyInfo  info = loadProperty(code, type, propId, true);
                JitMethodDesc jmd  = info.getGetterJitDesc(typeSystem, type);
                loadOptimizedReturnsToStack(code, jmd);
                code.aload(value2Slot);
                loadProperty(code, type, propId, true);
                loadOptimizedReturnsToStack(code, jmd);

                code.invokestatic(getCCDesc(propType), XVM_PRIMITIVE_COMPARE, mdCompare);

                // int result on stack: if zero, this property is equal; continue to next
                // otherwise convert to an Ordered and return
                convertIntToOrdered(code);
            } else if (propType.isA(pool().typeService())) {
                // for services, we compare the service identity
                buildGetIdentityHashCode(code, prop, value1Slot);
                buildGetIdentityHashCode(code, prop, value2Slot);
                code.lcmp();
                // int result on stack: if zero, this property is equal; continue to next
                // otherwise convert to an Ordered and return
                convertIntToOrdered(code);
            } else if (!propType.isA(typeOrderable)) {
                // property is an Object but not Orderable
                // as doc'ed in Const.x, we compare the identity hash code
                buildGetIdentityHashCode(code, prop, value1Slot);
                buildGetIdentityHashCode(code, prop, value2Slot);
                code.lcmp();
                // int result on stack: if zero, this property is equal; continue to next
                // otherwise convert to an Ordered and return
                convertIntToOrdered(code);
            } else {
                // Object type: call static compare(Ctx, nType, T, T) -> Ordered
                MethodInfo    cmpMethod = requireMethod(propType.ensureTypeInfo(), cmpSig);
                JitMethodDesc cmpJmd    = cmpMethod.getJitDesc(typeSystem, propType);

                // load the context to the stack (compare param 0)
                loadCtx(code);

                // get and load the nType to the stack (compare param 1)
                loadType(code, propType);

                // invoke the static compare method
                IdentityConstant idTarget = cmpMethod.getIdentity().getClassIdentity();
                ClassDesc        cdTarget = getCCDesc(idTarget.getType());

                // load the values
                code.aload(value1Slot);
                loadProperty(code, type, propId, false);
                if (isNullable) {
                    code.checkcast(cdTarget);
                }
                code.aload(value2Slot);
                loadProperty(code, type, propId, false);
                if (isNullable) {
                    code.checkcast(cdTarget);
                }

                code.invokestatic(cdTarget, cmpSig.getName(), cmpJmd.standardMD)
                    .dup();
                loadConstant(code, pool.valEqual());
                Label isEqual = code.newLabel();
                code.if_acmpeq(isEqual)
                    .areturn();
                code.labelBinding(isEqual)
                    .pop();
            }
            // we jump here if the prop is nullable and the null check determined both were null
            code.labelBinding(skipProp);
        }

        // all properties equal
        loadConstant(code, pool.valEqual());
        code.areturn();
    }

    /**
     * Generate the "hashCode", "hashCode$p" if the methods do not already exist.
     * <pre>{@code
     *     static <CompileType extends T> Int hashCode(T value)
     * }</pre>
     */
    protected void assembleConstHashCode(ClassBuilder classBuilder) {
        if (isNoJitMethod("hashCode")) {
            return;
        }
        SignatureConstant hashSig    = pool().sigHashCode();
        MethodInfo        hashMethod = requireMethod(typeInfo, hashSig);
        Implementation    impl       = hashMethod.getHead().getImplementation();
        IdentityConstant  targetId   = hashMethod.getIdentity().getNamespace();

        // if the size of this const is greater than 64 we will generate code to cache the
        // computed hash in a long field.
        boolean isCaching = this.implSize > 64;

        // keep a local explicit implementation; an inherited implementation may not
        // account for properties added by this const
        if (impl != Implementation.Explicit || !thisId.equals(targetId)) {
            if (isCaching) {
                // create a {@link long} field in the class to act as a hashCode cache
                classBuilder.withField("$savedHashCode", CD_long, ClassFile.ACC_PRIVATE);
            }

            ClassDesc      cdThis      = art.CD();
            String         hashName    = hashSig.getName();
            String         hashOptName = hashName + OPT;
            MethodTypeDesc mdWrapper   = mdx(CD_Int64, CD_nType, cdThis);
            MethodTypeDesc mdOptimized = thisType.isJitPrimitive()
                    ? hashMethod.getJitDesc(this).optimizedMD
                    : mdx(CD_long, CD_nType, cdThis);

            if (!isNativeMethod(hashName, mdWrapper)) {
                // generate the standard "hashCode" wrapper that delegates to the optimized
                // "hashCode$p"
                classBuilder.withMethodBody(hashName, mdWrapper,
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
                    loadCtx(code);
                    code.aload(1)
                        .aload(2);
                    if (thisType.isJitPrimitive()) {
                        Builder.unbox(code, thisType);
                    }
                    code.invokestatic(cdThis, hashOptName, mdOptimized);
                    Builder.box(code, pool().typeInt64());
                    code.areturn();
                });

                // generate the optimized "hashCode$p" with the actual implementation
                if (!isNativeMethod(hashOptName, mdOptimized)) {
                    classBuilder.withMethodBody(hashOptName, mdOptimized,
                            ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                            code -> assembleConstHashCode(code, thisType,
                                    hashSig, mdOptimized, isCaching));
                }
            }
        }
    }

    /**
     * Generate the body of the "hashCode$p" method for a const type.
     *
     * <p>The generated method signature is:
     * <pre>{@code
     *     public static long hashCode$p(Ctx ctx, nType CompileType, T value)
     * }</pre>
     * Slot 0 = Ctx, Slot 1 = nType, Slot 2+ = value
     */
    private void assembleConstHashCode(
            CodeBuilder       code,
            TypeConstant      type,
            SignatureConstant hashSig,
            MethodTypeDesc    mdOptimized,
            boolean           isCaching) {

        TypeConstant typeHashable = pool().typeHashable();
        ClassDesc    cdThis       = getCCDesc(type);
        int          valueSlot    = 2;
        int          resultSlot   = 3;

        if (type.isJitPrimitive()) {
            // when the const type itself is a JIT primitive (Java primitive or XVM primitive),
            // we call nType.hashCode$p(ctx, value) to get the hash code (where nType) is the
            // type of the primitive and the value can take more than one slot
            loadType(code, type);
            Builder.loadCtx(code);
            for (int i = 2, count = mdOptimized.parameterCount(); i < count; i++) {
                Builder.load(code, mdOptimized.parameterType(i), code.parameterSlot(i));
            }
            Builder.box(code, type);
            code.invokevirtual(CD_nType, "hashCode$p", mdx(CD_long, CD_Hashable));
            code.lreturn();
            return;
        }

        TypeConstant       baseType    = getImplementationBase(hashSig);
        String             hashOptName = hashSig.getName() + OPT;
        List<PropertyInfo> props       = collectConstFormingProperties(baseType, false);

        if (isCaching) {
            // generate the code to check the cached hash code
            // if the cached hashCode field $savedHashCode is not zero, return the cached value
            Label compute = code.newLabel();
            code.aload(valueSlot)
                    .getfield(cdThis, "$savedHashCode", CD_long) // load the cached hash
                    .dup2()                      // duplicate the cached long value
                    .lconst_0()
                    .lcmp()                      // compare the cached value to zero
                    .ifeq(compute)               // if equal to zero, jump to the compute label
                    .lreturn()                   // not zero, return the cached hash
                    .labelBinding(compute)
                    .pop2();   // pop the zero long from the stack, we will recalculate the hash
        }

        // get the HashCollector from the context
        ClassDesc cdHashCollector = ClassDesc.of(ByteHashCollector.class.getName());

        Builder.loadCtx(code);
        code.invokevirtual(CD_Ctx, "createHashCollector", md(cdHashCollector));
        // the HashCollector is now on the stack, we do not need to store it into a slot
        // because each call to its add method returns the collector, so as we loop
        // over properties, it will always be on the top of the stack for the next loop
        // or for the final compute call

        MethodTypeDesc mdAdd     = md(cdHashCollector, CD_long);
        MethodTypeDesc mdCompute = md(CD_long);

        if (baseType != null) {
            // found super class with hashCode method, so call it first
            ClassDesc      cdBase  = getCCDesc(baseType);
            MethodTypeDesc mdSuper = mdx(CD_long, CD_nType, cdBase);

            // load the hash collector to the stack so we can later add the super class hash code
            loadCtx(code);
            code.aload(1)
                .aload(valueSlot)
                .checkcast(cdBase)
                .invokestatic(cdBase, hashOptName, mdSuper)
                // long hashCode from super class is on the stack, add to the collector
                .invokeinterface(cdHashCollector, "addLong", mdAdd);
                // hash collector is on the stack
        }

        if (props.isEmpty()) {
            // if there are no properties derive a stable hash from the type's Ecstasy class name
            // (computed at generation time); the hash collector is on the stack
            code.loadConstant((long) type.getEcstasyClassName().hashCode())
                .invokeinterface(cdHashCollector, "addLong", mdAdd)
                .invokeinterface(cdHashCollector, "compute", mdCompute)
                .lreturn();
            return;
        }

        // iterate over the properties in rank order to generate a hash code
        for (PropertyInfo prop : props) {
            // the hash collector should be on the stack

            PropertyConstant propId     = prop.getIdentity();
            TypeConstant     propType   = prop.getType();
            Label            doProp     = code.newLabel();
            Label            propIsNull = code.newLabel();
            boolean          isNullable = propType.isNullable();

            if (isNullable) {
                // property may be null, so assemble null check
                code.aload(valueSlot);
                loadProperty(code, type, propId, false);
                loadNull(code);
                code.if_acmpne(doProp)  // not Null, so process the property
                    .lconst_0()         // hash code is zero if Null
                    .goto_(propIsNull); // jump to the end, property is Null

                propType = propType.removeNullable();
            }

            code.labelBinding(doProp);
            if (propType.isJitPrimitive()) {
                // generate the same code that used for primitive constant hashCode$p
                loadType(code, propType);
                Builder.loadCtx(code);
                code.aload(valueSlot);
                loadProperty(code, type, propId, false);
                code.invokevirtual(CD_nType, "hashCode$p", mdx(CD_long, CD_Hashable));
                // long primitive hashCode on the stack
            } else if (propType.isA(pool().typeService())) {
                buildGetIdentityHashCode(code, prop, valueSlot);
                // long primitive service identity hashCode on the stack
            } else if (!propType.isA(typeHashable)) {
                // property is not Hashable, as doc'ed in Const.x we use zero for the hash code
                code.lconst_0();
            } else {
                // call hashCode$p(Ctx, nType, T) -> long
                loadCtx(code);

                // nType for the property type: nType.$ensureType(Ctx, TypeConstant)
                loadType(code, propType);
                code.aload(valueSlot);
                loadProperty(code, type, propId, false);

                MethodInfo    hashMethod = requireMethod(propType.ensureTypeInfo(), hashSig);
                JitMethodDesc hashJmd    = hashMethod.getJitDesc(typeSystem, propType);

                IdentityConstant idTarget = hashMethod.getIdentity().getClassIdentity();
                ClassDesc        cdTarget = getCCDesc(idTarget.getType());
                ClassDesc        cdValue  = hashJmd.getOptimizedParam(1).cd;
                code.checkcast(cdValue)
                    .invokestatic(cdTarget, hashOptName, hashJmd.optimizedMD);
                // long hashCode on the stack
            }
            // add the result and store
            code.labelBinding(propIsNull)
                .invokeinterface(cdHashCollector, "addLong", mdAdd);
            // hash collector on the stack
        }

        // the hash collector should be on the stack,
        // compute the result, store in the hashCode cache field and return the hashCode
        code.invokeinterface(cdHashCollector, "compute", mdCompute);
        // computed hash is on the stack

        if (isCaching) {
            code.lstore(resultSlot)  // save the result
                .aload(valueSlot)    // load the const value
                .lload(resultSlot)   // load the result and store in the cached hash code field
                .putfield(cdThis, "$savedHashCode", CD_long)
                .lload(resultSlot) // load the result and return it
                .lreturn();
        } else {
            code.lreturn();
        }
    }

    /**
     * Generate the default Stringable implementation for a const, including the standard
     * wrapper if the method is optimized.
     * <pre>{@code
     *     Int estimateStringLength()
     *     Appender<Char> appendTo(Appender<Char> buf)
     * }</pre>
     */
    private void assembleConstStringable(ClassBuilder classBuilder, SignatureConstant signature,
                                         Consumer<CodeBuilder> generator) {
        MethodInfo method = requireMethod(typeInfo, signature);
        if (method.isDelegating()) {
            // assembleMethod() has already handled the delegation
            return;
        }

        // keep a local explicit implementation or a cap; an inherited implementation may not
        // account for properties added by this const
        Implementation   impl     = method.getHead().getImplementation();
        IdentityConstant targetId = method.getIdentity().getNamespace();
        if (thisId.equals(targetId) &&
                (impl == Implementation.Explicit || impl == Implementation.Capped)) {
            return;
        }

        JitMethodDesc  jmd     = method.getJitDesc(this);
        String         jitName = method.ensureJitMethodName(typeSystem);
        MethodTypeDesc md      = jmd.standardMD;

        if (jmd.isOptimized) {
            if (!isNativeMethod(jitName, md)) {
                // generate the standard "estimateStringLength" wrapper that delegates to the
                // optimized "estimateStringLength$p"
                assembleMethodWrapper(classBuilder, jitName, jmd);
            }
            jitName += OPT;
            md       = jmd.optimizedMD;
        }

        if (!isNativeMethod(jitName, md)) {
            classBuilder.withMethodBody(jitName, md, ClassFile.ACC_PUBLIC, generator);
        }
    }

    /**
     * Generate the optimized "Stringable" method "estimateStringLength$p" method
     * <pre>{@code
     *     long estimateStringLength$p(Ctx);
     * }</pre>
     */
    protected void assembleConstEstimateStringLength(CodeBuilder code) {
        ConstantPool      pool            = pool();
        TypeConstant      typeStringable  = pool.typeStringable();
        SignatureConstant sigEstStringLen = pool.sigEstimateStrLen();
        SignatureConstant sigToString     = pool.sigToString();
        MethodTypeDesc    mdToString      = mdx(CD_String);
        int               thisSlot        = 0;
        int               resultSlot      = 2;

        List<PropertyInfo> props = collectConstFormingProperties(null, true);

        // store the initial result (which is 2, for the open/close brackets "()")
        code.loadConstant(2L)
            .lstore(resultSlot);

        // iterate over all the properties, in rank order
        boolean addComma = false;
        for (PropertyInfo prop : props) {
            PropertyConstant propId     = prop.getIdentity();
            TypeConstant     propType   = prop.getType();
            Label            skipProp   = code.newLabel();
            Label            checkProp  = code.newLabel();
            boolean          isNullable = propType.isNullable();

            if (prop.isLazy()) {
                // TODO add lazy assigned check and if not assigned jump to code.goto_(skipProp)
            }

            if (addComma) {
                // add 2 to the result for the comma and space
                code.lload(resultSlot)
                    .loadConstant(2L)
                    .ladd()
                    .lstore(resultSlot);
            }
            addComma = true;

            // append the property name length plus 1 for the equal sign
            String name = propId.getName();
            code.lload(resultSlot)
                .loadConstant((long) name.length() + 1L)
                .ladd()
                .lstore(resultSlot);

            if (isNullable) {
                // load the property value (do not unbox primitives)
                code.aload(thisSlot);
                loadProperty(code, thisType, propId, false);
                loadNull(code);
                code.if_acmpne(checkProp); // not null, go to "checkProp"
                // property is Null, so add 4 (for "Null") to the result
                code.lload(resultSlot)
                    .loadConstant(4L)
                    .ladd()
                    .lstore(resultSlot)
                    .goto_(skipProp); // skip any remaining processing for this property

                propType = propType.removeNullable();
            }

            ClassDesc cdProp = getCCDesc(propType);

            code.labelBinding(checkProp);
            if (propType.isA(typeStringable)) {
                // property is Stringable, so call its estimateStringLength$p method
                loadConstPropertyValue(code, propId, propType, isNullable);
                loadCtx(code);
                invokeConstPropertyMethod(code, propType, cdProp, sigEstStringLen,
                        "estimateStringLength$p", MD_xvmLong);
            } else {
                // use propValue.toString(Ctx) as the value to add the string size
                loadConstPropertyValue(code, propId, propType, isNullable);
                loadCtx(code);
                invokeConstPropertyMethod(code, propType, cdProp, sigToString,
                        "toString", mdToString);
                loadCtx(code);
                code.invokevirtual(CD_String, "size$get$p", MD_xvmLong);
            }
            // string size is on the stack, add to the result
            code.lload(resultSlot)
                .ladd()
                .lstore(resultSlot);

            // we jump here if the prop is nullable and is null, or the property is @Lazy and
            // is unassigned
            code.labelBinding(skipProp);
        }

        // load and return the result
        code.lload(resultSlot)
            .lreturn();
    }

    /**
     * Generate the native "appendTo" method.
     * <pre>{@code
     *     Appender<Char> appendTo(Appender<Char> buf)
     * }</pre>
     */
    private void assembleConstAppendTo(CodeBuilder code) {
        ConstantPool      pool           = pool();
        TypeConstant      typeStringable = pool.typeStringable();
        SignatureConstant sigAppendTo    = pool.sigAppendTo();
        SignatureConstant sigToString    = pool.sigToString();
        MethodTypeDesc    mdAppendTo     = mdx(CD_AppenderChar, CD_AppenderChar);
        MethodTypeDesc    mdAdd          = mdx(CD_AppenderChar, CD_int);
        int               thisSlot       = 0;
        int               appenderSlot   = 2;

        List<PropertyInfo> props = collectConstFormingProperties(null, true);

        // append the open bracket '('
        code.aload(appenderSlot);
        loadCtx(code);
        code.loadConstant('(')
            .invokeinterface(CD_AppenderChar, "add$p", mdAdd)
            .pop();

        // iterate over all the properties, in rank order
        boolean addComma = false;
        for (PropertyInfo prop : props) {
            PropertyConstant propId     = prop.getIdentity();
            TypeConstant     propType   = prop.getType();
            Label            skipProp   = code.newLabel();
            Label            checkProp  = code.newLabel();
            boolean          isNullable = propType.isNullable();

            if (prop.isLazy()) {
                // TODO add lazy assigned check and if not assigned jump to
                // code.goto_(skipProp);
            }

            // append a comma and space if required
            if (addComma) {
                code.aload(appenderSlot);
                loadCtx(code);
                code.loadConstant(',')
                    .invokeinterface(CD_AppenderChar, "add$p", mdAdd);
                loadCtx(code);
                code.loadConstant(' ')
                    .invokeinterface(CD_AppenderChar, "add$p", mdAdd)
                    .pop();
            }
            addComma = true;

            // append the property name
            String name = propId.getName();
            code.aload(appenderSlot);
            for (char c : name.toCharArray()) {
                loadCtx(code);
                code.loadConstant(c)
                    .invokeinterface(CD_AppenderChar, "add$p", mdAdd);
            }
            // append an '='
            loadCtx(code);
            code.loadConstant('=')
                .invokeinterface(CD_AppenderChar, "add$p", mdAdd)
                .pop(); // pop the appender from the stack

            if (isNullable) {
                // load the property value (do not unbox primitives)
                code.aload(thisSlot);
                loadProperty(code, thisType, propId, false);
                loadNull(code);
                code.if_acmpne(checkProp); // not null, go to "checkProp"
                // property is Null, so append "Null" to the appender
                code.aload(appenderSlot);
                for (char c : "Null".toCharArray()) {
                    loadCtx(code);
                    code.loadConstant(c)
                        .invokeinterface(CD_AppenderChar, "add$p", mdAdd);
                }
                code.pop()            // pop the appender from the stack
                    .goto_(skipProp); // skip any remaining processing for this property

                propType = propType.removeNullable();
            }

            ClassDesc cdProp = getCCDesc(propType);

            code.labelBinding(checkProp);
            if (propType.isA(typeStringable)) {
                // property is Stringable, so call appendTo
                loadConstPropertyValue(code, propId, propType, isNullable);
                loadCtx(code);
                code.aload(appenderSlot);
                invokeConstPropertyMethod(code, propType, cdProp, sigAppendTo,
                        "appendTo", mdAppendTo);
                code.pop();
            } else {
                // use propValue.toString(Ctx) as the value to append
                loadConstPropertyValue(code, propId, propType, isNullable);
                loadCtx(code);
                invokeConstPropertyMethod(code, propType, cdProp, sigToString,
                        "toString", mdx(CD_String));
                loadCtx(code);
                code.aload(appenderSlot)
                    .invokevirtual(CD_String, "appendTo", mdAppendTo)
                    .pop();
            }

            // we jump here if the prop is nullable and is null, or the property is @Lazy and
            // is unassigned
            code.labelBinding(skipProp);
        }

        // append the closing bracket ')' and return the appender
        code.aload(appenderSlot);
        loadCtx(code);
        code.loadConstant(')')
            .invokeinterface(CD_AppenderChar, "add$p", mdAdd)
            .areturn();
    }

    /**
     * Load a const-forming property value, using its optimized representation when the property's
     * compile-time type is a JIT primitive.
     */
    private void loadConstPropertyValue(CodeBuilder code, PropertyConstant propId,
                                        TypeConstant propType, boolean isNullable) {
        code.aload(0);
        if (propType.isJitPrimitive()) {
            PropertyInfo  info = loadProperty(code, thisType, propId, true);
            JitMethodDesc jmd  = info.getGetterJitDesc(typeSystem, thisType);
            loadOptimizedReturnsToStack(code, jmd);
        } else {
            loadProperty(code, thisType, propId, false);
            if (isNullable) {
                code.checkcast(getCCDesc(propType));
            }
        }
    }

    /**
     * Invoke a method on a const-forming property value, using the receiver-first optimized static
     * method when the property's compile-time type is a JIT primitive.
     */
    private void invokeConstPropertyMethod(CodeBuilder code, TypeConstant propType,
                                           ClassDesc cdProp, SignatureConstant signature,
                                           String standardName, MethodTypeDesc mdStandard) {
        if (propType.isJitPrimitive()) {
            MethodInfo    method = requireMethod(propType.ensureTypeInfo(), signature);
            JitMethodDesc jmd    = method.getJitDesc(typeSystem, propType);
            assert jmd.isOptimizedStatic;
            code.invokestatic(cdProp, signature.getName() + OPT, jmd.optimizedMD);
        } else {
            invoke(code, propType, cdProp, standardName, mdStandard);
        }
    }

    /**
     * Collect the properties that take part in an auto-generated Const method, in the rank order
     * those methods have to visit them in. Every generated Const method (equals, compare, hashCode,
     * estimateStringLength, appendTo) walks the same properties in the same order, so they all
     * share this.
     *
     * @param baseType   the base type whose properties a super call already handles, or null
     * @param allowLazy  true if lazy properties should be included
     *
     * @return the const-forming properties, sorted by rank
     */
    private List<PropertyInfo> collectConstFormingProperties(TypeConstant baseType,
                                                             boolean allowLazy) {
        return structInfo.getProperties().values().stream()
                .filter(prop -> isConstFormingProperty(prop, baseType, allowLazy))
                .map(CommonBuilder::requireSupportedConstType)
                .sorted(Comparator.comparingInt(PropertyInfo::getRank))
                .toList();
    }

    /**
     * @param prop  a property a generated Const method is about to be built over
     *
     * @return the property itself
     */
    private static PropertyInfo requireSupportedConstType(PropertyInfo prop) {
        TypeConstant propType = prop.getType();
        if (!propType.isNullable() && propType instanceof UnionTypeConstant) {
            throw new UnsupportedOperationException("Union types not yet supported");
        }
        return prop;
    }

    /**
     * Determine whether the specified property should be used when auto-generating constant
     * method for Orderable, Hashable, Stringable, Comparable, etc.
     *
     * @param prop       the property to check
     * @param baseType   the base type to check against
     * @param allowLazy  {@code true} if lazy properties should be considered for constant method
     *                   generation
     *
     * @return          true if the property can be used for constant method generation
     */
    protected boolean isConstFormingProperty(PropertyInfo prop, TypeConstant baseType,
                                             boolean allowLazy) {
        PropertyConstant propId = prop.getIdentity();
        if (baseType != null && baseType.ensureTypeInfo().findProperty(propId, true) != null) {
            // we are only interested in properties not known to the base class
            return false;
        }

        return prop.hasField() && !prop.isTransient() && (allowLazy || !prop.isLazy());
    }

    /**
     * Return the ClassDesc array representing two primitive values of the given type — used as
     * parameters for the {@code $equals} and {@code $compare} methods, which both take two sets
     * of the primitive slots that make up the type.
     *
     * @param type  the JIT primitive type to obtain the parameters for
     *
     * @return the ClassDesc array {@code [slots..., slots...]} — two copies of the primitive slots
     */
    protected ClassDesc[] getJitPrimitivePairMethodParams(TypeConstant type) {
        ClassDesc[] cdParams;
        if (type.isXvmPrimitive()) {
            ClassDesc[] cds = JitTypeDesc.getXvmPrimitiveClasses(type);
            cdParams = new ClassDesc[cds.length * 2];
            System.arraycopy(cds, 0, cdParams, 0, cds.length);
            System.arraycopy(cds, 0, cdParams, cds.length, cds.length);
        } else {
            ClassDesc cd = JitTypeDesc.requireJavaPrimitive(type);
            cdParams = new ClassDesc[]{cd, cd};
        }
        return cdParams;
    }

    /**
     * @return the first type from this type's class hierarchy that is either a const or has an
     *         implementation of the specified method; or return {code null} if no class in the
     *         hierarchy has the specified method
     */
    protected TypeConstant getImplementationBase(SignatureConstant sig) {
        TypeConstant typeExtends = typeInfo.getExtends();
        while (typeExtends != null) {
            if (typeExtends.ensureTypeInfo().getFormat() == Format.CONST) {
                return typeExtends;
            }

            // super class is not a const, so look for an implementation of the method
            TypeInfo   info   = typeExtends.ensureTypeInfo();
            MethodInfo method = info.getMethodBySignature(sig);
            if (method != null) {
                if (method.getIdentity().getNamespace().equals(info.getIdentity())) {
                    return typeExtends;
                }
            }
            typeExtends = info.getExtends();
        }
        return null;
    }

    protected static CodeBuilder convertIfUnsignedPrimitive(CodeBuilder code, TypeConstant type) {
        String name = type.getSingleUnderlyingClass(false).getName();
        return switch (name) {
            case "UInt32" -> code.loadConstant(Integer.MIN_VALUE).iadd();
            case "UInt64" -> code.loadConstant(Long.MIN_VALUE).ladd();
            default       -> code;
        };
    }

    /**
     * Convert the Java primitive {@code int} on the stack to an {@code Ordered} enum value and
     * code an areturn to return the {@code Ordered} instance.
     */
    protected void returnIntToOrdered(CodeBuilder code) {
        convertIntToOrdered(code);
        loadConstant(code, pool().valEqual());
        code.areturn();
    }

    /**
     * If the Java primitive {@code int} on the stack is non-zero, build the code to return the
     * corresponding {@code Ordered}; otherwise fall-through.
     */
    protected void convertIntToOrdered(CodeBuilder code) {
        ConstantPool pool      = pool();
        Label        propEqual = code.newLabel();
        Label        propLt    = code.newLabel();

        code.dup()
            .ifeq(propEqual);

        // non-zero: return Lesser or Greater
        code.iflt(propLt);
        loadConstant(code, pool.valGreater());
        code.areturn()
            .labelBinding(propLt);
        loadConstant(code, pool.valLesser());
        code.areturn();

        code.labelBinding(propEqual)
            .pop();
    }

    /**
     * Generate the byte codes to put the identity hash code for a property onto the stack.
     *
     * @param prop       the {@link PropertyInfo} for the property
     * @param ownerSlot  the slot of the property owner
     */
    void buildGetIdentityHashCode(CodeBuilder code, PropertyInfo prop, int ownerSlot) {
        // TODO the JIT does not yet support getting identity,
        //  in Ecstasy it is &value.identity.hashCode()
        //  for now we just use the Java System.identityHashCode()
        PropertyConstant propId = prop.getIdentity();

        code.aload(ownerSlot);
        loadProperty(code, thisType, propId, false);
        // call Java's System.identityHashCode(prop);
        code.invokestatic(CD_JavaSystem, "identityHashCode", md(CD_int, CD_JavaObject))
            .i2l();
    }

    /**
     * Assemble the "routing" method for a capped method.
     */
    protected void assembleCapRouting(
            ClassBuilder classBuilder,
            MethodInfo   srcMethod,
            MethodInfo   dstMethod) {
        JitMethodDesc jmdSrc = srcMethod.getJitDesc(this);
        JitMethodDesc jmdDst = dstMethod.getJitDesc(this);

        String srcName = srcMethod.ensureJitMethodName(typeSystem);
        String dstName = dstMethod.ensureJitMethodName(typeSystem);

        if (srcName.equals(dstName)) {
            // it must be a covariant cap for a natively implemented method
            // the bridge reserves the name on the narrowing implementation
            assert typeSystem.findReservedJitName(dstMethod.getJitIdentity()) != null;
            return;
        }

        assert jmdSrc.getImplicitParamCount() == jmdDst.getImplicitParamCount();
        assert !srcMethod.isFunction() && !srcMethod.isCtorOrValidator() ||
                srcMethod.containsVirtualConstructor();

        assembleStandardCap(classBuilder, srcName, dstName, jmdSrc, jmdDst);
        if (jmdSrc.isOptimized) {
            assert jmdDst.isOptimized;
            assembleOptimizedCap(classBuilder, srcName + OPT, dstName + OPT, jmdSrc, jmdDst,
                    srcMethod.isConditionalReturn(typeInfo));
        }
    }

    /**
     * Assemble a "standard" routing call from a cap to its target method.
     */
    private void assembleStandardCap(ClassBuilder classBuilder, String srcName, String dstName,
                                     JitMethodDesc jmdSrc, JitMethodDesc jmdDst) {
        classBuilder.withMethodBody(srcName, jmdSrc.standardMD, ClassFile.ACC_PUBLIC, code -> {
            code.aload(0); // this

            int extraCount = jmdSrc.getImplicitParamCount();
            for (int i = 0; i < extraCount; i++) {
                code.aload(code.parameterSlot(i));
            }

            JitParamDesc[] srcParams = jmdSrc.standardParams;
            JitParamDesc[] dstParams = jmdDst.standardParams;
            for (int i = 0, c = srcParams.length; i < c; i++) {
                JitParamDesc srcPd = srcParams[i];
                assert srcPd.index != -1;
                JitParamDesc dstPd = dstParams[i];
                code.aload(code.parameterSlot(extraCount + srcPd.index));
                if (!srcPd.cd.equals(dstPd.cd)) {
                    // a boxed nullable primitive uses nObject in the standard signature
                    generateCheckCast(code, dstPd.cd, code.parameterSlot(jmdSrc.standardCtx()));
                }
            }
            for (int i = srcParams.length, c = dstParams.length; i < c; i++) {
                code.aconst_null();
            }

            invoke(code, isInterface(), art.CD(), dstName, jmdDst.standardMD);

            JitParamDesc[] srcReturns = jmdSrc.standardReturns;
            int            retCount   = srcReturns.length;
            if (retCount == 0) {
                code.return_();
                return;
            }

            JitParamDesc[] dstReturns = jmdDst.standardReturns;
            TypeConstant   srcRetType = srcReturns[0].type;
            TypeConstant   dstRetType = dstReturns[0].type;

            if (!dstRetType.isJitAssignableTo(typeSystem, srcRetType)) {
                generateCheckCast(code, srcRetType);
            }

            // the natural return is at the top of the stack now;
            // TODO TEMPORARY: assume the same Ctx positions for returns
            code.areturn();
        });
    }

    /**
     * Assemble an "optimized" routing call from one method signature to another.
     */
    protected void assembleOptimizedCap(ClassBuilder classBuilder, String srcName, String dstName,
                                        JitMethodDesc jmdSrc, JitMethodDesc jmdDst, boolean isConditional) {
        int flags = ClassFile.ACC_PUBLIC;
        if (jmdSrc.isOptimizedStatic) {
            flags |= ClassFile.ACC_STATIC;
        }

        classBuilder.withMethodBody(srcName, jmdSrc.optimizedMD, flags, code -> {
            int ctxSlot    = code.parameterSlot(jmdSrc.optimizedCtx());
            int firstParam = 0;
            if (jmdSrc.isPrimitivized()) {
                int ctxParam = jmdSrc.optimizedCtx();
                for (; firstParam < ctxParam; firstParam++) {
                    JitParamDesc thiPd = jmdSrc.optimizedParams[firstParam];
                    load(code, thiPd.cd, code.parameterSlot(firstParam));
                }
            } else if (!jmdSrc.isOptimizedStatic) {
                code.aload(0); // this
                if (jmdDst.isPrimitivized()) {
                    unbox(code, thisType);
                }
            }

            int extraCount = jmdSrc.getImplicitParamCount();
            for (int i = 0; i < extraCount; i++) {
                code.aload(ctxSlot);
            }

            JitParamDesc[] srcParams = jmdSrc.optimizedParams;
            JitParamDesc[] dstParams = jmdDst.optimizedParams;
            int srcIndex = firstParam;
            int dstIndex = jmdDst.optimizedCtx();
            while (srcIndex < srcParams.length) {
                JitParamDesc srcPd     = srcParams[srcIndex];
                int          srcSlot   = code.parameterSlot(extraCount + srcIndex);
                TypeConstant srcType   = srcPd.type;
                JitParamDesc dstPd     = dstParams[dstIndex];
                TypeConstant dstType   = dstPd.type;
                JitFlavor    srcFlavor = srcPd.flavor;
                JitFlavor    dstFlavor = dstPd.flavor;

                if (srcFlavor == dstFlavor) {
                    load(code, srcPd.cd, srcSlot);

                    if (!srcType.isJitPrimitive() && !srcType.equals(dstType)) {
                        generateCheckCast(code, dstType, ctxSlot);
                    }
                    srcIndex++;
                    dstIndex++;
                } else {
                    switch (srcFlavor.name() + "->" + dstFlavor.name()) {
                    case "Widened->Specific":
                        code.aload(srcSlot);
                        generateCheckCast(code, dstType, ctxSlot);
                        srcIndex++;
                        dstIndex++;
                        break;

                    case "Specific->Widened":
                        code.aload(srcSlot);
                        srcIndex++;
                        dstIndex++;
                        break;

                    case "Specific->Primitive",
                         "Specific->XvmPrimitive",
                         "Widened->Primitive",
                         "Widened->XvmPrimitive",
                         "Specific->NullablePrimitive",
                         "Specific->NullableXvmPrimitive",
                         "Widened->NullablePrimitive",
                         "Widened->NullableXvmPrimitive":
                        code.aload(srcSlot);
                        if (dstFlavor.isNullablePrimitive()) {
                            unboxNullable(code, dstType, getCCDesc(dstType.removeNullable()));
                        } else {
                            if (!srcType.equals(dstType)) {
                                generateCheckCast(code, dstType, ctxSlot);
                            }
                            unbox(code, dstType);
                        }
                        srcIndex++;
                        while (dstIndex < dstParams.length &&
                                dstParams[dstIndex].index == srcPd.index) {
                            dstIndex++;
                        }
                        break;

                    case "Primitive->PrimitiveWithDefault":
                        load(code, srcPd.cd, srcSlot);
                        code.iconst_0(); // false
                        srcIndex++;
                        dstIndex += 2;
                        break;

                    default:
                        throw new UnsupportedOperationException("Not implemented: src=" + srcFlavor +
                                                                "; dst=" + dstFlavor);
                    }
                }
            }

            while (dstIndex < dstParams.length) {
                JitParamDesc dstPd = dstParams[dstIndex];

                switch (dstPd.flavor) {
                case PrimitiveWithDefault:
                    defaultLoad(code, dstPd.cd);
                    code.iconst_1(); // default = true
                    dstIndex += 2;   // consume the extension
                    break;

                case NullablePrimitiveWithDefault:
                    defaultLoad(code, dstPd.cd);
                    code.iconst_m1(); // default = true
                    dstIndex += 2;    // consume the extension
                    break;

                case SpecificWithDefault, WidenedWithDefault:
                    code.aconst_null();
                    dstIndex++;
                    break;

                default:
                    throw new UnsupportedOperationException("Not implemented: dst=" + dstPd.flavor
                            + "; src=" + srcName + jmdSrc.optimizedMD
                            + "; target=" + dstName + jmdDst.optimizedMD
                            + "; index=" + dstIndex);
                }
            }

            if (jmdDst.isOptimizedStatic) {
                code.invokestatic(art.CD(), dstName, jmdDst.optimizedMD);
            } else {
                invoke(code, isInterface(), art.CD(), dstName, jmdDst.optimizedMD);
            }

            JitParamDesc[] srcReturns = jmdSrc.optimizedReturns;
            int            retCount   = jmdSrc.standardReturns.length;
            if (retCount == 0) {
                code.return_();
                return;
            }

            // the natural return is at the top of the stack now;
            JitParamDesc[] dstReturns = jmdDst.optimizedReturns;

            if (isConditional) {
                // a False return leaves the payload context slots undefined
                Label ifTrue = code.newLabel();
                code.dup().ifne(ifTrue)
                    .ireturn()
                    .labelBinding(ifTrue);
            }

            // we need to load the rest of the primitive returns from the context
            // read all components before remapping context slots; boxing can move a return from
            // primitive slots into an object slot still holding a later return
            for (int i = 1; i < dstReturns.length && dstReturns[i].index < retCount; i++) {
                JitParamDesc dstPd = dstReturns[i];
                loadFromContext(code, dstPd.cd, dstPd.altIndex, ctxSlot);
            }

            // process logical returns rather than pairing differently expanded component arrays
            for (int i = retCount - 1; i >= 0; i--) {
                JitParamDesc srcPd     = jmdSrc.getReturn(i);
                JitParamDesc dstPd     = jmdDst.getReturn(i);
                JitFlavor    srcFlavor = srcPd.flavor;
                JitFlavor    dstFlavor = dstPd.flavor;

                if (srcFlavor == dstFlavor) {
                    if (!srcPd.cd.isPrimitive() && !dstPd.type.isJitAssignableTo(typeSystem, srcPd.type)) {
                        generateCheckCast(code, srcPd.type, ctxSlot);
                    }
                } else {
                    switch (srcFlavor.name() + "->" + dstFlavor.name()) {
                    case "Widened->Specific":
                        break;

                    case "Specific->Widened":
                        generateCheckCast(code, srcPd.type, ctxSlot);
                        break;

                    case "Specific->Primitive",
                         "Specific->XvmPrimitive",
                         "Widened->Primitive",
                         "Widened->XvmPrimitive":
                        box(code, dstPd.type);
                        break;

                    case "Specific->NullablePrimitive",
                         "Specific->NullableXvmPrimitive",
                         "Widened->NullablePrimitive",
                         "Widened->NullableXvmPrimitive":
                        boxNullable(code, dstPd.type);
                        break;

                    case "NullablePrimitive->Primitive",
                         "NullableXvmPrimitive->XvmPrimitive":
                        code.iconst_0(); // the narrowed return is not Null
                        break;

                    default:
                        throw new UnsupportedOperationException("Not implemented: src=" + srcFlavor +
                                                                "; dst=" + dstFlavor);
                    }
                }

                // store this logical return's components in reverse stack order
                int[] srcIndexes = jmdSrc.getAllOptimizedReturnIndexes(i);
                int   first      = i == 0 ? 1 : 0;
                for (int j = srcIndexes.length - 1; j >= first; j--) {
                    JitParamDesc srcRet = srcReturns[srcIndexes[j]];
                    storeToContext(code, srcRet.cd, srcRet.altIndex, ctxSlot);
                }
                if (i == 0) {
                    // if i == 0 then the first primitive value is already on the stack
                    addReturn(code, srcPd.cd);
                }
            }
        });
    }

    /**
     * Assemble the "routing" method for a capped method.
     */
    protected void assemblePropertyDelegation(ClassBuilder classBuilder, MethodInfo srcMethod,
                                              PropertyConstant propDelegate) {
        String        srcName   = srcMethod.ensureJitMethodName(typeSystem);
        JitMethodDesc jmd       = srcMethod.getJitDesc(this);
        PropertyInfo  propInfo  = typeInfo.findProperty(propDelegate);
        TypeConstant  dstType   = propInfo.getType();
        TypeInfo      dstInfo   = dstType.ensureTypeInfo();
        MethodInfo    dstMethod = dstInfo.getMethodById(srcMethod.getIdentity());
        String        dstName   = dstMethod.ensureJitMethodName(typeSystem);

        // except Char, no other primitive Ecstasy classes use delegation and Char implements all
        // of them natively
        assert !isPrimitive;

        // TODO: add support for delegation to a property of a primitive type
        assert !jmd.isStandardStatic && !jmd.isOptimizedStatic;

        int extraCount = jmd.getImplicitParamCount();

        assembleDelegation(classBuilder, propDelegate, srcName, dstName, dstMethod,
            jmd.standardMD, extraCount, jmd.standardParams, jmd.standardReturns);

        if (jmd.isOptimized) {
            assembleDelegation(classBuilder, propDelegate, srcName + OPT, dstName + OPT, dstMethod,
                jmd.optimizedMD, extraCount, jmd.optimizedParams, jmd.optimizedReturns);
        }
    }

    /**
     * At this point we know this class is not primitive and the Ctx argument is always at zero.
     */
    private void assembleDelegation(ClassBuilder classBuilder, PropertyConstant propDelegate,
                                    String srcName, String dstName, MethodInfo dstMethod,
                                    MethodTypeDesc md, int extraCount,
                                    JitParamDesc[] params, JitParamDesc[] returns) {
        classBuilder.withMethodBody(srcName, md, ClassFile.ACC_PUBLIC, code -> {
            code.aload(0); // this
            loadProperty(code, thisType, propDelegate, /*don't unbox*/ false);
            loadCtx(code);
            for (int i = 0; i < params.length; i++) {
                Builder.load(code, params[i].cd, code.parameterSlot(extraCount + i));
            }

            // abstract and default interface methods require invokeinterface
            JitInfo   dstInfo = dstMethod.getJitIdentity().getNamespace().getType()
                    .ensureJitInfo(typeSystem);
            ClassDesc dstCD   = dstInfo.jccDesc();
            if (dstInfo.isJccInterface()) {
                code.invokeinterface(dstCD, dstName, md);
            } else {
                code.invokevirtual(dstCD, dstName, md);
            }

            if (returns.length == 0) {
                code.return_();
            } else {
                Builder.addReturn(code, returns[0].cd);

                // we assume that all Ctx values stay at the same positions
            }
        });
    }

    /**
     * Collect the instantiator variants and their complete annotation constructor lists for a base
     * constructor signature. With no annotations, return one "no-change" variant with an empty list.
     */
    protected List<AnnotationVariant> collectVariants(JitMethodDesc baseDesc) {
        return annotated != null
                ? annotated.collectVariants(baseDesc)
                : List.of(new AnnotationVariant("", baseDesc, List.of()));
    }

    /**
     * Assemble the "$new" (instantiator) method.
     *
     * <pre><code>
     * Ecstasy:
     *      class C {...}
     *      val o = new C(x, y, z);
     * Java:
     *      C o = C.$new$17($ctx, x, y, z);
     *
     * For generic types:
     * Ecstasy:
     *      class C&lt;Element&gt; {...}
     *      val o = new C&lt;A&gt;(x, y, z);
     * Java:
     *      C o = C.$new$17($ctx, $type, x, y, z);
     * where TC is a TypeConstant for the actual type C&lt;A&gt;.
     *
     * For a non-generic instance child:
     *      C o = C.$new$17($ctx, outer, x, y, z);
     * For a generic instance child, the enclosing object is passed after the type:
     *      C o = C.$new$17($ctx, $type, outer, x, y, z);
     *
     * For a shared singleton, the static initializer creates the instance and stores it in
     * $INSTANCE. For a container-scoped singleton, it stores a construction handle in $INSTANCE
     * so each container can create its own instance. Both paths call the instance method $init
     * on the newly allocated singleton.
     *
     *      public static C $new$17(Ctx $ctx, X x, Y y, Z z)
     * or, for a generic class:
     *      public static C $new$17(Ctx $ctx, TC $type, X x, Y y, Z z)
     * or, for a non-generic instance child:
     *      public static C $new$17(Ctx $ctx, nObject outer, X x, Y y, Z z)
     * or, for a generic instance child:
     *      public static C $new$17(Ctx $ctx, TC $type, nObject outer, X x, Y y, Z z)
     *
     *    // singletons use $init, passing the runtime type if required
     *    public C $init$17(Ctx ctx)
     *    public C $init$17(Ctx ctx, TC $type)
     *
     *    // step 1: ONLY FOR "anonymous inner classes": a "wrapper constructor" (in lieu
     *    //   of steps 3 and 5) (TODO GG)
     *
     *    // step 2: get permission to use the memory
     *    // the singleton initializer accounts for the allocation before calling $init
     *    ctx.alloc(32); // the RAM size is calculated by the TypeInfo or compiler
     *
     *    // step 3 (initializer) gets handled in the Java constructor for the class
     *    // - the constructor needs the context for any allocations
     *    // - this inits any fields that are not supposed to be null (reference
     *    //   types) or not supposed to be 0 etc. (primitive types)
     *    // the singleton initializer creates the instance before calling $init
     *    C thi$ = new C(ctx);        // ordinary class
     *    C thi$ = new C(ctx, outer); // instance child
     *
     *    // step 3a (optional) store the actual Ecstasy type on the instance
     *    thi$.$type = $type;
     *
     *    // step 4: a constructor context is required if a “finally” chain will exist
     *    CtorCtx cctx = ctx.ctorCtx();
     *
     *    // step 5: annotation constructors are called
     *
     *    // step 6: the constructor gets called
     *    // - each constructor captures its finalizer's receiver and arguments in cctx
     *    //   before executing its body or calling another constructor
     *    // note: cctx argument is optional
     *    construct$17(ctx, cctx, thi$, x, y, z);
     *
     *    // step 7: `assert()` is called (may be one on each constituent piece -- e.g.
     *    // base classes, mixins, annotations -- of the composition)
     *    // - there is no assert method if this class has no assert() defined and
     *    //   none of its supers has an assert() defined
     *    // - each calls its super first
     *    //   - depending on ordering requirements this could be a method (not a
     *    //     "static")
     *    $assert();
     *
     *    // step 8: all fields not marked as @Unassigned (which includes @Lazy property
     *    //    fields) are checked for being unassigned
     *    // - a field is unassigned iff it is a reference with the value Java `null`
     *    // - TODO GG can fields on B be overridden as @Unassigned on D? i.e. if a
     *    //   field is ok to be not unassigned, is that true for all super and sub
     *    //   classes?
     *    $verify();
     *
     *    // step 9: post construction work e.g. const freezing
     *    //    TODO GG define
     *
     *    // step 10: annotation finalizer chains run in annotation construction order,
     *    // followed by the class chain; each chain runs in reverse constructor invocation order
     *    // - cctx is absent if no constructor in these chains has a finalizer
     *    cctx.run();
     * }
     *
     * // assuming C extends B and B has a finally that takes some (P p, Q q):
     * public static void construct$17(Ctx ctx, CtorCtx cctx, C thi$, X x, Y y, Z z) {
     *    cctx.push(() -> thi$.finally$17(ctx, x, y, z));
     *
     *    // user logic before the `construct B(p, q);`
     *    P p;
     *    Q q;
     *    // ...
     *
     *    // this is the translation of the call to `construct B(p, q);`
     *    // B captures its own finalizer and arguments in the same context
     *    B.construct$17(ctx, cctx, thi$, p, q);
     *
     *    // user logic after the `construct B(p, q);`
     *    // ...
     * }
     *
     * public void finally$17(Ctx ctx, X x, Y y, Z z) {
     *    // CtorCtx has already run B's captured finalizer before invoking this body
     *    // user logic from C.finally goes here
     *    // ...
     * }
     * </code></pre>
     *
     * @param jitName                 the constructor's JIT name
     * @param jmd                     the constructor's JitMethodDesc
     * @param annotationConstructors  all selected annotation constructors to invoke in order after
     *                                instance initialization and before the base constructor
     */
    protected void assembleNew(ClassBuilder classBuilder, MethodInfo constructor, String jitName,
                               JitMethodDesc jmd, List<AnnotationConstructor> annotationConstructors) {
        boolean   isSingleton = typeInfo.isSingleton();
        boolean   hasType     = hasRuntimeType();
        boolean   hasOuter    = classStruct.isInstanceChild();
        ClassDesc CD_this     = art.CD();

        // an interface declares a virtual constructor as an abstract instance method
        int flags = ClassFile.ACC_PUBLIC;
        if (isInterface() && constructor.isVirtualConstructor()) {
            flags |= ClassFile.ACC_ABSTRACT;

            classBuilder.withMethod(jitName, jmd.standardMD, flags, code -> {});
            if (jmd.isOptimized) {
                classBuilder.withMethod(jitName + OPT, jmd.optimizedMD, flags, code -> {});
            }
            return;
        }

        // singletons use an instance $init method, other classes use a static $new method
        if (!isSingleton) {
            flags |= ClassFile.ACC_STATIC;
        }
        MethodTypeDesc md;
        if (jmd.isOptimized) {
            assembleMethodWrapper(classBuilder, jitName, jmd);
            jitName += OPT;
            md = jmd.optimizedMD;
        } else {
            md = jmd.standardMD;
        }

        classBuilder.withMethodBody(jitName, md, flags, code -> {
            Label   startScope = code.newLabel();
            Label   endScope   = code.newLabel();
            boolean debugInfo  = isDebugInfo();

            code.labelBinding(startScope);

            int ctxSlot    = code.parameterSlot(0);
            int extraSlots = 1;
            int typeSlot   = -1;
            int outerSlot  = -1;

            if (debugInfo) {
                code.localVariable(ctxSlot, "$ctx", CD_Ctx, startScope, endScope);
            }

            if (hasType) {
                typeSlot = code.parameterSlot(1);
                extraSlots++;
            }
            if (hasOuter) {
                outerSlot = code.parameterSlot(extraSlots++);
            }

            // the singleton initializer has already allocated the receiver for $init
            int thisSlot;
            if (isSingleton) {
                thisSlot = 0;
            } else {
                // step 1: TODO

                // step 2: get permission to use the memory
                code.aload(ctxSlot)
                    .ldc(implSize)
                    .invokevirtual(CD_Ctx, "alloc", md(CD_void, CD_long));

                // step 3: (initializer)
                thisSlot = code.allocateLocal(TypeKind.REFERENCE);
                if (debugInfo) {
                    code.localVariable(thisSlot, "thi$", CD_this, startScope, endScope);
                }
                invokeDefaultConstructor(code, CD_this, ctxSlot, outerSlot);
                code.astore(thisSlot);
            }

            if (hasType) {
                code.aload(thisSlot)
                    .aload(typeSlot)
                    .putfield(CD_this, "$type", CD_TypeConstant);
            }

            // step 4: a constructor context is required if a “finally” chain will exist
            // CtorCtx cctx = ctx.ctorCtx();

            TypeConstant ownerType  = hasConstructionSiteAnnotations() ? annotated.getBaseType() : thisType;
            JitCtorDesc  ctorDesc   = (JitCtorDesc) constructor.getJitDesc(typeSystem, ownerType);
            boolean      hasCtorCtx = ctorDesc.hasCtorCtx() ||
                                        annotationConstructors != null &&
                                        annotationConstructors.stream().
                                                anyMatch(ctor -> ctor.desc().hasCtorCtx());

            int cctxSlot = -1;
            if (hasCtorCtx) {
                cctxSlot = code.allocateLocal(TypeKind.REFERENCE);
                if (debugInfo) {
                    code.localVariable(cctxSlot, "cctx", CD_CtorCtx, startScope, endScope);
                }
                code.aload(ctxSlot)
                    .invokevirtual(CD_Ctx, "ctorCtx", md(CD_CtorCtx))
                    .astore(cctxSlot);
            }

            // step 5-6: call annotation constructors and the "main" constructor
            // construct$17(ctx, [cctx], thi$, x, y, z);
            String ctorName = constructor.ensureJitMethodName(typeSystem);

            // annotation arguments can optimize "$new" while the base constructor stays standard
            assert !ctorDesc.isOptimized || jmd.isOptimized;

            JitParamDesc[] ctorPds;
            MethodTypeDesc ctorMd;
            if (ctorDesc.isOptimized) {
                ctorName += OPT;
                ctorPds   = ctorDesc.optimizedParams;
                ctorMd    = ctorDesc.optimizedMD;
            } else {
                ctorPds = ctorDesc.standardParams;
                ctorMd  = ctorDesc.standardMD;
            }

            // annotation constructors go first
            if (annotated != null) {
                annotated.invokeAnnotationConstructors(code, annotationConstructors, ctxSlot, cctxSlot,
                        thisSlot, extraSlots + ctorPds.length);
            }

            // now call the "main" constructor:
            // construct$17(ctx, [cctx], thi$, x, y, z);
            code.aload(ctxSlot);
            if (hasCtorCtx) {
                code.aload(cctxSlot);
            }
            code.aload(thisSlot);

            for (int i = 0, c = ctorPds.length; i < c; i++) {
                load(code, ctorPds[i].cd, code.parameterSlot(extraSlots + i));
            }
            code.invokestatic(getImplDesc(ownerType), ctorName, ctorMd);

            // step 7: run each validator in the construction chain
            MethodInfo validator = typeInfo.getMethodBySignature(pool().sigValidator());
            if (validator != null) {
                MethodBody[] chain = validator.ensureOptimizedMethodChain(structInfo);
                for (int depth = 0; depth < chain.length; depth++) {
                    MethodBody       body        = chain[depth];
                    MethodConstant   validatorId = body.getIdentity();
                    IdentityConstant containerId = validatorId.getNamespace();
                    boolean          isEmbedded  = validatorId.isJitEmbedded();

                    // mixin and annotation validators are generated on this incorporating class;
                    // this class's own validator is supplied by the constructor owner;
                    // inherited class validators are supplied by their declaring types
                    TypeConstant typeTarget = isEmbedded
                            ? thisType
                            : containerId.equals(thisId)
                                    ? ownerType
                                    : containerId.resolveType(pool(), thisType);

                    assert !typeTarget.isXvmPrimitive();
                    JitInfo   target        = typeTarget.ensureJitInfo(typeSystem);
                    ClassDesc cdReceiver    = typeTarget.isAnnotated()
                            ? target.jicDesc()
                            : thisType.isVirtualChildClass() || typeTarget != thisType
                                    ? target.jccDesc()
                                    : CD_this;
                    ClassDesc cdTarget      = typeTarget.isVirtualChildClass()
                            ? target.jImplDesc()
                            : cdReceiver;
                    String    validatorName = depth > 0 && isEmbedded
                            ? addJitSuffix(validator.ensureJitMethodName(typeSystem), depth)
                            : validatorId.ensureJitMethodName(typeSystem);

                    code.aload(ctxSlot)
                        .aload(thisSlot)
                        .invokestatic(cdTarget, validatorName, mdx(CD_void, cdReceiver));
                }
            }

            // steps 8, 9: TODO

            // step 10: run captured annotation and class finalizers on the completed object
            if (cctxSlot >= 0) {
                code.aload(cctxSlot)
                    .invokevirtual(CD_CtorCtx, "run", md(CD_void));
            }

            code.labelBinding(endScope)
                .aload(thisSlot)
                .areturn();
        });
    }

    /**
     * Assemble the property accessor (optimized if possible, standard otherwise).
     *
     * @param jitName  the standard accessor name
     */
    protected void assemblePropertyAccessor(ClassBuilder classBuilder, PropertyInfo prop,
                                            String jitName, JitMethodDesc jmd, boolean isGetter) {
        PropertyHosting hosting = getPropertyHosting(prop);
        if (jmd.isOptimized && hosting != null) {
            // hosted accessors bypass the method loop that supplies the boxed entry point
            assembleMethodWrapper(classBuilder, jitName, jmd);
        }

        int flags = ClassFile.ACC_PUBLIC;
        if (jmd.isOptimizedStatic) {
            flags |= ClassFile.ACC_STATIC;
        }
        boolean isAbstract = prop.isAbstract() &&
                                !(isGetter ? prop.getHead().hasGetter() : prop.getHead().hasSetter());
        if (isAbstract) {
            flags |= ClassFile.ACC_ABSTRACT;
        }
        String         name = jmd.isOptimized ? jitName + OPT   : jitName;
        MethodTypeDesc md   = jmd.isOptimized ? jmd.optimizedMD : jmd.standardMD;

        if (isAbstract) {
            classBuilder.withMethod(name, md, flags, _ -> {});

            if (isGetter && prop.getPropertyBodies().length > 1) {
                // an abstract override can narrow a getter's return type; assembleStandardCap()
                // below generates a router with the inherited signature; e.g. on IntNumber:
                // Number magnitude$get(Ctx) -> UIntNumber magnitude$get(Ctx)
                TypeConstant  owner   = prop.getCallableOwnerType(typeSystem, thisType);
                PropertyInfo  base    = prop.getIdentity().getPropertyInfo(owner);
                JitMethodDesc jmdBase = base.getGetterJitDesc(typeSystem, owner);
                if (!jmdBase.standardMD.equals(jmd.standardMD)) {
                    // for hosted properties we already generated its wrapper above
                    if (jmd.isOptimized && hosting == null) {
                        assembleMethodWrapper(classBuilder, jitName, jmd);
                    }
                    assembleStandardCap(classBuilder, jitName, jitName, jmdBase, jmd);
                }
            }
        } else {
            BuildContext bctx   = new BuildContext(this, typeInfo, prop, isGetter, jmd, hosting);
            MethodInfo   method = typeInfo.getMethodById(
                    isGetter ? prop.getGetterId() : prop.getSetterId());
            doAssembleMethod(classBuilder, bctx, method, name, md, flags);
        }
    }

    /**
     * Assemble the method and any deferred methods.
     */
    protected void assembleMethod(ClassBuilder classBuilder, MethodInfo method, String jitName,
                                  JitMethodDesc jmd) {
        assembleMethod(classBuilder, method, jitName, jmd, null);
    }

    protected void assembleMethod(ClassBuilder classBuilder, MethodInfo method, String jitName,
                                  JitMethodDesc jmd, PropertyHosting hosting) {
        TypeInfo info  = method.isCtorOrValidator() ? structInfo : typeInfo;
        int      flags = ClassFile.ACC_PUBLIC;

        if (method.isAbstract()) {
            flags |= ClassFile.ACC_ABSTRACT;
        } else {
            MethodBody[]    chain = method.ensureOptimizedMethodChain(info);
            MethodStructure head  = chain.length == 0 ? null : chain[0].getMethodStructure();
            if (head == null || !head.hasCode()) {
                return;
            }
        }

        if (isInterface() && method.isAbstractFunction()) {
            // static abstract functions are represented by the separate funky interface
            return;
        }

        MethodTypeDesc md;
        if (jmd.isOptimized) {
            assembleMethodWrapper(classBuilder, jitName, jmd);
            jitName += OPT;
            md = jmd.optimizedMD;
        } else {
            md = jmd.standardMD;
        }

        if (jmd.isStandardStatic) {
            if (isInterface() && method.isVirtualConstructor()) {
                // virtual constructors only generate the "new$" virtual method declarations
                return;
            }
            flags |= ClassFile.ACC_STATIC;
        } else if (jmd.isOptimizedStatic) {
            // a primitive class generates functions not methods, because "this" is primitive
            flags |= ClassFile.ACC_STATIC;
        }

        if (method.isAbstract()) {
            classBuilder.withMethod(jitName, md, flags, ignored -> {});
            return;
        }

        BuildContext bctx = new BuildContext(this, info, method, jmd, thisType, hosting);
        if (method.isValidator()) {
            // assemble embedded validator bodies explicitly; there are no super() calls to reach
            // them; see step 7 in assembleNew()
            MethodBody[] chain = bctx.callChain;
            for (int depth = 1; depth < chain.length; depth++) {
                if (chain[depth].getIdentity().isJitEmbedded()) {
                    bctx.buildSuper(addJitSuffix(jitName, depth), depth);
                }
            }
        }
        doAssembleMethod(classBuilder, bctx, method, jitName, md, flags);
    }

    /**
     * Assemble the method body and any deferred methods; used for subclassing.
     */
    protected void doAssembleMethod(ClassBuilder classBuilder, BuildContext bctx, MethodInfo method,
                                    String jitName, MethodTypeDesc md, int flags) {
        classBuilder.withMethod(jitName, md, flags, methodBuilder -> {
            if (!method.isAbstract()) {
                methodBuilder.withCode(code -> generateCode(md, bctx, code));
            }
        });

        // the enclosing body can be static while its deferred methods are instance methods
        assembleDeferredMethods(classBuilder, bctx, flags & ~ClassFile.ACC_STATIC);
    }

    /**
     * Assemble nested methods and other contexts discovered while generating a body.
     */
    protected void assembleDeferredMethods(ClassBuilder classBuilder, BuildContext bctx, int flags) {
        BuildContext bctxDeferred = bctx.getDeferred();
        while (bctxDeferred != null) {
            BuildContext    bctxNext     = bctxDeferred;
            MethodStructure methodStruct = bctxNext.methodStruct;
            boolean         fStatic      = methodStruct.isStatic();

            MethodConstant methodId = methodStruct.getIdentityConstant();
            if (bctxNext.propertyHosting != null) {
                methodId = bctxNext.propertyHosting.nestedIdentity(methodId);
            }
            if (extraMethods.add(methodId)) {
                JitMethodDesc  jmdNext  = bctxNext.methodDesc;
                boolean        isOpt    = jmdNext.isOptimized;
                MethodTypeDesc mdNext   = isOpt ? jmdNext.optimizedMD : jmdNext.standardMD;
                String         nameNext = bctxNext.methodJitName;

                if (isOpt) {
                    assembleMethodWrapper(classBuilder, nameNext,
                            jmdNext instanceof JitDetachedBodyDesc detached
                                    ? detached.staticWrapper() : jmdNext);
                    nameNext += OPT;
                }

                int flagsNext = fStatic || jmdNext.isStandardStatic || jmdNext.isOptimizedStatic
                                        || jmdNext instanceof JitDetachedBodyDesc
                        ? flags | ClassFile.ACC_STATIC
                        : flags;

                classBuilder.withMethodBody(nameNext, mdNext, flagsNext,
                        code -> generateCode(mdNext, bctxNext, code));
            }
            bctxDeferred = bctxNext.getDeferred();
        }
    }

    protected void generateCode(MethodTypeDesc md, BuildContext bctx, CodeBuilder code) {
        String className = removeJitSuffix(bctx.className);
        if (Arrays.stream(NO_JIT_LIST).noneMatch(className::endsWith)) {
            // use the enclosing Ecstasy method name to cover all overloads and nested lambdas
            MethodConstant methodId = bctx.methodStruct.getIdentityConstant();
            while (methodId.isLambda() &&
                    methodId.getNamespace() instanceof MethodConstant enclosingId) {
                methodId = enclosingId;
            }

            // a signature entry exempts one overload without disabling the others
            Set<String> excluded = NO_JIT_METHODS.get(className);
            String      name     = methodId.getName();
            if (methodId.getNamespace() instanceof PropertyConstant prop) {
                name = prop.getName();
            }
            if (excluded == null || !(excluded.contains(name) ||
                                      excluded.contains(methodId.getSignature().getValueString()))) {
                bctx.assembleCode(code);
                return;
            }
        }

        defaultLoad(code, md.returnType());
        addReturn(code, md.returnType());
    }

    protected boolean isNoJitMethod(String methodName) {
        String      className = removeJitSuffix(art.className());
        Set<String> excluded  = NO_JIT_METHODS.get(className);
        return excluded != null && excluded.contains(methodName);
    }

    // ----- debugging support ---------------------------------------------------------------------

    @Override
    public String toString() {
        return thisType.removeAccess().getValueString();
    }

    // ----- constants -----------------------------------------------------------------------------

    /**
     * A synthetic singleton initializer method name for container scoped singleton values.
     */
    private static final String InstanceInit = Instance + "$=";

    // ----- TEMPORARY -----------------------------------------------------------------------------

    private static final String[] NO_JIT_LIST = new String[] {
        "org.xtclang.ecstasy.numbers.DecN",     // TODO: constant loading
        "org.xtclang.ecstasy.numbers.Float128", // TODO: constant loading
        "org.xtclang.ecstasy.numbers.FloatN",   // TODO: constant loading
    };

    private static final Map<String, Set<String>> NO_JIT_METHODS = Map.ofEntries(
        Map.entry("org.xtclang.ecstasy.collections.MapSet",
            Set.of("addAll", "freeze")), // TODO: conditional mixin contracts and MapSetFreezer
        Map.entry("org.xtclang.ecstasy.collections.ListSet",
            Set.of("addAll")), // TODO: inherited conditional mixin contracts
        Map.entry("org.xtclang.ecstasy.maps.ListMap",
            Set.of("indexOf", "appendEntry", "deleteEntryAt", "clear", "makeImmutable", "freeze")),
                // TODO: conditional ListMapIndex super calls and MapFreezer
        Map.entry("org.xtclang.ecstasy.maps.DiscreteEntry",
            Set.of("construct")), // TODO: verify specialized constructor return with a conditional mixin
        Map.entry("org.xtclang.ecstasy.maps.HasherMap",
            Set.of("finally")), // TODO: &hasher lookup in the constructor finalizer
        Map.entry("org.xtclang.ecstasy.Timeout",
            Set.of("construct", "finally")),
                // TODO: invokes nService with invokeinterface although nService is a Java class
        Map.entry("org.xtclang.ecstasy.io.Channel",
                Set.of("write")), // TODO: Future support
        Map.entry("org.xtclang._native.fs.OSStorage",
            Set.of("onEvent")), // TODO: Future support
        Map.entry("org.xtclang._native.io.RTChannel",
            Set.of("read", "write")), // TODO: Future support

        Map.entry("org.xtclang.ecstasy.reflect.Class",
            Set.of("formalTypes", "childClasses")),
        Map.entry("org.xtclang.ecstasy.reflect.ClassTemplate",
                Set.of("containingModule")), // TODO fails to invoke super() - interface method to invoke is not in a direct superinterface
        Map.entry("org.xtclang.ecstasy.reflect.ComponentTemplate",
            Set.of("path")), // TODO TypeMatrix.mergeType:403 assert fails
        Map.entry("org.xtclang.ecstasy.reflect.Method", // TODO errors with Tuple type processing
            Set.of("consumesFormalType", "producesFormalType", "isSubstitutableFor")),
        Map.entry("org.xtclang.ecstasy.reflect.Argument",
            Set.of("compare", "equals", "hashCode")),
        Map.entry("org.xtclang.ecstasy.reflect.Type",
            Set.of("collectMultimethods", "defaultConstructor", "duckTypeableTo")),
        Map.entry("org.xtclang.ecstasy.reflect.Version",
            Set.of("satisfies"))
    );
}
