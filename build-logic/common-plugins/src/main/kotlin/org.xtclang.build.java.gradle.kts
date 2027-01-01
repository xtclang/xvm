import org.gradle.api.Task
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.api.specs.Spec
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.javadoc.Javadoc
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import org.gradle.process.CommandLineArgumentProvider
import java.nio.charset.StandardCharsets.UTF_8

plugins {
    id("org.xtclang.build.xdk.properties")
    java
}

private class DefaultJvmArgsProvider(
    private val args: Provider<List<String>>
) : CommandLineArgumentProvider {
    @get:Input
    val snapshot: List<String> get() = args.get()
    override fun asArguments(): Iterable<String> = snapshot
}

private class JavaCompilerArgsProvider(
    private val lintProv: Provider<Boolean>,
    private val enablePreviewProv: Provider<Boolean>,
    private val maxErrorsProv: Provider<Int>,
    private val maxWarningsProv: Provider<Int>,
    private val warningsAsErrorsProv: Provider<Boolean>,
) : CommandLineArgumentProvider {

    @get:Input
    val lintSnapshot: Boolean get() = lintProv.get()

    @get:Input
    val previewSnapshot: Boolean get() = enablePreviewProv.get()

    @get:Input
    val maxErrorsSnapshot: Int get() = maxErrorsProv.get()

    @get:Input
    val maxWarningsSnapshot: Int get() = maxWarningsProv.get()

    @get:Input
    val werrorSnapshot: Boolean get() = warningsAsErrorsProv.get()

    override fun asArguments(): Iterable<String> = buildList {
        // An anonymous class passes its arguments on to the superclass's constructor. javac names those parameters as
        // in the superclass's source if it compiles both, and arg0, arg1, ... if it reads the superclass from a class
        // file that has no parameter names, as in an incremental compile. The compile of every module depends on
        // javatools' bytes, so they must not depend on how it was compiled.
        add("-parameters")
        add("-Xlint:${if (lintSnapshot) "all" else "none"}")
        if (previewSnapshot) {
            add("--enable-preview")
            if (lintSnapshot) add("-Xlint:preview")
        }
        if (maxErrorsSnapshot > 0) addAll(listOf("-Xmaxerrs", maxErrorsSnapshot.toString()))
        if (maxWarningsSnapshot > 0) addAll(listOf("-Xmaxwarns", maxWarningsSnapshot.toString()))
        if (werrorSnapshot) add("-Werror")
    }
}

/** Top-level typed Action for Test logging (no script capture). */
private class ConfigureTestLoggingAction(
    private val showStdout: Provider<Boolean>,
    private val failFastTests: Provider<Boolean>
) : Action<Test> {
    override fun execute(t: Test) {
        val on = showStdout.get()
        t.failFast = failFastTests.get()
        t.testLogging.events(
            TestLogEvent.FAILED
        )
        t.testLogging.exceptionFormat = TestExceptionFormat.SHORT
        t.testLogging.showExceptions = true
        t.testLogging.showCauses = true
        t.testLogging.showStackTraces = false
        t.testLogging.showStandardStreams = on
        if (on) {
            t.testLogging.events(
                TestLogEvent.STANDARD_OUT,
                TestLogEvent.STANDARD_ERROR,
                TestLogEvent.FAILED
            )
        }
    }
}

/** Spec to skip tests when skipAllTests property is set (configuration cache safe). */
private class SkipAllTestsSpec(
    private val skipAllTests: Boolean
) : Spec<Task> {
    override fun isSatisfiedBy(task: Task): Boolean = !skipAllTests
}

/* ── Properties (Providers) ───────────────────────────────────────────────── */

val pprefix = "org.xtclang.java"

val jdkVersion         = xdkProperties.int("$pprefix.jdk")
val enablePreview      = xdkProperties.boolean("$pprefix.enablePreview", false)
val enableNativeAccess = xdkProperties.boolean("$pprefix.enableNativeAccess", false)
val lint               = xdkProperties.boolean("$pprefix.lint", false)
val maxErrors          = xdkProperties.int("$pprefix.maxErrors", 0)
val maxWarnings        = xdkProperties.int("$pprefix.maxWarnings", 0)
val warningsAsErrors   = xdkProperties.boolean("$pprefix.warningsAsErrors", true)
val showTestStdout     = xdkProperties.boolean("$pprefix.test.stdout", false)
val failFastTests      = xdkProperties.boolean("$pprefix.test.failFast", false)

