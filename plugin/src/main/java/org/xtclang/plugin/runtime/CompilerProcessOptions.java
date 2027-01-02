package org.xtclang.plugin.runtime;

import java.lang.management.ManagementFactory;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.sun.management.OperatingSystemMXBean;

import org.jetbrains.annotations.Nullable;

/**
 * The JVM of a compiler process.
 *
 * @param javaExecutable the toolchain's {@code java}, as a forked compile's
 * @param jvmArgs        the task's JVM arguments, as a forked compile's; tasks whose arguments differ get a process each
 * @param maxHeap        the maximum heap, as {@code -Xmx} takes it; null for the default, a quarter of the memory, as a
 *                       forked compile's, but no more than 4 GiB, as an idle process holds more memory the larger its
 *                       heap can be. It is null afterwards if {@code jvmArgs} set the maximum heap, which takes
 *                       precedence, and the initial heap that they set if that is more than the default
 */
public record CompilerProcessOptions(String javaExecutable, List<String> jvmArgs, @Nullable String maxHeap) {
    private static final long LARGEST_DEFAULT_HEAP = 4L << 30;
    private static final String SIZE = "[0-9]+[kKmMgGtT]?";
    private static final Pattern MAXIMUM = Pattern.compile("(?:-Xmx|-XX:MaxHeapSize=)" + SIZE);
    private static final Pattern INITIAL = Pattern.compile("(?:-Xms|-XX:(?:Initial|Min)HeapSize=)(" + SIZE + ")");
    private static final Pattern RAM_LIMIT = Pattern.compile("-XX:MaxRAM(?:=" + SIZE +
        "|Fraction=[0-9]+|Percentage=[0-9]+(?:[.][0-9]+)?)");
    private static final Pattern NON_HEAP_SIZE = Pattern.compile(
        "(?:-Xss|-XX:(?:MaxMetaspaceSize|ReservedCodeCacheSize)=)" + SIZE);
    private static final List<String> ENVIRONMENT = List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS");
    private static final List<String> READS_FILES = List.of("@", "-javaagent:", "-agentlib:", "-agentpath:", "-XX:Flags=",
        "-XX:VMOptionsFile=");

    // Java splits the environment's options at white space, and takes the quotes away
    private static final Pattern OPTION_BREAK = Pattern.compile("[\\s\"']+");

    private static final Pattern OPTION_NAME = Pattern.compile("-XX:[+-]?[A-Za-z0-9]+");

    public CompilerProcessOptions {
        jvmArgs = List.copyOf(jvmArgs);
        maxHeap = effectiveMaxHeap(jvmArgs, maxHeap);
    }

    static @Nullable String effectiveMaxHeap(final List<String> jvmArgs, final @Nullable String requested) {
        if (jvmArgs.stream().anyMatch(CompilerProcessOptions::setsMaximum)) {
            return null;
        }
        if (requested == null) {
            final String byDefault = defaultMaxHeap(
                ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class).getTotalMemorySize());
            // as Java raises its own default to an initial heap above it
            return Stream.concat(Stream.of(byDefault), initialHeaps(jvmArgs))
                .max(Comparator.comparingLong(CompilerProcessOptions::bytes)).orElseThrow();
        }
        final String maximum = requested.trim();
        final long limit;
        try {
            limit = maximum.matches(SIZE) ? bytes(maximum) : 0;
        } catch (final ArithmeticException | NumberFormatException e) {
            throw new IllegalArgumentException("Invalid embeddedMaxHeap: " + maximum, e);
        }
        if (limit <= 0) {
            throw new IllegalArgumentException("Invalid embeddedMaxHeap: " + maximum + ". Use a size such as 512m or 1g.");
        }
        initialHeaps(jvmArgs).filter(initial -> bytes(initial) > limit).findFirst().ifPresent(initial -> {
            throw new IllegalArgumentException("An initial heap of " + initial + " exceeds the compiler process maximum heap " +
                maximum + ". Set embeddedMaxHeap or -Xmx to a compatible size.");
        });
        return maximum;
    }

    private static Stream<String> initialHeaps(final List<String> jvmArgs) {
        return jvmArgs.stream().map(INITIAL::matcher).filter(Matcher::matches).map(initial -> initial.group(1));
    }

    private static long bytes(final String size) {
        final int power = "kmgt".indexOf(Character.toLowerCase(size.charAt(size.length() - 1))) + 1;
        final String digits = power == 0 ? size : size.substring(0, size.length() - 1);
        return Math.multiplyExact(Long.parseLong(digits), 1L << (10 * power));
    }

    /**
     * Says whether a JVM needs a fresh launch. Only the Java launcher, in the project directory, interprets argument
     * files, agents and environment options as the task means them.
     *
     * @return why these arguments cannot start a shared process; empty if they can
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
                final String what = arg.startsWith("@") ? "a Java argument file" : "the task's " + name(arg);
                return Optional.of(what + " needs a JVM of the task's own");
            }
        }
        return Optional.empty();
    }

    /**
     * @return whether an argument, or an option in the environment, has Java read a file, or run an agent, whose content
     *         neither shows
     */
    public static boolean readsFiles(final List<String> jvmArgs) {
        final var environment = ENVIRONMENT.stream().map(System::getenv).filter(Objects::nonNull)
            .flatMap(OPTION_BREAK::splitAsStream);
        return Stream.concat(jvmArgs.stream(), environment).anyMatch(arg -> READS_FILES.stream().anyMatch(arg::startsWith));
    }

    /**
     * @return a digest of the options that Java takes from the environment, which may hold secrets; empty without any
     */
    public static String environmentDigest() {
        final String options = ENVIRONMENT.stream()
            .filter(name -> !Objects.requireNonNullElse(System.getenv(name), "").isBlank())
            .map(name -> name + '=' + System.getenv(name))
            .collect(Collectors.joining("\n"));
        return options.isEmpty() ? "" : RuntimeFingerprint.sha256(options);
    }

    // without the value, which may be a secret, and which only a -XX option sets apart
    private static String name(final String arg) {
        final var name = OPTION_NAME.matcher(arg);
        return name.lookingAt() ? name.group() : "JVM option";
    }

    private static boolean setsMaximum(final String arg) {
        return MAXIMUM.matcher(arg).matches() || RAM_LIMIT.matcher(arg).matches();
    }

    private static boolean reusable(final String arg) {
        return setsMaximum(arg) || INITIAL.matcher(arg).matches() || NON_HEAP_SIZE.matcher(arg).matches()
            || arg.equals("-ea") || arg.equals("-da") || arg.equals("--enable-preview")
            || arg.equals("--enable-native-access=ALL-UNNAMED")
            // the process gets its compiles as serialized objects, which a filter of the task's could refuse
            // directly, or in a file of security properties
            || arg.startsWith("-D") && !arg.startsWith("-Djdk.serialFilter") && !arg.startsWith("-Djava.security.properties");
    }

    /**
     * @param memory the memory of the machine, or of the container, in bytes
     * @return the maximum heap without a setting
     */
    static String defaultMaxHeap(final long memory) {
        return (Math.min(memory / 4, LARGEST_DEFAULT_HEAP) >> 20) + "m";
    }
}
