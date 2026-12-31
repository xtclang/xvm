import com.gradle.publish.PublishExistingTask
import com.gradle.publish.PublishTask
import com.vanniktech.maven.publish.GradlePlugin
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar
import org.gradle.api.attributes.plugin.GradlePluginApiVersion
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.plugin.compatibility.compatibility

plugins {
    alias(libs.plugins.xdk.build.java)
    alias(libs.plugins.gradle.portal.publish)  // Automatically applies java-gradle-plugin
    alias(libs.plugins.xdk.build.publishing)
    alias(libs.plugins.xdk.build.spotless)
}

private val minimumGradleVersion = xdkProperties.stringValue(
    "org.xtclang.plugin.minimum.gradle.version",
    default = gradle.gradleVersion)
private val defaultJvmArgs: Provider<List<String>> = extensions.getByName<Provider<List<String>>>("defaultJvmArgs")
private val jdkVersionProvider = xdkProperties.int("org.xtclang.java.jdk")

// Generate resource file with build-time configuration
val generatePluginResources = tasks.register("generatePluginResources") {
    val outputDir = layout.buildDirectory.dir("generated/resources")
    val buildInfoFile = outputDir.map { it.file("org/xtclang/build/internal/plugin-build-info.properties") }
    val xdkVersionProvider = provider { version.toString() }
    inputs.properties(mapOf(
        "defaultJvmArgs" to defaultJvmArgs,
        "xdkVersion" to xdkVersionProvider,
        "jdkVersion" to jdkVersionProvider,
        "minimumGradleVersion" to minimumGradleVersion
    ))
    outputs.file(buildInfoFile)
    doLast {
        val jvmArgs = defaultJvmArgs.get()
        val xdkVersion = xdkVersionProvider.get()
        val jdkVersion = jdkVersionProvider.get()
        logger.lifecycle("Generating build info [xdkVersion=$xdkVersion, minimumGradleVersion=${minimumGradleVersion}, jvmArgs=$jvmArgs]")
        // Generate buildInfo.properties with all build-time configuration
        buildInfoFile.get().asFile.apply {
            parentFile.mkdirs()
            writeText("""
                # Auto-generated build information
                xdk.version=$xdkVersion
                jdk.version=$jdkVersion
                defaultJvmArgs=${jvmArgs.joinToString(",")}
                """.trimIndent())
        }
        logger.info("[plugin] Generated plugin-build-info.properties with xdk.version: $xdkVersion, jdk.version: $jdkVersion, defaultJvmArgs: $jvmArgs")
    }
}

tasks.processResources {
    dependsOn(generatePluginResources)
    from(layout.buildDirectory.dir("generated/resources"))
}

private val pprefix = "org.xtclang"
private val pluginJavaLint = xdkProperties.boolean("$pprefix.plugin.java.lint", false)

// Plugin metadata - resolved at configuration time (acceptable for static plugin metadata)
private val pluginIdValue: String = xdkProperties.stringValue("$pprefix.plugin.id")
private val pluginVersionValue: String = xdkProperties.stringValue("$pprefix.plugin.version", version.toString())

repositories {
    mavenCentral()
    gradlePluginPortal()
}

/**
 * The javatools jar, consumed as the XDK's build consumes it (xdkJavaTools), and the compiled XDK modules that an
 * interpreter boots with, for the tests that compile in an isolated class loader as EMBEDDED tasks do, such as
 * EmbeddedCompileRuntimeTest, which also creates an interpreter. Both go into the test resources as files, so
 * javatools stays off the tests' own class path.
 */
val testJavatools = configurations.register("testJavatools") {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes {
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named("javatools-jar"))
    }
}

val testXtcModules = configurations.register("testXtcModules") {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes {
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named("xtc"))
    }
}

dependencies {
    // Compile-time only - javatools types available for compilation but loaded via custom classloader at runtime
    compileOnly(libs.javatools)
    testImplementation(libs.junit.jupiter)
    // the waits that go through the watchdog of hangs (org.xvm.testing.Await)
    testImplementation(testFixtures(libs.javatools.utils))
    testJavatools(libs.javatools)
    // the runtime's system modules, and web, which brings crypto and net, the other modules that a runtime boots with
    testXtcModules(libs.xdk.ecstasy)
    testXtcModules(libs.xdk.web)
    testXtcModules(libs.javatools.bridge)
}

// Configure project-specific publishing metadata
xdkPublishing {
    pomName.set("Ecstasy Gradle Plugin")
    pomDescription.set("Ecstasy Gradle Plugin")
}

// Portal publishing does not use Gradle's PublishToMavenRepository task type.
val validateCredentials = tasks.named("validateCredentials")
tasks.withType<PublishTask>().configureEach {
    dependsOn(validateCredentials)
}
tasks.withType<PublishExistingTask>().configureEach {
    dependsOn(validateCredentials)
}

