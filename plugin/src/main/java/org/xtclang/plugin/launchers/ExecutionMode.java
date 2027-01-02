package org.xtclang.plugin.launchers;

import java.util.Locale;
import java.util.stream.Stream;

import org.xtclang.plugin.XtcPluginConstants;

/**
 * Execution mode for XTC launcher tasks.
 */
public enum ExecutionMode {
    /**
     * Forked JVM with inherited I/O (stdout/stderr go to parent).
     * Default mode of runs and tests - isolated process with visible output.
     */
    ATTACHED,

    /**
     * Forked JVM running in background with file redirects.
     * Process continues after Gradle exits. Run and test tasks only: a compile task set to it fails.
     */
    DETACHED,

    /**
     * Compile tasks only, and their default mode: compiles through the embedding API's module-set call, in a compiler
     * process that later builds use too and that never runs a program, with output byte-identical to {@link #ATTACHED}'s
     * on the same Java, with assertions enabled or not. A compile runs ATTACHED, and the build says why, if a JVM option
     * or environment variable needs a JVM of the task's own, or if the process cannot start. It fails if the XDK's
     * javatools jar cannot be read, or has no module-set call, as an older XDK's may not. A run or test task set to it
     * fails the build; as the build's default it applies to compiles, and runs and tests are {@code ATTACHED}.
     *
     * <p>With {@code embeddedKeepBetweenBuilds} off, it compiles in the Gradle daemon, in an isolated class loader that
     * the build drops when it is done. A compile then runs ATTACHED also where the daemon cannot run it: its Java is
     * older than the one javatools needs, or cannot run the preview features that javatools uses, or its maximum heap is
     * below 512 MiB.
     */
    EMBEDDED;

    /**
     * Reads the build's default mode, as the Gradle property {@code xtcDefaultExecutionMode} gives it.
     *
     * @param rawValue the property's value, in any case
     * @return the mode
     * @throws IllegalArgumentException if it names no mode; the message lists them
     */
    public static ExecutionMode parseDefault(final String rawValue) {
        final var value = rawValue.trim();
        try {
            return ExecutionMode.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException e) {
            throw new IllegalArgumentException(
                "Invalid value for Gradle property '" + XtcPluginConstants.PROPERTY_DEFAULT_EXECUTION_MODE +
                    "': '" + rawValue + "'. Expected one of: " +
                    Stream.of(ExecutionMode.values()).map(mode -> mode.name().toLowerCase(Locale.ROOT)).toList(),
                e
            );
        }
    }
}
