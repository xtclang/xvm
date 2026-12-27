import com.github.gradle.node.task.NodeTask
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.xdk.build.properties)
    alias(libs.plugins.lang.kotlin.jvm)
    alias(libs.plugins.lang.node.gradle)
    alias(libs.plugins.spotless)
    `java-library`
}

// =============================================================================
// DESIGN DECISION: Kotlin for LSP Server
// =============================================================================
// The LSP server is implemented in Kotlin (not Java) for the following reasons:
//
// 1. CONSISTENCY: The language model (XtcLanguage.kt) and all generators are Kotlin.
//    Having the LSP server in Kotlin means one language throughout the tooling.
//
// 2. DSL CAPABILITIES: Tree-sitter query patterns and builder APIs benefit from
//    Kotlin's DSL features (extension functions, lambdas, infix functions).
//
// 3. NULL SAFETY: Kotlin's null safety is built-in vs requiring @Nullable annotations.
//    This is critical for LSP where null responses have semantic meaning.
//
// 4. COROUTINES: Kotlin coroutines provide cleaner async handling than
//    CompletableFuture for LSP's request/response model.
//
// 5. INTEROP: Full Java interop means LSP4J (Java library) works seamlessly.
//    The compiled JAR is identical in structure - consumers see no difference.
//
// The Kotlin stdlib (~1.5MB) is bundled in the fat JAR automatically.
// =============================================================================

// =============================================================================
// OUT-OF-PROCESS EXECUTION
// =============================================================================
// The LSP server runs as a SEPARATE PROCESS from IntelliJ for classloader
// isolation (avoids lsp4j version conflicts with LSP4IJ) and crash/memory
// isolation. The intellij-plugin spawns this server and communicates via stdio.
// =============================================================================

// =============================================================================
// LSP Adapter Selection
// =============================================================================
// The LSP server can use different parsing backends:
//
//   treesitter  - Tree-sitter parsing (syntax-level intelligence, needs native lib)
//   compiler    - The Ecstasy compiler with bundled XDK libraries (DEFAULT, diagnostics and semantics)
//   mock        - Regex-based parsing (no native dependencies, for testing/fallback)
//
// Set via Gradle property: -Plsp.adapter=mock (to override default)
// Or in gradle.properties:  lsp.adapter=mock
//
// Default is 'compiler'. -Dxtc.lsp.adapter overrides it at server startup without rebuilding.
// =============================================================================
// Resolve via xdkProperties which reads from the composite root's gradle.properties
// (project.findProperty() only sees the included build's own gradle.properties, which doesn't exist)
val lspAdapter: String = xdkProperties.stringValue("lsp.adapter", "compiler")
val lspSemanticTokens: String = xdkProperties.stringValue("lsp.semanticTokens", "true")

// Log level: -Plog=DEBUG or XTC_LOG_LEVEL=DEBUG (default: INFO)
// xdkProperties checks: env LOG -> gradle prop -> system prop -> composite root gradle.properties
// We keep XTC_LOG_LEVEL as the final fallback for backward compatibility.
val logLevel: String =
    xdkProperties
        .stringValue(
            "log",
            System.getenv("XTC_LOG_LEVEL")?.uppercase() ?: "INFO",
        ).uppercase()

logger.info("[lsp] LSP Server adapter: $lspAdapter, semanticTokens: $lspSemanticTokens, logLevel: $logLevel")

/** What git says of the tree this is built from, or "unknown" where it says nothing, as outside a repository. */
fun git(vararg arguments: String): Provider<String> =
    providers
        .exec {
            commandLine("git", *arguments)
            isIgnoreExitValue = true
        }.standardOutput.asText
        .map { it.trim().ifEmpty { "unknown" } }

