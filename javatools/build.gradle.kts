import XdkDistribution.Companion.XDK_ARTIFACT_NAME_JAVATOOLS_JAR
import org.gradle.api.tasks.PathSensitivity
import org.gradle.language.base.plugins.LifecycleBasePlugin.VERIFICATION_GROUP
import java.util.Properties

/**
 * Build file for the Java tools portion of the XDK.
 */

buildscript {
    dependencies {
        classpath(platform(libs.guava.bom))
    }
}

plugins {
    alias(libs.plugins.xdk.build.java)
    alias(libs.plugins.xdk.build.spotless)
    alias(libs.plugins.palantir.git.version)
}

// TODO: Move these to common-plugins, the XDK composite build does use them in some different places.
val xdkJavaToolsProvider = configurations.register("xdkJavaToolsProvider") {
    description = "Provider configuration of the The XVM Java Tools jar artifact: 'javatools-$version.jar'"
    isCanBeResolved = false
    isCanBeConsumed = true
    outgoing.artifact(tasks.jar)
    attributes {
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(XDK_ARTIFACT_NAME_JAVATOOLS_JAR))
    }
}

/**
 * The compiled XDK modules, for tests that run real modules (EmbeddingSupportTest). They are
 * consumed through the same variant as the XDK distribution's modules, so Gradle builds them before
 * the tests instead of the tests depending on an installed XDK. Only the tests use them: javatools
 * itself is what compiles these modules.
 */
val testXtcModules = configurations.register("testXtcModules") {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes {
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named("xtc"))
    }
}

dependencies {
    compileOnly(libs.jetbrains.annotations)
    implementation(libs.javatools.utils)
    implementation(libs.jetty.server)
    implementation(libs.jetty.websocket.server)
    implementation(libs.jline)
    implementation(libs.apache.commons.cli)
    implementation(libs.gson)
    implementation(libs.acme4j.client)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.bouncycastle.provider)
    implementation(libs.slf4j.nop) // to avoid startup warnings while preserving no-op logging
    testCompileOnly(libs.jetbrains.annotations)
    testImplementation(libs.javatools.utils)
    // the waits that go through the watchdog of hangs (org.xvm.testing.Await)
    testImplementation(testFixtures(libs.javatools.utils))
    // the runner and the runtime's system modules; the runner brings the libraries it needs
    testXtcModules(libs.xdk.ecstasy)
    testXtcModules(libs.xdk.runner)
    testXtcModules(libs.javatools.bridge)
}

tasks.processTestResources {
    from(testXtcModules) {
        into("xdk-modules")
    }
}

/**
 * Direct file reference to lib_ecstasy resources using lazy providers.
 * This avoids creating a configuration dependency (which causes circular deps in composite builds)
 * and is configuration-cache compatible.
 */
val ecstasyResourcesDir = layout.projectDirectory.dir(
    XdkPropertiesService.compositeRootRelativeFile(projectDir, "lib_ecstasy/src/main/resources").absolutePath
)

/**
 * Copy ecstasy resources (implicit.x and Unicode data) at build time.
 * Uses direct file path references instead of configuration dependencies to avoid
 * circular dependency issues when the plugin tries to use javatools as compileOnly.
 */
val copyEcstasyResources = tasks.register<Copy>("copyEcstasyResources") {
    description = "Copy ecstasy resources from lib_ecstasy using direct file reference"
    from(ecstasyResourcesDir)
    into(layout.buildDirectory.dir("generated/resources/ecstasy"))
}

/**
 * Copy gradle wrapper files to resources for use by XtcProjectCreator.
 * This allows generated XTC projects to have a working gradle wrapper out of the box.
 */
val compositeRoot = XdkPropertiesService.compositeRootRelativeFile(projectDir, ".")
val copyGradleWrapper = tasks.register<Copy>("copyGradleWrapper") {
    description = "Copy gradle wrapper files for embedding in generated projects"
    into("gradle-wrapper") {
        from(File(compositeRoot, "gradlew"))
        from(File(compositeRoot, "gradlew.bat"))
        from(File(compositeRoot, "gradle/wrapper")) {
            into("gradle/wrapper")
        }
    }
    into(layout.buildDirectory.dir("generated/resources/project-template"))
}

/**
 * The XTC version that XtcProjectCreator gives new projects, from version.properties. It is a resource, not a
 * source: a version change reruns this task and the jar, but compiles nothing.
 */
val xtcProjectDefaultsDir = layout.buildDirectory.dir("generated/resources/xtc-project")
val writeXtcProjectDefaults = tasks.register<WriteProperties>("writeXtcProjectDefaults") {
    description = "Write the XTC version that XtcProjectCreator gives new projects"
    destinationFile.set(xtcProjectDefaultsDir.map { it.file("org/xvm/tool/xtc-project.properties") })
    property("xtc.version", project.version.toString())
}

