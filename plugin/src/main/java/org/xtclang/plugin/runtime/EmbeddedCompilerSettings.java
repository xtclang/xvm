package org.xtclang.plugin.runtime;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import org.xtclang.plugin.XtcCompilerExtension;
import org.xtclang.plugin.XtcPluginConstants;

/**
 * Immutable snapshot of an embedded task's Gradle conventions and overrides. Retention belongs to the build,
 * so it is deliberately absent from the JVM identity returned by {@link #process}.
 */
public record EmbeddedCompilerSettings(boolean keepBetweenBuilds, @Nullable String maxHeap, int maxKeptProcesses,
        List<String> jvmArgs) {
    public static final boolean DEFAULT_KEEP_BETWEEN_BUILDS = true;
    public static final int DEFAULT_KEPT = 1;
    static final int MAX_PROCESSES = 3;

    public EmbeddedCompilerSettings {
        jvmArgs = List.copyOf(jvmArgs);
        if (maxKeptProcesses < 0 || maxKeptProcesses > MAX_PROCESSES) {
            throw invalidCount(Integer.toString(maxKeptProcesses));
        }
        if (keepBetweenBuilds) {
            // here, and not only for the process, so that a task that is up to date rejects a bad size too
            maxHeap = CompilerProcessOptions.effectiveMaxHeap(jvmArgs, maxHeap);
        }
    }

    public static EmbeddedCompilerSettings from(final XtcCompilerExtension task) {
        final boolean keep = task.getEmbeddedKeepBetweenBuilds().get();
        return new EmbeddedCompilerSettings(keep, keep ? task.getEmbeddedMaxHeap().getOrNull() : null,
            keep ? task.getEmbeddedMaxKeptProcesses().get() : 0, task.getJvmArgs().get());
    }

    public @Nullable CompilerProcessOptions process(final String javaExecutable) {
        return keepBetweenBuilds ? new CompilerProcessOptions(javaExecutable, jvmArgs, maxHeap) : null;
    }

    /**
     * @return the configured retention policy, rejecting typos that would move the compiler into the daemon
     */
    public static boolean parseKeepBetweenBuilds(final String value) {
        final String setting = value.trim();
        if ("true".equalsIgnoreCase(setting) || "false".equalsIgnoreCase(setting)) {
            return Boolean.parseBoolean(setting);
        }
        throw new IllegalArgumentException("Expected true or false for " +
            XtcPluginConstants.PROPERTY_EMBEDDED_KEEP_BETWEEN_BUILDS + ", got '" + value + "'");
    }

    public static int parseMaxKeptProcesses(final String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (final NumberFormatException e) {
            throw invalidCount(value);
        }
    }

    private static IllegalArgumentException invalidCount(final String value) {
        return new IllegalArgumentException(XtcPluginConstants.PROPERTY_EMBEDDED_MAX_KEPT_PROCESSES +
            " must be between 0 and " + MAX_PROCESSES + ", got '" + value + "'");
    }
}
