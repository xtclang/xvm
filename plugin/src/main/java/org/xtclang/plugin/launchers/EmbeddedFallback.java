package org.xtclang.plugin.launchers;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

/**
 * Why a compile task set to EMBEDDED cannot compile in the daemon, and compiles ATTACHED instead: the daemon's Java is
 * older than the one javatools was built for, the javatools jar predates the module-set call, as an older XDK's does,
 * the daemon's heap is smaller than a compile needs, the JVM options of a forked compile, the plugin's own and the
 * task's {@code jvmArgs}, hold one that can change what the compiler writes, which the daemon cannot take, or the
 * daemon has a system property that the compiler reads, which a forked compile would not have.
 */
public final class EmbeddedFallback {
    /**
     * The smallest configured maximum heap with which EMBEDDED compiles in the daemon, Gradle's default: the XDK's libraries, the
     * largest compiles there are, fail in a 448 MiB or 384 MiB daemon, with an OutOfMemoryError or a garbage collector
     * that thrashes, and compile in a 512 MiB one, though the XDK's own build, whose daemon also configures and compiles
     * the build logic, is better given 1 GiB or more.
     */
    static final long MIN_HEAP = 512L << 20;

    // the module-set call's output API, the newest part of what EMBEDDED uses
    static final String API_ENTRY = "org/xvm/api/ModuleSetBuild$ModuleFile.class";
    static final String CLASS_ENTRY = "org/xvm/api/EmbeddingSupport.class";

    /**
     * The prefix of the system properties that the compiler reads: javatools reads {@code xtc.debug}, which orders the
     * constant pool, and no other on a compile's path; the prefix is the compiler's, for those it may read later. The
     * {@code xvm.} properties are the runtime's, which it hands to a program, and no compile runs one.
     */
    static final String COMPILER_PROPERTIES = "xtc.";

    // the plugin's own options for every launched JVM that cannot matter to a compile: not worth a line
    private static final List<String> SILENT = List.of("--enable-native-access=");

    private EmbeddedFallback() {
    }

    /**
     * Arguments of a task's {@code jvmArgs} that size or observe a forked compile's JVM, and cannot change what the
     * compiler writes; in the daemon they do not apply, which the build says. {@code -Xss} is not among them: an
     * EMBEDDED compile runs on a thread with that stack.
     */
    private static final List<String> SIZING = List.of("-Xmx", "-Xms", "-Xmn", "-XX:MaxMetaspaceSize=",
        "-XX:MetaspaceSize=", "-XX:MaxDirectMemorySize=", "-XX:ReservedCodeCacheSize=", "-XX:MaxRAM",
        "-XX:InitialRAMPercentage=", "-XX:MinRAMPercentage=", "-XX:MaxRAMPercentage=", "-XX:+Use", "-XX:-Use",
        "-XX:ParallelGCThreads=", "-XX:ConcGCThreads=", "-XX:MaxGCPauseMillis=", "-XX:+HeapDumpOnOutOfMemoryError",
        "-XX:HeapDumpPath=", "-XX:+ExitOnOutOfMemoryError", "-XX:+CrashOnOutOfMemoryError", "-Xlog", "-verbose:gc",
        "--enable-native-access=");

    /**
     * @param javatoolsJar the javatools jar of the compile
     * @param daemonJava   the feature version of the daemon's Java
     * @param toolchainJava the feature version of the toolchain's Java, which a forked compile runs; 0 if unknown
     * @param maxHeap      the daemon's configured maximum heap, in bytes ({@link org.xtclang.plugin.runtime.DaemonHeap})
     * @param options      the plugin's own JVM options for a launched JVM, but {@code -ea}, which
     *                     {@code enableAssertions} gives
     * @param jvmArgs      the task's JVM arguments
     * @param daemon       the daemon's system properties
     * @return why the compile cannot run in the daemon, if it cannot
     */
    public static Optional<String> reason(final File javatoolsJar, final int daemonJava, final int toolchainJava,
            final long maxHeap, final List<String> options, final List<String> jvmArgs, final Properties daemon) {
        final var changing = launched(options, jvmArgs).stream()
            .filter(arg -> !arg.startsWith("-Xss") && !isSizing(arg))
            .toList();
        if (!changing.isEmpty()) {
            return Optional.of("its JVM options " + changing + " can change what a forked compile writes, as -D, -ea or"
                + " -da, or an agent does, or are not known not to, and a compile in the daemon cannot take them");
        }
        final var read = daemon.stringPropertyNames().stream()
            .filter(name -> name.startsWith(COMPILER_PROPERTIES))
            .sorted()
            .map(name -> name + '=' + daemon.getProperty(name))
            .toList();
        if (!read.isEmpty()) {
            return Optional.of("the daemon has the system properties " + read + ", which the compiler reads and a forked"
                + " compile does not get (org.gradle.jvmargs or systemProp in gradle.properties)");
        }
        try (var jar = new ZipFile(javatoolsJar)) {
            if (jar.getEntry(API_ENTRY) == null) {
                return Optional.of("its javatools jar (" + javatoolsJar.getName() + ") has no module-set compile API, as"
                    + " an XDK older than the plugin has");
            }
            final var entry = jar.getEntry(CLASS_ENTRY);
            final int needed = entry == null ? 0 : classFileJava(jar.getInputStream(entry).readNBytes(8));
            if (daemonJava < needed) {
                return Optional.of("the daemon runs Java " + daemonJava + ", and javatools needs Java " + needed
                    + (toolchainJava > 0 ? "; the toolchain's Java " + toolchainJava + " runs it forked" : ""));
            }
        } catch (final IOException e) {
            return Optional.of("its javatools jar (" + javatoolsJar + ") cannot be read: " + e.getMessage());
        }
        if (maxHeap < MIN_HEAP) {
            return Optional.of("the daemon's maximum heap is " + (maxHeap >> 20) + " MiB, below the " + (MIN_HEAP >> 20)
                + " MiB that a compile in the daemon needs (org.gradle.jvmargs)");
        }
        return Optional.empty();
    }

    /**
     * @param options the plugin's own JVM options for a launched JVM
     * @param jvmArgs the task's JVM arguments
     * @return those that only size or observe a forked compile's JVM, which do not apply to a compile in the daemon,
     *         but the plugin's own that cannot matter to a compile
     */
    public static List<String> notApplied(final List<String> options, final List<String> jvmArgs) {
        return launched(options, jvmArgs).stream()
            .filter(EmbeddedFallback::isSizing)
            .filter(arg -> SILENT.stream().noneMatch(arg::startsWith))
            .toList();
    }

    /**
     * @return the JVM options of a forked compile, but {@code -ea}, which {@code enableAssertions} gives: the plugin's
     *         own, then the task's {@code jvmArgs}
     */
    public static List<String> launched(final List<String> options, final List<String> jvmArgs) {
        return Stream.concat(options.stream(), jvmArgs.stream()).toList();
    }

    private static boolean isSizing(final String arg) {
        return SIZING.stream().anyMatch(arg::startsWith);
    }

    // the Java feature version of a class file's major version, which follows its magic number and minor version
    static int classFileJava(final byte[] header) {
        if (header.length < 8 || (header[0] & 0xFF) != 0xCA || (header[1] & 0xFF) != 0xFE) {
            return 0;
        }
        return (((header[6] & 0xFF) << 8) | (header[7] & 0xFF)) - 44;
    }
}
