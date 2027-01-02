package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.xvm.testing.IntegrationTest;
import org.xvm.testing.Slow;

@IntegrationTest
class EmbeddedCompileInputsTest {
    @TempDir
    Path project;

    private String firstDaemon;

    @BeforeEach
    void fixture() throws IOException {
        Files.writeString(project.resolve("settings.gradle"), """
            rootProject.name = 'inputs'
            buildCache { local { directory = file('cache') } }
            """);
        Files.writeString(project.resolve("gradle.properties"), "org.gradle.jvmargs=-Xmx1g\n");
        Files.copy(EmbeddedCompileRuntimeTest.runtime().launcherJar().toPath(), project.resolve("javatools.jar"));
        Files.createDirectory(project.resolve("core"));
        for (final String module : List.of("ecstasy.xtc", "mack.xtc")) {
            Files.copy(EmbeddedCompileRuntimeTest.modules().toPath().resolve(module), project.resolve("core/" + module));
        }
        Files.writeString(project.resolve("build.gradle"), """
            plugins { id 'org.xtclang.xtc-plugin' }
            version = '1.2.3'
            tasks.named('extractXdk') { enabled = false }
            dependencies {
                xdkJavaTools files('javatools.jar')
                if (project.hasProperty('individualFiles')) { xtcModule files('core') }
            }
            xtcCompile {
                strict = !project.hasProperty('lenient')
                qualifiedOutputName = project.hasProperty('qualified')
                if (project.hasProperty('limit')) { embeddedMaxKeptProcesses = project.property('limit').toInteger() }
                if (!project.hasProperty('individualFiles')) { modulePath.from(files('core')) }
                if (project.hasProperty('stamp')) { xtcVersion = project.property('stamp') }
                if (project.hasProperty('time')) { timestamp = project.property('time') }
                if (project.hasProperty('flag')) { jvmArgs(project.property('flag')) }
                if (project.hasProperty('printed')) {
                    verbose = true
                    showVersion = true
                    stdoutPath = "logs/${project.property('printed')}.log"
                    stderrPath = "logs/${project.property('printed')}-err.log"
                }
            }
            tasks.register('copyModules', Copy) {
                from tasks.named('compileXtc')
                into 'build/copied'
            }
            tasks.named('compileXtc') { doFirst { println "Gradle daemon ${ProcessHandle.current().pid()}" } }
            """);
        Files.writeString(Files.createDirectories(project.resolve("src/main/x")).resolve("Hello.x"), "module Hello {}");
    }

