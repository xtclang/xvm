package org.xvm.xdk;

import java.io.File;
import java.io.IOException;

import java.nio.file.Files;

import java.util.List;
import java.util.Map;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import org.xvm.api.ModuleCompiler;
import org.xvm.api.ModuleSet;
import org.xvm.api.ModuleSet.SourceModule;
import org.xvm.api.ModuleSetBuild;
import org.xvm.api.ModuleSetBuild.Naming;
import org.xvm.api.ModuleSetBuild.Outcome;

import org.xvm.asm.ErrorList;
import org.xvm.asm.Version;

import org.xvm.compiler.BuildRepository;

import org.xvm.testing.IntegrationTest;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compiles all of the XDK's modules in one {@link ModuleCompiler#compileModuleSet} call, with no
 * compiled module to link against, and compares each module file with the one that the build wrote,
 * where each library compiles on its own.
 *
 * <p>The build passes the source and resource directories, the compiled modules and their version as
 * system properties.
 */
@IntegrationTest
class XdkInOneCallTest {
    @Test
    void theModulesAreThoseThatTheBuildWrites() throws IOException {
        Map<String, File> expected = filesIn("xdk.test.modules", ".xtc");
        assertFalse(expected.isEmpty());

        ErrorList          errs      = new ErrorList(100);
        List<File>         resources = dirs("xdk.test.resources").toList();
        List<SourceModule> sources   = filesIn("xdk.test.sources", ".x").values().stream()
                .map(source -> SourceModule.of(source, resources, errs))
                .toList();
        ModuleSetBuild build = new ModuleCompiler(new BuildRepository()).compileModuleSet(
                new ModuleSet(sources, null, ModuleSet.Options.DEFAULT
                        .withVersion(new Version(System.getProperty("xdk.test.version")))));
        assertTrue(build.succeeded(), () -> errs.getErrors().toString());

        Map<String, Outcome> actual = build.outcomes().stream()
                .collect(toMap(outcome -> outcome.fileName(Naming.SOURCE_FILE), identity()));
        assertEquals(expected.keySet(), actual.keySet());
        assertAll(expected.entrySet().stream().map(module -> () ->
                assertArrayEquals(Files.readAllBytes(module.getValue().toPath()),
                        actual.get(module.getKey()).file().bytes(), module.getKey())));
    }

    /**
     * @return the files right in the directories that the property lists, by name
     */
    private static Map<String, File> filesIn(String property, String extension) {
        return dirs(property)
                .flatMap(dir -> Stream.of(dir.listFiles((_, name) -> name.endsWith(extension))))
                .collect(toMap(File::getName, identity()));
    }

    private static Stream<File> dirs(String property) {
        return Stream.of(System.getProperty(property).split(File.pathSeparator)).map(File::new);
    }
}
