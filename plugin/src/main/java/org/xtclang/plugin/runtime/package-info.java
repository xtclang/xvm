/**
 * EMBEDDED compiles: in the Gradle daemon, or in a compiler process that later builds use too.
 *
 * <p>This package is loaded with the plugin and does not depend on javatools. What does is in {@code runtime.impl},
 * which {@link org.xtclang.plugin.runtime.PluginRuntimeClassLoader} loads together with the javatools of the build's XDK.
 * Nothing outside {@code impl} may refer to its classes: they are loaded by name, and used through
 * {@link org.xtclang.plugin.runtime.EmbeddedCompiler}.
 */
package org.xtclang.plugin.runtime;
