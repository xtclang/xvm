package org.xtclang.plugin.runtime;

/**
 * The JVM of a compiler process.
 *
 * @param javaExecutable the toolchain's {@code java}, as a forked compile's
 * @param maxHeap        the maximum heap, as {@code -Xmx} takes it
 */
public record CompilerProcessOptions(String javaExecutable, String maxHeap) {
}
