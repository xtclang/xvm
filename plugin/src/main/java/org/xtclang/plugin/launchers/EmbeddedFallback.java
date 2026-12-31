package org.xtclang.plugin.launchers;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.xtclang.plugin.runtime.DaemonHeap;

/**
 * The check that a compile task set to EMBEDDED makes before it compiles: {@link #reason} reads the javatools jar and
 * the daemon it would run in, and answers why the daemon cannot run the compile, in which case the task compiles
 * ATTACHED instead, or nothing, in which case it compiles EMBEDDED.
 *
 * <p>The daemon cannot run the compile only where its Java is older than the one javatools was built for, or javatools
 * uses preview features, which only the Java it was built for runs, and only with them enabled; the javatools jar predates
 * the module-set call, as an older XDK's does; or the daemon's heap is smaller than a compile needs. A compile in a
 * compiler process needs only the module-set call, and takes the task's {@code jvmArgs}, but for those that are for one
 * JVM, such as an agent's ({@link #processReason}).
 *
 * <p>Nothing of a task makes a compile in the daemon fork. Its {@code jvmArgs} configure a forked compile's JVM, which
 * that compile does not have, and none of them changes what the compiler writes: no system property that it reads does,
 * though one that names an unusable module index directory, {@code xtc.cache.directory}, makes a forked compile warn; and
 * assertions, enabled or not, do not change its output (#825). Its {@code rebuild = false} keeps, in a forked compile, a module
 * whose file is newer than its sources; EMBEDDED compiles every module of a task that runs, as Gradle runs only a task
 * whose inputs changed.
 */
public final class EmbeddedFallback {
    /**
     * The smallest configured maximum heap with which EMBEDDED compiles in the daemon, Gradle's default: the XDK's
     * libraries, the largest compiles there are, fail in a 448 MiB or 384 MiB daemon, with an OutOfMemoryError or a
     * garbage collector that thrashes, and compile in a 512 MiB one, though the XDK's own build, whose daemon also
     * configures and compiles the build logic, is better given 1 GiB or more.
     */
    static final long MIN_HEAP = 512L << 20;

    // the module-set call's output API, the newest part of what EMBEDDED uses; EmbeddedFallbackTest finds both in the
    // javatools jar that the plugin's tests use
    static final String API_ENTRY = "org/xvm/api/ModuleSetBuild$ModuleFile.class";
    static final String CLASS_ENTRY = "org/xvm/api/EmbeddingSupport.class";

    // the minor version of a class file that uses the preview features of its major version
    private static final int PREVIEW_MINOR = 0xFFFF;

    // JVM arguments for a debugger, an agent, a recording, a log or a dump, which are for one compile and its JVM's end.
    // A compiler process logs nothing to its standard output, which is for its answers, and deletes its working directory,
    // where the JVM puts a dump
    private static final List<String> OF_ONE_JVM = List.of("-agentlib", "-agentpath", "-javaagent", "-Xrun",
        "-XX:StartFlightRecording", "-Xlog", "-verbose", "-XX:+HeapDump", "-XX:HeapDumpPath", "-XX:ErrorFile",
        "-XX:+LogCompilation", "-XX:+LogVMOutput", "-XX:LogFile");

    private EmbeddedFallback() {
    }

    /**
     * The daemon's JVM, as far as it decides whether a compile can run in it.
     *
     * @param java    the feature version of its Java
     * @param preview whether it runs with preview features enabled
     * @param maxHeap its configured maximum heap, in bytes ({@link DaemonHeap})
     */
    public record Daemon(int java, boolean preview, long maxHeap) {
        /**
         * @return the JVM that this runs in
         */
        public static Daemon current() {
            return new Daemon(Runtime.version().feature(),
                ManagementFactory.getRuntimeMXBean().getInputArguments().contains("--enable-preview"),
                DaemonHeap.maximum());
        }
    }

