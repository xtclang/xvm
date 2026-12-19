package org.xvm.xdk;

import java.io.File;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.DirRepository;
import org.xvm.asm.LinkedRepository;

import org.xvm.asm.constants.JitInfo;
import org.xvm.asm.constants.JitSpecializationGraph;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.TypeSystem;
import org.xvm.javajit.Xvm;

import org.xvm.util.Auto;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Check the JVM interface hierarchy independently of the descriptors used at call sites.
 */
public class JitSpecializationTest {
    @Test
    public void specializationInterfaces()
            throws Exception {
        // The JIT locates its native bridge beside javatools.jar in the installed XDK.
        File java    = new File(System.getProperty("java.home"), "bin/java");
        File classes = new File(getClass().getProtectionDomain().getCodeSource()
                .getLocation().toURI());
        String path  = "build/install/xdk/javatools/javatools.jar" + File.pathSeparator + classes;
        Process test = new ProcessBuilder(java.getPath(), "-ea", "-cp", path, getClass().getName())
                .inheritIO().start();
        assertEquals(0, test.waitFor());
    }

    public static void main(String[] args)
            throws ClassNotFoundException {
        File         xdk  = new File("build/install/xdk");
        Xvm          xvm  = new Xvm(new LinkedRepository(
                new DirRepository(new File(xdk, "lib"), true),
                new DirRepository(new File(xdk, "javatools"), true)));
        TypeSystem   ts   = xvm.nativeTypeSystem;
        ConstantPool pool = xvm.ecstasyPool;

        try (Auto ignored = ConstantPool.withPool(pool)) {
            TypeConstant integer = pool.typeInt64();
            TypeConstant object  = pool.typeObject();
            TypeConstant string  = pool.typeString();

            checkSpecializationGraph(ts, pool);

            TypeConstant ints    = pool.ensureArrayType(integer);
            TypeConstant whole   = pool.ensureArrayType(pool.typeIntNumber());
            TypeConstant numbers = pool.ensureArrayType(pool.typeNumber());
            assertExtends(ts, ints, whole);
            assertExtends(ts, whole, numbers);
            assert loadInterface(ts, numbers).isAssignableFrom(
                    ts.loader.loadClass(ints.getJitImplName(ts)));

            assertExtends(ts, pool.ensureParameterizedTypeConstant(pool.typeList(), integer),
                    pool.ensureParameterizedTypeConstant(pool.typeList(), object));

            TypeConstant map  = pool.ensureEcstasyTypeConstant("maps.ListMap");
            TypeConstant both = pool.ensureParameterizedTypeConstant(map, string, string);
            assertExtends(ts, both, pool.ensureParameterizedTypeConstant(map, string, object));
            assertExtends(ts, both,
                    pool.ensureParameterizedTypeConstant(map, object.freeze(), string));

            // ListMap.Values specializes on Shareable even when ListMap itself does not
            TypeConstant mapString = pool.ensureParameterizedTypeConstant(map, object, string);
            TypeConstant mapInt    = pool.ensureParameterizedTypeConstant(map, object, integer);
            TypeConstant typeL1    = mapString.getCanonicalType();
            assert mapString.getJitType(ts).equals(typeL1) : mapString.getJitType(ts);
            assert mapInt.getCanonicalType().equals(typeL1);
            assert mapInt.getJitType(ts).equals(mapInt) : mapInt.getJitType(ts);
            TypeConstant values = pool.ensureVirtualChildTypeConstant(mapInt, "Values");
            TypeConstant wider  = pool.ensureVirtualChildTypeConstant(typeL1, "Values");
            assert values.isJitL1Specializable(ts);
            assert values.jitHasCenterColumn(ts);
            assert values.isJitPrimitiveL2Specialized(ts);
            assert !wider.isJitPrimitiveL2Specialized(ts);
            assert values.ensureJitInfo(ts).specialization().supertypes().equals(Set.of(wider));
            assert wider.ensureJitInfo(ts).specialization().subtypes().contains(values);

            // the omitted Result bound depends on the L2 specialization of Key
            TypeConstant collector = pool.ensureParameterizedTypeConstant(
                    pool.ensureEcstasyTypeConstant("maps.MapCollector"), integer, object);
            assert collector.getJitType(ts).equals(collector.normalizeParameters())
                    : collector.getJitType(ts);
            JitSpecializationGraph.Node node = collector.ensureJitInfo(ts).specialization();
            assert node == collector.normalizeParameters().ensureJitInfo(ts).specialization();
            assert !node.isRoot();
            assert collector.jitUsesCenterColumn(ts);
            assert !collector.normalizeParameters().jitUsesCenterColumn(ts);
            assert node.supertypes().equals(Set.of(node.graph().root()));
            assert node.graph().root().ensureJitInfo(ts).specialization().subtypes()
                    .contains(collector.getJitType(ts));

            checkJitInfoSharing(ts, pool);
        }
    }

