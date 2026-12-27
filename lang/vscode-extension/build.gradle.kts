import com.github.gradle.node.npm.task.NpmTask
import com.github.gradle.node.task.NodeTask
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Properties

plugins {
    base
    alias(libs.plugins.xdk.build.properties) apply false // Shared build task types
    alias(libs.plugins.lang.node.gradle)
}

// Configuration to consume TextMate grammar from root project
val textMateGrammar =
    configurations.create("textMateGrammar") {
        isCanBeConsumed = false
        isCanBeResolved = true
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.DOCUMENTATION))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("textmate-grammar"))
        }
    }

// The language server's tools for coding agents, as its build defines them
val agentTools =
    configurations.create("agentTools") {
        isCanBeConsumed = false
        isCanBeResolved = true
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.DOCUMENTATION))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("agent-tools"))
        }
    }

dependencies {
    textMateGrammar(project(path = ":dsl", configuration = "textMateElements"))
    agentTools(project(path = ":lsp-server", configuration = "agentTools"))
}

// Copy TextMate grammar files
val copyTextMateGrammar =
    tasks.register<Copy>("copyTextMateGrammar") {
        description = "Copy TextMate grammar from generated output"
        from(textMateGrammar) {
            include("xtc.tmLanguage.json")
        }
        into(layout.projectDirectory.dir("syntaxes"))
    }

// Copy language configuration
val copyLanguageConfig =
    tasks.register<CopyFileTask>("copyLanguageConfig") {
        description = "Copy language configuration from generated output"
        val languageConfig =
            textMateGrammar.asFileTree.matching {
                include("language-configuration.json")
            }
        sourceFile.set(layout.file(languageConfig.elements.map { it.single().asFile }))
        outputFile.set(layout.projectDirectory.file("language-configuration.json"))
    }

// Copy LSP server fat JAR (self-contained with all dependencies: LSP4J, tree-sitter, Logback)
val copyLspServer =
    tasks.register<CopyFileTask>("copyLspServer") {
        description = "Copy LSP server fat JAR"
        sourceFile.set(project(":lsp-server").tasks.named<Jar>("fatJar").flatMap { it.archiveFile })
        outputFile.set(layout.projectDirectory.file("server/lsp-server.jar"))
    }

// Copy the server's launch definition, its JVM option and log limits, beside the jar, where runtime-settings.ts reads it
val copyServerLaunch =
    tasks.register<CopyFileTask>("copyServerLaunch") {
        description = "Copy the language server's launch definition from lang/protocol"
        sourceFile.set(rootProject.layout.projectDirectory.file("protocol/src/main/resources/org/xvm/lsp/protocol/server-launch.json"))
        outputFile.set(layout.projectDirectory.file("server/server-launch.json"))
    }

// Copy LICENSE from repository root
val copyLicense =
    tasks.register<CopyFileTask>("copyLicense") {
        description = "Copy LICENSE from repository root"
        val compositeRoot = XdkPropertiesService.compositeRootDirectory(projectDir)
        sourceFile.set(File(compositeRoot, "LICENSE.md"))
        outputFile.set(layout.projectDirectory.file("LICENSE.md"))
    }

// Generate the marketplace icon (xtc.png, 256x256) and the language file icon
// (xtc-file.png, 32x32) from doc/logo/x.jpg in the repository root. We derive
// PNGs rather than checking them in so the single JPEG source of truth in
// doc/logo/ stays canonical; the `sharp` devDependency handles the conversion.
val generateIcons =
    tasks.register<NodeTask>("generateIcons") {
        description = "Generate VS Code marketplace and file icons from doc/logo/x.jpg"
        dependsOn(tasks.named("npmInstall"))
        val compositeRoot = XdkPropertiesService.compositeRootDirectory(projectDir)
        val sourceLogo = File(compositeRoot, "doc/logo/x.jpg")
        val outDir = layout.projectDirectory.dir("icons")
        val scriptFile = layout.projectDirectory.file("scripts/generate-icons.cjs")
        script.set(scriptFile.asFile)
        args.set(listOf(sourceLogo.absolutePath, outDir.asFile.absolutePath))
        inputs.file(sourceLogo)
        inputs.file(scriptFile)
        outputs.file(outDir.file("xtc.png"))
        outputs.file(outDir.file("xtc-file.png"))
    }

