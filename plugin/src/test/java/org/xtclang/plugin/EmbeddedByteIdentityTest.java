package org.xtclang.plugin;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * Compiles one small multi-project XTC build ATTACHED, then EMBEDDED in the same directory, and requires the same bytes
 * and the same file names for every module: ecstasy and mack from this repository's sources, then an import chain of
 * three modules, one with a resource directory and a stamped version, one whose task asks for a qualified output name,
 * which both modes give, as the command line's --qualify does, a module compiled with assertions off, a module whose
 * task gives the compiler's JVM a stack size and a system property, which a compile in the daemon does not take, two
 * modules of one task, one importing the other, which a forked compile compiles in one pass and EMBEDDED one after the other, and a
 * module that does not compile with its importer, which both modes refuse alike.
 */
@EnabledIfEnvironmentVariable(named = "RUN_INTEGRATION_TESTS", matches = "true",
    disabledReason = "Runs TestKit Gradle builds; enable with RUN_INTEGRATION_TESTS=true")
class EmbeddedByteIdentityTest {
    private static final List<String> PROJECTS = List.of("ecstasy", "alpha", "beta", "gamma", "delta", "epsilon", "zeta",
        "broken");

    // a Gradle home of its own: these tests expect Gradle to use the same daemon again, which no other class may occupy
    private static final File GRADLE_HOME = new File("build/tmp/testkit/byte-identity").getAbsoluteFile();

    private static final Pattern DAEMON = Pattern.compile("Gradle daemon (\\d+)");
    private static final Pattern PROCESS = Pattern.compile("Using compiler process (\\d+) after");

    @TempDir
    Path project;

    @Test
    void embeddedCompilesAreByteIdenticalToForkedOnes() throws IOException {
        writeProject();

        final BuildResult attached = build("attached");
        final Map<String, byte[]> forked = modules();
        assertFalse(forked.isEmpty(), attached.getOutput());
        assertTrue(forked.keySet().containsAll(List.of("ecstasy/ecstasy.xtc", "ecstasy/mack.xtc", "alpha/Alpha.xtc",
            "beta/beta.examples.org.xtc", "gamma/Gamma.xtc", "delta/Delta.xtc", "epsilon/Epsilon.xtc", "zeta/Zeta.xtc",
            "zeta/ZetaUser.xtc")),
            forked.keySet().toString());
        assertTrue(attached.getOutput().contains(":broken:compileXtc FAILED"), attached.getOutput());

        for (final String dir : PROJECTS) {
            deleteTree(project.resolve(dir).resolve("build/xtc/main/lib"));
        }
        final BuildResult embedded = build("embedded", "-PxtcEmbeddedKeepBetweenBuilds=false");
        // every task compiles in the daemon, epsilon's too, whose jvmArgs only a forked compile takes, which the build
        // says once, without the arguments, which may hold secrets
        assertFalse(embedded.getOutput().contains("run ATTACHED instead"), embedded.getOutput());
        final var notTaken = "which does not take a task's jvmArgs: they configure a forked compile's JVM";
        assertEquals(1, embedded.getOutput().split(Pattern.quote(notTaken), -1).length - 1, embedded.getOutput());
        assertFalse(embedded.getOutput().contains("-Xss4m") || embedded.getOutput().contains("-Dxtc.debug"),
            embedded.getOutput());
        assertTrue(embedded.getOutput().contains(":broken:compileXtc FAILED"), embedded.getOutput());
        assertTrue(embedded.getOutput().contains("Broken: failed"), embedded.getOutput());
        assertTrue(embedded.getOutput().contains("BrokenUser: skipped, needs Broken"), embedded.getOutput());

        final Map<String, byte[]> inDaemon = modules();
        assertEquals(forked.keySet(), inDaemon.keySet());
        forked.forEach((module, bytes) -> assertArrayEquals(bytes, inDaemon.get(module), module));

        // two builds that keep, the default, both with the configuration that the build before them cached, which does not
        // hold the property: the second compiles in a process that the first one started, and both write the same modules
        final var processes = new ArrayList<Set<String>>();
        final var daemons = new HashSet<String>();
        for (int i = 0; i < 2; i++) {
            for (final String dir : PROJECTS) {
                deleteTree(project.resolve(dir).resolve("build/xtc/main/lib"));
            }
            final String output = build("embedded", "--info").getOutput();
            assertTrue(output.contains("Reusing configuration cache"), output);
            final var used = PROCESS.matcher(output).results().map(match -> match.group(1)).collect(Collectors.toSet());
            assertFalse(used.isEmpty(), output);
            DAEMON.matcher(output).results().map(match -> match.group(1)).forEach(daemons::add);
            assertFalse(output.contains("run ATTACHED instead"), output);
            processes.add(used);
            final Map<String, byte[]> modules = modules();
            assertEquals(forked.keySet(), modules.keySet());
            forked.forEach((module, bytes) -> assertArrayEquals(bytes, modules.get(module), module));
        }
        // each build uses one for most tasks, one for delta, without assertions, and one for epsilon's jvmArgs, and its
        // end leaves the one used last
        assertEquals(1, daemons.size(), "Gradle replaced the daemon between builds");
        final var shared = new HashSet<>(processes.getFirst());
        shared.retainAll(processes.getLast());
        assertEquals(1, shared.size(), processes::toString);

        // another mode, for which nothing is compiled again, and a process that cannot start, whose compile runs forked
        deleteTree(project.resolve("gamma/build/xtc/main/lib"));
        final String output = build("embedded", "-PxtcEmbeddedMaxHeap=1k").getOutput();
        // gamma and broken compile, and the build says once why both run forked
        final var instead = "EMBEDDED compiles run ATTACHED instead, where embeddedMaxHeap does not apply: The compiler process" +
            " ended with exit value 1";
        assertEquals(1, output.split(Pattern.quote(instead), -1).length - 1, output);
        assertArrayEquals(forked.get("gamma/Gamma.xtc"), modules().get("gamma/Gamma.xtc"));
        final String switched = build("attached").getOutput();
        for (final String dir : PROJECTS.subList(0, PROJECTS.size() - 1)) {
            assertTrue(switched.contains(":" + dir + ":compileXtc UP-TO-DATE"), switched);
        }
    }