// Path to your static base properties
val versionPropsFile = layout.projectDirectory.file(
    XdkPropertiesService.compositeRootRelativeFile(projectDir, "version.properties").absolutePath
)

abstract class GenerateBuildInfo : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val baseProps: RegularFileProperty

    @get:Input
    abstract val gitCommit: Property<String>

    @get:Input
    abstract val gitStatus: Property<String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun run() {
        val commit = gitCommit.get()
        val status = gitStatus.get()

        logger.lifecycle("[javatools] Generating build-info.properties with git commit: $commit ($status)")

        val buildInfo = Properties().apply {
            baseProps.get().asFile.inputStream().use { load(it) }
            setProperty("git.commit", commit)
            setProperty("git.status", status)
        }

        val content = buildString {
            appendLine("#Build information generated at build time")
            buildInfo.entries
                .map { it.key.toString() to it.value.toString() }
                .sortedBy { it.first }
                .forEach { (k, v) -> appendLine("$k=$v") }
        }

        // Write to standard Gradle generated resources directory
        val out = outputFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(content)

        logger.lifecycle("[javatools] Build info written to: ${out.absolutePath}")
    }
}

val generateBuildInfo = tasks.register<GenerateBuildInfo>("generateBuildInfo") {
    description = "Generate build-info.properties deterministically (config-cache safe)"
    baseProps.set(versionPropsFile)

    // Use Providers to defer resolution to task execution time, avoiding CC issues with Groovy closure
    val versionDetailsProvider = providers.provider {
        @Suppress("UNCHECKED_CAST")
        (project.extensions.extraProperties["versionDetails"] as groovy.lang.Closure<com.palantir.gradle.gitversion.VersionDetails>).call()
    }

    // A copy of the tree without .git, such as the playbook container's, names its commit and branch in XTC_COMMIT
    // and XTC_BRANCH: asking git there finds no repository, and its version plugin prints a stack trace for each.
    gitCommit.set(providers.environmentVariable("XTC_COMMIT").orElse(versionDetailsProvider.map { it.gitHashFull ?: "unknown" }))

    gitStatus.set(providers.environmentVariable("XTC_BRANCH").orElse(versionDetailsProvider.map { it.branchName ?: "detached-head" }))

    // Put it under build/, so Gradle owns it
    outputFile.set(layout.buildDirectory.file("generated/resources/build-info/build-info.properties"))
}

sourceSets {
    main {
        resources {
            // Use build-time copied resources instead of direct reference
            srcDir(copyEcstasyResources)
            // Include generated build info so IntelliJ can find it
            srcDir(generateBuildInfo.flatMap { it.outputFile }.map { it.asFile.parentFile })
            // Include gradle wrapper for XtcProjectCreator
            srcDir(copyGradleWrapper)
            // and the XTC version it gives new projects
            srcDir(files(xtcProjectDefaultsDir).builtBy(writeXtcProjectDefaults))
        }
    }
}

// Make 'jar' clean: no I/O or repo reads inside actions
val jar = tasks.named<Jar>("jar") {
    dependsOn(tasks.processResources)

    // Declare inputs that affect jar content
    inputs.files(configurations.runtimeClasspath)
    inputs.files(ecstasyResourcesDir)  // Track changes to ecstasy resources
    inputs.property("manifestSemanticVersion", semanticVersion)
    inputs.property("manifestVersion", version.toString())

    // Build your fat-jar content lazily
    from(configurations.runtimeClasspath.map { cfg ->
        cfg.filter { it.name.endsWith(".jar") }.map { file ->
            zipTree(file).matching {
                // Exclude module-info files from dependencies - fat JARs should not be JPMS modules
                // Exclude signature files from signed jars (e.g. BouncyCastle) that break fat jars
                exclude("module-info.class", "META-INF/versions/*/module-info.class")
                // Exclude signature files from signed jars (e.g. BouncyCastle) that break fat jars
                exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
                // Exclude dependency metadata that causes duplicates in fat jars
                exclude("META-INF/MANIFEST.MF", "META-INF/**/MANIFEST.MF")
                exclude("META-INF/OSGI-INF/**", "META-INF/versions/*/OSGI-INF/**")
                exclude("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/maven/**")
            }
        }
    })

    archiveBaseName = "javatools"

    manifest {
        attributes(
            "Manifest-Version" to "1.0",
            "Main-Class" to "org.xvm.tool.Launcher",
            "Name" to "/org/xvm/",
            "Specification-Title" to "xvm",
            "Specification-Version" to version,
            "Specification-Vendor" to "xtclang.org",
            "Implementation-Title" to "xvm-prototype",
            "Implementation-Version" to version,
            "Implementation-Vendor" to "xtclang.org",
            "Sealed" to "true",
            "Xdk-Version" to semanticVersion,
            "Add-Opens" to "java.base/java.lang=ALL-UNNAMED",
            "Enable-Native-Access" to "ALL-UNNAMED",
        )
    }
}