// Generate build info for version verification and adapter selection
val generateBuildInfo =
    tasks.register("generateBuildInfo") {
        val outputDir = layout.buildDirectory.dir("generated/resources/buildinfo")
        val sourceDateEpoch =
            providers
                .gradleProperty("sourceDateEpoch")
                .orElse(providers.environmentVariable("SOURCE_DATE_EPOCH"))
        val projectVersion = project.version.toString() // Capture at configuration time
        val adapter = lspAdapter // Capture at configuration time
        val semanticTokens = lspSemanticTokens // Capture at configuration time
        // the commit and branch built, which the editors' startup notice names; a copy of the tree without .git, as the
        // playbook container's, names them in XTC_COMMIT and XTC_BRANCH, as javatools' build-info.properties takes them
        val commit = providers.environmentVariable("XTC_COMMIT").orElse(git("rev-parse", "HEAD"))
        val branch = providers.environmentVariable("XTC_BRANCH").orElse(git("rev-parse", "--abbrev-ref", "HEAD"))

        // Declare inputs so task re-runs when adapter or feature flags change
        inputs.property("adapter", adapter)
        inputs.property("semanticTokens", semanticTokens)
        inputs.property("version", projectVersion)
        inputs.property("sourceDateEpoch", sourceDateEpoch.orElse(""))
        inputs.property("commit", commit)
        inputs.property("branch", branch)
        outputs.dir(outputDir)

        doLast {
            // Reused artifacts retain their build time; reproducible builds can supply a fixed epoch.
            val buildTime = sourceDateEpoch.orNull?.let { Instant.ofEpochSecond(it.toLong()) } ?: Instant.now()
            val outFile = outputDir.get().file("lsp-version.properties").asFile
            outFile.parentFile.mkdirs()
            outFile.writeText(
                """
                lsp.build.time=$buildTime
                lsp.version=$projectVersion
                lsp.adapter=$adapter
                lsp.semanticTokens=$semanticTokens
                lsp.commit=${commit.get()}
                lsp.branch=${branch.get()}
                """.trimIndent() + "\n",
            )
        }
    }

sourceSets.main {
    resources.srcDir(generateBuildInfo)
}

// The build time, commit and branch in lsp-version.properties change with every commit and only name the build: compare
// the classpath without them, so that a commit that changes no source does not rerun the tests, as javatools does for its
// build-info.properties
normalization {
    runtimeClasspath {
        properties("lsp-version.properties") {
            ignoreProperty("lsp.build.time")
            ignoreProperty("lsp.commit")
            ignoreProperty("lsp.branch")
        }
    }
}

// JDK toolchain (and Kotlin's auto-inherited toolchain) is configured by the
// org.xtclang.build.xdk.properties convention plugin applied above.

repositories {
    mavenCentral()
}

// =============================================================================
// Native Library from Tree-sitter
// =============================================================================
// Consume the tree-sitter native libraries for all supported platforms.
// This library is built on-demand using Zig cross-compilation.

// Consume the compiled XDK modules through the same variants as other composite consumers.
val compilerModules =
    configurations.create("compilerModules") {
        isCanBeConsumed = false
        isCanBeResolved = true
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named("xtc"))
        }
    }

// Source archives are consumed as resources; no distribution installation or extraction task.
val compilerSources =
    configurations.create("compilerSources") {
        isCanBeConsumed = false
        isCanBeResolved = true
        isTransitive = false
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named("xtc-sources"))
        }
    }

val treeSitterNativeLib =
    configurations.create("treeSitterNativeLib") {
        isCanBeConsumed = false
        isCanBeResolved = true
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("native-library"))
        }
    }

dependencies {
    compilerModules(libs.bundles.xdk.libraries)
    compilerSources(libs.bundles.xdk.libraries)
    // Native library from tree-sitter project
    treeSitterNativeLib(project(path = ":tree-sitter", configuration = "nativeLibraryElements"))

    // The Ecstasy compiler, for the XdkAdapter: real diagnostics rather than a syntax approximation.
    // Substituted from the included build when lang is built inside the composite.
    implementation(libs.javatools)

    // The Debug Adapter Protocol sessions the server hosts for its clients
    implementation(project(":dap-server"))

    // What the IntelliJ plugin and the servers agree on: the xtc/ extension of LSP and the types it carries
    implementation(project(":protocol"))

    // The language model the grammars are generated from: completion takes its keywords and built-in types
    implementation(project(":dsl"))

    // LSP4J - Eclipse LSP implementation for Java
    // Bundled in fat JAR for out-of-process execution (not provided by IntelliJ)
    implementation(libs.lang.lsp4j)
    implementation(libs.lang.lsp4j.jsonrpc)
    // lsp4j asks for Gson as a range, which Gradle resolves by listing Gson's versions in every repository, Maven
    // Central among them, whose rate limit then fails the build: the catalog's version needs no listing
    constraints {
        implementation(libs.gson)
    }

    // JetBrains annotations for nullability (Kotlin uses these automatically)
    compileOnly(libs.jetbrains.annotations)

    // Logging - bundled in fat JAR for out-of-process execution
    implementation(libs.lang.slf4j.api)
    implementation(libs.lang.logback)
    // lsp4j logs with java.util.logging, which the launcher routes to logback
    implementation(libs.lang.jul.to.slf4j)

    // Tree-sitter JVM bindings for fast, incremental, error-tolerant parsing
    // Requires Java 23+ (uses FFM API)
    implementation(libs.lang.jtreesitter)

    // Testing
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit.platform.launcher)
    testImplementation(libs.assertj)
    testImplementation(libs.mockito)
    testImplementation(libs.awaitility)
    // the waits that go through the watchdog of hangs (org.xvm.testing.Await), shared by lang's tests
    testImplementation(project(":test-support"))
}

