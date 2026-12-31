package org.xtclang.plugin;

import org.gradle.api.provider.Property;

import org.jetbrains.annotations.NotNull;

public interface XtcCompilerExtension extends XtcLauncherTaskExtension {
    /**
     * @return the configured retention policy, rejecting typos that would move the compiler into the daemon
     */
    static boolean parseKeepBetweenBuilds(final String value) {
        final String setting = value.trim();
        if ("true".equalsIgnoreCase(setting) || "false".equalsIgnoreCase(setting)) {
            return Boolean.parseBoolean(setting);
        }
        throw new IllegalArgumentException("Expected true or false for " +
            XtcPluginConstants.PROPERTY_EMBEDDED_KEEP_BETWEEN_BUILDS + ", got '" + value + "'");
    }

    Property<@NotNull Boolean> getDisableWarnings();

    Property<@NotNull Boolean> getStrict();

    Property<@NotNull Boolean> getQualifiedOutputName();

    Property<@NotNull Boolean> getVersionedOutputName();

    Property<@NotNull String> getXtcVersion();

    /**
     * The time to stamp compiled modules with, passed to the compiler as {@code --timestamp}: "now", or an
     * ISO-8601 instant such as 2026-01-01T00:00:00Z. Unset, the modules carry no time, so that the same source
     * compiles to the same bytes and builds that depend on them stay up to date.
     */
    Property<@NotNull String> getTimestamp();

    Property<@NotNull Boolean> getRebuild();

    /**
     * Whether {@code EMBEDDED} compiles run in a compiler process that later builds use too, rather than in the Gradle
     * daemon for this build. The default is the Gradle property {@code xtcEmbeddedKeepBetweenBuilds}, or true without
     * one. The other modes ignore it.
     */
    Property<@NotNull Boolean> getEmbeddedKeepBetweenBuilds();

    /**
     * The maximum heap of that compiler process, as {@code -Xmx} takes it. The default is the Gradle property
     * {@code xtcEmbeddedMaxHeap}. Without one it is a quarter of the memory, but no more than 4 GiB. A
     * task's {@code jvmArgs} that size the heap take precedence, and compiles in the daemon ignore it.
     */
    Property<@NotNull String> getEmbeddedMaxHeap();
}
