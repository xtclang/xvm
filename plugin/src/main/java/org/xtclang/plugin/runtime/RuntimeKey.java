package org.xtclang.plugin.runtime;

import java.io.File;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.xtclang.plugin.XtcLauncherRuntime;

import static org.xtclang.plugin.XtcPluginUtils.failure;

/**
 * What an embedded compiler loads: the plugin and javatools, by their content, wherever they are, and whether assertions
 * are enabled, which a class loader settles before it loads its first class. It loads private copies of the javatools
 * jars, and a compiler process one of the plugin too.
 */
record RuntimeKey(RuntimeFingerprint fingerprint, boolean assertions) {
    // the name of each javatools jar's private copy
    private static final String COPIED_JAR = "javatools.jar";

    static RuntimeKey of(final XtcLauncherRuntime runtime, final boolean enableAssertions) {
        return new RuntimeKey(RuntimeFingerprint.of(runtime, pluginUrl()), enableAssertions);
    }

    /**
     * Returns the private copy of the plugin, its jar or its directory of classes.
     */
    Path copyPlugin(final PrivateCopies copies, final CompileLog log) throws URISyntaxException {
        final var plugin = Path.of(pluginUrl().toURI());
        final String name = Files.isDirectory(plugin) ? "classes" : "plugin.jar";
        final Path copy = copies.copy("plugin:" + fingerprint.plugin(), dir -> {
            final Path target = dir.resolve(name);
            try (var files = Files.walk(plugin)) {
                for (final Path file : files.toList()) {
                    final Path output = target.resolve(plugin.relativize(file));
                    if (Files.isDirectory(file)) {
                        Files.createDirectories(output);
                    } else {
                        Files.copy(file, output);
                    }
                }
            }
        }, dir -> "plugin:" + RuntimeFingerprint.codeSourceContent(dir.resolve(name).toUri().toURL()), log);
        return copy.resolve(name);
    }

    /**
     * Returns the private copy of each javatools jar of the runtime's classpath ({@link PrivateCopies}), so that the
     * loader holds no project's file open, which on Windows a clean could then not delete, and reads nothing that a
     * later task, such as another XDK's extraction, writes.
     */
    Stream<Path> copyJavatools(final XtcLauncherRuntime runtime, final PrivateCopies copies, final CompileLog log) {
        return IntStream.range(0, runtime.classpath().size()).mapToObj(index -> {
            final File jar = runtime.classpath().get(index);
            // named for the copy's place, not the jar's name: jars of one content under other names share it
            final Path copy = copies.copy(fingerprint.jars().get(index),
                target -> Files.copy(jar.toPath(), target.resolve(COPIED_JAR)),
                target -> RuntimeFingerprint.sha256(target.resolve(COPIED_JAR).toFile()), log);
            return copy.resolve(COPIED_JAR);
        });
    }

    static URL pluginUrl() {
        final var codeSource = RuntimeKey.class.getProtectionDomain().getCodeSource();
        if (codeSource == null) {
            throw failure("Plugin code source is not available for runtime loading");
        }
        return codeSource.getLocation();
    }
}