// Which tests run, by their JUnit tags (javatools_utils' IntegrationTest and Slow): default leaves out both kinds, all
// runs every test, and any other value is a tag expression, such as integration, or !slow for all but the slow ones.
val testTags           = xdkProperties.stringValue("$pprefix.test.tags", "default")

/* JVM args composed lazily */
val defaultJvmArgs: Provider<List<String>> =
    enablePreview.zip(enableNativeAccess) { preview, native ->
        buildList {
            add("-ea")
            if (preview) add("--enable-preview")
            if (native) add("--enable-native-access=ALL-UNNAMED")
        }
    }

// Expose defaultJvmArgs as a typed project property for other build scripts to use
project.extensions.add(typeOf<Provider<List<String>>>(), "defaultJvmArgs", defaultJvmArgs)

/* ── Java toolchain ───────────────────────────────────────────────────────── */
// Toolchain is configured by the org.xtclang.build.xdk.properties plugin
// (applied transitively above) so every project that touches Java OR Kotlin
// gets the same JDK 25 toolchain from a single source of truth. Nothing to do
// here.

/* ── Testing with the consumer’s version catalog (no hard-coded versions) ─── */

val libsCatalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
val junitBom = libsCatalog.findLibrary("junit.bom")
val junitJupiter = libsCatalog.findLibrary("junit.jupiter")

testing {
    suites {
        @Suppress("UnstableApiUsage")
        getByName<JvmTestSuite>("test") {
            useJUnitJupiter()
            dependencies {
                // Resolving catalog entries at configuration time is fine (static coords).
                implementation(platform(junitBom.get()))
                implementation(junitJupiter.get())
            }
        }
    }
}

/* ── Tasks (lazy + CC-safe) ───────────────────────────────────────────────── */

tasks.withType<JavaExec>().configureEach {
    inputs.property("jdkVersion", jdkVersion)
    inputs.property("defaultJvmArgs", defaultJvmArgs)
    javaLauncher.set(javaToolchains.launcherFor(java.toolchain))
    jvmArgumentProviders.add(DefaultJvmArgsProvider(defaultJvmArgs))
}

tasks.withType<JavaCompile>().configureEach {
    inputs.property("jdkVersion", jdkVersion)
    inputs.property("enablePreview", enablePreview)   // javac cares about preview, not just java
    inputs.property("lint", lint)
    inputs.property("maxErrors", maxErrors)
    inputs.property("maxWarnings", maxWarnings)
    inputs.property("warningsAsErrors", warningsAsErrors)

    // target bytecode = toolchain language level
    options.release.set(jdkVersion)

    // all compile flags via provider-backed arg provider
    options.compilerArgumentProviders.add(
        JavaCompilerArgsProvider(
            lint,
            enablePreview,
            maxErrors,
            maxWarnings,
            warningsAsErrors
        )
    )

    // Compiler options must be set before Gradle snapshots task inputs.
    options.encoding = UTF_8.toString()
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:all,-missing", true)
}

// Test: JVM args provider + typed Action for logging (no doFirst lambda)
tasks.withType<Test>().configureEach(ConfigureTestLoggingAction(showTestStdout, failFastTests))
tasks.withType<Test>().configureEach {
    jvmArgumentProviders.add(DefaultJvmArgsProvider(defaultJvmArgs))
    inputs.property("defaultJvmArgs", defaultJvmArgs)
    inputs.property("showTestStdout", showTestStdout)
    inputs.property("failFastTests", failFastTests)
    // The tags are an input of the task, so a run of other tests is never taken for this one
    useJUnitPlatform {
        when (testTags) {
            "default" -> excludeTags("integration", "slow")
            "all" -> {}
            else -> includeTags(testTags)
        }
    }
    // Skip all tests when -PskipAllTests is set (configuration cache safe)
    onlyIf(SkipAllTestsSpec(project.hasProperty("skipAllTests")))
}

// check runs javadoc, so a doc comment that javadoc rejects fails the build as a compile error does
tasks.check {
    dependsOn(tasks.javadoc)
}
