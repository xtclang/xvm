import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.repositories.MavenArtifactRepository
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.TaskAction
import org.jetbrains.intellij.platform.gradle.Constants
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.io.File
import java.util.jar.JarInputStream
import java.util.zip.ZipFile

// Build-classpath security constraints: the IntelliJ Platform Gradle Plugin drags vulnerable
// transitive dependencies onto this project's build classpath. The Jackson BOM raises all
// Jackson modules to at least the patched version; jsoup is forced until the plugin itself
// updates (tracked by Dependabot alerts on this repo).
buildscript {
    dependencies {
        classpath(platform(libs.lang.jackson.bom))
    }
    configurations.classpath {
        resolutionStrategy {
            force("org.jsoup:jsoup:${libs.versions.lang.jsoup.get()}")
        }
    }
}

plugins {
    alias(libs.plugins.xdk.build.properties)
    alias(libs.plugins.lang.kotlin.jvm)
    alias(libs.plugins.spotless)
    alias(libs.plugins.lang.intellij.platform)
}

// Access version from xdkProperties (set by xdk.build.properties plugin)
val xdkVersion: String = project.version.toString()
val releaseChannel: String = xdkProperties.stringValue("xdk.intellij.release.channel", "alpha")

// Derive sinceBuild from IDE version: the last 2 digits of the year, then the major version
val intellijIdeVersion: String =
    libs.versions.lang.intellij.ide
        .get()
val intellijSinceBuild: String =
    run {
        val parts = intellijIdeVersion.split(".")
        val year = parts[0].takeLast(2)
        val major = parts.getOrElse(1) { "0" }
        "$year$major"
    }

// Explicit development override; Marketplace remains the default for ordinary builds.
val localLsp4ijPlugin =
    providers.gradleProperty("lsp4ijPlugin").map { path ->
        require(File(path).isAbsolute) { "lsp4ijPlugin must be an absolute path to a built plugin directory" }
        require(File(path, "lib").isDirectory) { "lsp4ijPlugin must name a built plugin directory containing lib/: $path" }
        File(path)
    }

// LSP4IJ from a Marketplace channel in place of the catalog's release, to test fixes that aren't released:
// -Plsp4ijChannel=nightly takes the newest nightly this IDE line accepts (LSP4IJ's build publishes them),
// and -Plsp4ijVersion names a version. Publishing stays on the reviewed release: verifyPluginInternalApis
// accepts only the version its policy names.
val namesMarketplaceLsp4ij = providers.gradleProperty("lsp4ijChannel").isPresent || providers.gradleProperty("lsp4ijVersion").isPresent
require(!(localLsp4ijPlugin.isPresent && namesMarketplaceLsp4ij)) {
    "-Plsp4ijPlugin names a local build, so it takes no -Plsp4ijChannel or -Plsp4ijVersion"
}
val marketplaceLsp4ijChannel: String = providers.gradleProperty("lsp4ijChannel").getOrElse("")
val marketplaceLsp4ijVersion: String =
    providers
        .gradleProperty("lsp4ijVersion")
        .orElse(
            if (marketplaceLsp4ijChannel.isEmpty()) {
                libs.versions.lang.intellij.lsp4ij
            } else {
                providers.of(MarketplaceChannelVersion::class.java) {
                    parameters {
                        pluginId.set("com.redhat.devtools.lsp4ij")
                        channel.set(marketplaceLsp4ijChannel)
                        build.set("IU-$intellijSinceBuild")
                    }
                }
            },
        ).get()

// Publishing is disabled by default. Enable with: ./gradlew publishPlugin -PenablePublish=true
val enablePublish = providers.gradleProperty("enablePublish").map { it.toBoolean() }.getOrElse(false)
val enablePublishProvider = providers.gradleProperty("enablePublish").map { it.toBoolean() }.orElse(false)
val xdkVersionProvider = providers.provider { project.version.toString() }
val releaseChannelProvider = xdkProperties.string("xdk.intellij.release.channel", "alpha")
// NOTE: For CI, this token is also stored as the xtclang GitHub organization Actions secret
// named JETBRAINS_TOKEN. xdkProperties resolves that env var via the local key "jetbrains.token".
val jetbrainsTokenProvider = xdkProperties.string("jetbrains.token", "")
val jetbrainsPublishSuffixOverrideProvider = xdkProperties.string("jetbrains.publish.suffix", "")
val jetbrainsPublishVersionProvider =
    providers.provider {
        val baseVersion = xdkVersionProvider.get()
        val publishEnabled = enablePublishProvider.get()
        if (!publishEnabled || !baseVersion.endsWith("-SNAPSHOT")) {
            return@provider baseVersion
        }
        // CI already supplies its publication ID. An explicit suffix keeps that ID stable on cache reuse.
        val suffix = jetbrainsPublishSuffixOverrideProvider.get().trim()
        if (suffix.isEmpty()) {
            throw GradleException("Snapshot publication requires -Pjetbrains.publish.suffix=<unique-build-id>, such as a UTC timestamp.")
        }
        "$baseVersion.$suffix"
    }

// Log level: -Plog=DEBUG or XTC_LOG_LEVEL=DEBUG, else none.
// Propagated to the IDE JVM as a system property and environment variable, so the
// IntelliJ plugin passes it to the out-of-process LSP/DAP server child processes,
// where it overrides the plugin's Log level setting; without either, the setting applies.
// Resolved via xdkProperties to read from composite root gradle.properties.
val logLevel: String? =
    (if (xdkProperties.has("log")) xdkProperties.stringValue("log") else System.getenv("XTC_LOG_LEVEL"))
        ?.takeIf(String::isNotBlank)
        ?.uppercase()

// Run the branch's full editor path by default: LSP semantic tokens on.
// Override with -Pxtc.intellij.semanticTokens=false when debugging TextMate-only behavior.
val ideLspSemanticTokens: String = xdkProperties.stringValue("xtc.intellij.semanticTokens", "true")

abstract class PublishCheckTask : DefaultTask() {
    @get:Input
    abstract val publishEnabled: Property<Boolean>

    @get:Input
    abstract val xdkVersion: Property<String>

    @get:Input
    abstract val releaseChannel: Property<String>

    @get:Input
    abstract val jetbrainsTokenPresent: Property<Boolean>

    @get:Input
    abstract val publishVersion: Property<String>

    @TaskAction
    fun validate() {
        if (publishEnabled.get()) {
            if (!jetbrainsTokenPresent.get()) {
                throw GradleException(
                    """
                    |JetBrains Marketplace token missing.
                    |
                    |Set one of:
                    |  jetbrains.token=perm:...
                    |  JETBRAINS_TOKEN=perm:...
                    |
                    |Base version: ${xdkVersion.get()}
                    |Publish version: ${publishVersion.get()}
                    |Release channel: ${releaseChannel.get()}
                    """.trimMargin(),
                )
            }
            return
        }

        throw GradleException(
            """
            |Publishing is disabled by default.
            |To publish the plugin, run:
            |  ./gradlew publishPlugin -PenablePublish=true
            |
            |Base version: ${xdkVersion.get()}
            |Publish version: ${publishVersion.get()}
            |Release channel: ${releaseChannel.get()}
            |
            |Required credential sources:
            |  jetbrains.token=perm:...    (recommended in ~/.gradle/gradle.properties)
            |  JETBRAINS_TOKEN=perm:...    (CI / environment variable)
            |
            |Optional (for signed releases):
            |  JETBRAINS_CERTIFICATE_CHAIN - Base64-encoded certificate chain
            |  JETBRAINS_PRIVATE_KEY - Base64-encoded private key
            |  JETBRAINS_PRIVATE_KEY_PASSWORD - Private key password
            """.trimMargin(),
        )
    }
}

abstract class SummarizeSearchableOptionsTask : DefaultTask() {
    @get:InputFile
    abstract val manifestFile: RegularFileProperty

