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
 *                       heap can be. One in {@code jvmArgs} takes precedence
 */
public record CompilerProcessOptions(String javaExecutable, List<String> jvmArgs, @Nullable String maxHeap) {
    private static final long LARGEST_DEFAULT_HEAP = 4L << 30;

    public CompilerProcessOptions {
        jvmArgs = List.copyOf(jvmArgs);
        maxHeap = maxHeap == null
            ? defaultMaxHeap(ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class).getTotalMemorySize())
            : maxHeap;
    }

    /**
     * @param memory the memory of the machine, or of the container, in bytes
     * @return the maximum heap without a setting
     */
    static String defaultMaxHeap(final long memory) {
        return (Math.min(memory / 4, LARGEST_DEFAULT_HEAP) >> 20) + "m";
    }
}
