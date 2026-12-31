package org.xtclang.plugin;

import static org.xtclang.plugin.XtcPluginConstants.PLUGIN_BUILD_INFO_FILENAME;
import static org.xtclang.plugin.XtcPluginConstants.PLUGIN_BUILD_INFO_RESOURCE_PATH;
import static org.xtclang.plugin.XtcPluginUtils.failure;

import java.io.IOException;
import java.util.Properties;

import org.gradle.api.GradleException;

/**
 * The versions that the plugin was built with, from its plugin-build-info.properties.
 */
public final class XtcBuildInfo {
    private XtcBuildInfo() {
    }

    /**
     * Static utility to read the XDK version from the plugin's build-info.properties.
     * This reads directly from the classpath resource without a project.
     *
     * @return the XDK version
     * @throws GradleException if the version cannot be read
     */
    public static String readXdkVersion() {
        return readBuildInfoProperty("xdk.version", "XDK version");
    }

    /**
     * Static utility to read the JDK version from the plugin's build-info.properties.
     * This reads directly from the classpath resource without a project.
     *
     * @return the JDK version as an integer
     * @throws GradleException if the version cannot be read
     */
    static int readJdkVersion() {
        return Integer.parseInt(readBuildInfoProperty("jdk.version", "JDK version"));
    }

    /**
     * Read a property from the plugin's build-info.properties resource.
     * This is a unified implementation to avoid duplication.
     *
     * @param propertyKey the property key to read
     * @param propertyDescription human-readable description for error messages
     * @return the property value
     * @throws GradleException if the property cannot be read
     */
    private static String readBuildInfoProperty(final String propertyKey, final String propertyDescription) {
        try (final var resourceStream = XtcBuildInfo.class.getResourceAsStream(PLUGIN_BUILD_INFO_RESOURCE_PATH)) {
            if (resourceStream == null) {
                throw new IllegalStateException("Cannot find " + PLUGIN_BUILD_INFO_FILENAME + " in plugin JAR");
            }
            final var props = new Properties();
            props.load(resourceStream);
            final var value = props.getProperty(propertyKey);
            if (value == null || value.isBlank()) {
                throw new IllegalStateException(propertyKey + " not found in " + PLUGIN_BUILD_INFO_FILENAME);
            }
            return value;
        } catch (final IllegalArgumentException | IOException e) {
            throw failure(e, "FATAL: Plugin build is broken - cannot read {}: {}", propertyDescription, e.getMessage());
        }
    }
}
