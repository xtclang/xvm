package org.xtclang.plugin.runtime;

import java.io.File;

/**
 * What an EMBEDDED compile takes from its task besides the compile request.
 *
 * @param enableAssertions whether the compiler runs with assertions enabled, as the task's {@code enableAssertions}
 *                         gives a forked compile {@code -ea}; they check the compiler's work and do not change its
 *                         output (#825)
 * @param copies           where the private copies of javatools and of the core modules go ({@link ContentStore})
 */
public record EmbeddedCompileOptions(boolean enableAssertions, File copies) {
}
