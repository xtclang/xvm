package org.xtclang.plugin.tasks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.gradle.api.tasks.Copy;
import org.gradle.testfixtures.ProjectBuilder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.TempDirDeletionStrategy;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.xtclang.plugin.XtcPlugin;
import org.xtclang.plugin.XtcProjectDelegate;
import org.xtclang.plugin.XtcSourceDirectorySet;
import org.xtclang.plugin.XtcSourceSets;

class SourceSetWiringTest {
    // ProjectBuilder keeps cache files under the project directory open until the JVM exits,
    // and Windows cannot delete open files.
    @TempDir(deletionStrategy = TempDirDeletionStrategy.IgnoreFailures.class)
    Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"main", "test", "integration"})
    void compilerAndSourceSetFollowProcessedResourceDestination(final String sourceSetName) {
        final var project = ProjectBuilder.builder().withProjectDir(directory.toFile()).build();
        project.setVersion("1.0");
        project.getPluginManager().apply(XtcPlugin.class);
        final var sourceSet = XtcSourceSets.getSourceSets(project).maybeCreate(sourceSetName);
        final var compile = project.getTasks().named(XtcProjectDelegate.getCompileTaskName(sourceSet), XtcCompileTask.class).get();
        final var resources = project.getTasks().named(sourceSet.getTaskName("process", "XtcResources"), Copy.class).get();
        final var original = resources.getDestinationDir();
        assertEquals(original, compile.getResourceDirectoryInternal().getAsFile());

        // Change the producer after both tasks have been realized, then relocate the build directory.
        resources.into(project.getLayout().getBuildDirectory().dir("processed/" + sourceSetName));
        project.getLayout().getBuildDirectory().set(project.file("relocated-build"));
        final var expected = project.file("relocated-build/processed/" + sourceSetName);
        assertEquals(expected, compile.getResourceDirectoryInternal().getAsFile());
        assertEquals(expected, compile.getResourceDirectory().get().getAsFile());
        assertTrue(sourceSet.getOutput().getDirs().contains(expected));
        assertFalse(sourceSet.getOutput().getDirs().contains(original));
    }

    @Test
    void lateSourceSetsWireCompilationDependenciesAndExistingLaunchers() throws IOException {
        final var project = ProjectBuilder.builder().withProjectDir(directory.toFile()).build();
        project.setVersion("1.0");
        project.getPluginManager().apply(XtcPlugin.class);
        final var tasks = project.getTasks();
        final var run = tasks.named("runXtc", XtcRunTask.class).get();
        final var extra = XtcSourceSets.getSourceSets(project).create("integration");

        assertNotNull(extra.getExtensions().findByType(XtcSourceDirectorySet.class));
        final var dependency = Files.write(directory.resolve("dependency.xtc"),
            new byte[] {(byte) 0xEC, 0x57, (byte) 0xA5, (byte) 0xEE}).toFile();
        project.getDependencies().add("xtcModuleIntegration", project.files(dependency));
        final var compile = tasks.named("compileIntegrationXtc", XtcCompileTask.class).get();

        assertTrue(compile.getXtcModuleDependencies().contains(dependency));
        assertTrue(run.getXtcModuleDependencies().contains(dependency));
        assertTrue(run.getSourceSetNames().contains("integration"));
        assertTrue(run.getInputModulesCompiledByProject().contains(project.file("build/xtc/integration/lib")));
        assertTrue(run.getTaskDependencies().getDependencies(run).contains(compile));
        assertTrue(compile.getTaskDependencies().getDependencies(compile)
            .contains(tasks.named("processIntegrationXtcResources").get()));
        assertTrue(compile.getXtcModuleDependencies().contains(project.file("build/xtc/main/lib")));
        assertTrue(compile.getTaskDependencies().getDependencies(compile).contains(tasks.named("compileXtc").get()));

        // a compile's module path has what its own source set and main have, a run's has what every source set has
        final var main = project.file("build/xtc/main/lib");
        final var test = project.file("build/xtc/test/lib");
        final var integration = project.file("build/xtc/integration/lib");
        for (final var output : List.of(main, test, integration)) {
            // an output directory is on the path once it has a file
            Files.writeString(Files.createDirectories(output.toPath()).resolve("marker"), "");
        }
        assertEquals(List.of(main), tasks.named("compileXtc", XtcCompileTask.class).get().resolveFullModulePath());
        assertEquals(Set.of(dependency, main, integration), Set.copyOf(compile.resolveFullModulePath()));
        assertEquals(Set.of(dependency, main, test, integration), Set.copyOf(run.resolveFullModulePath()));
    }
}