// Configure publication type as Gradle Plugin (vanniktech will handle plugin marker automatically)
mavenPublishing {
    configure(
        GradlePlugin(
            javadocJar = JavadocJar.None(),
            sourcesJar = SourcesJar.Sources()
        )
    )
}

// Add Gradle plugin API version attribute to published variants for proper plugin resolution
// This is required for Gradle to correctly resolve the plugin when consumed from Maven/Gradle repositories
// Set to minimum supported Gradle version to ensure compatibility with consumers using older Gradle versions
val pluginApiVersionAttribute = GradlePluginApiVersion.GRADLE_PLUGIN_API_VERSION_ATTRIBUTE

configurations.all {
    if (name == "runtimeElements" || name == "apiElements") {
        attributes {
            attribute(pluginApiVersionAttribute, objects.named(GradlePluginApiVersion::class.java, minimumGradleVersion))
        }
    }
}

// Type-safe plugin configuration - resolve during configuration for gradlePlugin DSL
private val vcsUrlValue: String = xdkProperties.stringValue("$pprefix.plugin.vcs.url")
private val websiteValue: String = xdkProperties.stringValue("$pprefix.plugin.website")
private val pluginImplementationClassValue: String = xdkProperties.stringValue("$pprefix.plugin.implementation.class")
private val pluginDisplayNameValue: String = xdkProperties.stringValue("$pprefix.plugin.display.name")
private val pluginDescriptionValue: String = xdkProperties.stringValue("$pprefix.plugin.description")

// Gradle plugin configuration for both vanniktech and plugin portal
gradlePlugin {
    website = websiteValue
    vcsUrl = vcsUrlValue

    plugins {
        register("xtc") {
            id = pluginIdValue
            implementationClass = pluginImplementationClassValue
            displayName = pluginDisplayNameValue
            description = pluginDescriptionValue
            tags = listOf("xtc", "language", "compiler", "ecstasy")
            // Declared to the Plugin Portal; covered by ConfigurationCacheCompatibilityTest.
            compatibility {
                features {
                    configurationCache = true
                }
            }
        }
    }
}

tasks.withType<Javadoc>().configureEach {
    enabled = false
    // TODO: Write JavaDocs for plugin.
}

/**
 * EmbeddedByteIdentityTest compiles ecstasy and mack from this repository's sources, with the javatools jar of the test
 * resources, ATTACHED and then EMBEDDED.
 */
abstract class EmbeddedIdentityTestInputs : CommandLineArgumentProvider {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resources: ConfigurableFileCollection

    // not xtc. properties, which the test's Gradle daemon would get
    override fun asArguments(): List<String> = listOf(
        "-DembeddedIdentity.sources=" + sources.asPath,
        "-DembeddedIdentity.resources=" + resources.asPath)
}

val embeddedIdentityTestInputs = objects.newInstance<EmbeddedIdentityTestInputs>().apply {
    // named by path: the build of these projects applies this plugin, so the plugin's build cannot depend on them
    sources.from(layout.projectDirectory.dir("../lib_ecstasy/src/main/x"), layout.projectDirectory.dir("../javatools_turtle/src/main/resources"))
    resources.from(layout.projectDirectory.dir("../lib_ecstasy/src/main/resources"))
}

tasks.withType<Test>().configureEach {
    jvmArgumentProviders.add(embeddedIdentityTestInputs)
    // two classes at a time: most of the time goes to the Gradle builds that they start, and more than two gain little
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 2)
}

tasks.named<ProcessResources>("processTestResources") {
    from(layout.projectDirectory.file("../lang/gradle/compiler-model.init.gradle"))
    from(testJavatools) {
        into("embedded-runtime/javatools")
    }
    from(testXtcModules) {
        into("embedded-runtime/modules")
    }
}

tasks.withType<JavaCompile>().configureEach {
    inputs.property("pluginJavaLint", pluginJavaLint)
    if (pluginJavaLint.get()) {
        options.compilerArgs.add("-Xlint:all")
    }
}

tasks.withType<Jar>().configureEach {
    val taskName = name
    val baseAttributes = mapOf(
        "Manifest-Version" to "1.0",
        "Xdk-Version" to semanticVersion,
        "Main-Class" to "$pprefix.plugin.Usage",
        "Name" to "/org/xtclang/plugin/",
        "Sealed" to "true",
        "Specification-Title" to "Ecstasy Gradle and Maven Plugin",
        "Specification-Vendor" to "xtclang.org",
        "Specification-Version" to pluginVersionValue,
        "Implementation-Title" to "xtc-plugin",
        "Implementation-Vendor" to "xtclang.org",
        "Implementation-Version" to pluginVersionValue,
    )
    logger.info("[plugin] Configuring Jar task: $taskName")
    // TODO: skip the javadocJar and sourceJar; they do need manifests. (Why?)
    if (taskName == "jar") {
        manifest {
            attributes(baseAttributes)
        }
        logger.info("[plugin] Configured '$taskName' manifest with attributes: $baseAttributes")
    }
}
