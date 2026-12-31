/*
 * Build file for the common Java utilities classes used by various Java projects in the XDK.
 */

plugins {
    alias(libs.plugins.xdk.build.java)
    alias(libs.plugins.xdk.build.spotless)
    // the waits of every module's tests, and the watchdog that finds their hangs (org.xvm.testing)
    `java-test-fixtures`
}

dependencies {
    // the tags of the tests (IntegrationTest, Slow)
    testFixturesImplementation(platform(libs.junit.bom))
    testFixturesImplementation(libs.junit.jupiter)
    compileOnly(libs.jetbrains.annotations)
    testCompileOnly(libs.jetbrains.annotations)
}

tasks.test {
    // Use custom logging configuration to suppress INFO-level cleanup messages
    systemProperty("java.util.logging.config.file", file("src/test/resources/logging.properties").absolutePath)
}