    /**
     * @param javatoolsJar  the javatools jar of the compile
     * @param daemon        the daemon's JVM
     * @param toolchainJava the feature version of the toolchain's Java, which a forked compile runs; 0 if unknown
     * @return why the compile cannot run in the daemon, if it cannot
     */
    public static Optional<String> reason(final File javatoolsJar, final Daemon daemon, final int toolchainJava) {
        final String forked = toolchainJava > 0 ? "; the toolchain's Java " + toolchainJava + " runs it forked" : "";
        try (var jar = new ZipFile(javatoolsJar)) {
            if (jar.getEntry(API_ENTRY) == null) {
                return Optional.of(noCall(javatoolsJar));
            }
            final ZipEntry entry = jar.getEntry(CLASS_ENTRY);
            final byte[] header = entry == null ? new byte[0] : jar.getInputStream(entry).readNBytes(8);
            final int needed = classFileJava(header);
            // class files that use preview features load in the Java that they were compiled for, and in no newer one
            if (usesPreview(header) && daemon.java() > needed) {
                return Optional.of("javatools uses preview features of Java " + needed + ", which only Java " + needed +
                    " runs, and the daemon runs Java " + daemon.java() + forked);
            }
            if (daemon.java() < needed) {
                return Optional.of("the daemon runs Java " + daemon.java() + ", and javatools needs Java " + needed +
                    forked);
            }
            if (usesPreview(header) && !daemon.preview()) {
                return Optional.of("javatools uses preview features of Java " + needed + ", which the daemon has not" +
                    " enabled (--enable-preview in org.gradle.jvmargs)" + forked);
            }
        } catch (final IOException e) {
            return Optional.of(unreadable(javatoolsJar, e));
        }
        if (daemon.maxHeap() < MIN_HEAP) {
            return Optional.of("the daemon's maximum heap is " + (daemon.maxHeap() >> 20) + " MiB, below the " +
                (MIN_HEAP >> 20) + " MiB that a compile in the daemon needs (org.gradle.jvmargs)");
        }
        return Optional.empty();
    }

    /**
     * The same for a compile in a compiler process: that has the forked compile's Java and options and a heap of its
     * own, so only a javatools without the module-set call cannot compile in it. A task whose JVM arguments ask for a
     * debugger, an agent, a recording, a log or a heap dump gets a JVM that starts and ends with its compile.
     *
     * @param javatoolsJar the javatools jar of the compile
     * @param jvmArgs      the task's JVM arguments
     * @return why the compile cannot run in a compiler process, if it cannot
     */
    public static Optional<String> processReason(final File javatoolsJar, final List<String> jvmArgs) {
        final var ofOneJvm = OF_ONE_JVM.stream()
            .filter(option -> jvmArgs.stream().anyMatch(arg -> arg.startsWith(option)))
            .findFirst();
        if (ofOneJvm.isPresent()) {
            return Optional.of("a task's jvmArgs have " + ofOneJvm.get() + ", which needs a JVM of the task's own");
        }
        try (var jar = new ZipFile(javatoolsJar)) {
            return jar.getEntry(API_ENTRY) == null ? Optional.of(noCall(javatoolsJar)) : Optional.empty();
        } catch (final IOException e) {
            return Optional.of(unreadable(javatoolsJar, e));
        }
    }

    private static String noCall(final File javatoolsJar) {
        return "its javatools jar (" + javatoolsJar.getName() + ") has no module-set compile API, as an XDK older than" +
            " the plugin has";
    }

    private static String unreadable(final File javatoolsJar, final IOException e) {
        return "its javatools jar (" + javatoolsJar + ") cannot be read: " + e.getMessage();
    }

    // the Java feature version of a class file's major version, which follows its magic number and minor version
    static int classFileJava(final byte[] header) {
        if (!isClassFile(header)) {
            return 0;
        }
        return (((header[6] & 0xFF) << 8) | (header[7] & 0xFF)) - 44;
    }

    private static boolean usesPreview(final byte[] header) {
        return isClassFile(header) && (((header[4] & 0xFF) << 8) | (header[5] & 0xFF)) == PREVIEW_MINOR;
    }

    private static boolean isClassFile(final byte[] header) {
        return header.length >= 8 && (header[0] & 0xFF) == 0xCA && (header[1] & 0xFF) == 0xFE;
    }
}