// Configure the plugin-provided npmInstall task (runs `npm install` using the pinned Node)
val npmInstall =
    tasks.named("npmInstall") {
        mustRunAfter(copyLanguageConfig, copyTextMateGrammar, copyLicense)
    }

// package.json declares the server's tools for coding agents, which VS Code reads before any server runs. Run
// updateAgentTools after a change of the tools; check fails until then.
fun NodeTask.agentToolsScript(vararg options: String) {
    val scriptFile = layout.projectDirectory.file("scripts/agent-tools.cjs")
    val manifest = layout.projectDirectory.file("package.json")
    script.set(scriptFile.asFile)
    inputs.files(agentTools, scriptFile, manifest)
    args.set(agentTools.elements.map { listOf(it.single().asFile.absolutePath, manifest.asFile.absolutePath) + options })
}

val updateAgentTools =
    tasks.register<NodeTask>("updateAgentTools") {
        group = "build"
        description = "Write package.json's declarations of the language server's tools for coding agents"
        agentToolsScript()
    }

val checkAgentTools =
    tasks.register<NodeTask>("checkAgentTools") {
        group = "verification"
        description = "Check that package.json declares the language server's tools for coding agents as they are"
        agentToolsScript("--check")
        mustRunAfter(updateAgentTools)
    }

tasks.named("check") {
    dependsOn(checkAgentTools)
}

// Compile TypeScript
val copyCompilerModelImport =
    tasks.register<Copy>("copyCompilerModelImport") {
        description = "Copies the Gradle init script that writes a build's compiler model into the extension's resources."
        from(rootProject.layout.projectDirectory.file("gradle/compiler-model.init.gradle"))
        into(layout.projectDirectory.dir("resources"))
    }

/** The services a task action uses, injected, as the configuration cache needs them. */
interface InjectedFileSystem {
    @get:Inject
    val fs: FileSystemOperations
}

val npmCompile =
    tasks.register<NpmTask>("npmCompile") {
        description = "Compile TypeScript"
        dependsOn(npmInstall, copyCompilerModelImport)
        args.set(listOf("run", "compile"))

        inputs.dir(layout.projectDirectory.dir("src"))
        inputs.file(layout.projectDirectory.file("tsconfig.json"))
        inputs.files(layout.projectDirectory.file("package.json"), layout.projectDirectory.file("package-lock.json"))
        inputs.file(rootProject.layout.projectDirectory.file("test-fixtures/compiler-playbook/scenarios.json"))
        val out = layout.projectDirectory.dir("out")
        val sources = layout.projectDirectory.dir("src")
        outputs.dir(out)
        // tsc writes what the sources compile to and leaves the rest: a compiled test whose source is gone, as another
        // branch's, would stay in out/, where the suite's **/*.test.js finds and runs it. The compile starts from none,
        // and runs again, however up to date it is otherwise, while out/ has a script that no source compiles to.
        val injected = objects.newInstance<InjectedFileSystem>()
        doFirst { injected.fs.delete { delete(out) } }
        outputs.upToDateWhen {
            out.asFile.walkTopDown().filter { it.isFile && it.name.endsWith(".js") }.all { script ->
                sources.file(script.relativeTo(out.asFile).path.removeSuffix(".js") + ".ts").asFile.isFile
            }
        }
    }

// Bundle separately from tsc's development output so packaging never rewrites npmCompile's files.
val bundledExtension = layout.buildDirectory.file("bundle/extension.js")
val npmBundle =
    tasks.register<NodeTask>("npmBundle") {
        description = "Bundle extension runtime dependencies for packaging"
        dependsOn(npmInstall)
        val scriptFile = layout.projectDirectory.file("scripts/bundle.cjs")
        script.set(scriptFile.asFile)
        args.set(bundledExtension.map { listOf(it.asFile.absolutePath) })
        inputs.dir(layout.projectDirectory.dir("src"))
        inputs.file(scriptFile)
        inputs.files(layout.projectDirectory.file("package.json"), layout.projectDirectory.file("package-lock.json"))
        outputs.file(bundledExtension)
    }