    private static void checkJitInfoSharing(TypeSystem ts, ConstantPool pool) {
        JitInfo strings = pool.ensureArrayType(pool.typeString()).ensureJitInfo(ts);
        JitInfo times   = pool.ensureArrayType(pool.typeTime()).ensureJitInfo(ts);
        assert strings == times;
        assert strings == strings.jitType().ensureJitInfo(ts);

        // Array<Element> and Object[] have the same representation but different constructors
        ClassStructure array   = (ClassStructure) pool.clzArray().getComponent();
        JitInfo        formal  = array.getFormalType().ensureJitInfo(ts);
        JitInfo        objects = pool.ensureArrayType(pool.typeObject()).ensureJitInfo(ts);
        assert formal.jitType() == objects.jitType();
        assert formal.specializationGraph() == objects.specializationGraph();
        assert formal.jicForm() == JitInfo.JICForm.Dynamic;
        assert objects.jicForm() == JitInfo.JICForm.Generic;

        // erasing a parameter from another module can change the owning loader
        ClassStructure builder = (ClassStructure) pool.getFileStructure()
                .getChild("json.xtclang.org").getChild("JsonArrayBuilder");
        TypeConstant builders = pool.ensureArrayType(builder.getIdentityConstant().getType());
        JitInfo      info     = builders.ensureJitInfo(ts);
        assert info.jitType() == objects.jitType();
        assert info.loader() == ts.findOwnerLoader(builders);
        assert info.loader() != objects.loader();
        assert info.specializationGraph() == objects.specializationGraph();
    }