// =============================================================================
// Copy Native Libraries to Resources
// =============================================================================
// Copy tree-sitter native libraries for ALL platforms to the resources directory
// so they can be bundled in the JAR. The runtime loader will select the appropriate
// library based on the current platform.

val copyNativeLibToResources =
    tasks.register<Sync>("copyNativeLibToResources") {
        group = "build"
        description = "Copy tree-sitter native libraries for all platforms to resources"

        from(treeSitterNativeLib) {
            into("native")
        }
        into(layout.buildDirectory.dir("generated/resources/native-libraries"))
    }

val compilerModuleFiles = compilerModules.asFileTree.matching { include("**/*.xtc") }

// The javatools jar that the server bundles, its compiler and runtime, as the XDK distribution has it as javatools.jar
val bundledJavatools =
    configurations.runtimeClasspath
        .get()
        .incoming
        .artifactView {
            componentFilter { id ->
                (id is ModuleComponentIdentifier && id.group == "org.xtclang" && id.module == "javatools") ||
                    (id is ProjectComponentIdentifier && id.projectName == "javatools")
            }
        }.files
val compilerModuleIndex =
    tasks.register<WriteProperties>("compilerModuleIndex") {
        destinationFile.set(layout.buildDirectory.file("generated/compiler/modules.properties"))
        inputs.files(compilerModuleFiles).withPathSensitivity(PathSensitivity.NONE)
        inputs.files(bundledJavatools).withPathSensitivity(PathSensitivity.NONE)
        property("modules", compilerModuleFiles.elements.map { files -> files.map { it.asFile.name }.sorted().joinToString(",") })
        // its revision, which a Gradle build's XDK must have for the server to take it for the bundled one, as the Ecstasy
        // plugin's export gives a distribution's javatools.jar (XtcLspSourceSetTask.javatoolsRevision): the SHA-256 of a
        // line <name>=<SHA-256> for each file in it, in name order, with build-info.properties taken without its blank
        // and git. lines, which name the commit and branch it was built at and change with every commit
        property(
            "javatools",
            bundledJavatools.elements.map { files ->
                fun sha256(bytes: ByteArray) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                ZipFile(files.single().asFile).use { jar ->
                    jar
                        .entries()
                        .asSequence()
                        .filterNot { it.isDirectory }
                        .associate { entry ->
                            val bytes = jar.getInputStream(entry).use { it.readBytes() }
                            entry.name to
                                sha256(
                                    if (entry.name == "build-info.properties") {
                                        String(bytes, Charsets.ISO_8859_1)
                                            .lines()
                                            .filter { it.isNotBlank() && !it.startsWith("git.") }
                                            .joinToString("\n")
                                            .toByteArray(Charsets.ISO_8859_1)
                                    } else {
                                        bytes
                                    },
                                )
                        }.toSortedMap()
                        .entries
                        .joinToString("") { (name, revision) -> "$name=$revision\n" }
                        .let { sha256(it.toByteArray()) }
                }
            },
        )
    }

val compilerSourceIndex =
    tasks.register<WriteProperties>("compilerSourceIndex") {
        destinationFile.set(layout.buildDirectory.file("generated/compiler/sources.properties"))
        inputs.files(compilerSources).withPathSensitivity(PathSensitivity.NONE)
        property("archives", compilerSources.elements.map { files -> files.map { it.asFile.name }.sorted().joinToString(",") })
    }

// Add native library resources to source sets
sourceSets.main {
    resources.srcDir(copyNativeLibToResources)
}

// Ensure native library is copied before processResources
val processResources =
    tasks.named<ProcessResources>("processResources") {
        dependsOn(copyNativeLibToResources)
        from(compilerModuleFiles) { into("org/xvm/lsp/xdk") }
        from(compilerModuleIndex) { into("org/xvm/lsp/xdk") }
        from(compilerSourceIndex) { into("org/xvm/lsp/xdk") }
        from(compilerSources) { into("org/xvm/lsp/xdk/sources") }
        // the documents that the MCP server's xtc_docs serves, each under its repository path (DocsTool.kt's TOPICS)
        from(rootProject.layout.projectDirectory.dir("../doc")) {
            include("x.md", "bnf.x", "xtc-cli.md", "llm/ecstasy-skill.md")
            into("org/xvm/lsp/mcp/docs/doc")
        }
        from(rootProject.layout.projectDirectory.dir("doc/user-guide")) {
            include("*.md")
            exclude("README.md", "shortcuts.md")
            into("org/xvm/lsp/mcp/docs/lang/doc/user-guide")
        }
    }

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Xlint:deprecation")
}