// The commit and branch in build-info.properties only feed `xtc --version`, and its test compares the output with
// the same file, so the tests do not depend on them: compare the classpath without them, so that a commit that
// changes no source does not rerun the tests. The XTC plugin does the same for the tasks that compile and run modules.
normalization {
    runtimeClasspath {
        properties("build-info.properties") {
            ignoreProperty("git.commit")
            ignoreProperty("git.status")
        }
    }
}

// ModuleInfoTest parses real module sources of sibling XDK projects, so it runs on its own, with those sources as
// inputs: an edit to them reruns it instead of reusing an up-to-date or cached result, without rerunning the other
// tests, which do not read them.
val moduleInfoTest = tasks.register<Test>("moduleInfoTest") {
    description = "Run ModuleInfoTest, which parses the module sources of lib_net, lib_json and lib_web"
    group = VERIFICATION_GROUP

    val testSourceSet = sourceSets.test.get()
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform()

    include("**/ModuleInfoTest.class")
    inputs.files(listOf("lib_net", "lib_json", "lib_web").map { File(compositeRoot, "$it/src/main/x") })
        .withPropertyName("siblingModuleSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

tasks.test {
    exclude("**/ModuleInfoTest.class", "**/GrammarCorpusTest.class")
    // XtcProjectCreatorIntegrationTest's projects take the plugin from the Maven local repository that publishLocal
    // filled; CI moves that repository with -Dmaven.repo.local, so the tests get the same
    providers.systemProperty("maven.repo.local").orNull?.let { systemProperty("maven.repo.local", it) }
    // GrammarDocsTest and BnfCheckTest read doc/bnf.x, and GrammarDocsTest also the Javadoc of Parser.java, which a
    // comment-only edit changes without changing a class file
    inputs.files(File(compositeRoot, "doc/bnf.x"), "src/main/java/org/xvm/compiler/Parser.java")
        .withPropertyName("grammarDocs")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

// GrammarCorpusTest checks that doc/bnf.x accepts every .x file of the repository that the parser accepts. It reads
// all of them, so it runs on its own, with them as inputs, like ModuleInfoTest: ./gradlew :javatools:grammarCorpusTest
val grammarCorpusTest = tasks.register<Test>("grammarCorpusTest") {
    description = "Run GrammarCorpusTest, which checks doc/bnf.x against the .x files of the repository"
    group = VERIFICATION_GROUP

    val testSourceSet = sourceSets.test.get()
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform()
    maxHeapSize = "2g"

    include("**/GrammarCorpusTest.class")
    val root = compositeRoot
    inputs.file(File(root, "doc/bnf.x"))
        .withPropertyName("grammar")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(providers.provider {
        root.listFiles { dir -> dir.name.startsWith("lib_") }.orEmpty().map { File(it, "src") } +
            listOf("manualTests", "tck", "javatools_bridge", "javatools_turtle").map { File(root, "$it/src") }
    })
        .withPropertyName("corpus")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

tasks.check {
    dependsOn(moduleInfoTest, grammarCorpusTest)
}

val versionOutputTest = tasks.register<Test>("versionOutputTest") {
    description = "Run tests that verify version output contains git and API information"
    group = VERIFICATION_GROUP

    val testSourceSet = sourceSets.test.get()
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform()
    dependsOn(jar)

    // Only run the version-related tests
    include("**/BuildInfoTest.class", "**/LauncherVersionTest.class")

    doFirst {
        logger.info("[javatools] Verifying version output contains expected git and API information")
    }
}

// The error listeners' tests, which javatools/lsp-compiler.md runs on their own; they need no installed XDK modules
tasks.register<Test>("errorListenerTest") {
    description = "Test the error listeners: branches, sites, silence, aborts, cancellation, the host boundary and the launcher"
    group = VERIFICATION_GROUP

    val testSourceSet = sourceSets.test.get()
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform()
    filter {
        includeTestsMatching("org.xvm.asm.ErrorListener*Test")
        includeTestsMatching("org.xvm.api.ErrorListenerBoundaryTest")
        includeTestsMatching("org.xvm.tool.LauncherErrorHandlingTest")
    }
}
