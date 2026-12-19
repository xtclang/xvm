package org.xvm.javajit;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassHierarchyResolver.ClassHierarchyInfo;

import java.lang.classfile.attribute.SourceFileAttribute;

import java.lang.constant.ClassDesc;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.ModuleStructure;

import org.xvm.asm.constants.IdentityConstant;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.ModuleConstant;
import org.xvm.asm.constants.PropertyClassTypeConstant;
import org.xvm.asm.constants.PropertyInfo;
import org.xvm.asm.constants.SignatureConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.builders.AnnotationHelper;
import org.xvm.javajit.builders.CommonBuilder;
import org.xvm.javajit.builders.EnumBuilder;
import org.xvm.javajit.builders.EnumValueBuilder;
import org.xvm.javajit.builders.EnumerationBuilder;
import org.xvm.javajit.builders.ExceptionBuilder;
import org.xvm.javajit.builders.HostedPropertyRefBuilder;
import org.xvm.javajit.builders.ModuleBuilder;
import org.xvm.javajit.builders.PackageBuilder;
import org.xvm.javajit.builders.PureBuilder;
import org.xvm.javajit.builders.PureVirtualChildBuilder;
import org.xvm.javajit.builders.RefBuilder;
import org.xvm.javajit.builders.StaticPropertyRefBuilder;
import org.xvm.javajit.builders.VirtualChildBuilder;

import static org.xvm.javajit.Builder.CD_Class;
import static org.xvm.javajit.Builder.MODULE;
import static java.lang.Math.max;
import static java.lang.Math.min;
import static org.xvm.util.Handy.*;

/**
 * As part of the Ecstasy JIT implementation targeting the JVM, this class represents an Ecstasy
 * TypeSystem, which is a collection of Ecstasy modules that are linked together. This class is
 * responsible for generating the Java ClassFiles for the Ecstasy code represented by this
 * TypeSystem.
 *
 * In the simple case, creating a TypeSystem is about specifying a main module (e.g. "load my app,
 * please!") which automatically drags in the shared Ecstasy core module ("ecstasy.xtclang.org"),
 * and that's it. But creating a TypeSystem is potentially far more complex than this simple
 * example, and can be an iterative and recursive process, which at each stage must resolve
 * significant questions:
 *
 * * Each module has a set of modules that it depends upon, and those dependencies can be required
 *   or optional, and in the case of optional dependencies, the "optional" indicator means only that
 *   the dependency is explicitly supported, while the "desired" indicator implies that the
 *   dependency _should_ be used if it's available; in both cases, there is an inclusion decision to
 *   be made.
 *
 * * Every Module has a dependency on the `ecstasy.xtclang.org` Module, and may have dependencies on
 *   other core Ecstasy library Modules. These core library Modules must be unique within the
 *   runtime, i.e. loaded only once, in order to ensure that the .
 *
 * * Each module that needs to be loaded may have any number of versions available, so if the
 *   decision is made to load that module (either because it's required -- which implies an
 *   affirmative decision -- or because it's optional and an explicit decision is made to load it),
 *   then a further decision must be made as to which version of that module should be used. The
 *   additional dependencies that the yet-to-be-loaded module introduces can vary across its
 *   versions, so until the version to load has been decided, the additional dependencies (including
 *   optional dependencies to decide upon) are unknown.
 *
 * * Each module already selected for inclusion in the TypeSystem may limit and/or influence the
 *   version decision for each additional module being loaded. Each module can specify its own
 *   version constraints on other modules. So as each module is loaded, new constraints may need to
 *   be incorporated into future decisions.
 *
 * * Additionally, attempting to load a module as part of the TypeSystem may reveal requirements or
 *   constraints that are incompatible with decisions that were already made in the formation of the
 *   TypeSystem up to this point. Encountering such a condition means that the TypeSystem is invalid
 *   and cannot be altered into a valid state; to "fix" this requires a new TypeSystem to be built,
 *   but with a different set of decisions along the way to avoid coming to the same dead end.
 *
 * * Some modules are provided from existing TypeSystems to the new TypeSystem. These are called
 *   "shared modules", because they are being shared into the new TypeSystem. The version and
 *   dependency decisions for shared modules were already made, and thus the shared modules must be
 *   consistent (in terms of dependencies) with the modules in the new TypeSystem. Some decisions
 *   made previously when loading those shared modules may be fundamentally inconsistent with the
 *   TypeSystem being formed, which means that the TypeSystem is already invalid.
 *
 * * Modules can also contain conditional elements predicated on a set of defined names (see the
 *   Ecstasy `@Iff` annotation), such as "test" (see `@Test`) and "debug" (see `@Debug`). These
 *   names must be specified (either positively or negatively) before any modules referring to them
 *   are resolved; all subsequent modules loaded within the TypeSystem must be resolved using the
 *   same defined name decisions to avoid potential conflicts across modules.
 *
 * * Each TypeSystem has a main module. It is specified after providing the set of shared Modules.
 *
 * * After the main Module has been specified, then additional modules can be specified. Additional
 *   modules will be split out into their own TypeSystems to the extent possible, in order to allow
 *   them to be reused by other TypeSystems without dragging in any unnecessary (and potentially
 *   conflicting) baggage. Reusing ModuleLoaders implies reusing Java classes, which can (in theory)
 *   save a huge amount of memory (not to mention the amount of work saved) in a multi-tenanted
 *   runtime.
 *
 * * After all Modules have been specified, then the TypeSystem can be linked.
 */