val classes = tasks.named("classes")

tasks.withType<Test>().configureEach {
    systemProperty(
        "xtc.logs.directory",
        layout.buildDirectory
            .dir("reports/server-logs")
            .get()
            .asFile.absolutePath,
    )
    // Keep traces in the same process-owned directory so closed-session retention covers both logs.

    // A parameterized test's case is named after its method, as `completion(String) [2] "value.si"`: JUnit's own
    // name, `[2] "value.si"`, leaves the JUnit XML, and so the timing report and lsp-test-results.py, no way to tell
    // which test a case is of. A test that names its cases itself starts their names the same way.
    systemProperty(
        "junit.jupiter.params.displayname.default",
        "{displayName} [{index}] {argumentSetNameOrArgumentsWithNames}",
    )
}

tasks.test {
    serverTestSettings()
    // -PlspTestPart=k/n runs the k-th of n parts of these tests, which CI runs side by side (the test sources' TestParts)
    providers.gradleProperty("lspTestPart").orNull?.let { part ->
        val (k, n) = part.split('/').map(String::toInt)
        require(k in 1..n) { "-PlspTestPart=$part is not k/n with 1 <= k <= n" }
        systemProperty("xtc.lsp.testPart", part)
        // the slow classes go to the parts by the durations of the tier that runs: the default tests', or every test's
        systemProperty("xtc.lsp.testDurations", if (lspTests() == "default") "default" else "all")
    }
    // -PlspMcpTests=false leaves out the MCP server's tests, which CI runs on their own (mcpTest), when it changed
    if (!mcpTests()) {
        filter { excludeTestsMatching("org.xvm.lsp.mcp.*") }
    }
}
reportTimings(tasks.test)

/** Log where [test]'s time went after each run of it, passed or failed (TestTimingReportTask). */
fun reportTimings(test: TaskProvider<Test>) {
    val report =
        tasks.register<TestTimingReportTask>("${test.name}Timings") {
            group = "verification"
            description = "Log the timing and category breakdown of ${test.name}"
            mustRunAfter(test)
            val xml = layout.buildDirectory.dir("test-results/${test.name}")
            results.from(xml.map { it.asFileTree.matching { include("*.xml") } })
            packageRoot.set("org.xvm.lsp")
            title.set("LSP ${test.name}")
            markdownFile.set(layout.buildDirectory.file("reports/test-timings/${test.name}.md"))
        }
    test.configure { finalizedBy(report) }
}

/** A task that runs some of the suite's classes, by their names under org.xvm.lsp, with the suite's settings. */
fun focusedTest(
    name: String,
    description: String,
    vararg classes: String,
) = tasks
    .register<Test>(name) {
        group = "verification"
        this.description = description
        testClassesDirs =
            sourceSets.test
                .get()
                .output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        serverTestSettings()
        filter { classes.forEach { includeTestsMatching("org.xvm.lsp.$it") } }
    }.also(::reportTimings)

// What CI runs for a change to the MCP server
focusedTest("mcpTest", "Test the MCP server and its tools", "mcp.*")

// The checks that the docs run on their own: lang/doc/manual-test-plan.md's compiler output checks, dependency and
// source graph host checks, and configured graph queries (its section I), and javatools/lsp-compiler.md's
// embedding consumers
focusedTest(
    "emissionTest",
    "Test the compiler's output: atomic operations through each kind of receiver, diagnostics and dense switches",
    "adapter.CompilerEmissionAuditTest",
    "adapter.CompilerAtomicEmissionTest",
)
focusedTest(
    "dependencyHostTest",
    "Test the dependency host API: definitions in exported sources, and replaced libraries' consumers",
    "adapter.XdkDependencyTest",
    "server.XdkLanguageServerTest",
)
focusedTest(
    "sourceGraphHostTest",
    "Test the source graph host API: late compiler results, cursor cancellation, snapshots and binary replacement",
    "adapter.XdkProjectTest",
    "server.XdkProjectServerTest",
)
focusedTest(
    "graphQueryTest",
    "Test the configured graph's queries: closed-member inputs, version conversion, cancellation and retention",
    "adapter.XdkRenameTest",
    "adapter.XdkProjectQueryTest",
    "adapter.XdkProjectQueryLifecycleTest",
    "server.XdkRenameServerTest",
    "server.XdkCursorServerTest",
    "adapter.XdkRetentionTest",
)
focusedTest(
    "embeddingConsumerTest",
    "Test the compiler's embedding API through the server's use of it: diagnostics, snapshots, type info and facts",
    "adapter.Embedding*Test",
    "adapter.TypeInfoDiagnosticsTest",
    "adapter.TypeInfoFinalCompositionTest",
    "adapter.CompilerBindingFactsTest",
    "adapter.CompilerDeclarationAnalysisTest",
    "adapter.CompilerPartialFactsTest",
)

