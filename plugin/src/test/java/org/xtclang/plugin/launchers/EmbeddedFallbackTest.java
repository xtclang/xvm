package org.xtclang.plugin.launchers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xtclang.plugin.launchers.EmbeddedFallback.Daemon;

/**
 * The reasons for which an EMBEDDED compile runs ATTACHED instead, each against a javatools jar made for it, and the
 * real javatools jar, which has what they read.
 */
class EmbeddedFallbackTest {
    private static final long HEAP = 2L << 30;
    private static final Daemon DAEMON = new Daemon(25, false, HEAP);

    @TempDir
    Path dir;

    @Test
    void aJavatoolsWithTheModuleSetCallCompilesInADaemonThatRunsItsJava() throws IOException {
        assertEquals(Optional.empty(), EmbeddedFallback.reason(javatools(25, false, true), DAEMON, 25));
    }

    @Test
    void aDaemonOlderThanJavatoolsForks() throws IOException {
        final String reason = EmbeddedFallback.reason(javatools(25, false, true), new Daemon(21, false, HEAP), 25)
            .orElseThrow();
        assertTrue(reason.contains("the daemon runs Java 21, and javatools needs Java 25"), reason);
        assertTrue(reason.contains("the toolchain's Java 25 runs it forked"), reason);
    }

    @Test
    void aJavatoolsThatUsesPreviewFeaturesForksUnlessTheDaemonEnablesThem() throws IOException {
        final File preview = javatools(25, true, true);
        final String reason = EmbeddedFallback.reason(preview, DAEMON, 25).orElseThrow();
        assertTrue(reason.contains("javatools uses preview features of Java 25"), reason);
        assertEquals(Optional.empty(), EmbeddedFallback.reason(preview, new Daemon(25, true, HEAP), 25));
        // enabling the preview features of a newer Java does not help
        final String newer = EmbeddedFallback.reason(preview, new Daemon(26, true, HEAP), 25).orElseThrow();
        assertTrue(newer.contains("which only Java 25 runs, and the daemon runs Java 26"), newer);
    }

    @Test
    void aJavatoolsWithoutTheModuleSetCallForks() throws IOException {
        final String reason = EmbeddedFallback.reason(javatools(25, false, false), DAEMON, 25).orElseThrow();
        assertTrue(reason.contains("has no module-set compile API"), reason);
    }

    @Test
    void aCompilerProcessNeedsOnlyTheModuleSetCall() throws IOException {
        // whatever Java it was built for, as the toolchain's runs it
        assertEquals(Optional.empty(), EmbeddedFallback.processReason(javatools(99, true, true),
            List.of("-Xss4m", "-Dsecret=1", "-Xmx1g", "-Xms64m",
                "-XX:MaxMetaspaceSize=256m", "-XX:ReservedCodeCacheSize=128M")));
        final String reason = EmbeddedFallback.processReason(javatools(25, false, false), List.of()).orElseThrow();
        assertTrue(reason.contains("has no module-set compile API"), reason);
        final String unreadable = EmbeddedFallback.processReason(dir.resolve("none.jar").toFile(), List.of()).orElseThrow();
        assertTrue(unreadable.contains("cannot be read"), unreadable);
    }

    @Test
    void aTaskThatAsksForADebuggerAnAgentARecordingALogOrADumpForks() throws IOException {
        for (final String arg : List.of("-agentlib:jdwp=secret", "-agentpath:secret", "-javaagent:secret.jar",
                "-Xrunsecret", "-XX:StartFlightRecording=filename=secret", "-Xlog:gc*:file=secret", "-verbose:gc",
                "-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=secret", "-XX:ErrorFile=secret",
                "-XX:+LogCompilation", "-XX:+LogVMOutput", "-XX:LogFile=secret", "@secret",
                "--patch-module=secret", "-XX:MaxMetaspaceSize=secret", "-XX:ReservedCodeCacheSize=32msecret",
                "-XX:MaxRAMPercentage=secret", "-XX:Flags=secret", "-Xmx1gsecret")) {
            final String reason = EmbeddedFallback.processReason(javatools(25, false, true), List.of("-Xss4m", arg))
                .orElseThrow();
            assertTrue(reason.contains("needs a JVM of the task's own"), reason);
            assertFalse(reason.contains("secret"), reason);
        }
    }

    @Test
    void aDaemonWithTooSmallAHeapForks() throws IOException {
        final File javatools = javatools(25, false, true);
        final String reason =
            EmbeddedFallback.reason(javatools, new Daemon(25, false, EmbeddedFallback.MIN_HEAP - 1), 25)
            .orElseThrow();
        assertTrue(reason.contains("below the " + (EmbeddedFallback.MIN_HEAP >> 20) + " MiB"), reason);
        assertEquals(Optional.empty(), EmbeddedFallback.reason(javatools,
            new Daemon(25, false, EmbeddedFallback.MIN_HEAP), 25));
    }

    @Test
    void theRealJavatoolsHasWhatTheChecksReadAndCompilesInThisJvm() throws IOException, URISyntaxException {
        final File javatools = realJavatools();
        // a renamed class would otherwise send every EMBEDDED compile ATTACHED, as if the XDK were older than the
        // plugin
        try (var jar = new ZipFile(javatools)) {
            assertNotNull(jar.getEntry(EmbeddedFallback.API_ENTRY), EmbeddedFallback.API_ENTRY);
            assertNotNull(jar.getEntry(EmbeddedFallback.CLASS_ENTRY), EmbeddedFallback.CLASS_ENTRY);
        }
        assertEquals(Optional.empty(), EmbeddedFallback.reason(javatools, new Daemon(Runtime.version().feature(), false,
            HEAP), 0));
    }

    // a jar with EmbeddingSupport's class file header for the given Java, and with or without the output API's class
    private File javatools(final int java, final boolean preview, final boolean withApi) throws IOException {
        final Path jar = dir.resolve("javatools-" + java + "-" + preview + "-" + withApi + ".jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(EmbeddedFallback.CLASS_ENTRY));
            final byte minor = preview ? (byte) 0xFF : 0;
            out.write(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, minor, minor, 0,
                (byte) (java + 44)});
            out.closeEntry();
            if (withApi) {
                out.putNextEntry(new JarEntry(EmbeddedFallback.API_ENTRY));
                out.closeEntry();
            }
        }
        return jar.toFile();
    }

    // the javatools jar of the plugin's tests, as the XDK's build consumes it
    private static File realJavatools() throws IOException, URISyntaxException {
        final URL resource = Objects.requireNonNull(EmbeddedFallbackTest.class.getResource("/embedded-runtime/javatools"),
            "embedded-runtime/javatools");
        try (Stream<Path> jars = Files.list(Path.of(resource.toURI()))) {
            return jars.filter(path -> path.toString().endsWith(".jar")).findFirst().orElseThrow().toFile();
        }
    }
}
