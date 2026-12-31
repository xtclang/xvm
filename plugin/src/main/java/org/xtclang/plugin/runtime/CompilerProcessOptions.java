package org.xtclang.plugin.runtime;

import java.lang.management.ManagementFactory;
import java.util.List;

import com.sun.management.OperatingSystemMXBean;

import org.jetbrains.annotations.Nullable;

/**
 * The JVM of a compiler process.
 *
 * @param javaExecutable the toolchain's {@code java}, as a forked compile's
 * @param jvmArgs        the task's JVM arguments, as a forked compile's; tasks whose arguments differ get a process each
 * @param maxHeap        the maximum heap, as {@code -Xmx} takes it; null for the default, a quarter of the memory, as a
 *                       forked compile's, but no more than 4 GiB, as an idle process holds more memory the larger its
 *                       heap can be. It is null afterwards if {@code jvmArgs} size the heap, which takes precedence
 */
public record CompilerProcessOptions(String javaExecutable, List<String> jvmArgs, @Nullable String maxHeap) {
    private static final long LARGEST_DEFAULT_HEAP = 4L << 30;
    // MaxRAM is also the start of MaxRAMPercentage and MaxRAMFraction, which the JVM ignores beside an -Xmx
    private static final List<String> MAX_HEAP = List.of("-Xmx", "-XX:MaxHeapSize", "-XX:MaxRAM");
    // with which the JVM does not start if the default is smaller
    private static final List<String> INITIAL_HEAP = List.of("-Xms", "-XX:InitialHeapSize", "-XX:MinHeapSize");

    public CompilerProcessOptions {
        jvmArgs = List.copyOf(jvmArgs);
        if (hasAny(jvmArgs, MAX_HEAP)) {
            maxHeap = null;
        } else if (maxHeap == null && !hasAny(jvmArgs, INITIAL_HEAP)) {
            maxHeap = defaultMaxHeap(
                ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class).getTotalMemorySize());
        }
    }

    private static boolean hasAny(final List<String> jvmArgs, final List<String> options) {
        return jvmArgs.stream().anyMatch(arg -> options.stream().anyMatch(arg::startsWith));
    }

    /**
     * @param memory the memory of the machine, or of the container, in bytes
     * @return the maximum heap without a setting
     */
    static String defaultMaxHeap(final long memory) {
        return (Math.min(memory / 4, LARGEST_DEFAULT_HEAP) >> 20) + "m";
    }
}