    @Test
    void anXdkWithoutTheModuleSetCallFailsTheCompile() throws IOException {
        final var manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, "0.5.0");
        new JarOutputStream(Files.newOutputStream(project.resolve("javatools.jar")), manifest).close();
        // also where a JVM option would have the compile fork
        for (final String flag : List.of("-Dany=1", "-verbose:gc")) {
            rejected(runner("-Pflag=" + flag), "The XDK is older than the Gradle plugin");
        }
    }

    private GradleRunner runner(final String... more) {
        // without the file watcher, whose report of a source that a test has just changed may come after the build has looked
        final var args = new ArrayList<>(List.of("compileXtc", "--configuration-cache", "--configuration-cache-problems=fail",
            "--no-watch-fs", "--build-cache", "--info", "-PxtcDefaultExecutionMode=embedded"));
        args.addAll(List.of(more));
        return GradleRunner.create().withProjectDir(project.toFile()).withPluginClasspath().withArguments(args);
    }

    private static void rejected(final GradleRunner runner, final String diagnostic) {
        final String output = runner.buildAndFail().getOutput();
        assertTrue(output.contains(diagnostic), output);
    }

    // EmbeddedByteIdentityTest, a slow test, compares ecstasy and more kinds of projects
    @Test
    void everyWayToCompileWritesTheSameBytes() throws IOException {
        Files.writeString(project.resolve("src/main/x/Hello.x"), """
            module Hello {
                const Point(Int x, Int y) {
                    Point twice() = new Point(x * 2, y * 2);
                }
            }
            """);
        Files.writeString(project.resolve("src/main/x/User.x"), """
            module User {
                package hello import Hello;

                Int sum() {
                    hello.Point p = new hello.Point(1, 2).twice();
                    return p.x + p.y;
                }
            }
            """);
        final Path lib = project.resolve("build/xtc/main/lib");
        runner("-PxtcDefaultExecutionMode=attached").build();
        final byte[] hello = Files.readAllBytes(lib.resolve("Hello.xtc"));
        final byte[] user = Files.readAllBytes(lib.resolve("User.xtc"));
        for (final boolean keep : List.of(true, false)) {
            final var embedded = runner("--rerun-tasks", "-PxtcEmbeddedKeepBetweenBuilds=" + keep).build();
            assertEquals(TaskOutcome.SUCCESS, embedded.task(":compileXtc").getOutcome());
            assertFalse(embedded.getOutput().contains("run ATTACHED instead"), embedded.getOutput());
            assertEquals(keep, embedded.getOutput().contains("Using compiler process"), embedded.getOutput());
            assertArrayEquals(hello, Files.readAllBytes(lib.resolve("Hello.xtc")));
            assertArrayEquals(user, Files.readAllBytes(lib.resolve("User.xtc")));
        }
    }

    @Test
    void abandonedStagingCannotSatisfyAnImport() throws IOException {
        runner().build();
        final Path lib = project.resolve("build/xtc/main/lib");
        final var staging = Files.createTempDirectory(lib, ".xtc-");
        // as a file browser leaves in a directory that it showed
        Files.writeString(Files.createDirectory(staging.resolve("other")).resolve(".DS_Store"), "");
        Files.move(lib.resolve("Hello.xtc"), staging.resolve("Hello.xtc"));
        Files.move(project.resolve("src/main/x/Hello.x"), project.resolve("Hello.x"));
        Files.writeString(project.resolve("src/main/x/User.x"), "module User { package hello import Hello; }");

        rejected(runner(), "COMPILER-24");
        assertFalse(Files.exists(staging));
        assertFalse(Files.exists(lib.resolve("User.xtc")));
        assertTrue(Files.exists(lib.resolveSibling(".xtc-incomplete")));
        Files.move(project.resolve("Hello.x"), project.resolve("src/main/x/Hello.x"));
        runner().build();
        assertTrue(Files.exists(lib.resolve("User.xtc")));
        assertFalse(Files.exists(lib.resolveSibling(".xtc-incomplete")));
    }

    @Test
    void interruptedPublicationIsRebuiltBeforeReusingOutputs() throws IOException {
        final Path lib = project.resolve("build/xtc/main/lib");
        final Path marker = lib.resolveSibling(".xtc-incomplete");
        Files.writeString(project.resolve("src/main/x/Other.x"), "module Other {}");
        runner().build();
        assertFalse(Files.exists(marker));
        Files.createFile(marker);
        final var rebuilt = runner().build();
        assertEquals(TaskOutcome.SUCCESS, rebuilt.task(":compileXtc").getOutcome());
        assertTrue(rebuilt.getOutput().contains("Rebuilding after interrupted module publication"), rebuilt.getOutput());
        assertTrue(Files.exists(lib.resolve("Hello.xtc")));
        assertTrue(Files.exists(lib.resolve("Other.xtc")));
        assertFalse(Files.exists(marker));
        assertEquals(TaskOutcome.UP_TO_DATE, runner().build().task(":compileXtc").getOutcome());

        Files.createFile(marker);
        Files.move(project.resolve("src/main/x/Hello.x"), project.resolve("Hello.x"));
        Files.writeString(project.resolve("src/main/x/Other.x"), "module Other { package hello import Hello; }");
        final Path unrelated = Files.writeString(lib.resolve("keep.txt"), "keep");
        rejected(runner("-PxtcDefaultExecutionMode=attached"), "COMPILER-24");
        assertFalse(Files.exists(lib.resolve("Hello.xtc")));
        assertFalse(Files.exists(lib.resolve("Other.xtc")));
        assertTrue(Files.exists(unrelated));
    }

    @ParameterizedTest
    @ValueSource(strings = {"attached", "embedded"})
    void aCompileLeavesNoModuleThatItDoesNotWrite(final String mode) throws IOException {
        final String executionMode = "-PxtcDefaultExecutionMode=" + mode;
        final Path lib = project.resolve("build/xtc/main/lib");
        final Path other = Files.writeString(project.resolve("src/main/x/Other.x"), "module Other {}");
        Files.writeString(project.resolve("src/main/x/Hello.x"), "module hello.test.org {}");
        runner(executionMode).build();
        assertEquals(Set.of("Hello.xtc", "Other.xtc"), modules(lib));

        // the same module under its other name, and a module whose source is gone
        Files.delete(other);
        final Path unrelated = Files.writeString(lib.resolve("keep.txt"), "keep");
        runner(executionMode, "-Pqualified").build();
        assertEquals(Set.of("hello.test.org.xtc"), modules(lib));
        assertTrue(Files.exists(unrelated));
    }

    @Test
    void withoutRebuildModulesAreKeptWhileNothingTheyAreMadeFromChanges() throws IOException {
        final Path sources = project.resolve("src/main/x");
        Files.writeString(sources.resolve("User.x"), "module User { package hello import Hello; }");
        runner().build();
        final Path user = project.resolve("build/xtc/main/lib/User.xtc");
        final byte[] bytes = Files.readAllBytes(user);
        // not by time: one that is touched is the same
        Files.setLastModifiedTime(sources.resolve("User.x"), FileTime.fromMillis(System.currentTimeMillis() + 5000));
        keeps();
        assertArrayEquals(bytes, Files.readAllBytes(user));

        for (final String setting : List.of("-Pstamp=1.0.1", "-Ptime=2026-01-01T00:00:00Z", "-Ptime=now", "-Plenient")) {
            compiles(setting);
        }
        // a setting that is refused costs no module
        rejected(runner("-PxtcDefaultRebuild=false", "-Ptime=yesterday"), "yesterday");
        assertEquals(Set.of("Hello.xtc", "User.xtc"), modules(user.getParent()));
        compiles();
        assertArrayEquals(bytes, Files.readAllBytes(user));

        // a damaged file is no module to import, also with a newer source
        Files.writeString(user, "not a module");
        Files.writeString(sources.resolve("User.x"), "module User { package hello import Hello; Int added() = 1; }");
        compiles();

        // an older file with other content
        final Path hello = Files.writeString(sources.resolve("Hello.x"), "module Hello { Int added() = 1; }");
        Files.setLastModifiedTime(hello, FileTime.fromMillis(0));
        compiles();
        keeps();
    }

    @Test
    void withoutRebuildACompileThatFallsBackKeepsNoModule() throws IOException {
        final Path hello = project.resolve("build/xtc/main/lib/Hello.xtc");
        runner("-Ptime=2026-01-01T00:00:00Z").build();
        final byte[] bytes = Files.readAllBytes(hello);
        final String[] later = {"-PxtcDefaultRebuild=false", "-Ptime=2026-01-02T00:00:00Z"};
        final String output = runner(later[0], later[1], "-Pflag=-Djava.security.properties=none").build().getOutput();
        assertTrue(output.contains("run ATTACHED instead"), output);
        final byte[] stamped = Files.readAllBytes(hello);
        assertFalse(Arrays.equals(bytes, stamped));
        runner(later).build();
        assertArrayEquals(stamped, Files.readAllBytes(hello));
    }

    /** The compiler takes the other sources of a linked module from beside the file, and a directory with its entries. */
    @Test
    void withoutRebuildALinkedModulesSourcesAndAnEmbeddedDirectorysEntriesCount() throws IOException {
        final Path shared = Files.createDirectories(project.resolve("shared/Linked"));
        Files.writeString(shared.resolveSibling("Linked.x"), "module Linked { Directory assets = ./assets/; }");
        Files.writeString(shared.resolve("Part.x"), "class Part { Int number() = 1; }");
        final Path assets = Files.createDirectories(shared.resolveSibling("assets"));
        Files.writeString(assets.resolve("one.txt"), "one");
        Files.createSymbolicLink(project.resolve("src/main/x/Linked.x"), shared.resolveSibling("Linked.x"));
        runner().build();
        keeps();

        Files.writeString(shared.resolve("Part.x"), "class Part { Int number() = 2; }");
        compiles("--rerun");
        Files.createDirectory(assets.resolve("empty"));
        compiles("--rerun");
        keeps();
    }

    @Test
    void withoutRebuildAModuleCompilesAgainWithAnotherLibrary() throws IOException {
        final String tests = "compileTestXtc";
        final Path hello = Files.writeString(project.resolve("src/main/x/Hello.x"), "module Hello { static Int number() = 1; }");
        Files.writeString(Files.createDirectories(project.resolve("src/test/x")).resolve("HelloTest.x"),
            "module HelloTest { package hello import Hello; Int number() = hello.number(); }");
        runner(tests).build();
        Files.writeString(hello, "module Hello {}");
        rejected(runner("-PxtcDefaultRebuild=false", tests), "COMPILER-");
    }

    /** The importer is in a source directory of its own, where nothing changes. */
    @ParameterizedTest
    @ValueSource(strings = {"", "module Other {}"})
    void withoutRebuildAModuleThatIsGoneCannotBeImported(final String source) throws IOException {
        Files.writeString(project.resolve("build.gradle"), "sourceSets.main.xtc.srcDir 'more'\n", StandardOpenOption.APPEND);
        final Path hello = project.resolve("src/main/x/Hello.x");
        Files.writeString(Files.createDirectories(project.resolve("more")).resolve("User.x"),
            "module User { package hello import Hello; }");
        runner().build();
        if (source.isEmpty()) {
            Files.delete(hello);
        } else {
            Files.writeString(hello, source);
        }
        rejected(runner("-PxtcDefaultRebuild=false"), "COMPILER-24");
        assertFalse(modules(project.resolve("build/xtc/main/lib")).contains("User.xtc"));
    }

    private void compiles(final String... arguments) {
        final var all = Stream.concat(Stream.of("-PxtcDefaultRebuild=false"), Stream.of(arguments)).toArray(String[]::new);
        final String output = runner(all).build().getOutput();
        assertTrue(output.contains("Compiled 2 of 2 module(s)"), output);
    }

    private void keeps() {
        final String output = runner("-PxtcDefaultRebuild=false", "--rerun").build().getOutput();
        assertTrue(output.contains("Kept 2 module(s)"), output);
    }

    @Test
    void whatACompilePrintsGoesToItsTasksFilesInEitherMode() throws IOException {
        Files.writeString(project.resolve("src/main/x/Hello.x"), "module Hello { Int wrong() = \"text\"; }");
        final Path logs = project.resolve("logs");
        final var versions = new ArrayList<String>();
        for (final String mode : List.of("attached", "embedded")) {
            final String build = runner("-PxtcDefaultExecutionMode=" + mode, "-Pprinted=" + mode).buildAndFail().getOutput();
            final List<String> printed = Files.readAllLines(logs.resolve(mode + ".log"));
            final String error = printed.stream().filter(line -> line.startsWith("Error: ") && line.contains("COMPILER-43"))
                .findFirst().orElseThrow(() -> new AssertionError(printed));
            assertFalse(build.contains(error.substring("Error: ".length())), build);
            // without the files the build prints the same line, which editors look for
            final String unredirected = runner("-PxtcDefaultExecutionMode=" + mode).buildAndFail().getOutput();
            assertTrue(unredirected.lines().anyMatch(error::equals), unredirected);
            assertFalse(Files.readString(logs.resolve(mode + "-err.log")).contains("COMPILER-43"));
            printed.stream().filter(line -> line.startsWith("xdk version ")).forEach(versions::add);
        }
        assertEquals(2, versions.size(), versions::toString);
        assertEquals(versions.getFirst(), versions.getLast());
        assertTrue(Files.readString(logs.resolve("embedded.log")).contains("Hello: failed"));
    }

    private static Set<String> modules(final Path lib) throws IOException {
        try (var files = Files.newDirectoryStream(lib, "*.xtc")) {
            final var names = new HashSet<String>();
            files.forEach(file -> names.add(file.getFileName().toString()));
            return names;
        }
    }

    @Test
    void retentionPolicyAppliesOnCacheHitsWithoutRecompiling() {
        final String first = runner("-PxtcEmbeddedMaxKeptProcesses=2").build().getOutput();
        assertTrue(first.contains("Retained 1 compiler process(es), limit 2"), first);
        final var env = new HashMap<>(System.getenv());
        env.put("ORG_GRADLE_PROJECT_xtcEmbeddedMaxKeptProcesses", "0");
        final var lowered = runner("-PxtcEmbeddedMaxHeap=512m").withEnvironment(env).build();
        assertEquals(TaskOutcome.UP_TO_DATE, lowered.task(":compileXtc").getOutcome());
        assertTrue(lowered.getOutput().contains("Retained 0 compiler process(es), limit 0"), lowered.getOutput());
        final var configured = runner("-Plimit=2", "-PxtcEmbeddedMaxKeptProcesses=1").build();
        assertEquals(TaskOutcome.UP_TO_DATE, configured.task(":compileXtc").getOutcome());
        assertTrue(configured.getOutput().contains("limit 2"), configured.getOutput());
    }

    @Test
    void twoDifferentFlagSetsCanStayWarmAcrossBuilds() {
        final String first = process("-Dmodule.name=a", 2);
        final String second = process("-Dmodule.name=b", 2);
        assertNotEquals(first, second);
        assertEquals(first, process("-Dmodule.name=a", 2));
        assertEquals(second, process("-Dmodule.name=b", 0));
        assertNotEquals(first, process("-Dmodule.name=a", 0));
    }

    private String process(final String arg, final int limit) {
        final String output = runner("-Pflag=" + arg, "-PxtcEmbeddedMaxKeptProcesses=" + limit,
            "--rerun-tasks").build().getOutput();
        // another daemon has compiler processes of its own
        final String daemon = find("Gradle daemon (\\d+)", output);
        assertEquals(Objects.requireNonNullElse(firstDaemon, daemon), daemon, "Gradle replaced the daemon between builds");
        firstDaemon = daemon;
        return find("Using compiler process (\\d+) after", output);
    }

    private static String find(final String pattern, final String output) {
        final var found = Pattern.compile(pattern).matcher(output);
        assertTrue(found.find(), output);
        return found.group(1);
    }

    @Test
    void strictResultsAreNotSharedWithTheDaemon() throws IOException {
        final String flag = "-Pflag=-Dxtc.cache.directory=bad";
        final String daemon = "-PxtcEmbeddedKeepBetweenBuilds=false";
        assertEquals(TaskOutcome.SUCCESS, runner(flag, daemon).build().task(":compileXtc").getOutcome());
        assertEquals(TaskOutcome.UP_TO_DATE, runner(flag, daemon).build().task(":compileXtc").getOutcome());
        rejected(runner(flag), "REPOSITORY-03");
        Files.deleteIfExists(project.resolve("build/xtc/main/lib/Hello.xtc"));
        rejected(runner(flag, "-PxtcDefaultExecutionMode=attached"), "REPOSITORY-03");
        assertEquals(TaskOutcome.FROM_CACHE, runner(flag, daemon).build().task(":compileXtc").getOutcome());
    }

    @Test
    void anInputDirectoryReportsTheSameCacheWarningAsAttached() throws IOException {
        // the module path of the tests has the directory that main compiles to, and the other modules as files
        final String files = "-PindividualFiles=true";
        final String flag = "-Pflag=-Dxtc.cache.directory=bad";
        final String tests = "compileTestXtc";
        Files.writeString(Files.createDirectories(project.resolve("src/test/x")).resolve("HelloTest.x"),
            "module HelloTest { package hello import Hello; }");
        runner(files, tests).build();
        rejected(runner(files, flag, tests), "REPOSITORY-03");
        rejected(runner(files, flag, tests, "-PxtcDefaultExecutionMode=attached"), "REPOSITORY-03");
    }

    @Slow
    @Test
    void jvmOptionsAndTheEnvironmentRerunOnlyAStrictEmbeddedCompileThatTheyCanFail() throws IOException {
        Files.writeString(project.resolve("options"), "-Dmodule.name=a");
        final var env = new HashMap<>(System.getenv());
        env.put("JAVA_TOOL_OPTIONS", "-Dmodule.name=a");
        env.put("XTC_CACHE_DIR", "off");
        for (final String option : List.of("-XX:+UseParallelGC", "@options")) {
            for (final List<String> unaffected : List.of(List.of("-PxtcDefaultExecutionMode=attached"),
                    List.of("-PxtcDefaultExecutionMode=attached", "-Plenient=true"), List.of("-Plenient=true"))) {
                final var args = Stream.concat(Stream.of("-Pflag=" + option), unaffected.stream()).toArray(String[]::new);
                runner(args).build();
                assertEquals(TaskOutcome.UP_TO_DATE,
                    runner(args).withEnvironment(env).build().task(":compileXtc").getOutcome(), unaffected::toString);
            }
        }
        final var tracked = runner().withEnvironment(env);
        assertEquals(TaskOutcome.SUCCESS, tracked.build().task(":compileXtc").getOutcome());
        assertEquals(TaskOutcome.UP_TO_DATE, tracked.build().task(":compileXtc").getOutcome());
        runner("-Pflag=@options").build();
        assertEquals(TaskOutcome.SUCCESS, runner("-Pflag=@options").build().task(":compileXtc").getOutcome());
    }

    @Slow
    @Test
    void validateModesAndUntrackedLauncherOptionsOnAnUnchangedTask() throws IOException {
        runner().build();
        rejected(runner("--mode=detached"), "DETACHED mode not supported");
        rejected(runner("-PxtcDefaultExecutionMode=bogus"), "Invalid value for Gradle property");
        rejected(runner("-PxtcEmbeddedKeepBetweenBuilds=maybe"), "Expected true or false");
        rejected(runner("-PxtcEmbeddedMaxKeptProcesses=-1"), "must be between 0 and");
        rejected(runner("-PxtcEmbeddedMaxHeap=much"), "Invalid embeddedMaxHeap");
        final var env = new HashMap<>(System.getenv());
        env.put("XTC_CACHE_DIR", "bad");
        rejected(runner().withEnvironment(env), "REPOSITORY-03");
        env.remove("XTC_CACHE_DIR");
        env.put("JAVA_TOOL_OPTIONS", "-Dxtc.cache.directory=bad");
        rejected(runner().withEnvironment(env), "REPOSITORY-03");

        final String flag = "-Pflag=@options";
        Files.writeString(project.resolve("options"), "-Dxtc.cache.directory=off");
        assertEquals(TaskOutcome.SUCCESS, runner(flag).build().task(":compileXtc").getOutcome());
        Files.writeString(project.resolve("options"), "-Dxtc.cache.directory=bad");
        rejected(runner(flag), "REPOSITORY-03");

        final var named = new HashMap<>(System.getenv());
        named.put("JDK_JAVA_OPTIONS", "-Dmodule.name=a @" + project.resolve("options"));
        Files.writeString(project.resolve("options"), "-Dxtc.cache.directory=off");
        assertEquals(TaskOutcome.SUCCESS, runner().withEnvironment(named).build().task(":compileXtc").getOutcome());
        Files.writeString(project.resolve("options"), "-Dxtc.cache.directory=bad");
        rejected(runner().withEnvironment(named), "REPOSITORY-03");
    }
}