    private BuildResult build(final String mode, final String... more) {
        return GradleRunner.create()
            .withProjectDir(project.toFile())
            .withTestKitDir(GRADLE_HOME)
            .withPluginClasspath()
            .withArguments(Stream.concat(Stream.of("compileXtc", "--continue", "-PxtcDefaultExecutionMode=" + mode,
                "--configuration-cache", "--configuration-cache-problems=fail", "--no-watch-fs", "--stacktrace"),
                Stream.of(more)).toList())
            .buildAndFail();
    }

    // each project's module files, by project and file name
    private Map<String, byte[]> modules() throws IOException {
        final var modules = new TreeMap<String, byte[]>();
        for (final String dir : PROJECTS) {
            final Path lib = project.resolve(dir).resolve("build/xtc/main/lib");
            if (Files.isDirectory(lib)) {
                try (Stream<Path> files = Files.list(lib)) {
                    for (final Path file : files.filter(path -> path.toString().endsWith(".xtc")).toList()) {
                        modules.put(dir + '/' + file.getFileName(), Files.readAllBytes(file));
                    }
                }
            }
        }
        return modules;
    }

    private void writeProject() throws IOException {
        final Path javatools;
        try (Stream<Path> jars = Files.list(Path.of(Objects.requireNonNull(EmbeddedByteIdentityTest.class
                .getResource("/embedded-runtime/javatools")).toURI()))) {
            javatools = jars.filter(path -> path.toString().endsWith(".jar")).findFirst().orElseThrow();
        } catch (final URISyntaxException e) {
            throw new IllegalStateException(e);
        }
        write("settings.gradle.kts", "rootProject.name = \"identity\"\ninclude(" + String.join(", ",
            PROJECTS.stream().map(name -> '"' + name + '"').toList()) + ")\n");
        // more than Gradle's default heap, as large builds want for EMBEDDED compiles; every mode gets the same daemon
        write("gradle.properties", "org.gradle.jvmargs=-Xmx1g -Dfile.encoding=UTF-8\n");
        write("build.gradle.kts", """
            subprojects {
                tasks.matching { it.name == "compileXtc" }.configureEach {
                    doFirst { println("Gradle daemon " + ProcessHandle.current().pid()) }
                }
            }
            """);

        project("ecstasy", javatools, List.of(), """
            sourceSets {
                main {
                    xtc {
                        srcDirs(%s)
                    }
                    resources {
                        srcDirs(%s)
                    }
                }
            }
            """.formatted(directories("embeddedIdentity.sources"), directories("embeddedIdentity.resources")));

        project("alpha", javatools, List.of("ecstasy"), """
            xtcCompile {
                xtcVersion = "1.2.3"
            }
            """);
        write("alpha/src/main/x/Alpha.x", """
            module Alpha {
                const Greeter(String name) {
                    String greet() {
                        return $./greeting.txt + name;
                    }
                }
            }
            """);
        write("alpha/src/main/resources/greeting.txt", "Hello, ");

        project("beta", javatools, List.of("ecstasy", "alpha"), """
            xtcCompile {
                qualifiedOutputName = true
            }
            """);
        write("beta/src/main/x/beta.x", """
            module beta.examples.org {
                package alpha import Alpha;

                String welcome(String name) {
                    return new alpha.Greeter(name).greet();
                }
            }
            """);

        project("gamma", javatools, List.of("ecstasy", "alpha", "beta"), "");
        write("gamma/src/main/x/Gamma.x", """
            module Gamma {
                package beta import beta.examples.org;

                void run() {
                    @Inject Console console;
                    console.print(beta.welcome("Gamma"));
                }
            }
            """);

        // assertions off, as enableAssertions = false gives a forked compile no -ea
        project("delta", javatools, List.of("ecstasy"), """
            xtcCompile {
                enableAssertions = false
            }
            """);
        write("delta/src/main/x/Delta.x", """
            module Delta {
                Int twice(Int n) {
                    assert n >= 0;
                    return n * 2;
                }
            }
            """);

        // a stack size and a system property for a forked compile's JVM, which neither changes what the compiler writes
        project("epsilon", javatools, List.of("ecstasy"), """
            xtcCompile {
                jvmArgs("-Xss4m", "-Dxtc.debug=true")
            }
            """);
        write("epsilon/src/main/x/Epsilon.x", """
            module Epsilon {
                String name() {
                    return "epsilon";
                }
            }
            """);

        // two modules of one task, one importing the other: a forked compile compiles them in one pass, EMBEDDED the
        // imported one first, and the other against what it compiled to
        project("zeta", javatools, List.of("ecstasy"), "");
        write("zeta/src/main/x/Zeta.x", """
            module Zeta {
                const Point(Int x, Int y) {
                    Point twice() = new Point(x * 2, y * 2);
                }
            }
            """);
        write("zeta/src/main/x/ZetaUser.x", """
            module ZetaUser {
                package zeta import Zeta;

                Int sum() {
                    zeta.Point p = new zeta.Point(1, 2).twice();
                    return p.x + p.y;
                }
            }
            """);

        project("broken", javatools, List.of("ecstasy"), "");
        write("broken/src/main/x/Broken.x", """
            module Broken {
                Int value() {
                    return "not a number";
                }
            }
            """);
        write("broken/src/main/x/BrokenUser.x", """
            module BrokenUser {
                package broken import Broken;

                Int twice() {
                    return broken.value() * 2;
                }
            }
            """);
    }

