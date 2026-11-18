package org.xvm.javajit;

import java.io.IOException;
import java.io.InputStream;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassHierarchyResolver.ClassHierarchyInfo;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.Interfaces;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Superclass;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;

import java.util.concurrent.ConcurrentHashMap;

import java.util.stream.Collectors;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.FileStructure;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;

import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.ModuleConstant;
import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.TypeInfo;

import org.xvm.javajit.builders.ArrayBuilder;
import org.xvm.javajit.builders.AugmentingBuilder;
import org.xvm.javajit.builders.AugmentingEnumBuilder;
import org.xvm.javajit.builders.AugmentingEnumValueBuilder;
import org.xvm.javajit.builders.AugmentingEnumerationBuilder;
import org.xvm.javajit.builders.NumberBuilder;
import org.xvm.javajit.builders.PureBuilder;

import static org.xvm.asm.Constants.ECSTASY_MODULE;
import static org.xvm.asm.Constants.NATIVE_MODULE;
import static org.xvm.asm.Constants.TURTLE_MODULE;

import static org.xvm.javajit.Builder.N_FPNumber;
import static org.xvm.javajit.Builder.N_Number;

import static org.xvm.util.Handy.require;

/**
 * Native (core) type system.
 */
public class NativeTypeSystem
        extends TypeSystem {
    /**
     * Create the NativeTypeSystem, which combines Ecstasy, "bridge" module and modules that the
     * bridge depends on.
     */
    private NativeTypeSystem(Xvm xvm, ModuleLoader[] shared, ModuleStructure[] owned) {
        super(xvm, shared, owned);

        URL  javatoolsURL = ConstantPool.class.getProtectionDomain().getCodeSource().getLocation();
        Path javatoolsPath;
        try {
            javatoolsPath = Path.of(javatoolsURL.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Invalid location: " + javatoolsURL, e);
        }
        Path bridgePath = Files.isDirectory(javatoolsPath)
            ? Paths.get(javatoolsPath.toString().replace("javatools", "javatools_jitbridge"))
            : javatoolsPath.resolveSibling("javatools-jitbridge.jar");
        try {
            bridgeLoader = new URLClassLoader(new URL[] {bridgePath.toUri().toURL()});
        } catch (MalformedURLException e) {
            throw new IllegalStateException("Invalid path: " + bridgePath);
        }
        bridgeHierarchyResolver = ClassHierarchyResolver.ofResourceParsing(bridgeLoader);

        registerNativeClasses();
    }

    /**
     * Create the core TypeSystem for the hidden "Container -1". This should ONLY be called from the
     * Linker.
     *
     * @param xvm   the XVM
     * @param repo  the ModuleRepository to load the core Ecstasy modules from
     */
    static NativeTypeSystem create(Xvm xvm, ModuleRepository repo) {
        require("xvm", xvm);
        require("repo", repo);

        ModuleStructure ecstasy = repo.loadModule(ECSTASY_MODULE);
        ModuleStructure turtle  = repo.loadModule(TURTLE_MODULE);
        ModuleStructure _native = repo.loadModule(NATIVE_MODULE);

        if (ecstasy == null || turtle == null || _native == null) {
            throw new IllegalStateException("missing core module");
        }

        if (!ecstasy.isRefined() || !turtle.isRefined() || !_native.isRefined()) {
            throw new IllegalStateException("unrefined core module");
        }

        FileStructure fs = new FileStructure(ecstasy, true);
        fs.merge(turtle, true, false);
        fs.merge(_native, true, false);
        ModuleConstant missing = fs.linkModules(repo, true);
        if (missing != null) {
            throw new IllegalStateException("missing core module: " + missing.getName());
        }

        ConstantPool pool = fs.getConstantPool();
        try (var ignore = ConstantPool.withPool(pool)) {
            if (pool.getNakedRefType() == null) {
                turtle = fs.getChild(TURTLE_MODULE);
                ClassStructure clzNakedRef = (ClassStructure) turtle.getChild("NakedRef");
                pool.setNakedRefType(clzNakedRef.getFormalType());
            }
        }

        // build a list of modules that will compose the core aka native TypeSystem
        ArrayList<ModuleStructure> list = new ArrayList<>(fs.children());
        list.sort(Xvm.StructureByModuleId);
        ModuleLoader[]    shared = new ModuleLoader[0];
        ModuleStructure[] owned  = list.toArray(new ModuleStructure[0]);
        return new NativeTypeSystem(xvm, shared, owned);
    }

    /**
     * The bridge ClassLoader. Note: it **must** never be used with "loadClass" API, only with
     * {@link ClassLoader#getResourceAsStream(String)}" API.
     */
    private final ClassLoader bridgeLoader;

    /**
     * The hierarchy resolver for existing JIT bridge classes.
     */
    private final ClassHierarchyResolver bridgeHierarchyResolver;

    /**
     * A cache of parsed native class models keyed by their JVM class descriptor.
     */
    private final Map<String, NativeModelInfo> nativeModels = new ConcurrentHashMap<>();

    /**
     * A cache of native class names keyed by class id.
     */
    private final Map<IdentityConstant, String> nativeByClass = new ConcurrentHashMap<>();

    /**
     * A cache of native class names keyed by the type.
     */
    private final Map<TypeConstant, String> nativeByType = new ConcurrentHashMap<>();

    /**
     * @return a reserved class name for the specified type, or null if it's not reserved
     */
    public String getReservedName(TypeConstant type) {
        String name = nativeByType.get(type);
        if (name == null) {
            name = nativeByClass.get(type.getSingleUnderlyingClass(true));
        }
        return name;
    }

    @Override
    public String findReservedJitName(String className, TypeConstant type, MethodConstant methodId) {
        String jitName = findJitName(type, className, methodId);
        if (jitName == null) {
            ConstantPool pool = this.pool();
            if (type.isArray()) {
                // TODO Array does not work - needs long arms?
                return NativeNames.findReservedJitName(methodId);
            } else if (type.isA(pool.typeNumber())
                || type.isA(pool.typeIntConvertible())
                || type.isA(pool.typeFPConvertible())) {

                if (type.isA(pool.typeFPNumber())) {
                    jitName = findJitName(pool.typeFPNumber(), N_FPNumber, methodId);
                }
                if (jitName == null) {
                    jitName = findJitName(pool.typeNumber(), N_Number, methodId);
                }

                String methodName = methodId.getName();
                if (jitName == null &&
                        (methodName.startsWith("toInt")    || methodName.startsWith("toUInt") ||
                         methodName.startsWith("toDec")    || methodName.startsWith("toFloat") ||
                         methodName.startsWith("toNibble") || methodName.startsWith("toByte"))) {
                    jitName = methodName;
                }
            }
        }

        // TODO remove this assertion error checking after Arrays are fixed and we know this code
        //  returns the same as the original NativeNames code
        String test = NativeNames.findReservedJitName(methodId);
        if (!Objects.equals(test, jitName)) {
            TypeInfo        typeInfo  = type.ensureTypeInfo();
            MethodInfo      method    = typeInfo.getMethodById(methodId);
            MethodStructure structure = method != null
                                                ? method.getTopmostMethodStructure(typeInfo)
                                                : (MethodStructure) methodId.getComponent();
            String message;
            if (structure != null) {
                int               flags      = JitMethodDesc.flagsFor(structure);
                SignatureConstant signature  = methodId.getSignature();
                TypeConstant[]    params     = signature.getRawParams();
                TypeConstant[]    returns    = signature.getRawReturns();
                int               paramCount = structure.getRequiredParamCount();
                JitMethodDesc     jmd        = JitMethodDesc.of(this, type, flags,
                                                        params, returns, paramCount);

                if (jmd.isOptimized) {
                    message = className
                            + " test: " + test + ", " + "jitName: " + jitName
                            + " standard: "
                            + debugMethodDesc(test, jmd.standardMD)
                            + " optimized: "
                            + debugMethodDesc(test + Builder.OPT, jmd.optimizedMD);
                } else {
                    message = className
                            + " test: " + test + ", " + "jitName: " + jitName
                            + " standard: "
                            + debugMethodDesc(test, jmd.standardMD);
                }
            } else {
                message = className
                        + " test: " + test + ", " + "jitName: " + jitName
                        + " " + className + " " + methodId;
            }
            throw new AssertionError("NativeNames mismatch for: " + message);
        }

        return jitName;
    }

    private String findJitName(TypeConstant type, String className, MethodConstant methodId) {
        NativeModelInfo info = getNativeModelInfo(className);
        return info == null ? null : info.findReservedJitName(this, type, methodId);
    }

    private String debugMethodDesc(String name, MethodTypeDesc md) {
        return md.returnType().displayName() +
                " " +
                name +
                "(" +
                md.parameterList().stream()
                        .map(cd -> cd.displayName() + " _")
                        .collect(Collectors.joining(", ")) +
                ")";
    }

    @Override
    public byte[] genClass(ModuleLoader moduleLoader, String name) {
        String          className = moduleLoader.prefix + name;
        NativeModelInfo info      = getNativeModelInfo(className);
        if (info != null) {
            String simpleName = name.substring(name.lastIndexOf('.') + 1);
            simpleName = simpleName.substring(simpleName.lastIndexOf('$') + 1);
            if (simpleName.codePointAt(0) == NO_MOD || className.equals(Builder.N_Function)) {
                // by convention the classes that start with the NO_MOD character are
                // "no-modification" classes that we use "as is" (they must not be augmented)
                return ClassFile.of().transformClass(info.model, ClassTransform.ACCEPT_ALL);
            }
            TypeConstant type = computeType(moduleLoader, className);
            return augmentNativeClass(info.model, className, type);
        }

        // there is no native class, but there must be a corresponding Ecstasy component
        return super.genClass(moduleLoader, name);
    }

    private TypeConstant computeType(ModuleLoader moduleLoader, String className) {
        String         path       = className.substring(moduleLoader.prefix.length()).replace('$', '.');
        TypeConstant[] params     = null;
        int            paramStart = path.indexOf(L_ANGLE) ;     // looks like: '<'
        if (paramStart > 0) {
            // assumes only a single type parameter for augmented native types
            int paramEnd = path.length() - 1;
            assert path.charAt(paramEnd) == R_ANGLE;
            String typeName = path.substring(paramStart + 1, paramEnd);
            assert typeName.indexOf('.') < 0;         // simple names only
            assert typeName.indexOf(COMMA) < 0;       // exactly one formal
            assert typeName.indexOf(L_ANGLE) < 0;     // no nesting etc.
            assert typeName.indexOf(R_ANGLE) < 0;     // no nesting etc.
            TypeConstant typeParam = pool().getImplicitlyImportedIdentity(typeName).getType();
            if (typeParam == null) {
                throw new RuntimeException("Invalid Ecstasy core type: " + typeName);
            }
            assert typeParam != null;
            params = new TypeConstant[] {typeParam};
            path   = path.substring(0, paramStart);
        }

        ClassStructure struct = (ClassStructure) moduleLoader.module.getChildByPath(path);
        if (struct == null) {
            throw new RuntimeException("Missing Ecstasy core type: " + moduleLoader.prefix + name);
        }
        TypeConstant type = struct.getFormalType();
        if (params != null) {
            type = type.adoptParameters(pool(), params);
        }
        return type;
    }

    /**
     * Augment the existing native class with the Ecstasy methods.
     */
    private byte[] augmentNativeClass(ClassModel model, String className, TypeConstant type) {
        IdentityConstant id     = type.getSingleUnderlyingClass(true);
        ClassStructure   struct = (ClassStructure) id.getComponent();
        Artifact         art    = new Artifact(type, struct, ClassfileShape.Impl, className);
        ConstantPool     pool   = pool();

        ClassFile classFile = ClassFile.of(
                ClassFile.ClassHierarchyResolverOption.of(createClassHierarchyResolver()),
                ClassFile.ShortJumpsOption.FIX_SHORT_JUMPS,
                ClassFile.StackMapsOption.GENERATE_STACK_MAPS,
                ClassFile.DeadLabelsOption.DROP_DEAD_LABELS);

        if (Builder.isEmbedded(struct.getFormat())) {
            // annotation and mixin interfaces expose just their contracts as interfaces;
            // their state and implementations live on the classes incorporating them
            return classFile.build(art.CD(), new PureBuilder(this, art)::build);
        }

        AugmentingBuilder builder;
        if (type.isArray()) {
            builder = new ArrayBuilder(this, art, model);
        } else if (type.isA(pool.typeNumber())) {
            builder = NumberBuilder.builderFor(this, art, model);
        } else if (type.isA(pool.typeEnumeration())) {
            builder = new AugmentingEnumerationBuilder(this, art, model);
        } else if (type.isEnum()) {
            builder = new AugmentingEnumBuilder(this, art, model);
        } else if (type.isEnumValue()) {
            builder = new AugmentingEnumValueBuilder(this, art, model);
        } else {
            builder = new AugmentingBuilder(this, art, model);
        }

        return classFile.transformClass(model, (classBuilder, element) -> {
            if (element instanceof Interfaces) {
                // don't copy an interface list; it would prevent the builder to add any;
                // NOTE: any "implements" declared by the native classes will be removed
                //       unless the corresponding component declares them as well; if that ever
                //       becomes a problem, we can collect the declared ones here and pass it to
                //       the builder to merge
                return;
            }

            if (element instanceof MethodModel methodModel &&
                    methodModel.methodName().stringValue().equals(ConstantDescs.CLASS_INIT_NAME)) {
                // skip the static initializer for now; we will re-incorporate it later;
                // see AugmentingBuilder.prependCLInit()
                return;
            }

            builder.processElement(element, classBuilder);

            if (element instanceof Superclass) {
                // augment the new classfile using the Ecstasy class structure (just once!)
                builder.build(classBuilder);
            }
        });
    }

    /**
     * Find the native class model for the specified JVM class descriptor.
     *
     * @return the parsed native class model, or null if the class is not a bridge class
     */
    public ClassModel getNativeClassModel(ClassDesc cd) {
        return getNativeClassModel(cd.packageName() + "." + cd.displayName());
    }

    /**
     * Find the native class model for the specified JVM class name.
     *
     * @return the parsed native class model, or null if the class is not a bridge class
     */
    public ClassModel getNativeClassModel(String className) {
        NativeModelInfo modelInfo = getNativeModelInfo(className);
        return modelInfo == null ? null : modelInfo.model;
    }

    /**
     * Find the native class model for the specified JVM class descriptor.
     *
     * @return the {@link NativeModelInfo}, or {@code null} if the class is not a bridge class
     */
    protected NativeModelInfo getNativeModelInfo(String className) {
        NativeModelInfo modelInfo = nativeModels.get(className);
        if (modelInfo != null) {
            return modelInfo;
        }

        String classPath = className.replace(".", "/") + ".class";
        try (InputStream in = bridgeLoader.getResourceAsStream(classPath)) {
            if (in != null) {
                ClassModel model = ClassFile.of().parse(in.readAllBytes());
                NativeModelInfo info = new NativeModelInfo(model);
                nativeModels.put(className, info);
                return info;
            }
        } catch (IOException ignore) {}
        return null;
    }

    @Override
    protected ClassHierarchyInfo resolveOwnedClassInfo(ModuleLoader owner, String suffix,
                                                       ClassDesc classDesc) {
        ClassHierarchyInfo info = bridgeHierarchyResolver.getClassInfo(classDesc);
        return info == null
                ? super.resolveOwnedClassInfo(owner, suffix, classDesc)
                : info;
    }

    // ----- internal ------------------------------------------------------------------------------

    void registerNativeClasses() {
        ConstantPool pool = pool();

        // only rebased types need to be registered
        nativeByClass.put(pool.clzEnumValue(), Builder.N_nEnum);
        nativeByClass.put(pool.clzModule(),    Builder.N_nModule);
        nativeByClass.put(pool.clzObject(),    Builder.N_Object);
        nativeByClass.put(pool.clzService(),   Builder.N_nService);
        nativeByClass.put(pool.clzType(),      Builder.N_nType);
        nativeByClass.put(pool.clzTuple(),     Builder.N_nTuple);

        // all Ref/Var L2 specializations share interfaces, implemented by nRef or generated classes
        nativeByClass.put(pool.clzRef(),       Builder.N_Ref);
        nativeByClass.put(pool.clzVar(),       Builder.N_Var);
        nativeByClass.put(pool.typeRefRB().getSingleUnderlyingClass(true), Builder.N_nRef);
        nativeByClass.put(pool.typeVarRB().getSingleUnderlyingClass(true), Builder.N_nRef);

        // various types used by native classes
        TypeConstant typeChar       = pool.typeChar();
        TypeConstant iterableᐸCharᐳ = pool.ensureParameterizedTypeConstant(pool.typeIterable(), typeChar);
        nativeByType.put(iterableᐸCharᐳ, Builder.N_IterableChar);

        TypeConstant appenderᐸCharᐳ = pool.ensureParameterizedTypeConstant(pool.typeAppender(), typeChar);
        nativeByType.put(appenderᐸCharᐳ, Builder.N_AppenderChar);

        TypeConstant[] primitiveTypes = new TypeConstant[] {
                pool.typeBit(), pool.typeBoolean(), typeChar, pool.typeDec32(), pool.typeDec64(),
                pool.typeDec128(), pool.typeFloat8e4(), pool.typeFloat8e5(), pool.typeBFloat16(),
                pool.typeFloat32(), pool.typeFloat64(),
                pool.typeInt8(), pool.typeInt16(), pool.typeInt32(), pool.typeInt64(),
                pool.typeInt128(), pool.typeNibble(), pool.typeUInt8(), pool.typeUInt16(),
                pool.typeUInt32(), pool.typeUInt64(), pool.typeUInt128(),
                pool.typeDate(), pool.typeDuration()
        };

        for (TypeConstant type : primitiveTypes) {
            TypeConstant typeIter  = pool.ensureParameterizedTypeConstant(pool.typeIterator(), type);
            String       typeName  = type.getSingleUnderlyingClass(false).getName();
            String       className = "org.xtclang.ecstasy.Iterator" + L_ANGLE + typeName + R_ANGLE;
            nativeByType.put(typeIter,  className);
        }

        for (TypeConstant type : new TypeConstant[] {
                pool.typeFloat8e4(), pool.typeFloat8e5(), pool.typeBFloat16()}) {
            TypeConstant iterable = pool.ensureParameterizedTypeConstant(pool.typeIterable(), type);
            String typeName = type.getSingleUnderlyingClass(false).getName();
            nativeByType.put(iterable, "org.xtclang.ecstasy.Iterable" + L_ANGLE + typeName + R_ANGLE);
        }

        TypeConstant rangeᐸIntᐳ = pool.ensureRangeType(pool.typeInt64());
        nativeByType.put(rangeᐸIntᐳ, Builder.N_RangeInt64);

        // prime the function name counter
        xvm.createUniqueSuffix("");
    }
}
