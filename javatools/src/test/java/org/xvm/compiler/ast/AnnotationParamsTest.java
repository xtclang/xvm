package org.xvm.compiler.ast;

import java.io.File;
import java.io.IOException;

import java.net.URISyntaxException;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.xvm.asm.Annotation;
import org.xvm.asm.ClassStructure;
import org.xvm.asm.Component;
import org.xvm.asm.Component.Composition;
import org.xvm.asm.Component.Contribution;
import org.xvm.asm.Constant;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Constants.Access;
import org.xvm.asm.ErrorList;
import org.xvm.asm.FileStructure;
import org.xvm.asm.MethodStructure;
import org.xvm.asm.ModuleRepository;
import org.xvm.asm.ModuleStructure;
import org.xvm.asm.MultiMethodStructure;

import org.xvm.asm.constants.TypeInfo;

import org.xvm.tool.Compiler;
import org.xvm.tool.Console;
import org.xvm.tool.LauncherOptions.CompilerOptions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The compiler puts an annotation into the structures before it resolves the annotation's
 * arguments, and an annotation whose hash is cached cannot take its resolved arguments in place.
 * Whether anything hashed an annotation before then, such as an assert, a tool's cache or the
 * compiler itself, must not change the compiled module: every structure that holds the annotation
 * ends up with the resolved one, which carries its arguments in order and the default ones.
 */
class AnnotationParamsTest {
    /**
     * A class, a property, a method and a parameter whose annotations leave an argument to its
     * default value; the compiler reorders the method's two, since {@code Produces} goes into an
     * {@code Endpoint}.
     */
    private static final String SOURCE = """
            module Defaults {
                annotation Endpoint(String template, Int version = 0)
                        into Method<Object>;

                annotation Produces(String type, Int weight = 1)
                        into Endpoint;

                annotation Bound(String name, Int order = 0)
                        into Parameter;

                annotation Tagged(String tag, Int level = 0)
                        into Class | Property;

                annotation Mixed(String note, Int rank = 0);

                @Tagged("api")
                @Mixed("api")
                class Api {
                    @Tagged("count")
                    Int count = 0;

                    @Endpoint("tasks")
                    @Produces("text")
                    String tasks(@Bound("id") Int id) = "";
                }
            }
            """;

    /**
     * A class that extends an annotated class declared after it. The compiler builds the
     * subclass's type info, which hashes the base's annotation, before it validates the
     * annotation, which names its arguments out of order and leaves one to its default. The base
     * extends a class of its own, so that the validation of its annotations doesn't rebuild the
     * type infos built from it, as it does for a class whose only contribution is the annotation.
     */
    private static final String SUBCLASS_FIRST = """
            module Ordered {
                annotation Tag(String name, String value, Int level = 0);

                class Derived(Int n) extends Base(n) {}

                @Tag(value="chosen", name="cfg")
                class Base(Int n) extends Root {}

                class Root {}
            }
            """;

    @TempDir
    Path work;

    @Test
    void anEarlyHashLeavesTheCompiledModuleTheSame() throws IOException, URISyntaxException {
        byte[] plain  = compile(false);
        byte[] hashed = compile(true);

        File            file   = work.resolve("hashed").resolve("Defaults.xtc").toFile();
        ModuleStructure module = new FileStructure(file).getModule();
        ConstantPool    pool   = module.getConstantPool();
        ClassStructure  api    = (ClassStructure) module.getChild("Api");
        MethodStructure tasks  = ((MultiMethodStructure) api.getChild("tasks")).methods()
                .iterator().next();

        List<Annotation> annos = new ArrayList<>(annotations(api));
        annos.addAll(annotations(api.getChild("count")));
        annos.addAll(List.of(tasks.getAnnotations()));
        annos.addAll(List.of(tasks.getParam(0).getAnnotations()));
        assertEquals(6, annos.size(), annos::toString);

        // each annotation leaves its second argument to its default value
        List<String> lacking = annos.stream()
                .filter(anno -> anno.getParams().length != 2
                        || !anno.getParams()[1].equals(pool.valDefault()))
                .map(Annotation::getValueString)
                .toList();
        assertEquals(List.of(), lacking, "annotations without their default argument");

        assertArrayEquals(plain, hashed, "hashing the annotations early changed the module");
    }

