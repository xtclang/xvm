package org.xvm.xdk;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.asm.BuildInfo;
import org.xvm.testing.Await;
import org.xvm.testing.IntegrationTest;
import org.xvm.tool.XtcProjectCreator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link XtcProjectCreator} that verify generated projects
 * are valid Gradle projects that can be configured successfully.
 *
 * <p>These tests create actual projects and run {@code ./gradlew tasks} to verify
 * the build files are syntactically correct and the project structure is valid.
 *
 * <p>Each project's build is a Gradle process of its own, which takes the XTC plugin from a Maven repository that holds
 * the jar of this build. The first run downloads the Gradle wrapper.
 */
@IntegrationTest
public class XtcProjectCreatorIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    public void testApplicationProjectConfigures() throws Exception {
        Path projectPath = tempDir.resolve("testapp");

        var creator = createProjectCreator(projectPath, XtcProjectCreator.ProjectType.APPLICATION, false);
        var result = creator.create();
        assertTrue(result.success(), "Project creation should succeed: " + result.message());

        addPluginRepository(projectPath);

        var gradleResult = runGradle(projectPath, "tasks");
        assertEquals(0, gradleResult.exitCode(),
            "Gradle tasks should succeed for application project.\nOutput:\n" + gradleResult.output());
    }

    @Test
    public void testLibraryProjectConfigures() throws Exception {
        Path projectPath = tempDir.resolve("testlib");

        var creator = createProjectCreator(projectPath, XtcProjectCreator.ProjectType.LIBRARY, false);
        var result = creator.create();
        assertTrue(result.success(), "Project creation should succeed: " + result.message());

        addPluginRepository(projectPath);

        var gradleResult = runGradle(projectPath, "tasks");
        assertEquals(0, gradleResult.exitCode(),
            "Gradle tasks should succeed for library project.\nOutput:\n" + gradleResult.output());
    }

    @Test
    public void testServiceProjectConfigures() throws Exception {
        Path projectPath = tempDir.resolve("testsvc");

        XtcProjectCreator creator = createProjectCreator(projectPath, XtcProjectCreator.ProjectType.SERVICE, false);
        XtcProjectCreator.Result result = creator.create();
        assertTrue(result.success(), "Project creation should succeed: " + result.message());

        addPluginRepository(projectPath);

        GradleResult gradleResult = runGradle(projectPath, "tasks");
        assertEquals(0, gradleResult.exitCode(),
            "Gradle tasks should succeed for service project.\nOutput:\n" + gradleResult.output());
    }

    @Test
    public void testMultiModuleProjectConfigures() throws Exception {
        Path projectPath = tempDir.resolve("testmulti");

        var creator = createProjectCreator(projectPath, XtcProjectCreator.ProjectType.APPLICATION, true);
        var result = creator.create();
        assertTrue(result.success(), "Project creation should succeed: " + result.message());

        addPluginRepository(projectPath);

        var gradleResult = runGradle(projectPath, "tasks");
        assertEquals(0, gradleResult.exitCode(),
            "Gradle tasks should succeed for multi-module project.\nOutput:\n" + gradleResult.output());
    }

    /**
     * Create a project creator for the version of this build, which the plugin repository holds.
     */
    private XtcProjectCreator createProjectCreator(Path projectPath, XtcProjectCreator.ProjectType type, boolean multiModule) {
        return new XtcProjectCreator(projectPath, type, multiModule, BuildInfo.getXdkVersion(), null);
    }

    /**
     * Write a Maven repository with this build's XTC plugin, and make it the project's first plugin repository.
     */
    private void addPluginRepository(Path projectPath) throws IOException {
        var version = BuildInfo.getXdkVersion();
        var repository = tempDir.resolve("repository");
        var plugin = repository.resolve("org/xtclang/xtc-plugin/" + version + "/xtc-plugin-" + version);
        var marker = repository.resolve("org/xtclang/xtc-plugin/org.xtclang.xtc-plugin.gradle.plugin/" + version +
            "/org.xtclang.xtc-plugin.gradle.plugin-" + version + ".pom");
        Files.createDirectories(plugin.getParent());
        Files.createDirectories(marker.getParent());
        Files.copy(Path.of(System.getProperty("xdkTest.xtcPluginJar")), Path.of(plugin + ".jar"));
        Files.writeString(Path.of(plugin + ".pom"), pom("org.xtclang", "xtc-plugin", version, ""));
        Files.writeString(marker, pom("org.xtclang.xtc-plugin", "org.xtclang.xtc-plugin.gradle.plugin", version, """
            <packaging>pom</packaging>
            <dependencies>
                <dependency>
                    <groupId>org.xtclang</groupId>
                    <artifactId>xtc-plugin</artifactId>
                    <version>%s</version>
                </dependency>
            </dependencies>
            """.formatted(version)));

        var settingsFile = projectPath.resolve("settings.gradle.kts");
        var content = Files.readString(settingsFile);
        var repositories = "pluginManagement {\n    repositories {\n";
        assertTrue(content.contains(repositories), content);
        Files.writeString(settingsFile, content.replace(repositories,
            repositories + "        maven(uri(\"" + repository.toUri() + "\"))\n"));
    }

    private static String pom(String group, String artifact, String version, String more) {
        return """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
            <modelVersion>4.0.0</modelVersion>
            <groupId>%s</groupId>
            <artifactId>%s</artifactId>
            <version>%s</version>
            %s
            </project>
            """.formatted(group, artifact, version, more);
    }

    /**
     * Run Gradle in the specified project directory.
     */
    private GradleResult runGradle(Path projectPath, @SuppressWarnings("SameParameterValue") String... tasks) throws IOException, InterruptedException {
        String gradlewName = System.getProperty("os.name").toLowerCase().contains("win")
            ? "gradlew.bat"
            : "gradlew";

        String[] command = Stream.concat(
            Stream.of(projectPath.resolve(gradlewName).toString(), "--no-daemon"),
            Arrays.stream(tasks)
        ).toArray(String[]::new);

        var pb = new ProcessBuilder(command);
        pb.directory(projectPath.toFile());
        pb.redirectErrorStream(true);

        var process = pb.start();

        var output = new StringBuilder();
        try (var reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
            }
        }

        Await.waitFor(process, "the generated project's Gradle build");
        return new GradleResult(process.exitValue(), output.toString());
    }

    private record GradleResult(int exitCode, String output) {}
}