    private static void checkSpecializationGraph(TypeSystem ts, ConstantPool pool) {
        // start in the middle, before any of the narrower classes have been requested
        TypeConstant numbers = pool.ensureArrayType(pool.typeNumber());
        TypeConstant whole   = pool.ensureArrayType(pool.typeIntNumber());
        TypeConstant ints    = pool.ensureArrayType(pool.typeInt64());
        JitInfo      info    = numbers.ensureJitInfo(ts);
        JitSpecializationGraph graph = info.specializationGraph();
        assert graph.root().equals(pool.ensureArrayType(pool.typeObject()));
        assert graph == pool.typeArray().ensureJitInfo(ts).specializationGraph();
        assert pool.typeArray().isJitL1Specializable(ts);
        assert graph.hasCentralClass();
        assert graph.root().ensureJitInfo(ts).specialization().isRoot();
        assert graph.root().jitUsesCenterColumn(ts);
        assert !numbers.jitUsesCenterColumn(ts);

        // an auto-narrowing return type, as in Array.insertAll
        TypeConstant self = pool.ensureThisTypeConstant(pool.clzArray(), null);
        assert pool.ensureParameterizedTypeConstant(self, pool.typeObject())
                .jitUsesCenterColumn(ts);
        assert !pool.ensureParameterizedTypeConstant(self, pool.typeInt64())
                .jitUsesCenterColumn(ts);

        assert !graph.root().jitUsesCentralInterface(ts);
        assert ints.jitHasCenterColumn(ts) && !ints.jitUsesCenterColumn(ts);
        assert info.specialization().hasMoreSpecializedForm();
        assert info.specialization().subtypes().equals(Set.of(whole, pool.ensureArrayType(
                pool.typeFPNumber())));
        assert whole.ensureJitInfo(ts).specialization().supertypes().equals(Set.of(numbers));
        assert ints.ensureJitInfo(ts).specialization().supertypes().equals(Set.of(whole));
        assert !ints.ensureJitInfo(ts).specialization().hasMoreSpecializedForm();

        // every edge must be reversible and every node must already be JIT canonical
        Set<TypeConstant> seen = new HashSet<>();
        ArrayDeque<TypeConstant> work = new ArrayDeque<>();
        work.add(graph.root());
        int l1 = 0;
        while (!work.isEmpty()) {
            TypeConstant type = work.removeFirst();
            if (!seen.add(type)) {
                continue;
            }
            JitInfo current = type.ensureJitInfo(ts);
            assert current.jitType().equals(type) : type;
            assert current.specializationGraph() == graph;
            JitSpecializationGraph.Node node = current.specialization();
            if (node.isL1Specialized()) {
                ++l1;
            }
            assert node.isL2Specialized() == type.getParamType(0).isJitPrimitive();
            for (TypeConstant sub : node.subtypes()) {
                assert sub.ensureJitInfo(ts).specialization().supertypes().contains(type) : sub;
                work.add(sub);
            }
            for (TypeConstant sup : node.supertypes()) {
                assert sup.ensureJitInfo(ts).specialization().subtypes().contains(type) : sup;
            }
        }
        assert l1 == 14 : l1;
        for (TypeConstant primitive : pool.getJitPrimitiveTypes()) {
            if (!primitive.isNullable()) {
                assert seen.contains(pool.ensureArrayType(primitive)) : primitive;
            }
        }

        TypeConstant integer = pool.typeInt64();
        TypeConstant object  = pool.typeObject();

        // HashMap continues HasherMap's specialization, so only its central interface exists
        TypeConstant hashMap = pool.ensureEcstasyTypeConstant("maps.HashMap");
        TypeConstant intKeys = pool.ensureParameterizedTypeConstant(hashMap, integer, object);
        assert !hashMap.ensureJitInfo(ts).specializationGraph().hasCentralClass();
        assert hashMap.jitUsesCentralInterface(ts);
        assert !intKeys.jitUsesCentralInterface(ts);
        assert pool.typeMap().jitUsesCentralInterface(ts);
        assert pool.typeMethod().jitUsesCentralInterface(ts);

        assert ints.isJitPrimitiveL2Specialized(ts);
        assert !pool.ensureArrayType(integer.ensureNullable()).isJitPrimitiveL2Specialized(ts);
        TypeConstant dates = pool.ensureArrayType(pool.typeDate());
        assert dates.isJitPrimitiveL2Specialized(ts);
        assert seen.contains(dates);

        // ByteArray.Element is constrained to Byte, but is not itself the Byte constant
        TypeConstant bytes = pool.ensureEcstasyTypeConstant("collections.arrays.ByteArray");
        ClassStructure clz = (ClassStructure) bytes.getSingleUnderlyingClass(true).getComponent();
        assert clz.getFormalType().isJitPrimitiveL2Specialized(ts);

        // only a primitive target counts, not a primitive inside the return tuple
        assert pool.typeMethod().jitHasCenterColumn(ts);
        assert !pool.buildMethodType(integer, TypeConstant.NO_TYPES).jitUsesCenterColumn(ts);
        assert !pool.typeFunction().jitHasCenterColumn(ts);
        assert pool.buildMethodType(integer, TypeConstant.NO_TYPES).isJitPrimitiveL2Specialized(ts);
        assert !pool.buildMethodType(object, TypeConstant.NO_TYPES, integer)
                .isJitPrimitiveL2Specialized(ts);

        JitInfo map = pool.ensureMapType(integer, integer).ensureJitInfo(ts);
        assert !map.jitType().isJitL1Specializable(ts);
        assert map.jitType().isJitL2Specializable(ts);
        assert !map.specializationGraph().isL1Specializable();
        assert map.specializationGraph().isL2Specializable();
        assert map.specialization().supertypes().equals(Set.of(
                pool.ensureMapType(integer, object), pool.ensureMapType(object, integer)));
        assert !object.ensureJitInfo(ts).specialization().hasMoreSpecializedForm();
    }

    private static void assertExtends(TypeSystem ts, TypeConstant sub, TypeConstant sup)
            throws ClassNotFoundException {
        Class<?> child  = loadInterface(ts, sub);
        Class<?> parent = loadInterface(ts, sup);
        assert parent.isAssignableFrom(child) : child + " must extend " + parent;
        assert !child.isAssignableFrom(parent) : parent + " must not extend " + child;
    }

    private static Class<?> loadInterface(TypeSystem ts, TypeConstant type)
            throws ClassNotFoundException {
        String   name = type.getJitImplName(ts);
        Class<?> clz  = ts.loader.loadClass(type.isInterfaceType()
                ? name
                : TypeSystem.pureInterface(name));
        assert clz.isInterface();
        return clz;
    }
}