// The extension's version is the XDK's, from version.properties, without -SNAPSHOT. package.json's version is
// only a placeholder: the staged manifest takes this one, so a version change never touches package.json, and
// reruns only the staging and packaging tasks.
val xdkReleaseVersion: Provider<String> =
    providers
        .fileContents(
            layout.projectDirectory.file(
                File(XdkPropertiesService.compositeRootDirectory(projectDir), "version.properties").path,
            ),
        ).asText
        .map { text ->
            val version = Properties().apply { load(text.reader()) }.getProperty("xdk.version")
            requireNotNull(version) { "version.properties has no xdk.version" }.removeSuffix("-SNAPSHOT")
        }

// A suffix affects only the staged manifest and resulting artifact, never the source package.json.
val vscodeVersionSuffix = providers.gradleProperty("vscode.version.suffix").orElse("")
val extensionVersion =
    xdkReleaseVersion
        .zip(vscodeVersionSuffix) { version, suffix ->
            require(suffix.isEmpty() || Regex("[0-9A-Za-z.-]+").matches(suffix)) {
                "vscode.version.suffix must contain only letters, digits, dots and hyphens"
            }
            if (suffix.isEmpty()) version else "${version.substringBefore("-")}-$suffix"
        }

// A Marketplace pre-release, of a build of master. The Marketplace takes only major.minor.patch, from one version line
// for releases and pre-releases, so a pre-release keeps the XDK's major.minor and takes master's commit count as its
// patch, which CI passes: the same for every build of a commit, rising with every merge, and far above any release's.
val preReleasePatch = providers.gradleProperty("vscode.prerelease.patch").orElse("")
val preReleaseVersion =
    xdkReleaseVersion
        .zip(preReleasePatch) { version, patch ->
            require(patch.isNotEmpty()) { "A pre-release requires -Pvscode.prerelease.patch=<master's commit count>" }
            val (major, minor, releasePatch) =
                requireNotNull(Regex("(\\d+)\\.(\\d+)\\.(\\d+)").matchEntire(version)) {
                    "The XDK version $version is not major.minor.patch"
                }.destructured
            val number = patch.toIntOrNull()
            // above the next release's patch, so that a pre-release never takes a release's version
            require(number != null && number > releasePatch.toInt()) {
                "vscode.prerelease.patch must be an integer above $releasePatch, the patch of $version; was $patch"
            }
            "$major.$minor.$number"
        }

// vsce resolves the README's relative links against the repository root, but the README is in this
// directory, so links such as ../doc/manual-test-plan.md need it as their base
val readmeBaseUrls =
    listOf(
        "--baseContentUrl",
        "https://github.com/xtclang/xvm/blob/master/lang/vscode-extension",
        "--baseImagesUrl",
        "https://github.com/xtclang/xvm/raw/master/lang/vscode-extension",
    )

val packageDirectory = layout.buildDirectory.dir("package")
val stagePackage =
    tasks.register<Sync>("stagePackage") {
        description = "Stage extension files and versioned metadata without modifying sources"
        dependsOn(npmCompile)
        from(layout.projectDirectory) {
            include("package.json", ".vscodeignore", "README.md", "snippets/**", "walkthrough/**")
        }
        from(copyLicense, copyLanguageConfig)
        from(copyCompilerModelImport) { into("resources") }
        from(copyTextMateGrammar) { into("syntaxes") }
        from(copyLspServer) { into("server") }
        from(copyServerLaunch) { into("server") }
        from(generateIcons) { into("icons") }
        from(npmBundle) { into("out") }
        from(rootProject.layout.projectDirectory.file("scripts/xtc-lsp")) { into("bin") }
        into(packageDirectory)

        val stagedManifest = packageDirectory.map { it.file("package.json") }
        val packagedVersion = extensionVersion
        inputs.property("extensionVersion", packagedVersion)
        doLast {
            val manifestFile = stagedManifest.get().asFile
            val manifest = (JsonSlurper().parse(manifestFile) as Map<*, *>).toMutableMap()
            manifest["version"] = packagedVersion.get()
            // Gradle already built the icons and bundle; vsce must not run the source-tree npm hook.
            val scripts = manifest["scripts"] as? Map<*, *>
            if (scripts != null) manifest["scripts"] = scripts.filterKeys { it != "vscode:prepublish" }
            manifestFile.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(manifest)) + "\n")
        }
    }

