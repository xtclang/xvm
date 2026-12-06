package org.xtclang.plugin.launchers;

/**
 * Execution mode for XTC launcher tasks.
 */
public enum ExecutionMode {
    /**
     * In the Gradle daemon, through the launcher, in an isolated class loader for each javatools runtime and build,
     * for compiles, runs and tests. To be deprecated once {@link #EMBEDDED} lands: a compile task set to it will
     * compile as {@code EMBEDDED}, and a run or test task will fork as {@link #ATTACHED}, each with a deprecation
     * warning, and a release or two later it will be removed. See the plugin's README.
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
     * Java with the same {@code enableAssertions}. Where the daemon cannot compile (JVM options that could change the
     * output, such as {@code -D} or {@code -ea}, an {@code xtc.} system property in the daemon, an older Java than
     * javatools needs, a javatools without the call, or less than 512 MiB of heap), a compile runs ATTACHED and the
     * build says why. Run and test tasks run as in {@code ATTACHED}.
     */
    EMBEDDED
}