    @TaskAction
    fun summarize() {
        val manifestFile = manifestFile.get().asFile
        val outputDir = manifestFile.parentFile
        if (!manifestFile.isFile) {
            throw GradleException(
                """
                |Searchable options output not found at:
                |  ${manifestFile.absolutePath}
                |
                |Run one of:
                |  ./gradlew -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.buildSearchableOptions=true :lang:intellij-plugin:buildPlugin
                |  ./gradlew -PincludeBuildLang=true -PincludeBuildAttachLang=true -Plsp.buildSearchableOptions=true :lang:intellij-plugin:buildSearchableOptions
                """.trimMargin(),
            )
        }

        @Suppress("UNCHECKED_CAST")
        val manifest = JsonSlurper().parse(manifestFile) as Map<String, List<Map<String, Any>>>
        val bundleNames = manifest.keys.sorted()
        val xtcBundles =
            bundleNames.filter { name ->
                name.contains("xtc", ignoreCase = true) || name.contains("ecstasy", ignoreCase = true)
            }
        val bundleFiles =
            manifest.entries
                .flatMap { (_, records) -> records }
                .mapNotNull { record ->
                    val file = record["file"]?.toString() ?: return@mapNotNull null
                    val size = (record["size"] as? Number)?.toLong() ?: 0L
                    file to size
                }.sortedByDescending { (_, size) -> size }

        logger.lifecycle(
            """
            |[searchable-options] Output directory: ${outputDir.absolutePath}
            |[searchable-options] Bundle manifest: ${manifestFile.absolutePath}
            |[searchable-options] Bundles indexed: ${bundleNames.size}
            |[searchable-options] XTC/Ecstasy bundles: ${if (xtcBundles.isEmpty()) "none detected" else xtcBundles.joinToString()}
            |[searchable-options] Largest bundles:
            |${bundleFiles.take(10).joinToString("\n") { (file, size) -> "  - $file (${size.humanSize()})" }}
            |
            |[searchable-options] Sample bundle names:
            |${bundleNames.take(20).joinToString("\n") { "  - $it" }}
            """.trimMargin(),
        )
    }
}

// =============================================================================
// IntelliJ IDE Resolution
// =============================================================================
// The IntelliJ Platform Gradle Plugin downloads each IDE (the one the plugin compiles
// against, and the next one, both of which Plugin Verifier checks) into the Gradle cache, keyed by version,
// so changing the version in libs.versions.toml downloads the new one on the next build.
// Where the IDE is extracted is set by `caching.ides` below.

val ideVersion =
    libs.versions.lang.intellij.ide
        .get()

// The IDE that the playbook and the tour drive: the one the plugin compiles against, or with
// -PintellijPlaybookIde the catalog's next one, lang-intellij-next-ide. The plugin is built for ideVersion either way,
// as a user's copy is. IDE Starter and its driver follow the IDE they drive; the playbook's code fits both versions.
val nextIdeVersion =
    libs.versions.lang.intellij.next.ide
        .get()
val playbookIdeVersion: String = providers.gradleProperty("intellijPlaybookIde").getOrElse(ideVersion)
require(playbookIdeVersion == ideVersion || playbookIdeVersion == nextIdeVersion) {
    "intellijPlaybookIde is $ideVersion, the default, or $nextIdeVersion, not $playbookIdeVersion"
}
val playbookOnNextIde = playbookIdeVersion == nextIdeVersion

logger.info("[ide] IntelliJ IDEA $ideVersion (managed by IntelliJ Platform Gradle Plugin)")
logger.info("[ide]   First-time download may take several minutes if not already cached.")

repositories {
    mavenCentral {
        // JetBrains' own modules come from JetBrains' repositories: the LSP4IJ plugin from the JetBrains Marketplace, and IDE
        // Starter, its driver and the platform's test framework under version ranges, which Gradle resolves by listing each
        // module's versions in every repository. Maven Central has few of them, and its 429 Too Many Requests to a request
        // for one fails the build. JetBrains' kotlinx-coroutines are only on Maven Central
        content {
            excludeGroup("idea")
            excludeGroupByRegex("com\\.jetbrains(\\..+)?")
            excludeGroupByRegex("org\\.jetbrains\\.(intellij\\.deps(?!\\.kotlinx)|jediterm|nativecerts|patronus|teamcity)(\\..+)?")
        }
    }
    intellijPlatform {
        defaultRepositories()
    }
}

// The IntelliJ Platform's own artifacts, such as bundledModule:intellij-platform-test-runtime, come from the IDE through
// the plugin's local Ivy repository, and only from it: no Maven repository is asked for them, as Maven Central was,
// listed ahead of it, whose 429 Too Many Requests on CI's runners failed the build (Gradle goes on to the next repository
// after a 404, not after a 429). It holds for the Maven Central mirror that CI's init script adds after this script too
// (gradle/maven-central-mirror.init.gradle).
val localPlatformGroups =
    with(Constants.Configurations.Dependencies) {
        setOf(BUNDLED_MODULE_GROUP, BUNDLED_PLUGIN_GROUP, LOCAL_IDE_GROUP, LOCAL_PLUGIN_GROUP, LOCAL_JETBRAINS_RUNTIME_GROUP)
    }
repositories.withType<MavenArtifactRepository>().configureEach {
    content { localPlatformGroups.forEach(::excludeGroup) }
}

// =============================================================================
// Sync XtcProjectCreator from javatools (compiled for Java 25)
// =============================================================================
// XtcProjectCreator is a standalone class with no javatools dependencies.
// We sync it here and compile it for Java 25 (IntelliJ's JBR runtime).

val syncedJavaSourceDir: Provider<Directory> = layout.buildDirectory.dir("generated/synced-java")

val syncXtcProjectCreator =
    tasks.register<Copy>("syncXtcProjectCreator") {
        description = "Sync XtcProjectCreator.java from javatools for Java 25 compilation"
        from(rootProject.file("../javatools/src/main/java/org/xvm/tool/XtcProjectCreator.java"))
        into(syncedJavaSourceDir.map { it.dir("org/xvm/tool") })
    }

// Sync gradle-wrapper resources needed by XtcProjectCreator
// Source of truth is the repo root's gradle wrapper (same as what builds XVM)
val syncedResourcesDir: Provider<Directory> = layout.buildDirectory.dir("generated/synced-resources")
val compositeRoot: File = rootProject.projectDir.parentFile!! // /lang -> /

val syncGradleWrapperResources =
    tasks.register<Copy>("syncGradleWrapperResources") {
        description = "Sync gradle-wrapper resources from repo root (single source of truth)"
        from(File(compositeRoot, "gradlew"))
        from(File(compositeRoot, "gradlew.bat"))
        from(File(compositeRoot, "gradle/wrapper")) {
            into("gradle/wrapper")
        }
        into(syncedResourcesDir.map { it.dir("gradle-wrapper") })
    }

// The XTC version that the copy of XtcProjectCreator gives new projects, as javatools writes it for its own. A
// resource, not a source: a version change reruns this task and the jar, but compiles nothing.
val xtcProjectDefaultsDir: Provider<Directory> = layout.buildDirectory.dir("generated/resources/xtc-project")

val writeXtcProjectDefaults =
    tasks.register<WriteProperties>("writeXtcProjectDefaults") {
        description = "Write the XTC version that XtcProjectCreator gives new projects"
        destinationFile.set(xtcProjectDefaultsDir.map { it.file("org/xvm/tool/xtc-project.properties") })
        property("xtc.version", xdkVersion)
    }

sourceSets.main {
    java.srcDir(syncedJavaSourceDir)
    resources.srcDir(syncedResourcesDir)
    resources.srcDir(files(xtcProjectDefaultsDir).builtBy(writeXtcProjectDefaults))
}

val compileJava =
    tasks.named("compileJava") {
        dependsOn(syncXtcProjectCreator)
    }

val compileKotlin =
    tasks.named("compileKotlin") {
        dependsOn(syncXtcProjectCreator)
    }

// Copy LSP version properties to plugin resources so the plugin can display version info
// The properties file comes from lsp-server's generateBuildInfo task
val copyLspVersionProperties =
    tasks.register<Copy>("copyLspVersionProperties") {
        description = "Copy LSP version properties from lsp-server for display in IDE"
        // Use the configuration directly - Gradle will resolve dependencies automatically
        from(configurations.named("lspVersionProperties"))
        into(layout.buildDirectory.dir("generated/resources/lsp"))
    }