// The Marketplace pre-release's package: the extension's, with the pre-release's version
val preReleasePackageDirectory = layout.buildDirectory.dir("pre-release/package")
val stagePreReleasePackage =
    tasks.register<Sync>("stagePreReleasePackage") {
        description = "Stage the extension's package with the Marketplace pre-release's version"
        from(stagePackage)
        into(preReleasePackageDirectory)

        val stagedManifest = preReleasePackageDirectory.map { it.file("package.json") }
        val packagedVersion = preReleaseVersion
        inputs.property("preReleaseVersion", packagedVersion)
        doLast {
            val manifestFile = stagedManifest.get().asFile
            val manifest = (JsonSlurper().parse(manifestFile) as Map<*, *>).toMutableMap()
            manifest["version"] = packagedVersion.get()
            manifestFile.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(manifest)) + "\n")
        }
    }

// vsce packages a staged package into a VSIX
fun registerPackage(
    name: String,
    taskDescription: String,
    stage: TaskProvider<Sync>,
    archive: Provider<RegularFile>,
    vsceOptions: List<String>,
) = tasks.register<NodeTask>(name) {
    description = taskDescription
    dependsOn(npmInstall)
    script.set(layout.projectDirectory.file("node_modules/@vscode/vsce/vsce"))
    @Suppress("UnstableApiUsage")
    workingDir.set(stage.flatMap { it.destinationDirectory })
    args.set(archive.map { listOf("package", "--no-dependencies") + vsceOptions + listOf("--out", it.asFile.absolutePath) })
    inputs.files(stage)
    inputs.file(layout.projectDirectory.file("package-lock.json"))
    outputs.file(archive)
    // vsce prints a tree of every packaged file on stdout and has no option to omit it, so its
    // stdout shows with --info only; its warnings and errors go to stderr and still show, except
    // under GitHub Actions, where vsce writes them to stdout as ::warning:: and ::error:: commands
    execOverrides {
        val log = Logging.getLogger(NodeTask::class.java)
        standardOutput =
            object : OutputStream() {
                private val line = ByteArrayOutputStream()

                override fun write(b: Int) {
                    if (b == '\n'.code) flushLine() else line.write(b)
                }

                override fun close() = flushLine()

                private fun flushLine() {
                    val text = line.toString(Charsets.UTF_8).trimEnd('\r')
                    when {
                        text.startsWith("::") -> log.lifecycle(text)
                        text.isNotEmpty() -> log.info(text)
                    }
                    line.reset()
                }
            }
    }
    doFirst {
        archive
            .get()
            .asFile.parentFile
            .mkdirs()
    }
}

val extensionArchive = layout.buildDirectory.file(extensionVersion.map { "distributions/xtc-language-$it.vsix" })
val packageExtension =
    registerPackage("packageExtension", "Package the staged VS Code extension", stagePackage, extensionArchive, readmeBaseUrls)

val preReleaseArchive = layout.buildDirectory.file(preReleaseVersion.map { "pre-release/xtc-language-$it.vsix" })
registerPackage(
    "packagePreReleaseExtension",
    "Package the extension as a Marketplace pre-release (requires -Pvscode.prerelease.patch)",
    stagePreReleasePackage,
    preReleaseArchive,
    readmeBaseUrls + "--pre-release",
)

// Headless integration test: launches VS Code via @vscode/test-electron with
// the extension loaded from the build tree, opens src/test/fixtures/hello.x,
// and asserts that the .x file is associated with the "xtc" language. This is
// the only way to verify the contributes.languages mapping + the runtime
// setTextDocumentLanguage fallback short of installing the .vsix into the
// user's profile and clicking around manually.
//
// Not wired into `check` by default because on headless Linux runners this
// needs `xvfb-run` (or a similar virtual display). The intent is that local
// developers run it explicitly, and CI opt-in via xvfb if/when desired.
val pruneTestReports =
    listOf("compiler-playbook", "extension-tests", "project-lifecycle", "explorer-probe", "harness-tests").map { report ->
        tasks.register<PruneTestReportsTask>("prune${report.split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) }}Reports") {
            group = "verification"
            description = "Retain five completed $report payloads, ten failed runs' and all compact results"
            reportsDirectory.set(layout.buildDirectory.dir("reports/$report"))
            retainedRuns.set(providers.gradleProperty("playbookRetainedRuns").map(String::toInt).orElse(5))
            retainedFailedRuns.set(providers.gradleProperty("playbookRetainedFailedRuns").map(String::toInt).orElse(10))
        }
    }