/**
 * Whether the Tree-sitter adapter's own tests run: its tests tagged tree-sitter (the test sources' TreeSitter) and
 * compilerStdioTest's Tree-sitter server cases. The compiler adapter is the default, and Tree-sitter a selectable
 * syntax-only one, so they run only with -PlspTreeSitterTests=true, as CI's dispatch with tree-sitter-tests sets.
 */
fun treeSitterTests(): Boolean =
    providers
        .gradleProperty("lspTreeSitterTests")
        .map(String::toBoolean)
        .orElse(false)
        .get()

/** Whether the whole suite holds the MCP server's tests too (-PlspMcpTests, true unless it says false). */
fun mcpTests(): Boolean =
    providers
        .gradleProperty("lspMcpTests")
        .map(String::toBoolean)
        .orElse(true)
        .get()

/** Which tests run (-PlspTests): default, all, or a JUnit tag expression, as [serverTestSettings] describes. */
fun lspTests(): String =
    providers
        .gradleProperty("lspTests")
        .orElse("default")
        .get()

/** Whether a run logs how far it is (-PlspTestProgress=true, which CI's parts pass), as [serverTestSettings] says. */
fun testProgress(): Boolean =
    providers
        .gradleProperty("lspTestProgress")
        .map(String::toBoolean)
        .orElse(false)
        .get()

/** What every run of the server's own tests shares, the whole suite's or a part's. */
fun Test.serverTestSettings() {
    // Separate JVMs isolate compiler globals while each worker reuses its bundled XDK repository.
    // Do not enable JUnit method concurrency: several regressions deliberately alter compiler state.
    // Default to half the cores, capped because each worker holds its own XDK; -PlspTestForks overrides.
    maxParallelForks =
        providers
            .gradleProperty("lspTestForks")
            .map(String::toInt)
            .orElse(providers.provider { (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 8) })
            .get()
    // Which tests run, by their JUnit tags: by default every test but the slow ones, which start processes, and the
    // heavy ones, long repetition workloads (the test sources' Slow and Heavy), and only the first case of each
    // parameterized test (ParameterizedCases). -PlspTests=all runs every test and every case, and any other value is a
    // JUnit tag expression for the tests to run, with every case, such as slow, heavy, "slow | heavy" or, for the
    // default tests with every case, "!slow & !heavy". The packaged server's stdio tests run in compilerStdioTest
    // instead, always.
    val tests = lspTests()
    // The heap the server needs to compile an XDK library as a whole (XdkLibrarySources.LIBRARY_HEAP_BYTES), which a
    // test of it does; Gradle's default for a test JVM is 512 MB, in which the server compiles each XDK source alone. The
    // tiers that run more than the default tests, the heavy ones among them, get the heap that a rename's proof over
    // ecstasy's sources needs (XdkLibrarySources.PROOF_HEAP_BYTES).
    maxHeapSize = if (tests == "default") "1g" else "2g"
    systemProperty("xtc.lsp.parameterizedCases", if (tests == "default") "first" else "all")
    systemProperty(
        "xtc.lsp.retentionCycles",
        providers.gradleProperty("lsp.retentionCycles").orElse("120").get(),
    )
    systemProperty(
        "xtc.lsp.soakRounds",
        providers.gradleProperty("lsp.soakRounds").orElse("5").get(),
    )
    // Prefer the real logger over javatools' shaded no-op provider, without setting a provider
    // property on Gradle's separate bootstrap classloader (which cannot see test dependencies).
    classpath = configurations.testRuntimeClasspath.get().filter { it.name.startsWith("logback-classic-") } + classpath
    useJUnitPlatform {
        excludeTags("compiler-stdio")
        when (tests) {
            "default" -> excludeTags("slow", "heavy")
            "all" -> {}
            else -> includeTags(tests)
        }
        if (!treeSitterTests()) {
            excludeTags("tree-sitter")
        }
    }
    testLogging {
        events("failed")
    }
    // and with -PlspTestProgress=true, once a minute, how many of the run's test methods are done (the test sources'
    // TestProgress)
    if (testProgress()) {
        systemProperty("xtc.lsp.testProgress", "true")
        addTestOutputListener(TestProgressOutput("LSP server tests"))
    }

    // Enable FFM native access for tree-sitter integration tests (suppresses JDK warning)
    jvmArgs("--enable-native-access=ALL-UNNAMED")

    // Mockito's inline mock maker appends its agent to the boot class path at run time, after which the JVM
    // can share only boot classes and says so in a VM warning, once per test JVM; without class sharing
    // there is nothing to warn about, and the JDK classes it would share load from the image instead
    jvmArgs("-Xshare:off")

    // a workspace diagnostic pull starts at once, as each test asks for its answer; WorkspacePullsTest tests the wait
    systemProperty("xtc.lsp.workspacePullSeconds", "0")

    // Pass log level to logback: -Plog=DEBUG or XTC_LOG_LEVEL=DEBUG
    systemProperty("xtc.logLevel", logLevel)
    environment("XTC_LOG_LEVEL", logLevel)

    // Pass the composite root directory to integration tests so they can find real .x source files.
    // Uses the same marker-file approach as XdkPropertiesService.compositeRootDirectory().
    var dir = projectDir
    while (dir.parentFile != null && !File(dir, "version.properties").exists()) {
        dir = dir.parentFile
    }
    systemProperty("xtc.composite.root", dir.absolutePath)
    // LspIntegrationTest opens sources of the core library under that root: without this input, a change to them
    // would not run it again.
    inputs
        .dir(File(dir, "lib_ecstasy/src/main/x"))
        .withPropertyName("ecstasySources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(
        rootProject.layout.projectDirectory.file("doc/manual-test-plan.md"),
        rootProject.layout.projectDirectory.file("test-fixtures/coding-agents/Shop.x"),
        rootProject.layout.projectDirectory.file("test-fixtures/compiler-playbook/scenarios.json"),
        rootProject.layout.projectDirectory.file("test-fixtures/semantic-highlighting/SemanticColors.x"),
    )

    // Process lifecycle regressions launch the same packaged server that IDEs consume.
    val serverJar = fatJar.flatMap { it.archiveFile }
    inputs.file(serverJar).withPropertyName("serverJar").withPathSensitivity(PathSensitivity.NONE)
    dependsOn(fatJar)
    systemProperty("xtc.lsp.jar", serverJar.get().asFile.absolutePath)
}

