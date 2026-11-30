package org.xvm.tool;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.File;
import java.io.UncheckedIOException;

import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code xtc build} writes the same bytes whether or not the JVM runs with assertions: an assert
 * must never change what the compiler does.
 */
class CompilerAssertionStatusTest {
    /**
     * A method whose two annotations the compiler reorders, since {@code Produces} goes into an
     * {@code Endpoint}, and whose {@code Endpoint} leaves a parameter to its default value.
     */
    private static final String SOURCE = """
            module Reordered {
                annotation Endpoint(String template = "", Int version = 0)
                        into Method<Object>;

                annotation Produces(String type)
                        into Endpoint;

                class Api {
                    @Endpoint("tasks")
                    @Produces("text")
                    String tasks() = "";
                }
            }
            """;

    @TempDir
    Path work;

    @Test
    void assertionsDoNotChangeTheCompiledModule() throws Exception {
        Path source = work.resolve("Reordered.x");
        Files.writeString(source, SOURCE);

        assertArrayEquals(compile(source, true), compile(source, false));
    }

    /**
     * Compile the source in a class loader of its own over the test's class path, so that the
     * specified assertion status holds for all of javatools' classes, whatever the test JVM's
     * options are.
     *
     * @return the bytes of the module that {@code xtc build} wrote
     */
    private byte[] compile(Path source, boolean fAssertions) throws Exception {
        var modules = CompilerAssertionStatusTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");

        Path     out  = Files.createTempDirectory(work, fAssertions ? "ea" : "da");
        String[] args = {Launcher.CMD_BUILD, "-L", new File(modules.toURI()).getPath(),
                "-o", out.toString(), source.toString()};

        try (var loader = new URLClassLoader(classPath(), ClassLoader.getPlatformClassLoader())) {
            // set before any class loads, since a class takes its assertion status when it loads
            loader.clearAssertionStatus();
            loader.setDefaultAssertionStatus(fAssertions);

            Class<?> launcher = Class.forName(Launcher.class.getName(), true, loader);
            assertEquals(fAssertions, launcher.desiredAssertionStatus());
            assertEquals(0, launcher.getMethod("launch", String[].class).invoke(null, (Object) args));
        }
        return Files.readAllBytes(out.resolve("Reordered.xtc"));
    }

    /**
     * @return the test's class path, which holds javatools' classes and everything they need
     */
    private static URL[] classPath() {
        return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(CompilerAssertionStatusTest::toUrl)
                .toArray(URL[]::new);
    }

    private static URL toUrl(String path) {
        try {
            return Path.of(path).toUri().toURL();
        } catch (MalformedURLException e) {
            throw new UncheckedIOException(e);
        }
    }
}