public class TypeSystem {
    /**
     * Create a new TypeSystem. This should ONLY be called from the Linker.
     *
     * @param xvm     the XVM
     * @param shared  the loaders that are "shared into" this TypeSystem from other TypeSystems
     *                and that can be delegated to in order to generate and load code
     * @param owned   the modules that this TypeSystem is responsible for generating code for
     */
    TypeSystem(Xvm xvm, ModuleLoader[] shared, ModuleStructure[] owned) {
        require("xvm", xvm);
        require("shared", shared);
        require("owned", owned);

        this.xvm        = xvm;
        this.name       = xvm.generateTypeSystemName(shared, owned, this instanceof NativeTypeSystem);
        this.loader     = new TypeSystemLoader(this, name, shared, owned);
        this.shared     = loader.shared;
        this.owned      = loader.owned;
        this.loaderById = Stream.concat(Arrays.stream(this.shared), Arrays.stream(this.owned))
                                .collect(Collectors.toMap(l -> l.module.getIdentityConstant(),
                                        Function.identity(), (_, _) -> illegalState(), HashMap::new));
        this.weakRef    = new WeakReference<>(this);
    }

    /**
     * The XVM within which this TypeSystem exists
     */
    public final Xvm xvm;

    /**
     * The unique TypeSystem name (used to provide a name for the ClassLoader).
     */
    public final String name;

    /**
     * The ClassLoader responsible for providing the JVM with the classes necessary to implement the
     * TypeSystem.
     */
    public final TypeSystemLoader loader;

    /**
     * The ModuleLoaders that are "shared into" this TypeSystem from other TypeSystems and that can
     * be delegated to in order to generate and load code.
     */
    final ModuleLoader[] shared;

    /**
     * The ModuleLoaders that this TypeSystem is responsible for generating and loading code for.
     */
    final ModuleLoader[] owned;

    /**
     * A lookup map for ModuleLoader objects by their ModuleConstant.
     */
    final HashMap<ModuleConstant, ModuleLoader> loaderById;

    /**
     * A re-usable WeakReference to this TypeSystem. When it's gone, it's gone.
     */
    public final WeakReference<TypeSystem> weakRef;

    // special identifier characters used for encoding class/method/field names in Java ClassFiles
    public static final int  ESC      = 0x10458; // "𐑘"
    public static final char CLASS    = 'c';     // prefix
    public static final char PURE     = 'i';     // prefix
    public static final char FUNKY    = 's';     // prefix
    public static final char PROXY    = 'p';     // prefix
    public static final char DUCK     = 'd';     // prefix
    public static final char ENUM     = 'e';     // prefix - for Enumeration<Enum> i.e. Class<Enum>
    public static final char MASK     = 'm';     // prefix
    public static final char NO_MOD   = 'n';     // prefix - native / no build modification
    public static final char FUTURE   = 'f';     // prefix
    public static final char EXCEPT   = 'x';     // prefix - gen'd RuntimeException (holds an Ecstasy Exception ref)
    public static final char RESERVED = '¤';     // prefix (0xA4)
    public static final char HASH     = 'ꖛ';     // 0xA59B
    public static final char DOT      = '۰';     // 0x06F0
    public static final char OR       = 'ǀ';     // 0x01C0
    public static final char ADD      = 'ⵜ';     // 0x2D5C
    public static final char SUB      = 'ᝍ';     // 0x174D
    public static final char QUESTION = 'ꛫ';     // 0xA6EB
    public static final char BANG     = 'ǃ';     // 0x01C3
    public static final char AT       = 'Ҩ';     // 0x04A8
    public static final char SPACE    = '‿';     // 0x203F
    public static final char COMMA    = 'ܝ';     // 0x071D
    public static final char L_PAREN  = 'ꕿ';     // 0xA57F
    public static final char R_PAREN  = 'ꛑ';     // 0xA6D1
    public static final char L_ANGLE  = 'ᐸ';     // 0x1438
    public static final char R_ANGLE  = 'ᐳ';     // 0x1433
    public static final int  MIN_ESC  = min(ESC, min(HASH, min(DOT, min(OR, min(ADD,
            min(SUB, min(QUESTION, min(BANG, min(AT, min(SPACE, min(COMMA,  min(L_PAREN,
            min(R_PAREN, min(L_ANGLE, R_ANGLE))))))))))))));

