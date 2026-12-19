package org.xvm.asm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;

import java.lang.reflect.Field;

import java.net.URISyntaxException;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.junit.jupiter.api.Test;

import org.xvm.api.ModuleCompiler;
import org.xvm.api.XdkModules;

import org.xvm.asm.constants.TypeConstant;

/**
 * A copy of a module, as a compilation makes of each module that it links, keeps the state that
 * using it changes to itself. The module it was copied from, which other compilations copy too, is
 * not written to.
 */
class CopiedModuleTest {
    private static final String SHAPES = """
            module Shapes {
                interface Shape {
                    Int area();
                }

                const Square(Int side)
                        implements Shape {
                    @Override
                    Int area() = side * side;
                }

                Int run() {
                    Shape[] shapes = [new Square(2), new Square(3)];
                    return shapes.filter(shape -> shape.area() > 4).size;
                }
            }
            """;

    private static final String COUNTS = """
            module Counts {
                service Tally {
                    private Map<String, Int> counts = new HashMap();

                    void add(String word) {
                        counts.put(word, counts.getOrDefault(word, 0) + 1);
                    }
                }

                void run() {
                    Tally tally = new Tally();
                    for (String word : "a b a".split(' ')) {
                        tally.add(word);
                    }
                }
            }
            """;

    /**
     * Copying a constant to another pool clones it shallowly. A type's count of nested TypeInfo
     * rebuilds was one object for the repository's type and every copy of it, so compilations over
     * one core repository that rebuilt the same type at the same time counted each other's
     * rebuilds, and refused theirs as an "infinite loop".
     */
    @Test
    void twoCompilationsCopiesOfTheCoreTypesShareNoRebuildCount() throws Exception {
        var core   = new DirRepository(modules(), true, XdkModules.FAIL_ON_UNREADABLE);
        var first  = rebuildCounts(compile(core, SHAPES));
        var second = rebuildCounts(compile(core, COUNTS));
        assertTrue(first.size() > 1000, () -> "the core types of a compilation: " + first.size());
        first.retainAll(second);
        assertTrue(first.isEmpty(), () -> first.size() + " rebuild counts are shared");
    }

    /**
     * A method's source text becomes lines in its constant pool when the module is written. A copy
     * of a method kept a source that belonged to the method it was copied from, so writing a copy
     * of a module whose sources were not written yet added the copy's lines to the original's pool,
     * which other compilations may be reading.
     */
    @Test
    void writingACopyOfAModuleAddsNothingToTheOriginalsPool() throws Exception {
        var module = compile(new DirRepository(modules(), true, XdkModules.FAIL_ON_UNREADABLE), SHAPES);
        // a source that is not written yet, as the compiler gives a method as it compiles it
        var run = module.findMethod("run", method -> true);
        assertNotNull(run, "the module's run method");
        run.configureSource("return 2;", 0);
        var pool   = module.getFileStructure().getConstantPool();
        int before = pool.size();

        new FileStructure(module, false).writeTo(new ByteArrayOutputStream());

        assertEquals(before, pool.size(), "constants in the original's pool");
    }

    private static ModuleStructure compile(ModuleRepository core, String source) {
        var errs   = new ErrorList(25);
        var module = new ModuleCompiler(core).compile(source, null, errs);
        assertNotNull(module, errs::toString);
        return module;
    }

    /**
     * @return the rebuild counts of the types in the compilation's copy of the Ecstasy module
     */
    private static Set<Object> rebuildCounts(ModuleStructure module) throws ReflectiveOperationException {
        var fingerprint = (ModuleStructure) module.getFileStructure().getChild(Constants.ECSTASY_MODULE);
        var copy        = fingerprint.getFingerprintOrigin();
        assertNotNull(copy, "the compilation's copy of the Ecstasy module");
        Field count = TypeConstant.class.getDeclaredField("m_cRecursiveDepth");
        count.setAccessible(true);
        Set<Object> counts = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var constant : copy.getConstantPool().getConstants()) {
            if (constant instanceof TypeConstant type) {
                counts.add(count.get(type));
            }
        }
        return counts;
    }

    private static File modules() throws URISyntaxException {
        var modules = CopiedModuleTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
        return new File(modules.toURI());
    }
}