tasks.jar {
    manifest {
        attributes(
            "Main-Class" to "org.xvm.lsp.server.XtcLanguageServerLauncherKt",
        )
    }
}

// =============================================================================
// Fat JAR for distribution
// =============================================================================
// Creates a self-contained JAR with all dependencies that can be launched
// by any IDE (IntelliJ, VS Code, etc.) as a language server process.

val fatJar =
    tasks.register<Jar>("fatJar") {
        archiveClassifier.set("all")
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE

        // Explicit dependency ensures resources (logback.xml, etc.) are processed before JAR creation
        dependsOn(classes)

        from(sourceSets.main.get().output)

        dependsOn(configurations.runtimeClasspath)
        from({
            configurations.runtimeClasspath
                .get()
                .filter { it.name.endsWith("jar") }
                .map { jar ->
                    zipTree(jar).matching {
                        // javatools is itself a shaded jar and bundles slf4j-nop. Merged in with
                        // duplicatesStrategy = EXCLUDE, whose first entry wins, its NOP provider
                        // shadowed logback's and the server logged nothing at all - no compile
                        // times, no diagnostics counts, no errors. Keep the NOP binding out.
                        exclude("org/slf4j/nop/**")
                        if (jar.name.startsWith("javatools")) {
                            exclude("META-INF/services/org.slf4j.spi.SLF4JServiceProvider")
                        }
                    }
                }
        })

        // Exclude signature files from dependencies (they become invalid in fat JAR)
        exclude("META-INF/*.RSA", "META-INF/*.SF", "META-INF/*.DSA")

        manifest {
            attributes("Main-Class" to "org.xvm.lsp.server.XtcLanguageServerLauncherKt")
        }

        // a jar that two builds wrote at once lists its entries but cannot read them; it must not be up to date
        val jar = archiveFile
        doLast { requireWholeArchive(jar.get().asFile, "The language server's fat jar") }
    }