    public static final String HASH_STRING = String.valueOf(HASH);
    public static final String HASH_MARKER = ";"; // internal suffix marker, replaced by HASH after escaping

    /**
     * @return the ConstantPool associated with this TypeSystem
     */
    public ConstantPool pool() {
        // TODO should there be a separate ConstantPool created for this type system when there are
        //      only shared modules? i.e. is there a FileStructure?
        return owned.length == 0 ? xvm.ecstasyPool /* <-- TODO wrong */ : owned[0].module.getConstantPool();
    }

    /**
     * Find the ConstantPool that "owns" the specified signature.
     */
    public ConstantPool findOwnerPool(SignatureConstant sig) {
        if (owned.length == 1) {
            // the signature must be covered by the one owned module's ConstantPool
            ConstantPool thisPool = owned[0].module.getConstantPool();
            assert sig.isShared(thisPool);

            // try to go "up" towards the root Ecstasy type system to see if anyone "above" us fully
            // "knows" about the specified constant
            for (ModuleLoader loader : shared) {
                ConstantPool thatPool = loader.module.getConstantPool();
                if (thatPool != thisPool && sig.isShared(thatPool)) {
                    return loader.typeSystem.findOwnerPool(sig);
                }
            }

            return thisPool;
        }

        IdentityHashMap<ConstantPool, Boolean> thesePools = new IdentityHashMap<>();
        for (ModuleLoader loader : owned) {
            thesePools.put(loader.module.getConstantPool(), true);
        }

        for (ModuleLoader loader : shared) {
            ConstantPool thatPool = loader.module.getConstantPool();
            if (!thesePools.containsKey(thatPool) && sig.isShared(thatPool)) {
                return loader.typeSystem.findOwnerPool(sig);
            }
        }

        for (ModuleLoader loader : owned) {
            ConstantPool thatPool = loader.module.getConstantPool();
            if (sig.isShared(thatPool)) {
                return thatPool;
            }
        }

        throw new IllegalStateException("cannot find pool for " + sig + " from " + this);
    }

    /**
     * Find the ModuleLoader that "owns" (i.e. will assemble the class for) the specified type.
     *
     * @param type  a type with {@link TypeConstant#isSingleUnderlyingClass single underlying class}
     */
    public ModuleLoader findOwnerLoader(TypeConstant type) {
        ModuleConstant id = type.peekJitModuleOwner();
        if (id == null) {
            // no peeked module owner, which means there may be more than one module involved
            Set<ModuleConstant> ids = type.collectJitModuleOwners(new HashSet<>());
            switch (ids.size()) {
            case 0:
                throw new IllegalStateException("no modules identified for type=" + type.getValueString());
            case 1:
                // just one was found, so drop out of this complex handling for "potentially more
                // than one module represented by the type", and return to the simpler handling
                id = ids.iterator().next();
                break;
            default:
                // figure out which of the modules in this type system contain all of the necessary
                // modules in their dependency graph, and if there is more than one, choose the
                // smallest one that covers the requirements; use a predictable+repeatable order of
                // module loaders to guarantee we get a predictable+repeatable answer
                ModuleLoader best     = null;
                int          smallest = Integer.MAX_VALUE;
                for (ModuleLoader loader : shared) {
                    Set<ModuleConstant> set = loader.getDependsOn();
                    if (set.containsAll(ids)) {
                        int size = set.size();
                        if (size < smallest || size == smallest && loader.prefix.compareTo(best.prefix) < 0) {
                            best     = loader;
                            smallest = size;
                        }
                    }
                }
                if (best == null) {
                    for (ModuleLoader loader : owned) {
                        Set<ModuleConstant> set = loader.getDependsOn();
                        if (set.containsAll(ids)) {
                            int size = set.size();
                            if (size < smallest || size == smallest && loader.prefix.compareTo(best.prefix) < 0) {
                                best     = loader;
                                smallest = size;
                            }
                        }
                    }
                    if (best == null) {
                        throw new IllegalStateException("no owning module given the module-set="
                                + ids + " for type=" + type.getValueString());
                    }
                }
                return best;
            }
        }

        // find the module loader for that module identity
        ModuleLoader loader = loaderById.get(id);
        if (loader == null) {
            throw new IllegalStateException("cannot find loader for type " + type.getValueString()
                    + " from " + this + " using module identity " + id.getValueString());
        }
        return loader;
    }

