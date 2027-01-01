package org.xtclang.plugin.launchers;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.xtclang.plugin.XtcPluginConstants;
import org.xtclang.plugin.runtime.CompilerProcessOptions;
import org.xtclang.plugin.runtime.DaemonHeap;

/**
 * The check that a compile task set to EMBEDDED makes before it compiles. {@link #processReason} says why a compiler
 * process cannot run the compile, and {@link #reason}, with {@code embeddedKeepBetweenBuilds} off, why the daemon
 * cannot. The task then compiles ATTACHED. {@link #unusable} says why the XDK cannot compile EMBEDDED at all, which fails
 * the task.
 *
 * <p>The daemon cannot run the compile only where its Java is older than the one javatools was built for, or javatools
 * uses preview features, which only the Java it was built for runs, and only with them enabled; or the daemon's heap is
 * smaller than a compile needs. A compile in a compiler process needs reusable JVM options, and no JVM options in the
 * environment.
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
     * @param javatoolsJar the javatools jar of the compile
     * @return why no EMBEDDED compile can use the jar, if none can: it cannot be read, or it has no module-set call, as
     *         the XDK is older than the plugin
     */
    public static Optional<String> unusable(final File javatoolsJar) {
        try (var jar = new ZipFile(javatoolsJar)) {
            return jar.getEntry(API_ENTRY) != null ? Optional.empty() :
                Optional.of("The XDK is older than the Gradle plugin: its " + javatoolsJar.getName() + " has no module-set" +
                    " compile API, which embedded compiles need. Use the XDK of the plugin's version, or compile attached, with " +
                    XtcPluginConstants.PROPERTY_DEFAULT_EXECUTION_MODE + "=attached or the task's executionMode");
        } catch (final IOException e) {
            return Optional.of(unreadable(javatoolsJar, e));
        }
    }

    /**
     * @param javatoolsJar  the javatools jar of the compile, which is not {@link #unusable}
     * @param daemon        the daemon's JVM
     * @param toolchainJava the feature version of the toolchain's Java, which a forked compile runs; 0 if unknown
     * @return why the compile cannot run in the daemon, if it cannot
     */
    public static Optional<String> reason(final File javatoolsJar, final Daemon daemon, final int toolchainJava) {
        final String forked = toolchainJava > 0 ? "; the toolchain's Java " + toolchainJava + " runs it forked" : "";
        try (var jar = new ZipFile(javatoolsJar)) {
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
     * Check whether Java can run these options in a shared process.
     * Only the Java launcher interprets argument files and inherited JVM options.
     *
     * @param jvmArgs the task's JVM arguments
     * @return why the compile cannot run in a compiler process, if it cannot
     */
    public static Optional<String> processReason(final List<String> jvmArgs) {
        return CompilerProcessOptions.freshJvmReason(jvmArgs);
    }

    private static String unreadable(final File javatoolsJar, final IOException e) {
        return "The XDK's javatools jar (" + javatoolsJar + ") cannot be read: " + e.getMessage();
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
