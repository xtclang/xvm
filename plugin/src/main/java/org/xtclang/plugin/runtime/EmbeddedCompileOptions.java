package org.xtclang.plugin.runtime;

import java.io.File;
import java.util.List;
import java.util.Locale;

/**
 * What an EMBEDDED compile takes from its task besides the compile request: what a forked compile's JVM would have.
 *
 * @param enableAssertions whether the compiler runs with assertions enabled, as the task's {@code enableAssertions}
 *                         gives a forked compile {@code -ea}; the compiler's output still depends on it (#825)
 * @param threadStackSize  the compile thread's stack, in bytes, from the task's {@code -Xss}, as a forked compile's main
 *                         thread would have it; 0 for the JVM's default
 * @param copies           where the private copies of javatools and of the core modules go ({@link ContentStore})
 * @param keepBetweenBuilds whether the compile-only runtime is kept for the daemon's later builds, as
 *                         {@code xtcEmbeddedKeepBetweenBuilds} asks, if the daemon's heap allows it
 * @param build            the build, as the time Gradle started it, which the task gets from Gradle for each build
 *                         and by which the kept compile-only runtimes know it
 */
public record EmbeddedCompileOptions(boolean enableAssertions, long threadStackSize, File copies,
                                     boolean keepBetweenBuilds, long build) {
    /**
     * @param jvmArgs a task's JVM arguments
     * @return the stack size that the last {@code -Xss} among them gives, in bytes; 0 if none does
     */
    public static long threadStackSize(final List<String> jvmArgs) {
        long size = 0;
        for (final var arg : jvmArgs) {
            if (arg.startsWith("-Xss")) {
                size = bytes(arg.substring(4));
            }
        }
        return size;
    }

    private static long bytes(final String value) {
        final var text = value.trim().toLowerCase(Locale.ROOT);
        final long unit = switch (text.isEmpty() ? ' ' : text.charAt(text.length() - 1)) {
            case 'k' -> 1L << 10;
            case 'm' -> 1L << 20;
            case 'g' -> 1L << 30;
            default -> 1;
        };
        final var digits = unit == 1 ? text : text.substring(0, text.length() - 1);
        try {
            return Long.parseLong(digits) * unit;
        } catch (final NumberFormatException e) {
            return 0;
        }
    }
}