// Exercise the distributed artifact through the production launcher, separately from unit tests.
val compilerStdioTest =
    tasks.register<Test>("compilerStdioTest") {
        group = "verification"
        description = "Test the packaged compiler LSP over stdio (requires -Plsp.adapter=compiler)"
        testClassesDirs =
            sourceSets.test
                .get()
                .output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        // -PlspStdioTests, a JUnit tag expression, narrows its tests, as the MCP server's CI job does to `mcp`
        val tags =
            providers
                .gradleProperty("lspStdioTests")
                .map { "compiler-stdio & ($it)" }
                .orElse("compiler-stdio")
                .get()
        useJUnitPlatform { includeTags(tags) }

        val serverJar = fatJar.flatMap { it.archiveFile }
        inputs.file(serverJar).withPropertyName("serverJar").withPathSensitivity(PathSensitivity.NONE)
        dependsOn(fatJar)
        systemProperty("xtc.lsp.jar", serverJar.get().asFile.absolutePath)
        // PackagedToolsTest calls the MCP server's tools on the module that the manual test plan's reader copies
        val shop = rootProject.layout.projectDirectory.file("test-fixtures/coding-agents/Shop.x")
        inputs.file(shop).withPropertyName("shop").withPathSensitivity(PathSensitivity.NONE)
        systemProperty("xtc.lsp.shop", shop.asFile.absolutePath)
        // AgentPluginTest starts the server from the configuration that the plugin has for each coding agent
        val agentPlugin = rootProject.layout.projectDirectory.dir("agent-plugin")
        inputs.dir(agentPlugin).withPropertyName("agentPlugin").withPathSensitivity(PathSensitivity.RELATIVE)
        systemProperty("xtc.lsp.agentPlugin", agentPlugin.asFile.absolutePath)
        // XdkStdioTest's servers start from an AOT cache of the classes one training server loaded
        systemProperty("xtc.lsp.aotCache", temporaryDir.resolve("lsp-server.aot").absolutePath)
        // Its tests run up to three servers at once (two threads, a test with two), each with a maximum heap of 1 GB,
        // which compiles an XDK library as a whole (XdkLibrarySources.LIBRARY_HEAP_BYTES); the JVM's own, a quarter of
        // the machine's memory, let them take most of CI's runner between them. Nor do they run beside the VS Code
        // tests, whose editor and server take as much again: the two at once left CI's runner short of memory.
        systemProperty("xtc.lsp.serverHeap", "1g")
        systemProperty("xtc.lsp.treeSitterTests", treeSitterTests())
        mustRunAfter(":vscode-extension:testVscodeExtension")
        // Its classes run one at a time, as JUnit's default; one that opts in with @Execution(CONCURRENT), as
        // XdkStdioTest does, whose tests each start their own server process in their own directory, runs that many of
        // its tests side by side: 2, or -PlspStdioThreads. Gradle's forks would not help: they split by class.
        systemProperty("junit.jupiter.execution.parallel.enabled", "true")
        systemProperty("junit.jupiter.execution.parallel.mode.default", "same_thread")
        systemProperty("junit.jupiter.execution.parallel.config.strategy", "fixed")
        val threads = providers.gradleProperty("lspStdioThreads").orElse("2").get()
        systemProperty("junit.jupiter.execution.parallel.config.fixed.parallelism", threads)
        // and no more: by default the pool adds a thread for each test that waits on a future, as these wait for their
        // server's answers, which then starts another test, and so another server; CI's runner had 24 at once, and a
        // laptop 54, with 12 GB between them
        systemProperty("junit.jupiter.execution.parallel.config.fixed.max-pool-size", threads)
        testLogging { events("failed") }
    }
reportTimings(compilerStdioTest)

// The MCP server checked by clients that are not ours, pinned in mcp-checks/package-lock.json and run on lang's one Node:
// the packaged server by the MCP Inspector's CLI, in each protocol era it speaks, and the protocol layer by MCP's own
// conformance suite. mcp-checks/inspector.mjs and mcp-checks/conformance.mjs say what they check.
node {
    nodeProjectDir.set(layout.projectDirectory.dir("mcp-checks"))
    npmInstallCommand.set("ci")
}

val mcpInspectorTest =
    tasks.register<NodeTask>("mcpInspectorTest") {
        group = "verification"
        description = "Check the packaged MCP server with the pinned MCP Inspector CLI, in each protocol era"
        val serverJar = fatJar.flatMap { it.archiveFile }
        val serverJava = javaToolchains.launcherFor(java.toolchain).map { it.executablePath }
        val folder = layout.buildDirectory.dir("mcp-inspector")
        dependsOn(tasks.named("npmInstall"))
        inputs.file(serverJar).withPropertyName("serverJar").withPathSensitivity(PathSensitivity.NONE)
        inputs.file("mcp-checks/package-lock.json").withPropertyName("inspector").withPathSensitivity(PathSensitivity.NONE)
        outputs.dir(folder).withPropertyName("folder")
        script.set(layout.projectDirectory.file("mcp-checks/inspector.mjs"))
        args.add(serverJava.map { it.asFile.absolutePath })
        args.add(serverJar.map { it.asFile.absolutePath })
        args.add(folder.map { it.asFile.absolutePath })
        // as compilerStdioTest: not beside the VS Code tests, whose editor and server take most of CI's runner
        mustRunAfter(":vscode-extension:testVscodeExtension")
    }