sourceSets.main {
    resources.srcDir(copyLspVersionProperties.map { layout.buildDirectory.dir("generated/resources/lsp") })
}

// As lsp-server does: the build time, commit and branch change with every commit and only name the build, so that a
// commit that changes no source does not rerun the tests
normalization {
    runtimeClasspath {
        properties("lsp-version.properties") {
            ignoreProperty("lsp.build.time")
            ignoreProperty("lsp.commit")
            ignoreProperty("lsp.branch")
        }
    }
}

val processResources =
    tasks.named<ProcessResources>("processResources") {
        dependsOn(syncGradleWrapperResources)
        dependsOn(copyLspVersionProperties)
        from(rootProject.layout.projectDirectory.file("gradle/compiler-model.init.gradle"))
        from(configurations.named("agentTools")) { into("org/xtclang/idea/mcp") }
    }

// =============================================================================
// Consumer configurations for artifacts from sibling projects
// =============================================================================

// Configuration to consume TextMate grammar from dsl project
val textMateGrammar =
    configurations.create("textMateGrammar") {
        isCanBeConsumed = false
        isCanBeResolved = true
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.DOCUMENTATION))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("textmate-grammar"))
        }
    }

// =============================================================================
// Consumer configuration for LSP server fat JAR (out-of-process execution)
// =============================================================================
// The LSP server runs as a separate Java process for classloader isolation
// (avoids lsp4j version conflicts with LSP4IJ) and crash/memory isolation.

val lspServerJar =
    configurations.create("lspServerJar") {
        isCanBeConsumed = false
        isCanBeResolved = true
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
            attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED))
        }
    }

// IntelliJ Platform Gradle Plugin 2.20 adds Starter and Driver even when src/testUi
// is empty. Revisit these exclusions when adding tests to that source set.
configurations.named("testUiImplementation") {
    exclude(group = "com.jetbrains.intellij.tools")
    exclude(group = "com.jetbrains.intellij.driver")
}

// Starter uses the Java test dependencies. IntelliJ light tests can also resolve
// the Platform test framework through the Gradle plugin's separate classpaths.
// Share the version floors so both paths select compatible, patched libraries.
val intellijTestVersions = configurations.dependencyScope("intellijTestVersions")
configurations.testImplementation {
    extendsFrom(intellijTestVersions.get())
}
configurations.named("intellijPlatformTestDependencies") {
    extendsFrom(intellijTestVersions.get())
}

// Configuration to consume LSP version properties for display in IDE
val lspVersionProperties =
    configurations.create("lspVersionProperties") {
        isCanBeConsumed = false
        isCanBeResolved = true
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.DOCUMENTATION))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("lsp-version-properties"))
        }
    }

// The MCP tools' definitions from the lsp-server project, for JetBrains' MCP server
val agentTools =
    configurations.create("agentTools") {
        isCanBeConsumed = false
        isCanBeResolved = true
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.DOCUMENTATION))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("agent-tools"))
        }
    }

// The playbook's IDE-side probes, which a plugin of their own loads into the test IDE: compiled as the plugin is, against
// ideVersion and LSP4IJ, and never against IDE Starter, whose version follows the IDE that the playbook drives.
val playbookProbeSourceSet =
    sourceSets.create("playbookProbe") {
        compileClasspath += sourceSets.main.get().output
        compileClasspath += sourceSets.main.get().compileClasspath
    }

// The playbook's driver, which runs in the test JVM on IDE Starter, and the probes it starts in the test IDE.
val integrationTestSourceSet =
    sourceSets.create("integrationTest") {
        compileClasspath += sourceSets.main.get().output + playbookProbeSourceSet.output
        compileClasspath += sourceSets.main.get().compileClasspath
        runtimeClasspath += sourceSets.main.get().output + playbookProbeSourceSet.output
    }