val testVscodeExtension =
    tasks.register<NpmTask>("testVscodeExtension") {
        group = "verification"
        description = "Run headless integration tests for the VS Code extension"
        dependsOn(npmCompile, copyTextMateGrammar, copyLanguageConfig, copyLspServer, copyServerLaunch, copyLicense, generateIcons)
        args.set(listOf("run", "test:vscode"))
        finalizedBy(pruneTestReports)
        // Cache directory used by @vscode/test-electron to keep the downloaded
        // VS Code build across runs; declared as input so a corrupted cache
        // can be cleared by `./gradlew :lang:vscode-extension:clean`.
        inputs.dir(layout.projectDirectory.dir("src/test"))
    }

// Runs the harness's own tests alone, which check the playbook's and the tour's waits and case runner, not the
// extension: testCompilerPlaybook runs them first, the extension suite (testVscodeExtension) does not, and neither
// does check; this task is for a change of the harness only.
val testPlaybookHarness =
    tasks.register<NpmTask>("testPlaybookHarness") {
        group = "verification"
        description = "Run the VS Code playbook and tour harness's own tests"
        dependsOn(npmCompile, copyTextMateGrammar, copyLanguageConfig, copyLspServer, copyServerLaunch, copyLicense, generateIcons)
        args.set(listOf("run", "test:harness"))
        finalizedBy(pruneTestReports)
        // its own VS Code window, as the extension suite's: see testCompilerPlaybook
        mustRunAfter(testVscodeExtension)
        inputs.dir(layout.projectDirectory.dir("src/test"))
    }

// Runs the compiler playbook inside VS Code and the host/protocol checks referenced by it. With -PvscodeTour=true it
// runs the tour instead, which records the extension's features for its video and checks them, on a project that
// xtc init makes; -PvscodeTourSections=<ids> records only those sections, and -PvscodeTourHang=<seconds> shortens
// its bound against a hang, an hour, for a quicker look at failing checks. The tour needs xdk:installDist, and its
// Gradle-mode steps publishLocal.
tasks.register<NpmTask>("testCompilerPlaybook") {
    group = "verification"
    description = "Run XdkAdapter playbook in VS Code, or with -PvscodeTour=true the tour"
    finalizedBy(pruneTestReports)
    // the extension suite and the harness's tests drive a VS Code window of their own on the same display, so none of
    // them may overlap, as tasks of one project can with the configuration cache, even under --no-parallel: each would
    // take the other's focus, and the tour's frames would show both
    mustRunAfter(testVscodeExtension, testPlaybookHarness)
    dependsOn(":lsp-server:prepareLibraryPlaybook")
    val selectedCases = providers.gradleProperty("compilerPlaybookCases")
    val multiRoot =
        providers.gradleProperty("compilerPlaybookMultiRoot").map(String::toBoolean).orElse(false)
    val cancelUi = providers.gradleProperty("compilerPlaybookCancelUi").map(String::toBoolean).orElse(false)
    val tour = providers.gradleProperty("vscodeTour").map(String::toBoolean).orElse(false)
    val tourSections = providers.gradleProperty("vscodeTourSections").orElse("")
    val tourHang = providers.gradleProperty("vscodeTourHang").orElse("")
    // the server's suites as the report's host checks, only when asked: CI and local test runs have them, and they cost a
    // full run's container slot about nine minutes before its first case
    val hostChecks = providers.gradleProperty("playbookHostChecks").map(String::toBoolean).orElse(false)
    dependsOn("assemble")
    if (hostChecks.get() && !selectedCases.isPresent && !tour.get()) {
        dependsOn(":lsp-server:test", ":lsp-server:compilerStdioTest")
    }
    val playbookArgs =
        selectedCases
            .orElse("")
            .zip(multiRoot) { cases, multipleRoots ->
                listOf("run", "test:playbook", "--") +
                    listOfNotNull(
                        cases.takeIf(String::isNotEmpty)?.let { "--cases=$it" },
                        "--multi-root".takeIf { multipleRoots },
                    )
            }.zip(cancelUi) { arguments, visibleCancel -> arguments + listOfNotNull("--cancel-ui".takeIf { visibleCancel }) }
            .zip(hostChecks) { arguments, checks -> arguments + listOfNotNull("--host-checks".takeIf { checks }) }
    val tourArgs =
        tourSections.zip(tourHang) { sections, hang ->
            listOf("run", "test:tour", "--") +
                listOfNotNull(
                    sections.takeIf(String::isNotEmpty)?.let { "--tour-sections=$it" },
                    hang.takeIf(String::isNotEmpty)?.let { "--tour-hang=$it" },
                )
        }
    args.set(tour.flatMap { if (it) tourArgs else playbookArgs })
    inputs.dir(layout.projectDirectory.dir("src/test"))
    inputs.file(layout.projectDirectory.file("../doc/manual-test-plan.md"))
    inputs.file(rootProject.layout.projectDirectory.file("test-fixtures/compiler-playbook/scenarios.json"))
    // Test execution is intentional on every invocation; reports are retained per run.
}