val mcpConformanceTest =
    tasks.register<NodeTask>("mcpConformanceTest") {
        group = "verification"
        description = "Check the MCP server's protocol layer with the pinned MCP conformance suite"
        val classPath = sourceSets.test.map { it.runtimeClasspath }
        val serverJava = javaToolchains.launcherFor(java.toolchain).map { it.executablePath }
        val folder = layout.buildDirectory.dir("mcp-conformance")
        dependsOn(tasks.named("npmInstall"))
        inputs.files(classPath).withPropertyName("classPath").withNormalizer(ClasspathNormalizer::class)
        inputs
            .files("mcp-checks/package-lock.json", "mcp-checks/conformance-baseline.yml")
            .withPropertyName("suite")
            .withPathSensitivity(PathSensitivity.NAME_ONLY)
        outputs.dir(folder).withPropertyName("folder")
        script.set(layout.projectDirectory.file("mcp-checks/conformance.mjs"))
        args.add(serverJava.map { it.asFile.absolutePath })
        args.add(classPath.map { it.asPath })
        args.add(folder.map { it.asFile.absolutePath })
    }

tasks.check {
    if (lspAdapter in listOf("compiler", "xtc", "full")) {
        dependsOn(compilerStdioTest, mcpInspectorTest, mcpConformanceTest)
    }
}

// =============================================================================
// Consumable configuration for IDE plugins
// =============================================================================
// This configuration exposes the fat JAR as an artifact that other projects
// (like intellij-plugin) can depend on through proper Gradle configuration.

val lspServerElements =
    configurations.register("lspServerElements") {
        isCanBeConsumed = true
        isCanBeResolved = false
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
            attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED))
        }
        outgoing {
            artifact(fatJar)
        }
    }

// Configuration to expose version properties to IDE plugins
// This allows the IntelliJ plugin to display version info without accessing the LSP JAR
val lspVersionProperties =
    configurations.register("lspVersionProperties") {
        isCanBeConsumed = true
        isCanBeResolved = false
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.DOCUMENTATION))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("lsp-version-properties"))
        }
        outgoing {
            artifact(generateBuildInfo.map { layout.buildDirectory.file("generated/resources/buildinfo/lsp-version.properties") }) {
                builtBy(generateBuildInfo)
            }
        }
    }

// The MCP tools' definitions, which the IntelliJ plugin lists in JetBrains' MCP server before any language server runs
val agentToolDefinitions =
    tasks.register<JavaExec>("agentToolDefinitions") {
        description = "Write the MCP tools' definitions for the IntelliJ plugin"
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("org.xvm.lsp.mcp.ToolDefinitions")
        val definitions = layout.buildDirectory.file("generated/agent-tools/agent-tools.json")
        outputs.file(definitions)
        outputs.cacheIf { true }
        argumentProviders.add { listOf(definitions.get().asFile.absolutePath) }
    }

val agentTools =
    configurations.register("agentTools") {
        isCanBeConsumed = true
        isCanBeResolved = false
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.DOCUMENTATION))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("agent-tools"))
        }
        outgoing {
            artifact(agentToolDefinitions)
        }
    }

// Ensure fatJar is built when assembling
val assemble =
    tasks.named("assemble") {
        dependsOn(fatJar)
    }

// Shared native-editor fixtures are built through the same embedded compiler as the server.
tasks.register<JavaExec>("prepareLibraryPlaybook") {
    group = "verification"
    description = "Build binary libraries and matching sources for both editor playbooks"
    classpath = sourceSets.test.get().runtimeClasspath
    // javatools shades a no-op provider. This standalone JVM can select Logback directly;
    // do not put this property on Gradle's test-worker/bootstrap classloader.
    systemProperty("slf4j.provider", "ch.qos.logback.classic.spi.LogbackServiceProvider")
    // SLF4J announces an explicitly chosen provider at INFO; the server's launcher keeps its own JVM to warnings too
    systemProperty("slf4j.internal.verbosity", "WARN")
    systemProperty(
        "xtc.logs.directory",
        layout.buildDirectory
            .dir("reports/library-playbook/server-logs")
            .get()
            .asFile.absolutePath,
    )
    mainClass.set("org.xvm.lsp.adapter.PrepareLibraryPlaybook")
    val scenarios = rootProject.layout.projectDirectory.file("test-fixtures/compiler-playbook/scenarios.json")
    val output = layout.buildDirectory.dir("generated/compiler-playbook/libraries")
    inputs.file(scenarios)
    outputs.dir(output)
    args(scenarios.asFile.absolutePath, output.get().asFile.absolutePath)
}