configurations[integrationTestSourceSet.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[integrationTestSourceSet.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

dependencies {
    intellijTestVersions(platform(libs.lang.jackson.bom))
    intellijTestVersions(platform(libs.guava.bom))
    intellijTestVersions(platform(libs.lang.intellij.bouncycastle.bom))
    intellijTestVersions(platform(libs.lang.intellij.netty.bom))
    intellijTestVersions(platform(libs.lang.intellij.opentelemetry.bom))
    intellijTestVersions(platform(libs.lang.intellij.jackson.bom))
    constraints {
        intellijTestVersions(libs.lang.jsoup)
        intellijTestVersions(libs.lang.intellij.lz4)
    }

    // Test dependencies
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.lang.intellij.junit4.compat)
    testImplementation(libs.assertj)
    // the waits that go through the watchdog of hangs (org.xvm.testing.Await), shared by lang's tests
    testImplementation(project(":test-support"))
    add(
        integrationTestSourceSet.implementationConfigurationName,
        if (playbookOnNextIde) libs.lang.intellij.next.kodein else libs.lang.intellij.kodein,
    )
    add(
        integrationTestSourceSet.implementationConfigurationName,
        if (playbookOnNextIde) libs.lang.intellij.next.coroutines else libs.lang.intellij.coroutines,
    )
    // The standalone Starter JVM has no IDE classloader to supply Kotlin's standard library.
    add(integrationTestSourceSet.runtimeOnlyConfigurationName, kotlin("stdlib"))
    // Starter reports run metadata through this API even for local, non-TeamCity runs.
    add(integrationTestSourceSet.runtimeOnlyConfigurationName, libs.lang.intellij.service.messages)
    // Driver-side protocol assertions use named error codes outside the IDE/plugin classloader.
    add(integrationTestSourceSet.runtimeOnlyConfigurationName, libs.lang.lsp4j.jsonrpc)
    // Protocol enums in the external playbook driver are not loaded through the IDE plugin loader.
    add(integrationTestSourceSet.runtimeOnlyConfigurationName, libs.lang.lsp4j)

    // LSP server fat JAR for out-of-process execution
    lspServerJar(project(path = ":lsp-server", configuration = "lspServerElements"))

    // LSP version properties for displaying version in IDE
    lspVersionProperties(project(path = ":lsp-server", configuration = "lspVersionProperties"))

    // The MCP tools that the server has, for JetBrains' MCP server
    agentTools(project(path = ":lsp-server", configuration = "agentTools"))

    // CompileOnly dependency for version properties and compile-time type checking
    // (the actual server runs out-of-process via the fat JAR above)
    compileOnly(project(":lsp-server"))

    // What the plugin and the servers agree on, the xtc/ extension of LSP and its types, shared with the server rather
    // than copied: a small jar in the plugin's lib/, which holds no lsp4j or Gson, as the plugin uses LSP4IJ's and the
    // IDE's (buildPlugin checks the zip for it)
    implementation(project(":protocol"))

    intellijPlatform {
        intellijIdea(
            libs.versions.lang.intellij.ide
                .get(),
        )
        bundledPlugin("com.intellij.gradle")
        bundledPlugin("org.jetbrains.plugins.textmate")
        bundledPlugin("intellij.testRunner.plugin")
        bundledPlugin("org.editorconfig.editorconfigjetbrains")
        bundledPlugin("com.intellij.mcpServer")
        if (localLsp4ijPlugin.isPresent) {
            localPlugin(localLsp4ijPlugin)
        } else {
            // the Gradle plugin's notation for a Marketplace plugin, which takes "@channel" for a channel other than the default
            val notation = "com.redhat.devtools.lsp4ij:$marketplaceLsp4ijVersion"
            plugin(if (marketplaceLsp4ijChannel.isEmpty()) notation else "$notation@$marketplaceLsp4ijChannel")
        }
        pluginVerifier(libs.versions.lang.intellij.plugin.verifier)
        zipSigner(libs.versions.lang.intellij.zip.signer)
        // Light platform tests open .x files in an in-memory project, with the plugin and its dependencies loaded.
        testFramework(TestFrameworkType.Platform)
        if (playbookOnNextIde) {
            testFramework(
                TestFrameworkType.Starter,
                libs.versions.lang.intellij.next.starter
                    .get(),
                integrationTestSourceSet.implementationConfigurationName,
            )
        } else {
            testFramework(TestFrameworkType.Starter, configurationName = integrationTestSourceSet.implementationConfigurationName)
        }
    }

    textMateGrammar(project(path = ":dsl", configuration = "textMateElements"))
}

// JDK toolchain (and Kotlin's auto-inherited toolchain) is configured by the
// org.xtclang.build.xdk.properties convention plugin applied above. IntelliJ
// ships JBR 25, which matches the project's minimum JDK floor; the
// binary verifier (verifyPlugin) catches any future since-build/JBR mismatch.

// Locally, IDEs are extracted by a Gradle artifact transform into the Gradle user home: one
// copy per IDE version shared by every checkout and worktree, extracted under Gradle's
// cross-process locks and removed by Gradle's cache cleanup once unused. The plugin's own
// per-checkout cache (lang/.intellijPlatform/ides) kept a ~4 GB copy of every IDE version
// in each checkout, never pruned. CI keeps that cache: its checkout is thrown away after
// the run, while transform output would land in the Gradle user home that CI caches.
val extractIdesIntoCheckout = providers.environmentVariable("CI").isPresent

// Searchable options allow IntelliJ's Settings search (Cmd+Shift+A / Ctrl+Shift+A) to index
// this plugin's settings pages and configuration UI text. When disabled, users cannot find
// plugin settings via the search bar — they must navigate to them manually. Enabling it adds
// ~30-60s to the build because it launches a headless IDE to index all settings pages.
// Enable with: -Plsp.buildSearchableOptions=true
val buildSearchableOptionsEnabled = xdkProperties.booleanValue("lsp.buildSearchableOptions", false)

val searchableOptionsStatus =
    if (buildSearchableOptionsEnabled) "enabled" else "disabled (use -Plsp.buildSearchableOptions=true to enable)"
logger.info("[ide] Searchable options: $searchableOptionsStatus")

intellijPlatform {
    caching {
        ides {
            enabled = extractIdesIntoCheckout
            path = rootProject.layout.projectDirectory.dir(".intellijPlatform/ides")
            name = { requested -> "${requested.type}-${requested.version}" }
        }
    }

    // No code instrumentation. The plugin is written in Kotlin, which emits its own null checks,
    // and has no GUI Designer forms, so instrumentCode left every Kotlin class unchanged. Its only
    // effect was @NotNull assertions in the XtcProjectCreator copied from javatools, whose
    // javatools.jar copy has never had them. The task runs through Gradle's Ant integration,
    // deprecated in Gradle 9.9 and removed in Gradle 10, and printed that deprecation on every build.
    instrumentCode = false

    // Off unless -Plsp.buildSearchableOptions=true. The platform plugin's own switch also skips
    // prepareJarSearchableOptions and jarSearchableOptions: since IntelliJ Platform Gradle Plugin
    // 2.20.0, disabling only the buildSearchableOptions task leaves prepareJarSearchableOptions
    // with an input directory that nothing creates, and the build fails.
    buildSearchableOptions = buildSearchableOptionsEnabled

    pluginConfiguration {
        id = "org.xtclang.idea"
        // The language is officially "Ecstasy"; "Ecstasy" is the file extension
        // and informal/legacy short-form. Both names appear in the published
        // name and description so JetBrains Marketplace search returns the
        // plugin for either query.
        name = "Ecstasy Language Support"
        version = jetbrainsPublishVersionProvider.get()

        ideaVersion {
            sinceBuild = intellijSinceBuild
            untilBuild = provider { null } // No upper bound - compatible with future versions
        }

        // A release's changes are the commits up to its tag; a build of master's, the commits on master
        val changesRef = if (xdkVersion.endsWith("-SNAPSHOT")) "master" else "v$xdkVersion"
        changeNotes =
            """
            <h2>$xdkVersion</h2>
            <p>
                The changes are in the
                <a href="https://github.com/xtclang/xvm/commits/$changesRef">commit history</a>
                of xtclang/xvm.
            </p>
            """.trimIndent()
    }

    signing {
        certificateChain = providers.environmentVariable("JETBRAINS_CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("JETBRAINS_PRIVATE_KEY")
        password = providers.environmentVariable("JETBRAINS_PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = jetbrainsTokenProvider
        channels = listOf(releaseChannel)
    }

    // Plugin Verifier statically analyzes the built plugin against real IDE distributions to catch binary-incompatible
    // changes (removed APIs, missing classes, changed signatures) before users hit them. It verifies against the
    // catalog's IDEs, the one the plugin compiles against and the playbook's next one, and the catalog's LSP4IJ (see
    // verifyPlugin below), so a new IDE or LSP4IJ is only ever a deliberate catalog bump. failureLevel is explicit: the
    // build fails on real breaks, and on any use of deprecated API or of API scheduled for removal, of which the plugin
    // has none (#1084), so that a catalog bump that deprecates something the plugin uses fails in its own PR. It does
    // not fail on experimental API, which the plugin uses (#1083): verifyPluginExperimentalApis below fails on a use that
    // verifier-experimental-apis.txt doesn't accept, as no failureLevel can, and the ignoredProblemsFile filters only
    // compatibility problems, not API usages.
    //
    // Internal API reports are checked by verifyPluginInternalApis below, against a
    // version-bound list that accepts none: the Marketplace counts LSP4IJ's internal API
    // like the platform's. The complete usage report remains available for review.
    pluginVerification {
        ides {
            create(IntelliJPlatformType.IntellijIdea, ideVersion)
            create(IntelliJPlatformType.IntellijIdea, nextIdeVersion)
        }
        failureLevel =
            listOf(
                VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
                VerifyPluginTask.FailureLevel.DEPRECATED_API_USAGES,
                VerifyPluginTask.FailureLevel.SCHEDULED_FOR_REMOVAL_API_USAGES,
                VerifyPluginTask.FailureLevel.INVALID_PLUGIN,
                VerifyPluginTask.FailureLevel.MISSING_DEPENDENCIES,
            )
    }
}

val publishCheck =
    tasks.register<PublishCheckTask>("publishCheck") {
        description = "Fails unless publishing is enabled with -PenablePublish=true and a JetBrains Marketplace token is set."
        publishEnabled.set(enablePublishProvider)
        xdkVersion.set(xdkVersionProvider)
        releaseChannel.set(releaseChannelProvider)
        jetbrainsTokenPresent.set(jetbrainsTokenProvider.map { it.isNotBlank() })
        publishVersion.set(jetbrainsPublishVersionProvider)
    }

val summarizeSearchableOptions =
    tasks.register<SummarizeSearchableOptionsTask>("summarizeSearchableOptions") {
        group = "verification"
        description = "Summarize the generated searchable options manifest for the IntelliJ plugin build."
        mustRunAfter(buildSearchableOptions)
        manifestFile.set(layout.buildDirectory.file("tmp/buildSearchableOptions/content.json"))
    }

// The Plugin Verifier resolves the plugin's dependencies that the IDE doesn't bundle itself, by default as the newest
// Marketplace release that the IDE accepts: LSP4IJ 0.30.2 on the day it came out, when the plugin builds against
// 0.30.1. Offline it takes them from the loaded-plugins directory of its home instead, so verifyPlugin runs offline
// with a home whose loaded-plugins holds the plugins this build resolves and installs into its sandbox: the catalog's
// LSP4IJ, or the one that -Plsp4ijVersion, -Plsp4ijChannel or -Plsp4ijPlugin names. Offline, it also no longer fetches
// the newest Marketplace plugins that the IDE's bundled plugins optionally depend on, such as Android and Rust.
val pluginVerifierHome: Provider<Directory> = layout.buildDirectory.dir("pluginVerifierHome")
val preparePluginVerifierHome =
    tasks.register<Sync>("preparePluginVerifierHome") {
        description = "Lay out the plugins that verifyPlugin resolves the plugin's dependencies from"
        from(configurations.named(Constants.Configurations.INTELLIJ_PLATFORM_PLUGIN))
        into(pluginVerifierHome.map { it.dir("loaded-plugins") })
    }

// verifyPlugin and verifyPluginEap alike: offline, and not beside the heaviest tests
tasks.withType<VerifyPluginTask>().configureEach {
    offline = true
    // the Verifier adds an empty .downloads directory to loaded-plugins, which says nothing about the plugins
    inputs
        .files(preparePluginVerifierHome)
        .withPropertyName("verifierPlugins")
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .ignoreEmptyDirectories()
    val home = pluginVerifierHome
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dplugin.verifier.home.dir=${home.get().asFile.absolutePath}") })
    // verifyPlugin holds two IDEs at once: not beside the stdio and VS Code tests, which start servers and Electron, the
    // other heaviest tasks of CI's lang job, whose runner was shut down mid-build twice with all three side by side
    mustRunAfter(":lsp-server:compilerStdioTest", ":vscode-extension:testVscodeExtension")
}
val verifyPlugin = tasks.named<VerifyPluginTask>("verifyPlugin")

// The catalog's IntelliJ EAP, lang-intellij-eap-ide, for verifyPluginEap's report: what the next IntelliJ deprecates,
// makes experimental or removes, before a catalog bump takes it. The IntelliJ Platform Gradle Plugin verifies every
// VerifyPluginTask against the IDEs of pluginVerification.ides, so verifyPluginEap takes the EAP from a configuration of
// its own instead, which resolves the EAP's Maven build and extracts it as the plugin's own IDEs are.
val eapIdeVersion: String =
    libs.versions.lang.intellij.eap.ide
        .get()
val pluginVerifierEapIde =
    configurations.create("pluginVerifierEapIde") {
        isCanBeConsumed = false
        isCanBeResolved = true
        attributes { attribute(Constants.Configurations.Attributes.extracted, true) }
    }
dependencies {
    val idea = requireNotNull(IntelliJPlatformType.IntellijIdea.maven)
    pluginVerifierEapIde("${idea.groupId}:${idea.artifactId}:$eapIdeVersion")
}

// The Verifier on the EAP, for its report alone: it fails on no finding, so an EAP can't fail a build, and no check depends
// on it. It holds a third IDE, so it runs after verifyPlugin when both run. Run it with
// ./gradlew :lang:intellij-plugin:verifyPluginEap -PincludeBuildLang=true -PincludeBuildAttachLang=true
tasks.register<VerifyPluginTask>("verifyPluginEap") {
    group = "verification"
    description = "Verify the plugin against the catalog's IntelliJ EAP ($eapIdeVersion), for the report only: no finding fails it."
    ides.setFrom(pluginVerifierEapIde)
    failureLevel = emptyList()
    verificationReportsDirectory = layout.buildDirectory.dir("reports/pluginVerifierEap")
    mustRunAfter(verifyPlugin)
}
val verifyPluginInternalApis =
    tasks.register<VerifyPluginInternalApis>("verifyPluginInternalApis") {
        group = "verification"
        description = "Reject unreviewed internal APIs in the IntelliJ Plugin Verifier reports."
        reportsDirectory.set(verifyPlugin.flatMap { it.verificationReportsDirectory })
        acceptedApis.set(layout.projectDirectory.file("verifier-lsp4ij-apis.txt"))
        // a channel's version fails here until its internal APIs are reviewed, so it can't be published
        lsp4ijVersion.set(marketplaceLsp4ijVersion)
    }

// Experimental API, which the plugin uses, can't grow unnoticed: a use that verifier-experimental-apis.txt doesn't accept
// fails, and so does an entry that no use needs any more, so the list shrinks with the uses, as when LSP4IJ 0.31.1 makes
// its client features API stable.
val verifyPluginExperimentalApis =
    tasks.register<VerifyPluginExperimentalApis>("verifyPluginExperimentalApis") {
        group = "verification"
        description = "Reject experimental APIs that verifier-experimental-apis.txt doesn't accept, and its entries that nothing uses."
        reportsDirectory.set(verifyPlugin.flatMap { it.verificationReportsDirectory })
        acceptedApis.set(layout.projectDirectory.file("verifier-experimental-apis.txt"))
        summary.set(layout.buildDirectory.file("reports/verifyPluginExperimentalApis/summary.txt"))
    }

// A direct verifyPlugin invocation must enforce the same policy as publishing.
verifyPlugin.configure { finalizedBy(verifyPluginInternalApis, verifyPluginExperimentalApis) }

val publishPlugin =
    tasks.named("publishPlugin") {
        enabled = enablePublish
        dependsOn(publishCheck)
        // Enforce binary-compat verification before publishing, regardless of who
        // invokes publishPlugin (CI, local, snapshot pipeline). Catches removed/
        // changed APIs and missing dependencies that would otherwise reach users.
        dependsOn(verifyPluginInternalApis, verifyPluginExperimentalApis)
    }

val buildSearchableOptions =
    tasks.named<JavaExec>("buildSearchableOptions") {
        enabled = buildSearchableOptionsEnabled
        inputs.property("buildSearchableOptionsEnabled", buildSearchableOptionsEnabled)
        // IntelliJ headless tasks use custom classloading that triggers harmless CDS/class-sharing
        // warnings from the JVM. Suppress them consistently so normal builds stay readable.
        jvmArgs("-Xlog:cds=off")
        // a headless IDE: like the Plugin Verifier, not beside the stdio and VS Code tests, for CI's runner's memory
        mustRunAfter(":lsp-server:compilerStdioTest", ":vscode-extension:testVscodeExtension")
    }

// =============================================================================
// Plugin Distribution ZIP
// =============================================================================
// The buildPlugin task creates a distributable ZIP archive that can be installed
// in any IntelliJ IDE. Log the output path and installation instructions.

val buildPlugin =
    tasks.named<Zip>("buildPlugin") {
        // the zip this task made: a zip of an earlier version can still be in build/distributions, and checking it
        // against this build's server jar failed the first build after every version change
        val pluginZip = archiveFile
        val rootDir = project.rootDir
        // the zip is what an IDE installs, the playbook's among them: it must hold the server jar as it was built,
        // since a sandbox copy that another build was writing would otherwise stay in it as up to date
        val serverJar = layout.file(lspServerJar.elements.map { it.single().asFile })
        doLastTask {
            requireArchivedCopy(
                pluginZip.get().asFile,
                "intellij-plugin/bin/xtc-lsp-server.jar",
                serverJar.get().asFile,
                "The plugin's distribution zip",
            )
        }
        // the protocol it shares with the server is a jar of its own in lib/, on the plugin's classpath, which holds no
        // lsp4j, Gson or Kotlin: the plugin uses LSP4IJ's and the IDE's, and a copy of either beside them would clash
        doLastTask {
            val zip = pluginZip.get().asFile
            ZipFile(zip).use { archive ->
                val libs =
                    archive
                        .entries()
                        .asSequence()
                        .map { it.name }
                        .filter { it.startsWith("intellij-plugin/lib/") && it.endsWith(".jar") }
                        .toList()
                val protocol = libs.filter { it.substringAfterLast('/').startsWith("protocol-") }
                val clashing =
                    libs.filter { lib ->
                        listOf("org.eclipse.lsp4j", "lsp4j", "gson", "kotlin-").any { lib.substringAfterLast('/').startsWith(it) }
                    }
                if (protocol.size != 1 || clashing.isNotEmpty()) {
                    throw GradleException(
                        "The plugin's distribution zip, $zip, must hold the protocol's jar in lib/, and no lsp4j, Gson or Kotlin: lib/ has $libs",
                    )
                }
                val bundled =
                    JarInputStream(archive.getInputStream(archive.getEntry(protocol.single()))).use { jar ->
                        generateSequence { jar.nextJarEntry }
                            .map { it.name }
                            .filter { name -> listOf("org/eclipse/lsp4j/", "com/google/gson/", "kotlin/").any { name.startsWith(it) } }
                            .toList()
                    }
                if (bundled.isNotEmpty()) {
                    throw GradleException(
                        "The protocol's jar in $zip, ${protocol.single()}, bundles lsp4j, Gson or Kotlin: ${bundled.take(5)}",
                    )
                }
            }
        }
        doLastTask {
            val zip = pluginZip.get().asFile
            if (zip.isFile) {
                val relPath = zip.relativeTo(rootDir)
                logger.info(
                    """
                |[plugin] Distribution ZIP: $relPath (${zip.length().humanSize()})
                |[plugin] Absolute path:    ${zip.absolutePath}
                |[plugin]
                |[plugin] To install in IntelliJ IDEA:
                |[plugin]   1. Open Settings -> Plugins -> gear icon -> Install Plugin from Disk...
                |[plugin]   2. Select: ${zip.absolutePath}
                |[plugin]   3. Restart the IDE
                    """.trimMargin(),
                )
            }
        }
    }

// Installs the zip, with the LSP4IJ the build uses (the catalog's, or the one -Plsp4ijVersion, -Plsp4ijChannel or
// -Plsp4ijPlugin names), into the installed IntelliJ IDE that org.xtclang.idea.home names (set it in
// ~/.gradle/gradle.properties), replacing an earlier install of each, a newer LSP4IJ too; the IDE must be closed.
// org.xtclang.idea.pluginsDir names its plugins directory when the IDE's own report of it fails.
val installPlugin =
    tasks.register<InstallIntellijPluginTask>("installPlugin") {
        group = "intellij platform"
        description = "Install the plugin into the closed IntelliJ IDE that org.xtclang.idea.home names"
        ideHome.set(providers.gradleProperty("org.xtclang.idea.home"))
        pluginsDirectory.set(providers.gradleProperty("org.xtclang.idea.pluginsDir"))
        pluginZip.set(tasks.named<Zip>("buildPlugin").flatMap { it.archiveFile })
        dependencyPlugins.from(configurations.named(Constants.Configurations.INTELLIJ_PLATFORM_PLUGIN))
        sinceBuild.set(intellijSinceBuild)
        workDirectory.set(layout.buildDirectory.dir("tmp/installPlugin"))
    }

// =============================================================================
// Copy TextMate Grammar into plugin lib directory
// =============================================================================
// TextMate grammar provides syntax highlighting via IntelliJ's TextMate plugin.
// The grammar files must be on the filesystem (not inside JAR) for TextMateBundleProvider.

// Get typed reference to IntelliJ Platform tasks
val prepareSandbox = tasks.named<Sync>("prepareSandbox")
prepareSandbox.configure {
    from(rootProject.layout.projectDirectory.file("scripts/xtc-lsp")) { into("intellij-plugin/bin") }
}

// Derive TextMate destination from prepareSandbox's output (works with any IDE version)
// prepareSandbox.destinationDirectory is the plugins/ directory, we need plugins/<plugin-name>/lib/textmate
@Suppress("UnstableApiUsage")
val sandboxPluginTextMate: Provider<Directory> = prepareSandbox.flatMap { it.destinationDirectory.dir("intellij-plugin/lib/textmate") }

val copyTextMateToSandbox =
    tasks.register<Sync>("copyTextMateToSandbox") {
        group = "build"
        description = "Copy TextMate grammar into plugin sandbox lib directory"

        from(textMateGrammar)
        into(sandboxPluginTextMate)

        // Ensure DSL test compilation completes before copying (Gradle detected potential conflict with build/generated)
        mustRunAfter(project(":dsl").tasks.named("compileTestJava"))

        val rootDir = project.rootDir // local capture for CC safety
        @Suppress("UnstableApiUsage")
        doLastTask { logCopiedFiles("textmate", destinationDirectory.get().asFile, rootDir) }
    }

// =============================================================================
// Copy LSP Server Fat JAR into plugin bin directory (NOT lib!)
// =============================================================================
// The LSP server runs as a SEPARATE Java process and MUST NOT be on the plugin
// classpath. If placed in lib/, IntelliJ loads its bundled lsp4j classes which
// conflict with LSP4IJ's own lsp4j, causing classloader errors.
//
// Location: plugins/intellij-plugin/bin/xtc-lsp-server.jar (off classpath)

@Suppress("UnstableApiUsage")
val sandboxPluginBin: Provider<Directory> = prepareSandbox.flatMap { it.destinationDirectory.dir("intellij-plugin/bin") }

val copyLspServerToSandbox =
    tasks.register<CopyFileTask>("copyLspServerToSandbox") {
        group = "build"
        description = "Copy LSP server fat JAR into plugin sandbox bin directory (off classpath), checked against it"

        dependsOn(lspServerJar)
        sourceFile.set(layout.file(lspServerJar.elements.map { it.single().asFile }))
        outputFile.set(sandboxPluginBin.map { it.file("xtc-lsp-server.jar") })

        // Capture at configuration time for CC safety
        val binDir = sandboxPluginBin
        val rootDir = project.rootDir
        doLastTask {
            logCopiedFiles("lsp", binDir.get().asFile, rootDir, "Adapter: tree-sitter (out-of-process, off classpath)")
        }
    }

prepareSandbox.configure {
    finalizedBy(copyTextMateToSandbox)
    finalizedBy(copyLspServerToSandbox)
}

val prepareJarSearchableOptions =
    tasks.named("prepareJarSearchableOptions") {
        // Explicit dependencies ensure copy tasks complete before scanning the sandbox lib directory.
        // These tasks share the sandbox lib output directory, so ordering must be explicit.
        dependsOn(copyTextMateToSandbox)
        dependsOn(copyLspServerToSandbox)
    }

// =============================================================================
// Disable problematic plugins in the sandbox
// =============================================================================
// Some bundled plugins have split frontend/backend architectures that fail to
// load cleanly in the sandbox. Disable them to avoid spurious errors.

// The platform plugin gives runIde its own sandbox. Add off-classpath assets to that producer
// so its Sync task owns the complete plugin installation, including the server and grammar.
val prepareRunIdeSandbox =
    tasks.named<PrepareSandboxTask>("prepareSandbox_runIde") {
        from(rootProject.layout.projectDirectory.file("scripts/xtc-lsp")) { into("intellij-plugin/bin") }
        from(textMateGrammar) {
            into("intellij-plugin/lib/textmate")
        }
        from(lspServerJar) {
            into("intellij-plugin/bin")
            rename { "xtc-lsp-server.jar" }
        }

        // as copyLspServerToSandbox's copy, this one must be a whole jar
        @Suppress("UnstableApiUsage")
        val server = destinationDirectory.file("intellij-plugin/bin/xtc-lsp-server.jar")
        doLast { requireWholeArchive(server.get().asFile, "The runIde sandbox's language server") }
    }

val sandboxConfigDir: Provider<Directory> = prepareRunIdeSandbox.flatMap { it.sandboxConfigDirectory }

// Plugins to disable in sandbox (Ultimate-only or problematic split-architecture plugins)
val disabledSandboxPlugins =
    listOf(
        "com.intellij.modules.ultimate",
        "com.intellij.kubernetes", // Split frontend/backend - partially loads even with ultimate disabled
        "com.intellij.clouds.kubernetes", // Another Kubernetes component
    )

val configureDisabledPlugins =
    tasks.register("configureDisabledPlugins") {
        group = "intellij platform"
        description = "Disable Ultimate-only plugins in the sandbox IDE"

        dependsOn(prepareRunIdeSandbox)

        val configDir = sandboxConfigDir // Capture for configuration cache
        val pluginsList = disabledSandboxPlugins
        inputs.property("disabledPlugins", pluginsList)
        outputs.file(configDir.map { it.file("disabled_plugins.txt") })

        doLast {
            val disabledPluginsFile = configDir.get().file("disabled_plugins.txt").asFile
            disabledPluginsFile.parentFile.mkdirs()
            disabledPluginsFile.writeText(pluginsList.joinToString("\n") + "\n")
            logger.info("[sandbox] Disabled ${pluginsList.size} Ultimate-only plugins in sandbox config")
        }
    }

// Enable INFO-level logging for the Ecstasy plugin in the sandbox IDE.
// IntelliJ defaults to WARN, which hides useful JRE resolution and LSP lifecycle messages.
val configureSandboxLogging =
    tasks.register("configureSandboxLogging") {
        group = "intellij platform"
        description = "Configure INFO-level logging for XTC plugin in the sandbox IDE"

        dependsOn(prepareRunIdeSandbox)

        val configDir = sandboxConfigDir
        outputs.file(configDir.map { it.file("options/log-categories.xml") })

        doLast {
            val optionsDir = configDir.get().dir("options").asFile
            optionsDir.mkdirs()
            val logCategoriesFile = optionsDir.resolve("log-categories.xml")
            logCategoriesFile.writeText(
                """
            |<application>
            |  <component name="Logs.Categories"><![CDATA[{"org.xtclang":"INFO"}]]></component>
            |</application>
                """.trimMargin() + "\n",
            )
            logger.info("[sandbox] Configured INFO-level logging for org.xtclang")
        }
    }

val configureSandboxAppearance =
    tasks.register("configureSandboxAppearance") {
        group = "intellij platform"
        description = "Remove broken user-derived color-scheme overrides from the sandbox IDE config"

        dependsOn(prepareRunIdeSandbox)

        val configDir = sandboxConfigDir
        doNotTrackState("Removes invalid overrides from user-managed sandbox settings on each IDE launch")

        doLast {
            val colorsSchemeFile = configDir.get().file("options/colors.scheme.xml").asFile
            if (!colorsSchemeFile.isFile) {
                return@doLast
            }

            val text = colorsSchemeFile.readText()
            if ("_@user_" !in text) {
                logger.info("[sandbox] Preserving sandbox color scheme override: ${colorsSchemeFile.absolutePath}")
                return@doLast
            }

            colorsSchemeFile.delete()
            logger.info("[sandbox] Removed user-derived sandbox color scheme override: ${colorsSchemeFile.absolutePath}")
        }
    }

// Ensure the Ecstasy Gradle plugin and XDK are published to mavenLocal before the sandbox IDE starts.
// The sandbox IDE resolves the plugin from mavenLocal (not from the composite includeBuild),
// so publishToMavenLocal must complete first. gradle.parent reaches the root build that has
// the "xdk" and "plugin" included builds.
val parentPublishLocal =
    gradle.parent?.let { parent ->
        listOf(
            parent.includedBuild("xdk").task(":publishToMavenLocal"),
            parent.includedBuild("plugin").task(":publishToMavenLocal"),
        )
    } ?: emptyList()

val runIdeCapturedIdeVersion = ideVersion
val runIdeCapturedSinceBuild = intellijSinceBuild
val runIdeCapturedLsp4ijVersion =
    localLsp4ijPlugin.map { "local plugin: $it" }.orElse(
        if (marketplaceLsp4ijChannel.isEmpty()) {
            marketplaceLsp4ijVersion
        } else {
            "$marketplaceLsp4ijVersion ($marketplaceLsp4ijChannel channel)"
        },
    )
val runIdeCapturedPluginVersion = project.version.toString()
val runIdeCapturedSemanticTokens = ideLspSemanticTokens
val runIdeLspLogDirectory =
    providers
        .environmentVariable("XTC_LSP_LOG_DIR")
        .orElse(providers.systemProperty("user.home").map { "$it/.xtc/logs/lsp" })

val runIdeInfo =
    tasks.register<RunIdeEnvironmentReportTask>("runIdeInfo") {
        description = "Reports the versions, caches and log paths of the development IDE that runIde starts."
        dependsOn(
            prepareRunIdeSandbox,
            configureDisabledPlugins,
            configureSandboxLogging,
            configureSandboxAppearance,
        )
        ideVersion.set(runIdeCapturedIdeVersion)
        sinceBuild.set(runIdeCapturedSinceBuild)
        lsp4ijVersion.set(runIdeCapturedLsp4ijVersion)
        pluginVersion.set(runIdeCapturedPluginVersion)
        semanticTokensEnabled.set(runIdeCapturedSemanticTokens)
        sandboxDir.set(prepareRunIdeSandbox.flatMap { it.sandboxDirectory })
        sandboxLogDir.set(prepareRunIdeSandbox.flatMap { it.sandboxLogDirectory })
        sandboxSystemDir.set(prepareRunIdeSandbox.flatMap { it.sandboxSystemDirectory })
        val mavenLocalRoot =
            providers
                .systemProperty("maven.repo.local")
                .orElse(providers.systemProperty("user.home").map { "$it/.m2/repository" })
        this.mavenLocalRoot.set(layout.dir(mavenLocalRoot.map(::File)))
        pluginNames.set(
            prepareRunIdeSandbox.flatMap { it.sandboxPluginsDirectory }.map { pluginsDir ->
                pluginsDir
                    .asFile
                    .listFiles()
                    ?.map { it.name }
                    ?.sorted() ?: emptyList()
            },
        )
        lspLogDirectory.set(runIdeLspLogDirectory)
    }

val startLspLogTail =
    tasks.register<StartLogTailTask>("startLspLogTail") {
        description = "Forwards the language server's new log lines to the Gradle console while the development IDE runs."
        logDirectory.set(runIdeLspLogDirectory)
        threadName.set("lsp-log-tailer")
        linePrefix.set("[lsp-server] ")
    }

val stopLspLogTail =
    tasks.register<StopLogTailTask>("stopLspLogTail") {
        description = "Stops forwarding the language server's log lines when the development IDE exits."
        mustRunAfter(startLspLogTail)
        threadName.set("lsp-log-tailer")
    }

// Prepare the interactive sandbox and publish its Gradle dependencies before starting the IDE.
val runIde =
    tasks.named<JavaExec>("runIde") {
        parentPublishLocal.forEach { dependsOn(it) }
        dependsOn(
            prepareRunIdeSandbox,
            configureDisabledPlugins,
            configureSandboxLogging,
            configureSandboxAppearance,
            runIdeInfo,
            startLspLogTail,
        )

        // Pass log level to the IDE JVM so the IntelliJ plugin can forward it to the
        // out-of-process LSP server. Set both system property and env var for robustness.
        logLevel?.let {
            systemProperty("xtc.logLevel", it)
            environment("XTC_LOG_LEVEL", it)
        }
        systemProperty("xtc.lsp.semanticTokens", ideLspSemanticTokens)
        environment("XTC_LSP_SEMANTIC_TOKENS", ideLspSemanticTokens)
        // IntelliJ's classloader setup disables JVM CDS optimizations and otherwise prints
        // harmless class-sharing warnings. Suppress those so runIde output stays focused.
        jvmArgs("-Xlog:cds=off")
        // Sandbox plugin auto-reload is convenient during plugin development, but in this
        // project it can leave IntelliJ holding a stale or partially reloaded plugin JAR
        // while Gradle is still rebuilding and copying artifacts into the sandbox.
        // Disable it for deterministic startup and classloading.
        systemProperty("idea.auto.reload.plugins", "false")

        finalizedBy(stopLspLogTail)
    }

// =============================================================================
// Clean sandbox when running 'clean'
// =============================================================================
// The IntelliJ Platform Gradle Plugin stores the sandbox under lang/.intellijPlatform/sandbox/.
// By default, Gradle's clean task only deletes build/classes, build/libs, etc.
// We extend clean to also delete the actual sandbox used by runIde so that version
// or dependency changes are picked up on the next run. The downloaded IDE distribution
// itself is cached separately and is NOT affected by clean.

val clean =
    tasks.named<Delete>("clean") {
        delete(layout.projectDirectory.dir("../.intellijPlatform/sandbox/intellij-plugin"))
    }

// Light tests load the plugin from the test classpath, where XtcTextMateBundleProvider finds no plugin directory
// with the grammar; LightEditor registers the bundle from this one instead, so that they see TextMate's tokens.
val testTextMateDirectory: Provider<Directory> = layout.buildDirectory.dir("test-textmate")
val testTextMateBundle =
    tasks.register<Sync>("testTextMateBundle") {
        description = "Copy the TextMate grammar for the light platform tests"
        from(textMateGrammar)
        into(testTextMateDirectory)
    }

// The IntelliJ Platform Gradle Plugin sets -Djava.system.class.loader=com.intellij.util.lang.PathClassLoader
// on the test JVM so that IntelliJ's plugin classloading works during tests. This causes a harmless JVM warning:
//   [warning][cds] Archived non-system classes are disabled because the java.system.class.loader property is specified
// CDS (Class Data Sharing) is a JVM startup optimization; IntelliJ's custom classloader is incompatible with it
// for non-system classes, so the JVM falls back to normal class loading. This is standard for all IntelliJ plugin
// test suites and is unrelated to the LSP server JAR (which runs in a separate JVM process at runtime).
val test =
    tasks.named<Test>("test") {
        useJUnitPlatform()
        jvmArgs("-Xlog:cds=off")
        // NOTE: The heap is otherwise the IDE's own, -Xmx2048m from its vmoptions, which the IntelliJ Platform Gradle
        // Plugin passes on and an IDE upgrade could change without notice. All the tests share one JVM; they also pass
        // with 512 MB, so this keeps four times what they need.
        maxHeapSize = "2g"
        inputs.files(testTextMateBundle).withPropertyName("textMateBundle")
        val bundle = testTextMateDirectory
        jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dxtc.test.textmate=${bundle.get().asFile.absolutePath}") })
        // the test projects' CLI control, which a test JVM's exit leaves behind, stays out of the user's home directory
        environment(
            "XTC_EDITOR_CONTROL_DIR",
            layout.buildDirectory
                .dir("tmp/test/editor-control")
                .get()
                .asFile.absolutePath,
        )
        // instrumentCode is off, so nothing writes build/instrumented any more, but the IntelliJ Platform Gradle
        // Plugin still puts build/instrumented/instrumentTestCode first among the test classes and on the classpath.
        // A checkout that built before it was turned off (#766) keeps its old test classes there, which shadow the
        // current ones: an old test, even one deleted or renamed since, runs against the current main classes.
        val instrumented =
            layout.buildDirectory
                .dir("instrumented")
                .get()
                .asFile
        testClassesDirs = testClassesDirs.filter { !it.startsWith(instrumented) }
        classpath = classpath.filter { !it.startsWith(instrumented) }
        testLogging {
            events("failed")
        }
    }

val pruneCompilerPlaybookReports =
    tasks.register<PruneTestReportsTask>("pruneCompilerPlaybookReports") {
        group = "verification"
        description = "Retain five completed playbook payloads, ten failed runs' and all compact results"
        // -PplaybookReports=<dir> prunes another directory of runs, such as the copies the playbook container makes
        reportsDirectory.set(
            layout
                .dir(providers.gradleProperty("playbookReports").map(::File))
                .orElse(layout.buildDirectory.dir("reports/compiler-playbook")),
        )
        retainedRuns.set(providers.gradleProperty("playbookRetainedRuns").map(String::toInt).orElse(5))
        retainedFailedRuns.set(providers.gradleProperty("playbookRetainedFailedRuns").map(String::toInt).orElse(10))
    }

// The tests of the playbook's and the tour's harness, not of the product, tagged "harness" (HARNESS in the integration
// tests): alone, for a change to the harness, and first in every testCompilerPlaybook run, whose own cases and tour leave
// them out, so that a broken harness fails the run before it opens an IDE. No check runs them.
val testPlaybookHarness =
    tasks.register<Test>("testPlaybookHarness") {
        group = "verification"
        description = "Run the IntelliJ playbook's and tour's harness tests, which need no IDE"
        testClassesDirs = integrationTestSourceSet.output.classesDirs
        classpath = integrationTestSourceSet.runtimeClasspath
        useJUnitPlatform { includeTags("harness") }
        jvmArgs("-Xlog:cds=off")
        testLogging.events("passed", "skipped", "failed")
    }

// Launch the packaged plugin in an isolated IDE using JetBrains' Starter/Driver test task.
// This suite is opt-in; ordinary plugin tests do not open an IDE window.
intellijPlatformTesting.testIdeUi.register("testCompilerPlaybook") {
    task {
        description = "Run the compiler playbook's IntelliJ acceptance cases in an isolated IDE"
        dependsOn(":lsp-server:prepareLibraryPlaybook")
        finalizedBy(pruneCompilerPlaybookReports)
        // Starter uses JNA for native process/window integration in this test JVM.
        jvmArgs("--enable-native-access=ALL-UNNAMED")
        // Starter brings the platform's own file system, whose paths implement an interface of this JDK package.
        jvmArgs("--add-exports=java.base/sun.nio.fs=ALL-UNNAMED")
        testClassesDirs = integrationTestSourceSet.output.classesDirs
        classpath = integrationTestSourceSet.runtimeClasspath
        // IDE-side probes load only inside the sandbox plugin classloader, not Starter's JVM.
        include("**/*Test.class")
        // the harness's own tests run before, in testPlaybookHarness, whatever cases or tour --tests picks here
        useJUnitPlatform { excludeTags("harness") }
        dependsOn(testPlaybookHarness)
        systemProperty("xtc.playbook.ideVersion", playbookIdeVersion)
        // the IDE's CLI control, which PlaybookIde passes on and the CLI case's xtc-lsp reads, stays out of the user's home
        environment(
            "XTC_EDITOR_CONTROL_DIR",
            layout.buildDirectory
                .dir("tmp/testCompilerPlaybook/editor-control")
                .get()
                .asFile.absolutePath,
        )
        localLsp4ijPlugin.orNull?.let { pluginDirectory ->
            inputs.dir(pluginDirectory).withPropertyName("localLsp4ijPlugin")
            systemProperty("xtc.playbook.lsp4ijPlugin", pluginDirectory.absolutePath)
        }
        systemProperty("xtc.playbook.lsp4ijVersion", marketplaceLsp4ijVersion)
        systemProperty("xtc.playbook.lsp4ijChannel", marketplaceLsp4ijChannel)
        systemProperty("xtc.playbook.adapter", xdkProperties.stringValue("lsp.adapter", "compiler"))
        systemProperty("xtc.playbook.cases", providers.gradleProperty("intellijPlaybookCases").getOrElse(""))
        systemProperty("xtc.playbook.hang", providers.gradleProperty("intellijPlaybookHang").getOrElse(""))
        // the tour, TourTest, records the plugin's features for its video; only with -PintellijTour=true, and with
        // -PintellijTourSections=<names> only those sections
        systemProperty("xtc.tour", providers.gradleProperty("intellijTour").getOrElse("false"))
        systemProperty("xtc.tour.sections", providers.gradleProperty("intellijTourSections").getOrElse(""))
        // the real pointer, keys and typing of a recorded tour, with -PintellijTourVisible=true also without a recording
        systemProperty("xtc.tour.visible", providers.gradleProperty("intellijTourVisible").getOrElse("false"))
        // a shorter hang bound for the tour's waits, in seconds, for a quicker look at failing checks; the playbook's without it
        systemProperty("xtc.tour.hang", providers.gradleProperty("intellijTourHang").getOrElse(""))
        systemProperty(
            "xtc.playbook.largeFileProbe",
            providers.gradleProperty("intellijLargeFileProbe").getOrElse("false"),
        )
        systemProperty(
            "allure.results.directory",
            layout.buildDirectory
                .dir("reports/compiler-playbook/allure-results")
                .get()
                .asFile.absolutePath,
        )
        val scenarios = rootProject.layout.projectDirectory.file("test-fixtures/compiler-playbook/scenarios.json")
        inputs.file(scenarios)
        systemProperty("xtc.playbook.scenarios", scenarios.asFile.absolutePath)
        inputs.file(rootProject.layout.projectDirectory.file("doc/manual-test-plan.md"))
        systemProperty(
            "xtc.playbook.manual",
            rootProject.layout.projectDirectory
                .file("doc/manual-test-plan.md")
                .asFile.absolutePath,
        )
        systemProperty(
            "xtc.playbook.reports",
            layout.buildDirectory
                .dir("reports/compiler-playbook")
                .get()
                .asFile.absolutePath,
        )
        // the tour's and playbook's progress lines as they come, so a container log shows how far a run is
        testLogging.events("passed", "skipped", "failed", "standard_out")
    }
}

// The platform's Kotlin interfaces have real default methods. Kotlin's default mode would still give every class of
// ours that implements one a compatibility bridge for each default method it does not override, which the Plugin
// Verifier reports as our use of them, deprecated ones included (EditorTabTitleProvider.getEditorTabTooltipText). No
// Java code implements this plugin's own interfaces, so nothing needs their DefaultImpls either.
// The plugin runs on the Kotlin stdlib of the user's IDE, the oldest of which is its since-build's: it may call no newer
// stdlib API than that one's.
tasks.withType<KotlinCompile>().configureEach {
    compilerOptions.jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
    compilerOptions.apiVersion.set(KotlinVersion.KOTLIN_2_4)
}
