package org.xtclang.plugin.launchers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xtclang.plugin.runtime.EmbeddedCompileOptions;

/**
 * The reasons for which an EMBEDDED compile runs ATTACHED instead, each against a javatools jar made for it, and the
 * JVM arguments that do not make it.
 */
class EmbeddedFallbackTest {
    private static final long HEAP = 2L << 30;
    private static final String NATIVE_ACCESS = "--enable-native-access=ALL-UNNAMED";

    @TempDir
    Path dir;

    @Test
    void aJavatoolsWithTheModuleSetCallCompilesInADaemonThatRunsItsJava() throws IOException {
        assertEquals(Optional.empty(), EmbeddedFallback.reason(javatools(25, true), 25, 25, HEAP, List.of(), List.of(), new Properties()));
    }

    @Test
    void aDaemonOlderThanJavatoolsForks() throws IOException {
        final var reason = EmbeddedFallback.reason(javatools(25, true), 21, 25, HEAP, List.of(), List.of(), new Properties()).orElseThrow();
        assertTrue(reason.contains("the daemon runs Java 21, and javatools needs Java 25"), reason);
        assertTrue(reason.contains("the toolchain's Java 25"), reason);
    }

    @Test
    void aJavatoolsWithoutTheModuleSetCallForks() throws IOException {
        final var reason = EmbeddedFallback.reason(javatools(25, false), 25, 25, HEAP, List.of(), List.of(), new Properties()).orElseThrow();
        assertTrue(reason.contains("no module-set compile API"), reason);
    }

    @Test
    void aDaemonWithTooSmallAHeapForks() throws IOException {
        final var reason = EmbeddedFallback.reason(javatools(25, true), 25, 25, EmbeddedFallback.MIN_HEAP - 1, List.of(), List.of(), new Properties())
            .orElseThrow();
        assertTrue(reason.contains("below the " + (EmbeddedFallback.MIN_HEAP >> 20) + " MiB"), reason);
        assertEquals(Optional.empty(), EmbeddedFallback.reason(javatools(25, true), 25, 25, EmbeddedFallback.MIN_HEAP, List.of(), List.of(), new Properties()));
    }

    @Test
    void aJvmArgThatCanChangeWhatTheCompilerWritesForks() throws IOException {
        for (final var arg : List.of("-Dxtc.debug=true", "-ea", "-da:org.xvm...", "-javaagent:agent.jar", "-XX:+Unknown")) {
            final var reason = EmbeddedFallback.reason(javatools(25, true), 25, 25, HEAP, List.of(), List.of("-Xmx1g", arg), new Properties())
                .orElseThrow();
            assertTrue(reason.contains("its JVM options [" + arg + "]"), reason);
        }
    }

    @Test
    void jvmArgsThatOnlySizeTheJvmDoNotForkAndSayTheyDoNotApply() throws IOException {
        final var jvmArgs = List.of("-Xmx1g", "-Xss4m", "-XX:+UseSerialGC", "-XX:MaxMetaspaceSize=512m");
        assertEquals(Optional.empty(), EmbeddedFallback.reason(javatools(25, true), 25, 25, HEAP, List.of(), jvmArgs, new Properties()));
        assertEquals(List.of("-Xmx1g", "-XX:+UseSerialGC", "-XX:MaxMetaspaceSize=512m"), EmbeddedFallback.notApplied(List.of(NATIVE_ACCESS), jvmArgs));
        // -Xss applies: the compile's thread gets that stack
        assertEquals(4L << 20, EmbeddedCompileOptions.threadStackSize(jvmArgs));
        assertEquals(0, EmbeddedCompileOptions.threadStackSize(List.of("-Xmx1g")));
    }

    @Test
    void aDaemonSystemPropertyThatTheCompilerReadsForks() throws IOException {
        final var daemon = new Properties();
        daemon.setProperty("user.home", "/home/someone");
        // the runtime's, which it hands to a program: no compile runs one
        daemon.setProperty("xvm.db.impl", "json");
        assertEquals(Optional.empty(), EmbeddedFallback.reason(javatools(25, true), 25, 25, HEAP, List.of(), List.of(),
            daemon));
        // as org.gradle.jvmargs=-Dxtc.debug=false or systemProp.xtc.debug=false set it: the constant pool's order
        daemon.setProperty("xtc.debug", "false");
        final var reason = EmbeddedFallback.reason(javatools(25, true), 25, 25, HEAP, List.of(), List.of(), daemon)
            .orElseThrow();
        assertTrue(reason.contains("the daemon has the system properties [xtc.debug=false]"), reason);
    }

    @Test
    void thePluginsOwnJvmOptionsAreClassifiedAsTheTasks() throws IOException {
        final var reason = EmbeddedFallback.reason(javatools(25, true), 25, 25, HEAP, List.of("--enable-preview"),
            List.of(), new Properties()).orElseThrow();
        assertTrue(reason.contains("its JVM options [--enable-preview]"), reason);
        // the default, which cannot matter to a compile, neither forks nor is worth a line
        assertEquals(Optional.empty(), EmbeddedFallback.reason(javatools(25, true), 25, 25, HEAP, List.of(NATIVE_ACCESS),
            List.of(), new Properties()));
        assertEquals(List.of(), EmbeddedFallback.notApplied(List.of(NATIVE_ACCESS), List.of()));
        assertEquals(1L << 20, EmbeddedCompileOptions.threadStackSize(EmbeddedFallback.launched(List.of("-Xss1m"),
            List.of())));
    }

    // a jar with EmbeddingSupport's class file header for the given Java, and with or without the output API's class
    private File javatools(final int java, final boolean withApi) throws IOException {
        final var jar = dir.resolve("javatools-" + java + "-" + withApi + ".jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(EmbeddedFallback.CLASS_ENTRY));
            out.write(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, (byte) (java + 44)});
            out.closeEntry();
            if (withApi) {
                out.putNextEntry(new JarEntry(EmbeddedFallback.API_ENTRY));
                out.closeEntry();
            }
        }
        return jar.toFile();
    }
}
