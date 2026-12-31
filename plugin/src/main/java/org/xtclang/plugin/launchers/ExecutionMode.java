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
     * Default mode - isolated process with visible output.
     */
    ATTACHED,

    /**
     * Forked JVM running in background with file redirects.
     * Process continues after Gradle exits. Run and test tasks only: a compile task set to it fails.
     */
    DETACHED,

    /**
     * Compile tasks only: compiles in the Gradle daemon through the embedding API's module-set call, in an
     * isolated class loader that never runs a program, with output byte-identical to {@link #ATTACHED}'s on the same
     * Java, with assertions enabled or not. Where the daemon cannot run the compile (its Java is older than the one
     * javatools needs, or cannot run the preview features that javatools uses; the javatools jar has no module-set
     * call, as an older XDK's has not; or the daemon's maximum heap is below 512 MiB), a compile runs ATTACHED and the
     * build says why. A run or test task set to it fails the build; as the build's default it applies to compiles, and
     * runs and tests are {@code ATTACHED}. With {@code embeddedKeepBetweenBuilds} it compiles in a process of its own,
     * which later builds use too, and which needs only a javatools jar with the module-set call.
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
                "Invalid value for Gradle property '" + XtcPluginConstants.PROPERTY_DEFAULT_EXECUTION_MODE
                    + "': '" + rawValue + "'. Expected one of: "
                    + Stream.of(ExecutionMode.values()).map(mode -> mode.name().toLowerCase(Locale.ROOT)).toList(),
                e
            );
        }
    }
}