    private void project(final String name, final Path javatools, final List<String> modules, final String extra)
            throws IOException {
        final String dependencies = Stream.concat(
                Stream.of("    xdkJavaTools(files(\"" + slashes(javatools) + "\"))"),
                modules.stream().map(module -> "    xtcModule(project(\":" + module + "\"))"))
            .collect(Collectors.joining("\n"));
        write(name + "/build.gradle.kts", """
            plugins {
                id("org.xtclang.xtc-plugin")
            }

            version = "1.2.3"

            // the compiler is this repository's javatools, so the plugin extracts no XDK
            tasks.named("extractXdk") { enabled = false }

            dependencies {
            %s
            }

            %s
            """.formatted(dependencies, extra));
    }

    private void write(final String path, final String content) throws IOException {
        final Path file = project.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    // the directories of a path that the build gives in a system property, as a build script's arguments
    private static String directories(final String property) {
        return Stream.of(System.getProperty(property).split(Pattern.quote(File.pathSeparator)))
            .map(dir -> '"' + slashes(Path.of(dir)) + '"')
            .collect(Collectors.joining(", "));
    }

    private static String slashes(final Path path) {
        return path.toString().replace('\\', '/');
    }

    private static void deleteTree(final Path dir) throws IOException {
        if (Files.exists(dir)) {
            try (Stream<Path> paths = Files.walk(dir)) {
                for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }
}
