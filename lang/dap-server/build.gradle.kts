plugins {
    alias(libs.plugins.xdk.build.properties)
    alias(libs.plugins.lang.kotlin.jvm)
    alias(libs.plugins.spotless)
    `java-library`
}

// JDK toolchain (and Kotlin's auto-inherited toolchain) is configured by the
// org.xtclang.build.xdk.properties convention plugin applied above.

repositories {
    mavenCentral()
}

// A library of the language server, which hosts the debug sessions and runs their programs
dependencies {
    // LSP4J Debug Adapter Protocol implementation; the session's API is LSP4J's server interface
    api(libs.lang.lsp4j.debug)
    implementation(libs.lang.lsp4j.jsonrpc)
    // lsp4j asks for Gson as a range, which Gradle resolves by listing Gson's versions in every repository, Maven
    // Central among them, whose rate limit then fails the build: the catalog's version needs no listing
    constraints {
        implementation(libs.gson)
    }

    // What the IntelliJ plugin and the servers agree on, xunit's test events among it
    implementation(project(":protocol"))

    // Logging goes through the language server's own logging
    implementation(libs.lang.slf4j.api)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.assertj)
    // the waits that go through the watchdog of hangs (org.xvm.testing.Await), shared by lang's tests
    testImplementation(project(":test-support"))
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Xlint:deprecation")
}
