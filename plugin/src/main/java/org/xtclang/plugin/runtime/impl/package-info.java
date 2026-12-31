/**
 * The compiler of EMBEDDED compiles, over the embedding API of javatools.
 *
 * <p>Its classes are loaded with the javatools of the build's XDK, by a class loader of their own in the Gradle daemon
 * and by a compiler process's only one. In such a process there is no Gradle, so nothing here may use its classes, nor a
 * class of the plugin that does.
 */
package org.xtclang.plugin.runtime.impl;
