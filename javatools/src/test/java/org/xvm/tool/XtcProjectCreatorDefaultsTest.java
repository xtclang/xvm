package org.xvm.tool;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.junit.jupiter.api.Test;

import org.xvm.asm.BuildInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * XtcProjectCreator's defaults come from what the build bundles with it, so no version is written
 * in its source: the XTC version from version.properties, and the Gradle version from the wrapper
 * that a new project gets a copy of.
 */
class XtcProjectCreatorDefaultsTest {

    @Test
    void theXtcVersionIsTheBuildsVersion() {
        assertEquals(BuildInfo.getXdkVersion(), XtcProjectCreator.DEFAULT_XTC_VERSION);
        assertTrue(XtcProjectCreator.isValidXtcVersion(XtcProjectCreator.DEFAULT_XTC_VERSION),
            XtcProjectCreator.DEFAULT_XTC_VERSION);
    }

    @Test
    void theGradleVersionIsTheBundledWrappersVersion() throws IOException {
        var properties = new Properties();
        try (InputStream in = XtcProjectCreator.class.getResourceAsStream(
                "/gradle-wrapper/gradle/wrapper/gradle-wrapper.properties")) {
            assertNotNull(in, "javatools bundles no Gradle wrapper");
            properties.load(in);
        }
        assertNotNull(XtcProjectCreator.DEFAULT_GRADLE_VERSION);
        assertTrue(properties.getProperty("distributionUrl")
                .endsWith("/gradle-" + XtcProjectCreator.DEFAULT_GRADLE_VERSION + "-bin.zip"),
            properties.getProperty("distributionUrl"));
    }
}