// Main build task - configure the existing task from base plugin
val build =
    tasks.named("build") {
        dependsOn(packageExtension)
    }

// Assemble prepares all resources without packaging
val assemble =
    tasks.named("assemble") {
        dependsOn(copyTextMateGrammar, copyLanguageConfig, copyLspServer, copyServerLaunch, copyLicense, npmCompile, generateIcons)
    }

// Launch VS Code with extension loaded for testing
val runCode =
    tasks.register<Exec>("runCode") {
        group = "run"
        description = "Launch VS Code with the extension loaded for testing"
        dependsOn(assemble)

        val extensionPath = layout.projectDirectory.asFile.absolutePath
        val fixturesPath =
            layout.projectDirectory
                .dir("src/test/fixtures")
                .asFile.absolutePath
        // Capture PATH + OS at config time so the doFirst stays CC-safe (no
        // System.getenv / System.getProperty calls inside the task action).
        val pathEnv = providers.environmentVariable("PATH").orElse("").get()
        val isWindows =
            providers
                .systemProperty("os.name")
                .get()
                .lowercase()
                .contains("windows")
        val candidateBinaries = if (isWindows) listOf("code.cmd", "code.exe") else listOf("code")

        commandLine("code", "--extensionDevelopmentPath=$extensionPath", fixturesPath)

        // Preflight: fail fast with a useful message if `code` isn't on PATH,
        // rather than letting Exec emit a cryptic `exit code 127`. The CLI is
        // an optional VS Code install step ("Shell Command: Install 'code'
        // command in PATH") that surprises developers who installed VS Code
        // via the .app/.dmg without running that command palette action.
        doFirst {
            val found =
                pathEnv.split(File.pathSeparator).any { dir ->
                    candidateBinaries.any { name -> File(dir, name).canExecute() }
                }
            if (!found) {
                throw GradleException(
                    """
                |The `code` CLI is not on PATH, so this task cannot launch VS Code.
                |
                |How to fix: open VS Code, press Cmd+Shift+P (macOS) or Ctrl+Shift+P
                |(Linux/Windows), and run "Shell Command: Install 'code' command in PATH".
                |Open a new shell after it finishes so the updated PATH is picked up,
                |then re-run this task.
                |
                |Alternative that needs no PATH change: open lang/vscode-extension/
                |in VS Code and press F5 — that launches the Extension Development Host
                |directly from the IDE, equivalent to what this task does from the CLI.
                    """.trimMargin(),
                )
            }
        }
    }

val clean =
    tasks.named<Delete>("clean") {
        delete(layout.projectDirectory.dir("out"))
        delete(layout.projectDirectory.dir("node_modules"))
        delete(layout.projectDirectory.dir("server"))
        delete(layout.projectDirectory.file("syntaxes/xtc.tmLanguage.json"))
        delete(layout.projectDirectory.file("language-configuration.json"))
        delete(layout.projectDirectory.file("icons/xtc.png"))
        delete(layout.projectDirectory.file("icons/xtc-file.png"))
        delete(layout.projectDirectory.dir(".vscode-test"))
        delete(fileTree(layout.projectDirectory) { include("*.vsix") })
    }