    @Test
    void aSubclassDeclaredFirstLeavesTheBaseItsArgumentsInOrder() throws IOException, URISyntaxException {
        Path out      = work.resolve("ordered");
        var  compiler = run("Ordered", SUBCLASS_FIRST, out, false);

        ModuleStructure  module = new FileStructure(out.resolve("Ordered.xtc").toFile()).getModule();
        ConstantPool     pool   = module.getConstantPool();
        List<Annotation> tags   = annotations(module.getChild("Base"));
        assertEquals(1, tags.size(), tags::toString);
        Annotation tag = tags.getFirst();
        assertEquals(List.of(pool.ensureStringConstant("cfg"), pool.ensureStringConstant("chosen"),
                        pool.valDefault()),
                List.of(tag.getParams()), tag::getValueString);

        // the subclass's type info, which hashed the annotation, holds the same arguments once the
        // compiler has validated the module
        List<Annotation> inherited = compiler.typeInfoAnnotations.get("Derived").stream()
                .filter(anno -> anno.getValueString().contains(":Tag("))
                .toList();
        assertEquals(1, inherited.size(), inherited::toString);
        assertEquals(arguments(tag), arguments(inherited.getFirst()), inherited.getFirst()::getValueString);
    }

    /**
     * Compile the source, hashing its annotations between name resolution and validation if asked.
     *
     * @return the bytes of the module that the compiler wrote
     */
    private byte[] compile(boolean hash) throws IOException, URISyntaxException {
        Path out      = work.resolve(hash ? "hashed" : "plain");
        var  compiler = run("Defaults", SOURCE, out, hash);
        if (hash) {
            assertEquals(6, compiler.cache.size(), () -> "hashed " + compiler.cache);
        }
        return Files.readAllBytes(out.resolve("Defaults.xtc"));
    }

    /**
     * Compile the source of the named module into the given directory, hashing its annotations
     * between name resolution and validation if asked.
     *
     * @return the compiler, which has run
     */
    private HashingCompiler run(String module, String text, Path out, boolean hash)
            throws IOException, URISyntaxException {
        var modules = AnnotationParamsTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");

        Path source = work.resolve(module + ".x");
        Files.writeString(source, text);

        var options = CompilerOptions.builder()
                .addModulePath(new File(modules.toURI()))
                .setOutputLocation(out)
                .addInputFile(source.toFile())
                .build();
        var compiler = new HashingCompiler(options, module, hash);
        assertEquals(0, compiler.run());
        return compiler;
    }

    private static List<String> arguments(Annotation anno) {
        return Arrays.stream(anno.getParams()).map(Constant::getValueString).toList();
    }

    private static List<Annotation> annotations(Component component) {
        return component.getContributionsAsList().stream()
                .filter(contrib -> contrib.getComposition() == Composition.Annotation)
                .map(Contribution::getAnnotation)
                .toList();
    }

    /**
     * A compiler that, once it has resolved the names, puts every annotation of the module that it
     * compiles into a set, which hashes them before the compiler validates them, as a tool's cache
     * would.
     */
    private static final class HashingCompiler
            extends Compiler {
        final String          module;
        final boolean         hash;
        final Set<Annotation> cache = new HashSet<>();

        /**
         * The annotations that the private type info of each class of the module holds once the
         * compiler has validated the module, by class name.
         */
        final Map<String, List<Annotation>> typeInfoAnnotations = new HashMap<>();

        ModuleRepository repoLib;

        HashingCompiler(CompilerOptions options, String module, boolean hash) {
            super(options, new Console() {}, new ErrorList());
            this.module = module;
            this.hash   = hash;
        }

        @Override
        protected void injectNativeTurtle(ModuleRepository repoLib) {
            // the compiler injects the turtle after it resolves the names and before it validates
            super.injectNativeTurtle(repoLib);
            this.repoLib = repoLib;
            if (hash) {
                cacheAnnotations(extractBuildRepo(repoLib).loadModule(module));
            }
        }

        @Override
        protected void generateCode(List<org.xvm.compiler.Compiler> compilers) {
            // the compiler generates the code once it has validated the module
            ModuleStructure structure = extractBuildRepo(repoLib).loadModule(module);
            ConstantPool    pool      = structure.getConstantPool();
            for (Component child : structure.children()) {
                if (child instanceof ClassStructure clz) {
                    TypeInfo info = pool.ensureAccessTypeConstant(clz.getFormalType(), Access.PRIVATE)
                            .ensureTypeInfo();
                    List<Annotation> annos = new ArrayList<>(List.of(info.getClassAnnotations()));
                    annos.addAll(List.of(info.getMixinAnnotations()));
                    typeInfoAnnotations.put(clz.getName(), annos);
                }
            }
            super.generateCode(compilers);
        }

        private void cacheAnnotations(Component component) {
            cache.addAll(annotations(component));
            if (component instanceof MethodStructure method) {
                cache.addAll(List.of(method.getAnnotations()));
                Arrays.stream(method.getParamArray())
                        .forEach(param -> cache.addAll(List.of(param.getAnnotations())));
            }
            component.children().forEach(this::cacheAnnotations);
        }
    }
}
