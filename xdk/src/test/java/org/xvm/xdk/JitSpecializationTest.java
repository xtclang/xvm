package org.xvm.xdk;

import java.io.File;

import org.junit.jupiter.api.Test;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.DirRepository;
import org.xvm.asm.LinkedRepository;

import org.xvm.asm.constants.JitInfo;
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

            // the omitted Result bound depends on the L2 specialization of Key
            TypeConstant collector = pool.ensureParameterizedTypeConstant(
                    pool.ensureEcstasyTypeConstant("maps.MapCollector"), integer, object);
            assert collector.getJitType(ts).equals(collector.normalizeParameters())
                    : collector.getJitType(ts);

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

