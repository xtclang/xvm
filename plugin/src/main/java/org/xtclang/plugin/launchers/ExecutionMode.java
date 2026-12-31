package org.xtclang.plugin.launchers;

/**
 * Execution mode for XTC launcher tasks.
 */
public enum ExecutionMode {
    /**
     * In the Gradle daemon, through the launcher, in an isolated class loader for each javatools runtime and build,
     * for compiles, runs and tests. To be deprecated in a later release: a compile task set to it will then
     * compile as {@link #EMBEDDED}, and a run or test task will fork as {@link #ATTACHED}, each with a deprecation
     * warning, and after that it will be removed. See the plugin's README.
     */
    DIRECT,

    /**
     * Forked JVM with inherited I/O (stdout/stderr go to parent).
     * Default mode - isolated process with visible output.
     */
    ATTACHED,

    /**
     * Forked JVM running in background with file redirects.
     * Process continues after Gradle exits.
     */
    DETACHED,

    /**
     * Compile tasks only: compiles in the Gradle daemon through the embedding API's module-set call, in a compile-only
     * isolated class loader that never runs a program, with output byte-identical to {@link #ATTACHED}'s on the same
     * Java, with assertions enabled or not. Where the daemon cannot run the compile (its Java is older than the one
     * javatools needs, or cannot run the preview features that javatools uses; the javatools jar has no module-set
     * call, as an older XDK's has not; or the daemon's maximum heap is below 512 MiB), a compile runs ATTACHED and the
     * build says why. A run or test task set to it fails the build; as the build's default it applies to compiles, and
     * runs and tests are {@code ATTACHED}.
     */
    EMBEDDED
}
