package org.xtclang.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.gradle.api.logging.Logging;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xtclang.plugin.XtcLauncherRuntime;

class RuntimeFingerprintTest {
    @TempDir
    Path tempDir;

    @Test
    void sameRuntimeProducesSameFingerprint() throws IOException {
        final var launcherJar = createJar(tempDir.resolve("javatools.jar"));
        final var helperJar = createJar(tempDir.resolve("helper.jar"));
        final var runtime = new XtcLauncherRuntime(
            "test-runtime",
            launcherJar.toFile(),
            List.of(helperJar.toFile(), launcherJar.toFile())
        );

        final var pluginUrl = createJar(tempDir.resolve("plugin.jar")).toUri().toURL();

        assertEquals(
            RuntimeFingerprint.of(runtime, pluginUrl),
            RuntimeFingerprint.of(runtime, pluginUrl)
        );
    }

    @Test
    void changedRuntimeContentsProduceDifferentFingerprints() throws Exception {
        final var launcherJar = createJar(tempDir.resolve("javatools.jar"));
        final var helperJar = createJar(tempDir.resolve("helper.jar"));
        final var runtime = new XtcLauncherRuntime(
            "test-runtime",
            launcherJar.toFile(),
            List.of(helperJar.toFile(), launcherJar.toFile())
        );

        final var pluginUrl = createJar(tempDir.resolve("plugin.jar")).toUri().toURL();
        final var before = RuntimeFingerprint.of(runtime, pluginUrl);

        Files.writeString(helperJar, "changed");

        final var after = RuntimeFingerprint.of(runtime, pluginUrl);
        assertNotEquals(before, after);
    }

    @Test
    void changedPluginJarProducesDifferentFingerprint() throws IOException {
        final var launcher = createJar(tempDir.resolve("javatools.jar"));
        final var runtime = new XtcLauncherRuntime("test", launcher.toFile(), List.of(launcher.toFile()));
        final var plugin = Files.writeString(tempDir.resolve("plugin.jar"), "before");
        final var modified = Files.getLastModifiedTime(plugin);
        final var before = RuntimeFingerprint.of(runtime, plugin.toUri().toURL());

        Files.writeString(plugin, "after!");
        Files.setLastModifiedTime(plugin, modified);

        assertNotEquals(before, RuntimeFingerprint.of(runtime, plugin.toUri().toURL()));
    }

    @Test
    void changedPluginDirectoryProducesDifferentFingerprint() throws IOException {
        final var launcher = createJar(tempDir.resolve("javatools.jar"));
        final var runtime = new XtcLauncherRuntime("test", launcher.toFile(), List.of(launcher.toFile()));
        final var plugin = Files.createDirectories(tempDir.resolve("classes/org/example"));
        final var implementation = Files.writeString(plugin.resolve("Executor.class"), "before");
        final var modified = Files.getLastModifiedTime(implementation);
        final var location = tempDir.resolve("classes").toUri().toURL();
        final var before = RuntimeFingerprint.of(runtime, location);

        Files.writeString(implementation, "after!");
        Files.setLastModifiedTime(implementation, modified);

        assertNotEquals(before, RuntimeFingerprint.of(runtime, location));
    }

    @Test
    void aJarReplacedAfterFingerprintingCannotEnterTheRuntime() throws IOException {
        final var jar = createJar(tempDir.resolve("javatools.jar"));
        final var runtime = new XtcLauncherRuntime("test", jar.toFile(), List.of(jar.toFile()));
        final var expected = RuntimeFingerprint.of(runtime, tempDir.toUri().toURL());
        Files.writeString(jar, "replacement");
        final var copies = new PrivateCopies(tempDir);
        assertThrows(UncheckedIOException.class, () -> EmbeddedRuntimeBuildService.copyJavatools(runtime, expected,
            copies, Logging.getLogger(RuntimeFingerprintTest.class)).toList());
        try (var files = Files.list(copies.root())) {
            assertEquals(0, files.count());
        }
    }

    private static Path createJar(final Path path) throws IOException {
        try (final var jarStream = new JarOutputStream(Files.newOutputStream(path))) {
            jarStream.putNextEntry(new JarEntry("META-INF/MANIFEST.MF"));
            jarStream.closeEntry();
        }
        return path;
    }
}
