package org.xtclang.plugin.runtime;

import java.io.File;

/**
 * What an EMBEDDED compile takes from its task besides the compile request.
 *
 * @param enableAssertions whether the compiler runs with assertions enabled, as the task's {@code enableAssertions}
 *                         gives a forked compile {@code -ea}; they check the compiler's work and do not change its
 *                         output (#825)
 * @param copies           where the private copies of javatools and of the core modules go ({@link ContentStore})
 * @param keepBetweenBuilds whether the compile-only runtime is kept for the daemon's later builds, as
 *                         {@code xtcEmbeddedKeepBetweenBuilds} asks, if the daemon's heap allows it
 * @param build            the build, as the time Gradle started it, which the task gets from Gradle for each build
 *                         and by which the kept compile-only runtimes know it
 */
public record EmbeddedCompileOptions(boolean enableAssertions, File copies, boolean keepBetweenBuilds, long build) {
}
