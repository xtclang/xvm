import net.ltgt.gradle.errorprone.errorprone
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
    id("net.ltgt.errorprone")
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
        // fallthrough is Error Prone's FallThrough check below, which honors a `// fall through` comment; this-escape
        // flags every constructor of an open class that calls a method a subclass could override, which ours may do
        add("-Xlint:${if (lintSnapshot) "all,-fallthrough,-this-escape" else "none"}")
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

// Error Prone runs one check, FallThrough: a switch case that runs on into the next one fails the compile unless a
// `// fall through` comment (or fall-through, falls through, fallthru) says it is meant, after the case's last
// statement or at the end of its block
dependencies {
    errorprone(libsCatalog.findLibrary("errorprone-core").get())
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

    options.errorprone {
        disableAllChecks = true
        error("FallThrough")
    }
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
    // Tests gated by @EnabledIfEnvironmentVariable must re-run when the gate flips, not stay UP-TO-DATE.
    inputs.property("runIntegrationTests", providers.environmentVariable("RUN_INTEGRATION_TESTS").orElse(""))
    // Skip all tests when -PskipAllTests is set (configuration cache safe)
    onlyIf(SkipAllTestsSpec(project.hasProperty("skipAllTests")))
}

// check runs javadoc, so a doc comment that javadoc rejects fails the build as a compile error does
tasks.check {
    dependsOn(tasks.javadoc)
}
