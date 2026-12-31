package org.xtclang.plugin.runtime;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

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
    private static final String SIZE = "[0-9]+[kKmMgGtT]?";
    private static final Pattern MAXIMUM = Pattern.compile("(?:-Xmx|-XX:MaxHeapSize=)" + SIZE);
    private static final Pattern INITIAL = Pattern.compile("(?:-Xms|-XX:(?:Initial|Min)HeapSize=)(" + SIZE + ")");
    private static final Pattern RAM_LIMIT = Pattern.compile("-XX:MaxRAM(?:=" + SIZE +
        "|Fraction=[0-9]+|Percentage=[0-9]+(?:[.][0-9]+)?)");
    private static final Pattern STACK = Pattern.compile("-Xss" + SIZE);
    private static final List<String> ENVIRONMENT = List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS");

    public CompilerProcessOptions {
        jvmArgs = List.copyOf(jvmArgs);
        if (jvmArgs.stream().anyMatch(CompilerProcessOptions::setsMaximum)) {
            maxHeap = null;
        } else {
            if (maxHeap == null) {
                maxHeap = defaultMaxHeap(
                    ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class).getTotalMemorySize());
            }
            for (final String arg : jvmArgs) {
                final var initial = INITIAL.matcher(arg);
                if (initial.matches() && maxHeap.matches(SIZE) && bytes(initial.group(1)) > bytes(maxHeap)) {
                    throw new IllegalArgumentException(arg + " exceeds the compiler process maximum heap " + maxHeap +
                        ". Set embeddedMaxHeap or -Xmx to a compatible size.");
                }
            }
        }
    }

    private static long bytes(final String size) {
        final int power = "kmgt".indexOf(Character.toLowerCase(size.charAt(size.length() - 1))) + 1;
        final String digits = power == 0 ? size : size.substring(0, size.length() - 1);
        return Math.multiplyExact(Long.parseLong(digits), 1L << (10 * power));
    }

    /**
     * @return why the requested JVM needs a fresh launch. Let Java interpret opaque settings in the project
     *         directory instead of trying to expand argument files, agents or environment options here.
     */
    public static Optional<String> freshJvmReason(final List<String> jvmArgs) {
        for (final String name : ENVIRONMENT) {
            final String value = System.getenv(name);
            if (value != null && !value.isBlank()) {
                return Optional.of(name + " needs a JVM of the task's own");
            }
        }
        for (final String arg : jvmArgs) {
            if (!reusable(arg)) {
                final String what = arg.startsWith("@") ? "a Java argument file" : "a task JVM option";
                return Optional.of(what + " needs a JVM of the task's own");
            }
        }
        return Optional.empty();
    }

    private static boolean setsMaximum(final String arg) {
        return MAXIMUM.matcher(arg).matches() || RAM_LIMIT.matcher(arg).matches();
    }

    private static boolean reusable(final String arg) {
        return setsMaximum(arg) || INITIAL.matcher(arg).matches() || STACK.matcher(arg).matches()
            || arg.equals("-ea") || arg.equals("-da") || arg.equals("--enable-preview")
            || arg.equals("--enable-native-access=ALL-UNNAMED")
            || arg.equals("-Dfile.encoding=UTF-8")
            || arg.equals("-Dxtc.debug=true") || arg.equals("-Dxtc.debug=false")
            || arg.startsWith("-Dxtc.cache.directory=");
    }

    /**
     * @param memory the memory of the machine, or of the container, in bytes
     * @return the maximum heap without a setting
     */
    static String defaultMaxHeap(final long memory) {
        return (Math.min(memory / 4, LARGEST_DEFAULT_HEAP) >> 20) + "m";
    }
}