    /**
     * Find a ModuleLoader based on a Java class name.
     *
     * @param name  a Java class name within this TypeSystem
     *
     * @return the ModuleLoader that loaded (or is responsible for loading) the specified class
     */
    public ModuleLoader findOwnerLoader(String name) {
        for (ModuleLoader loader : owned) {
            if (name.startsWith(loader.prefix)) {
                return loader;
            }
        }

        for (ModuleLoader loader : shared) {
            if (name.startsWith(loader.prefix)) {
                return loader;
            }
        }
        return null;
    }

    /**
     * @param loader  the loader to test for
     *
     * @return true iff this TypeSystem contains the specified loader
     */
    public boolean contains(ModuleLoader loader) {
        for (ModuleLoader actual : owned) {
            if (loader == actual) {
                return true;
            }
        }
        for (ModuleLoader actual : shared) {
            if (loader == actual) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the main ModuleStructure associated with this TypeSystem
     */
    public ModuleStructure mainModule() {
        return owned.length == 0 ? null : owned[0].module;
    }

    /**
     * Create a Linker in order to create a new TypeSystem that is an extension of this type system.
     *
     * @return a new Linker, primed with the contents of this TypeSystem
     */
    public Linker create() {
        return xvm.createLinker().addSharedModules(this);
    }

    /**
     * Create a Java ClassFile for the specified class name. The name follows a very exact
     * convention for how it is constructed, and that convention is well understood by the
     * TypeSystem (because that name was created by the TypeSystem).
     *
     * @param moduleLoader the ModuleLoader that contains the structure information for the
     *                     containing module and all its classes
     * @param name         the suffix of the Java class name to create (sans the module prefix)
     *
     * @return the bytes of the ClassFile for the specified class name
     */
    public byte[] genClass(ModuleLoader moduleLoader, String name) {
        ModuleStructure module = moduleLoader.module;
        Artifact        art    = deduceArtifact(module, moduleLoader.prefix, name);
        if (art != null) {
            String  className = moduleLoader.prefix + name;
            Builder builder   = ensureBuilder(art);
            Consumer<? super ClassBuilder> handler = classBuilder -> {
                switch (art.shape) {
                case Impl:
                    classBuilder.with(SourceFileAttribute.of(art.clz.getSourceFileName()));
                    // fall through
                case Pure, Enum:
                    builder.build(classBuilder);
                    break;

                case Class:
                    builder.buildClassOfClass(classBuilder);
                    break;

                case Funky:
                    builder.buildFunkyInterface(classBuilder);
                    break;

                case Exception:
                    ((ExceptionBuilder) builder).assembleJavaException(className, classBuilder);
                    break;

                default:
                    throw new UnsupportedOperationException("Unsupported shape " + art.shape);
                }
            };

            // There are other options that can be useful:
            //     DeadCodeOption.PATCH_DEAD_CODE
            //     DebugElementsOption.DROP_DEBUG
            //     LineNumbersOption.DROP_LINE_NUMBERS
            // TODO: force some of them or make configurable
            ClassFile classFile = ClassFile.of(
                ClassFile.ClassHierarchyResolverOption.of(createClassHierarchyResolver()),
                ClassFile.ShortJumpsOption.FIX_SHORT_JUMPS,
                ClassFile.StackMapsOption.GENERATE_STACK_MAPS,
                ClassFile.DeadLabelsOption.DROP_DEAD_LABELS
            );

            try {
                return classFile.build(ClassDesc.of(className), handler);
            } catch (RuntimeException e) {
                throw new RuntimeException("Exception while compiling " + name, e);
            }
        }
        return null;
    }

    /**
     * Create a resolver that obtains hierarchy information without loading a class whenever the
     * information is available from an XVM artifact or an existing Java class file.
     */
    public ClassHierarchyResolver createClassHierarchyResolver() {
        ClassHierarchyResolver resolver = this::resolveClassInfo;
        return resolver
                .orElse(ClassHierarchyResolver.ofResourceParsing(loader))
                .orElse(ClassHierarchyResolver.ofClassLoading(loader))
                .cached();
    }

    /**
     * Resolve hierarchy information for an XVM-owned class without loading it.
     */
    private ClassHierarchyInfo resolveClassInfo(ClassDesc classDesc) {
        if (!classDesc.isClassOrInterface()) {
            return null;
        }

        String className = classDesc.descriptorString();
        assert className.charAt(0) == 'L' && className.charAt(className.length() - 1) == ';';
        className = className.replace('/', '.').substring(1, className.length() - 1);

        ModuleLoader owner = findOwnerLoader(className);
        return owner == null
                ? null
                : owner.typeSystem.resolveOwnedClassInfo(
                        owner, className.substring(owner.prefix.length()), classDesc);
    }

    /**
     * Resolve hierarchy information for a class owned by the specified module loader.
     *
     * @param owner      the loader of the owning module
     * @param suffix     the Java class name without the module prefix
     * @param classDesc  the Java class descriptor
     */
    protected ClassHierarchyInfo resolveOwnedClassInfo(ModuleLoader owner, String suffix,
                                                       ClassDesc classDesc) {
        Artifact art = deduceArtifact(owner.module, owner.prefix, suffix);
        if (art == null) {
            return null;
        }

        // TODO: optimize "ensureBuilder(art).getSuperCD()" call
        return switch (art.shape()) {
            case Impl -> art.type().isJitImplInterface(this)
                    ? ClassHierarchyInfo.ofInterface()
                    : ClassHierarchyInfo.ofClass(ensureBuilder(art).getSuperCD());

            case Enum -> ClassHierarchyInfo.ofClass(ensureBuilder(art).getSuperCD());

            case Class -> ClassHierarchyInfo.ofClass(CD_Class);

            case Funky, Pure -> ClassHierarchyInfo.ofInterface();

            case Exception -> ClassHierarchyInfo.ofClass(
                    ((ExceptionBuilder) ensureBuilder(art)).getJavaExceptionSuperCD());

            default -> null;
            };
    }

    /**
     * @return a builder for the specified artifact
     */
    protected Builder ensureBuilder(Artifact art) {
        ConstantPool pool = pool();
        TypeConstant type = art.type();

        if (art.type() instanceof PropertyClassTypeConstant propType) {
            return propType.getPropertyInfo().isConstant()
                    ? new StaticPropertyRefBuilder(this, art)
                    : new HostedPropertyRefBuilder(this, art);
        }

        if (art.shape() == ClassfileShape.Pure) {
            return type.isVirtualChildClass()
                    ? new PureVirtualChildBuilder(this, art)
                    : new PureBuilder(this, art, false);
        }

        if (Builder.isEmbedded(type.getExplicitClassFormat())) {
            return new PureBuilder(this, art, true);
        }

        if (type.isJitAnnotatedRef(this)) {
            return new RefBuilder(this, art);
        }

        if (type.isA(pool.typeModule())) {
            // it's definitely not Module.x, since this is not the native TypeSystem
            assert !type.equals(pool.typeModule());
            return new ModuleBuilder(this, art);
        }

        if (type.isA(pool.typePackage())) {
            // it's definitely not Package.x, since this is not the native TypeSystem
            assert !type.equals(pool.typeModule());
            return new PackageBuilder(this, art);
        }

        if (art.shape == ClassfileShape.Enum) {
            return new EnumerationBuilder(this, art);
        }

        if (type.isEnum()) {
            return new EnumBuilder(this, art);
        }

        if (type.isEnumValue()) {
            return new EnumValueBuilder(this, art);
        }

        if (type.isA(pool.typeException())) {
            // the root Exception class is handled by the NativeTypeSystem
            assert !type.equals(pool.typeException());
            return new ExceptionBuilder(this, art);
        }

        if (type.isA(pool.typeClass())) {
            TypeConstant publicType = type.getParamType(0);
            if (publicType.isEnumValue()) {
                return new EnumerationBuilder(this, art);
            } else {
                System.err.println("Missing class builder " + type.getValueString());
            }
        }

        // an Ecstasy virtual-child interface is already a Java interface and uses CommonBuilder
        return type.isVirtualChildClass()
                ? new VirtualChildBuilder(this, art)
                : new CommonBuilder(this, art);
    }

    /**
     * @return the name reserved by the JIT for the specified method or {@code null} if the JIT
     *         has no reserved name for the method
     */
    public String findReservedJitName(MethodConstant methodId) {
        IdentityConstant classId   = methodId.getNamespace();
        TypeConstant     classType = classId.getType();

        return classType.isSingleUnderlyingClass(true)
                ? findOwnerLoader(classType).findReservedJitName(classId, methodId)
                : null;
    }

    /**
     * @return the name reserved by the JIT for the specified method on {@code className} or
     *         {@code null} if no name is reserved
     */
    public String findReservedJitName(String className, TypeConstant type, MethodConstant methodId) {
        return null;
    }

    /**
     * Jit class shapes.
     */
    public enum ClassfileShape {
        Class    ("" + CLASS ), // class of class
        Pure     ("" + PURE  ), // interface
        Funky    ("" + FUNKY ), // static-function or instantiator interface
        Proxy    ("" + PROXY ),
        Duck     ("" + DUCK  ),
        Enum     ("" + ENUM  ),
        Mask     ("" + MASK  ),
        NoMod    ("" + NO_MOD), // take ClassFile bytes "as is"
        Future   ("" + FUTURE),
        Exception("" + EXCEPT), // Java RuntimeException "entangled" with the Ecstasy Exception
        Impl     (""),          // Implementation: this needs to be the last enumerated shape
        ;

        ClassfileShape(String prefix) {
            this.prefix = prefix;
        }

        public final String prefix;
    }

    /**
     * Jit artifacts.
     */
    public record Artifact(
            TypeConstant   type,
            ClassStructure clz,
            ClassfileShape shape,
            String         className,
            ClassDesc      CD) {
        public Artifact(
                TypeConstant   type,
                ClassStructure clz,
                ClassfileShape shape,
                String         className) {
            this(type, clz, shape, className, ClassDesc.of(className));
        }
    }

    /**
     * @param module  the Ecstasy ModuleStructure that will contain the class
     * @param prefix  the module portion of the Java classname, e.g. "org.xtclang.ecstasy."
     * @param suffix  the name of the Java class within the module, e.g. "Freezable"
     *
     * @return the corresponding Artifact
     */
    public Artifact deduceArtifact(ModuleStructure module, String prefix, String suffix) {
        String className = prefix + suffix;
        if (suffix.equals(MODULE)) {
            return new Artifact(module.getNormalizedType(), module, ClassfileShape.Impl, className);
        }

        ClassfileShape shape    = ClassfileShape.Impl;
        int            simpleIx = max(suffix.lastIndexOf('.'), suffix.lastIndexOf('$'));
        String         simple   = suffix.substring(simpleIx + 1);
        if (simple.length() > 1) {
            for (ClassfileShape sh : ClassfileShape.values()) {
                if (sh.prefix.isEmpty() || simple.startsWith(sh.prefix)) {
                    // all suffixes except Impl are of the length 2
                    String pkg = simpleIx < 0 ? "" : suffix.substring(0, simpleIx + 1);
                    suffix = pkg + simple.substring(sh.prefix.length());
                    shape  = sh;
                    break;
                }
            }
        }

        int id = getJitSuffix(suffix);
        if (id >= 0) {
            // the final suffix identifies the complete type, including any nested class path,
            // e.g. org.xtclang.ecstasy.numbers.Number$compare$Family$UIntegerꖛ7503
            Constant constant = pool().getConstant(id);
            if (constant instanceof TypeConstant type) {
                if (type instanceof PropertyClassTypeConstant propType) {
                    ClassStructure struct = (ClassStructure) propType.getParentType().
                                            getSingleUnderlyingClass(true).getComponent();
                    PropertyInfo prop = propType.getPropertyInfo();
                    if (prop.isConstant()) {
                        // use the native Ref composition; retain the property's class name
                        assert AnnotationHelper.hasRuntimeAnnotations(prop.getRefAnnotations());

                        propType = propType.asNativeRebase();
                    }
                    return new Artifact(propType, struct, shape, className);
                }

                // the type suffix identifies the class even when it is nested inside a method
                ClassStructure struct = (ClassStructure) type.getSingleUnderlyingClass(true).getComponent();
                if (struct.isParameterizedDeep() && !type.isParamsSpecified()) {
                    // the builder requires the formal type to compile a generic parameterized class;
                    // retain annotations so their constructors and methods are generated
                    type = type.adoptParameters(pool(), struct.getFormalType());
                }
                return new Artifact(type, struct, shape, className);
            } else {
                throw new IllegalArgumentException("Unsupported suffix: " + constant.toString());
            }
        }

        String sansParams = unparameterize(suffix);
        String xvmName    = unescapeJitName(sansParams).replace('$', '.');
        if (module.getChildByPath(xvmName) instanceof ClassStructure struct) {
            TypeConstant type = sansParams.equals(suffix) // those can differ only for native names
                    ? struct.getFormalType()
                    : ((NativeTypeSystem) this).computeType(module, suffix);
            return new Artifact(type, struct, shape, className);
        }
        return null;
    }

    /**
     * Determine if the specified JIT name is an `Enumeration` class.
     *
     * @param name  a JIT class name
     *
     * @return true iff the name specifies an `Enumeration` class
     */
    public static boolean isEnumerationClass(String name) {
        assert !name.isEmpty();

        // enumeration class could be an inner class
        return name.codePointAt(name.lastIndexOf('$') + 1) == ENUM || name.equals("Enumeration");
    }

    /**
     * Build a class name for the `Enumeration` class of the specific already-escaped `Enum` class
     * name.
     *
     * @param name  the JIT name of the `Enum` class
     *
     * @return the JIT name of the `Enumeration` class
     */
    public static String enumerationClass(String name) {
        return flavorClassName(name, ENUM);
    }

    /**
     * Build a class name for the `Class` class of the specific already-escaped class name.
     *
     * @param name  the JIT name of the class
     *
     * @return the JIT name of the `Class` class
     */
    public static String classOfClass(String name) {
        return flavorClassName(name, CLASS);
    }

    /**
     * Build the name of an interface that exposes static abstract functions or instantiators
     * as instance methods on the class-of-class. Instantiators support virtual children and
     * generic classes whose specialization is selected at runtime.
     *
     * @param name  the JIT name of the class or interface
     *
     * @return the JIT name of the `Funky` interface
     */
    public static String funkyInterface(String name) {
        return flavorClassName(name, FUNKY);
    }

    /**
     * Build the callable interface name for an already-escaped implementation class name.
     *
     * @param name  the JIT name of the implementation class
     *
     * @return the JIT name of the callable interface
     */
    public static String pureInterface(String name) {
        return flavorClassName(name, PURE);
    }

    private static String flavorClassName(String name, char flavor) {
        int offset = max(name.lastIndexOf('.'), name.lastIndexOf('$')) + 1;
        return new StringBuilder(name.length() + ENUM > 0xFFFF ? 2 : 1)
                .append(name, 0, offset)
                .appendCodePoint(flavor)
                .append(name, offset, name.length())
                .toString();
    }

    /**
     * @param name         a class or package name to be used as part of a Java ClassFile
     * @param checkPrefix  true iff the leading character of each class segment must be checked for
     *                     a reserved JIT prefix
     *
     * @return the passed in name but with any special characters (reserved by the JIT) escaped and
     *         the internal suffix marker replaced by {@link #HASH}
     */
    public static String escapeJitName(String name, boolean checkPrefix) {
        StringBuilder buf        = null;
        int           classStart = checkPrefix ? name.lastIndexOf('.') + 1 : -1;
        for (int index = 0, size = name.length(); index < size; index = name.offsetByCodePoints(index, 1)) {
            int ch = name.codePointAt(index);
            if (checkPrefix && ch == '$') {
                // nested class segments also need prefix escaping, e.g. Outer$entry -> Outer$\entry
                classStart = index + 1;
            }
            if (ch >= MIN_ESC || index == classStart) {
                switch (ch) {
                case ESC:
                case CLASS, PURE, FUNKY, PROXY, DUCK, MASK, NO_MOD, FUTURE, ENUM, EXCEPT, RESERVED:
                case HASH, DOT, OR, ADD, SUB, QUESTION, BANG, AT, SPACE, COMMA:
                case L_PAREN, R_PAREN, L_ANGLE, R_ANGLE:
                    if (buf == null) {
                        buf = new StringBuilder(size + 8).append(name, 0, index);
                    }
                    buf.appendCodePoint(ESC);
                }
            }
            if (buf != null) {
                buf.appendCodePoint(ch);
            }
        }
        return (buf == null ? name : buf.toString()).replace(HASH_MARKER, HASH_STRING);
    }

    /**
     * Remove non-nested type arguments from a JIT name, e.g. {@code RangeᐸInt64ᐳ$Iterator}
     * becomes {@code Range$Iterator}.
     */
    public static String unparameterize(String name) {
        if (name.indexOf(L_ANGLE) < 0) {
            return name;
        }

        StringBuilder buf      = new StringBuilder(name.length());
        boolean       escaped  = false;
        boolean       inParams = false;
        for (int i = 0; i < name.length(); i = name.offsetByCodePoints(i, 1)) {
            int ch = name.codePointAt(i);
            if (!escaped && ch == L_ANGLE) {
                inParams = true;
            } else if (inParams && !escaped && ch == R_ANGLE) {
                inParams = false;
            } else if (!inParams) {
                buf.appendCodePoint(ch);
            }
            escaped = ch == ESC && !escaped;
        }
        return buf.toString();
    }

    /**
     * @param name  a previously escaped JIT name
     *
     * @return the original unescaped name
     */
    public static String unescapeJitName(String name) {
        StringBuilder buf     = null;
        boolean       escaped = false;
        for (int index = 0, size = name.length(); index < size; index = name.offsetByCodePoints(index, 1)) {
            int ch = name.codePointAt(index);
            if (ch == ESC && !escaped) {
                if (buf == null) {
                    buf = new StringBuilder(size).append(name, 0, index);
                }
                escaped = true;
            } else if (buf != null) {
                buf.appendCodePoint(ch);
                escaped = false;
            }
        }
        return buf == null ? name : buf.toString();
    }

    /**
     * Append a constant-id suffix at the end, replacing the existing suffix while retaining nested
     * class paths. The name must contain at most one internal suffix marker.
     *
     * @param name  the non-null unescaped class name to update
     * @param id    the new non-negative constant id
     *
     * @return the non-null StringBuilder that was passed in
     *
     * @throws IllegalArgumentException if the name contains more than one internal suffix marker
     */
    public static StringBuilder appendJitSuffix(StringBuilder name, int id) {
        assert id >= 0;
        int start = name.indexOf(HASH_MARKER);
        if (start >= 0) {
            if (start != name.lastIndexOf(HASH_MARKER)) {
                throw new IllegalArgumentException("Multiple suffix markers in class name: " + name);
            }
            int end = start + 1;
            while (end < name.length() && name.charAt(end) >= '0' && name.charAt(end) <= '9') {
                end++;
            }
            name.delete(start, end);
        }
        return name.append(HASH_MARKER).append(id);
    }

    /**
     * Find the final generated suffix, ignoring an escaped marker in a user-supplied name.
     *
     * @param name  the non-null escaped class name
     *
     * @return the index of the unescaped suffix marker, or -1 if absent
     */
    public static int findJitSuffix(String name) {
        int     suffix  = name.lastIndexOf(HASH);
        boolean escaped = false;
        for (int index = suffix; index > 0 && name.codePointBefore(index) == ESC;
                index -= Character.charCount(ESC)) {
            escaped = !escaped;
        }
        return escaped ? -1 : suffix;
    }

    /**
     * Determine if a suffix exists in the name, and if it does, return its value.
     *
     * @param name  the non-null name that may or may not contain a suffix
     *
     * @return the suffix value, or -1 to indicate no suffix
     */
    public static int getJitSuffix(String name) {
        int start = findJitSuffix(name);
        if (start < 0) {
            return -1;
        }

        int end = start + 1;
        int len = name.length();
        int id  = 0;
        while (end < len && isDigit(name.charAt(end))) {
            id = id * 10 + digitValue(name.charAt(end));
            ++end;
        }
        assert end > start + 1;
        return id;
    }

    /**
     * Add an identity suffix to the name.
     *
     * @param name  the non-null name to add a suffix to
     * @param id    the id to store in the suffix
     *
     * @return the name with the suffix as part of it; never null
     */
    public static String addJitSuffix(String name, int id) {
        assert id >= 0;
        return name + HASH + id;
    }

    /**
     * Determine if a suffix exists in the name, and if it does, remove it.
     *
     * @param name  the non-null name that may or may not contain a suffix
     *
     * @return the name without a suffix as part of it; never null
     */
    public static String removeJitSuffix(String name) {
        int start = findJitSuffix(name);
        if (start < 0) {
            return name;
        }

        int end = start + 1;
        int len = name.length();
        while (end < len && isDigit(name.charAt(end))) {
            ++end;
        }
        assert end > start + 1;

        String sansSuffix = name.substring(0, start);
        if (end < len) {
            sansSuffix += name.substring(end);
        }
        return sansSuffix;
    }
}
