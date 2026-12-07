import de.undercouch.gradle.tasks.download.Download
import de.undercouch.gradle.tasks.download.Verify
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.util.Properties
import java.util.zip.GZIPInputStream
import kotlin.time.measureTime

plugins {
    alias(libs.plugins.xdk.build.properties)
    alias(libs.plugins.download)
    base
}

// =============================================================================
// Tree-sitter Native Library Management
// =============================================================================
// This subproject handles all tree-sitter native tooling:
// - Downloading the tree-sitter CLI (platform-specific binary)
// - Validating generated grammar (tree-sitter generate)
// - Testing parser on XDK corpus files
// - Building native parser library (.so/.dylib/.dll)
// - Content-based persistent caching for native libraries
// =============================================================================

// Depend on DSL project for generated grammar.js and scanner.c
val dslProject: Project = project(":dsl")

// =============================================================================
// Platform Detection
// =============================================================================

val osName: String = System.getProperty("os.name")?.lowercase() ?: ""
val osArch: String = System.getProperty("os.arch") ?: ""

val treeSitterPlatform: String =
    when {
        osName.contains("mac") && osArch in listOf("aarch64", "arm64") -> "macos-arm64"
        osName.contains("mac") -> "macos-x64"
        osName.contains("linux") && osArch in listOf("amd64", "x86_64") -> "linux-x64"
        osName.contains("linux") && osArch in listOf("aarch64", "arm64") -> "linux-arm64"
        else -> "unsupported"
    }

val treeSitterPlatformSupported = treeSitterPlatform != "unsupported"

val nativeLibExt: String =
    when {
        osName.contains("windows") -> "dll"
        osName.contains("mac") -> "dylib"
        else -> "so"
    }

// =============================================================================
// Directory Layout
// =============================================================================

val treeSitterCliVersion: String =
    libs.versions.lang.tree.sitter.cli
        .get()
val treeSitterCliDir: Provider<Directory> = layout.buildDirectory.dir("tree-sitter-cli/$treeSitterCliVersion/$treeSitterPlatform")
val generatedDir: Provider<Directory> = layout.buildDirectory.dir("generated")
val nativeOutputDir: Provider<Directory> = layout.buildDirectory.dir("native")

// =============================================================================
// Persistent Cache Directories (in ~/.gradle/caches/)
// =============================================================================
// Native libraries are cached persistently in the Gradle user home directory.
// This avoids checking binaries into source control while still providing fast
// incremental builds. The key covers sources, generated headers, compiler contents,
// tool versions, compiler arguments and the target platform.
//
// First build: Downloads Zig (~45MB) + compiles (~20s)
// Subsequent builds: Instant (uses cache)

val gradleUserHome: File = gradle.gradleUserHomeDir
val zigCacheDir: File = File(gradleUserHome, "caches/zig")
val nativeLibCacheDir: File = File(gradleUserHome, "caches/tree-sitter-xtc")

// =============================================================================
// Shared File Providers (reused across tasks)
// =============================================================================

val grammarJsFile: Provider<RegularFile> = generatedDir.map { it.file("grammar.js") }
val scannerCFile: Provider<RegularFile> = generatedDir.map { it.dir("src").file("scanner.c") }
val treeSitterCliExe: Provider<String> = treeSitterCliDir.map { it.file("tree-sitter").asFile.absolutePath }
val nativeLibFile: Provider<RegularFile> = nativeOutputDir.map { it.file("libtree-sitter-xtc.$nativeLibExt") }

val nativeToolChecksums =
    Properties().apply {
        providers
            .fileContents(layout.projectDirectory.file("native-tool-checksums.properties"))
            .asText
            .get()
            .reader()
            .use { load(it) }
    }

fun nativeToolChecksum(key: String): String =
    nativeToolChecksums.getProperty(key)
        ?: throw GradleException("Pin the SHA-256 for '$key' in native-tool-checksums.properties before using this tool version")

// =============================================================================
// Tree-sitter CLI Download
// =============================================================================

/**
 * Download tree-sitter CLI gzipped binary for the current platform.
 */
val downloadTreeSitterCliGz =
    tasks.register<Download>("downloadTreeSitterCliGz") {
        group = "tree-sitter"
        description = "Download tree-sitter CLI gzipped binary"
        enabled = treeSitterPlatformSupported

        val version = treeSitterCliVersion
        val platform = treeSitterPlatform
        val url = "https://github.com/tree-sitter/tree-sitter/releases/download/v$version/tree-sitter-$platform.gz"
        val destPath = treeSitterCliDir.get().asFile.absolutePath
        val destGzFile = treeSitterCliDir.map { it.file("tree-sitter-$platform.gz") }
        src(url)
        dest(destGzFile)
        overwrite(false)
        tempAndMove(true)
        quiet(true)
        inputs.property("cliVersion", version)
        outputs.file(destGzFile)

        logTimed(
            "[tree-sitter] Downloading CLI v$version ($platform)...\n[tree-sitter]   URL:  $url\n[tree-sitter]   Dest: $destPath",
        ) { elapsed ->
            val size =
                File(destPath)
                    .walkTopDown()
                    .filter { it.isFile }
                    .sumOf { it.length() }
                    .humanSize()
            "[tree-sitter] CLI download complete ($size in $elapsed) -> $destPath"
        }
    }

val verifyTreeSitterCli =
    tasks.register<Verify>("verifyTreeSitterCli") {
        description = "Checks the downloaded Tree-sitter CLI against its pinned SHA-256."
        dependsOn(downloadTreeSitterCliGz)
        enabled = treeSitterPlatformSupported
        src(treeSitterCliDir.map { it.file("tree-sitter-$treeSitterPlatform.gz") })
        algorithm("SHA-256")
        if (treeSitterPlatformSupported) {
            checksum(nativeToolChecksum("tree-sitter-cli.$treeSitterCliVersion.$treeSitterPlatform"))
        }
    }

/**
 * Extract the tree-sitter CLI from the downloaded gzip file.
 * Uses Java's built-in GZIPInputStream for platform independence.
 */
val extractTreeSitterCli =
    tasks.register("extractTreeSitterCli") {
        group = "tree-sitter"
        description = "Extract tree-sitter CLI from gzip"
        dependsOn(verifyTreeSitterCli)
        enabled = treeSitterPlatformSupported

        val gzFile = treeSitterCliDir.map { it.file("tree-sitter-$treeSitterPlatform.gz").asFile }
        val outputFile = treeSitterCliDir.map { it.file("tree-sitter").asFile }
        val version = treeSitterCliVersion
        val platform = treeSitterPlatform

        inputs.file(gzFile)
        outputs.file(outputFile)

        doLast {
            val input = gzFile.get()
            val output = outputFile.get()

            logger.info("[tree-sitter] Extracting CLI v$version ($platform) from ${input.name}...")

            GZIPInputStream(input.inputStream().buffered()).use { gzIn ->
                output.outputStream().buffered().use { out ->
                    gzIn.copyTo(out)
                }
            }

            output.setExecutable(true)
            logger.info("[tree-sitter] CLI extracted to: ${output.absolutePath}")
        }
    }

// =============================================================================
// Tree-sitter Runtime Library Download
// =============================================================================
// Download tree-sitter source to build the runtime library (libtree-sitter).
// This is needed by jtreesitter at runtime in addition to our grammar library.

val treeSitterRuntimeVersion: String =
    libs.versions.lang.tree.sitter.cli
        .get()
val treeSitterSourceDir: Provider<Directory> = layout.buildDirectory.dir("tree-sitter-source/$treeSitterRuntimeVersion")
val treeSitterSourceArchive = layout.buildDirectory.file("downloads/tree-sitter-$treeSitterRuntimeVersion.tar.gz")

/**
 * Download tree-sitter source code for building the runtime library.
 */
val downloadTreeSitterSource =
    tasks.register<Download>("downloadTreeSitterSource") {
        group = "tree-sitter"
        description = "Download tree-sitter source for runtime library build"

        val version = treeSitterRuntimeVersion
        val url = "https://github.com/tree-sitter/tree-sitter/archive/refs/tags/v$version.tar.gz"
        val destFile = treeSitterSourceArchive
        val destPath = destFile.get().asFile.absolutePath
        src(url)
        dest(destFile)
        overwrite(false)
        tempAndMove(true)
        quiet(true)
        // Declare the downloaded tar.gz as a Gradle output so the standard
        // up-to-date check re-runs the task when the file goes missing on
        // disk (e.g. partial cleanup). Without this, the previous custom
        // onlyIf interacted with the Download plugin's internal
        // `.lastmodified` marker and the configuration cache to silently
        // report the task as SKIPPED while leaving destPath nonexistent,
        // which crashed extractTreeSitterSource at FileNotFoundException.
        outputs.file(destFile)

        logTimed("[tree-sitter] Downloading source v$version...\n[tree-sitter]   URL:  $url\n[tree-sitter]   Dest: $destPath") { elapsed ->
            val size = File(destPath).length().humanSize()
            "[tree-sitter] Source download complete ($size in $elapsed) -> $destPath"
        }
    }

val verifyTreeSitterSource =
    tasks.register<Verify>("verifyTreeSitterSource") {
        description = "Checks the downloaded Tree-sitter runtime source against its pinned SHA-256."
        dependsOn(downloadTreeSitterSource)
        src(treeSitterSourceArchive)
        algorithm("SHA-256")
        checksum(nativeToolChecksum("tree-sitter-source.$treeSitterRuntimeVersion"))
    }

/**
 * Extract tree-sitter source code.
 */
val extractTreeSitterSource =
    tasks.register("extractTreeSitterSource") {
        group = "tree-sitter"
        description = "Extract tree-sitter source"
        dependsOn(verifyTreeSitterSource)
        val tarGzFile = treeSitterSourceArchive.map { it.asFile }
        val outputDir = treeSitterSourceDir.map { it.asFile }
        val version = treeSitterRuntimeVersion

        inputs.file(tarGzFile)
        outputs.dir(outputDir)

        doLast {
            val input = tarGzFile.get()
            val outDir = outputDir.get()

            logger.info("[tree-sitter] Extracting source v$version from ${input.name}...")

            GZIPInputStream(input.inputStream().buffered()).use { gzIn ->
                TarArchiveInputStream(gzIn).use { tarIn ->
                    SafeTarExtractor.extract(tarIn, outDir)
                }
            }
            logger.info("[tree-sitter] Source extracted to: ${outDir.absolutePath}")
        }
    }

// Path to extracted tree-sitter source lib directory
val treeSitterLibSrc: Provider<Directory> =
    treeSitterSourceDir.map {
        it.dir("tree-sitter-$treeSitterRuntimeVersion/lib")
    }

// =============================================================================
// Zig Compiler Download (for Cross-Compilation)
// =============================================================================
// Zig enables building native libraries for ALL platforms from ANY host machine.
// Download once, build everywhere - no platform-specific toolchains needed.

val zigVersion: String =
    libs.versions.lang.zig
        .get()
// Use persistent cache directory instead of build directory
val zigDir: File = File(zigCacheDir, zigVersion)

// Detect host platform for Zig download (format: {os}-{arch})
val zigPlatform: String =
    when {
        osName.contains("mac") && osArch in listOf("aarch64", "arm64") -> "aarch64-macos"
        osName.contains("mac") && osArch in listOf("amd64", "x86_64") -> "x86_64-macos"
        osName.contains("linux") && osArch in listOf("amd64", "x86_64") -> "x86_64-linux"
        osName.contains("linux") && osArch in listOf("aarch64", "arm64") -> "aarch64-linux"
        osName.contains("windows") && osArch in listOf("amd64", "x86_64") -> "x86_64-windows"
        else -> "unsupported"
    }

val zigPlatformSupported = zigPlatform != "unsupported"
val zigExtractDir = File(zigDir, "extracted-$zigPlatform")
val zigArchiveExt = if (osName.contains("windows")) "zip" else "tar.xz"
val zigExeName = if (osName.contains("windows")) "zig.exe" else "zig"

/**
 * Download Zig compiler archive for the current platform.
 * Downloads to persistent cache in ~/.gradle/caches/zig/<version>/
 */
val downloadZig =
    tasks.register<Download>("downloadZig") {
        group = "zig"
        description = "Download Zig compiler for cross-compilation"
        enabled = zigPlatformSupported

        val version = zigVersion
        val platform = zigPlatform
        val ext = zigArchiveExt
        val url = "https://ziglang.org/download/$version/zig-$platform-$version.$ext"
        val destFile = File(zigDir, "zig-$platform-$version.$ext")
        val destPath = destFile.absolutePath
        src(url)
        dest(destFile)
        overwrite(false)
        tempAndMove(true)
        quiet(true)
        outputs.file(destFile)

        logTimed("[zig] Downloading Zig compiler v$version ($platform)...\n[zig]   URL:  $url\n[zig]   Dest: $destPath") { elapsed ->
            val size = File(destPath).length().humanSize()
            "[zig] Zig download complete ($size in $elapsed) -> $destPath"
        }
    }

val verifyZig =
    tasks.register<Verify>("verifyZig") {
        description = "Checks the downloaded Zig toolchain against its pinned SHA-256."
        dependsOn(downloadZig)
        enabled = zigPlatformSupported
        src(downloadZig.map { it.dest })
        algorithm("SHA-256")
        if (zigPlatformSupported) {
            checksum(nativeToolChecksum("zig.$zigVersion.$zigPlatform"))
        }
    }

/**
 * Extract the Zig compiler from the downloaded archive.
 * Uses Gradle's zipTree for .zip files, and Apache Commons Compress for .tar.xz files.
 * Pure Java implementation - no system executables required.
 */
abstract class ExtractZigTask
    @Inject
    constructor(
        private val fsOps: FileSystemOperations,
        private val archiveOps: ArchiveOperations,
    ) : DefaultTask() {
        @get:InputFile
        abstract val archiveFile: RegularFileProperty

        @get:OutputDirectory
        abstract val outputDir: DirectoryProperty

        @get:Input
        abstract val archiveExt: Property<String>

        @TaskAction
        fun extract() {
            val archive = archiveFile.get().asFile
            val outDir = outputDir.get().asFile

            logger.info("[zig] Extracting Zig compiler from ${archive.name}...")
            logger.info("[zig]   Archive: ${archive.absolutePath}")
            logger.info("[zig]   Target:  ${outDir.absolutePath}")

            val duration =
                measureTime {
                    if (archiveExt.get() == "zip") {
                        fsOps.copy {
                            from(archiveOps.zipTree(archive))
                            into(outDir)
                        }
                    } else {
                        // Use Apache Commons Compress for .tar.xz extraction (pure Java)
                        extractTarXz(archive, outDir)
                    }
                }

            logger.info("[zig] Zig compiler extracted in $duration to: ${outDir.absolutePath}")
        }

        private fun extractTarXz(
            archive: File,
            outDir: File,
        ) {
            outDir.mkdirs()

            archive.inputStream().buffered().use { fileIn ->
                XZCompressorInputStream(fileIn).use { xzIn ->
                    TarArchiveInputStream(xzIn).use { tarIn ->
                        SafeTarExtractor.extract(tarIn, outDir)
                    }
                }
            }
        }
    }

val extractZig =
    tasks.register<ExtractZigTask>("extractZig") {
        group = "zig"
        description = "Extract Zig compiler from archive (cached in ~/.gradle/caches/zig/)"
        dependsOn(verifyZig)
        enabled = zigPlatformSupported

        archiveFile.set(layout.file(downloadZig.map { it.dest }))
        outputDir.set(zigExtractDir)
        archiveExt.set(zigArchiveExt)
    }

val zigExe: String = File(zigExtractDir, "zig-$zigPlatform-$zigVersion/$zigExeName").absolutePath

// =============================================================================
// Copy Grammar Files from DSL Project
// =============================================================================

/**
 * Copy generated grammar.js and scanner.c from the DSL project.
 */
val copyGrammar =
    tasks.register<CopyFileTask>("copyGrammar") {
        description = "Copies the grammar.js that the dsl project generates into the Tree-sitter grammar."
        dependsOn(dslProject.tasks.named("generateTreeSitter"))
        sourceFile.set(dslProject.layout.buildDirectory.file("generated/grammar.js"))
        outputFile.set(grammarJsFile)
    }

val copyScanner =
    tasks.register<CopyFileTask>("copyScanner") {
        description = "Copies the scanner.c that the dsl project generates into the Tree-sitter grammar."
        dependsOn(dslProject.tasks.named("generateScannerC"))
        sourceFile.set(dslProject.layout.buildDirectory.file("generated/src/scanner.c"))
        outputFile.set(scannerCFile)
    }

val copyGrammarFiles =
    tasks.register("copyGrammarFiles") {
        group = "tree-sitter"
        description = "Copy grammar files from DSL project"
        dependsOn(copyGrammar, copyScanner)
    }

/**
 * Generate tree-sitter.json config file for ABI version 15 support.
 * This eliminates the warning about missing config file.
 */
val generateTreeSitterConfig =
    tasks.register("generateTreeSitterConfig") {
        group = "tree-sitter"
        description = "Generate tree-sitter.json (grammar manifest) and tree-sitter-user-config.json (CLI parser-directories)"
        dependsOn(copyGrammarFiles)

        val outputFile = generatedDir.map { it.file("tree-sitter.json") }
        // The CLI loads a user-level config from `~/.config/tree-sitter/config.json`
        // (or wherever XDG points) listing `parser-directories` that hold grammars.
        // Without it, every `tree-sitter parse` / `tree-sitter generate` invocation
        // prints a multi-line "Warning: You have not configured any parser
        // directories!" -- a million times in CI when we parse 880 files. Generate
        // a minimal local config and pass it via `--config-path` everywhere; that
        // both silences the warning and is hermetic (no $HOME dependency).
        val userConfigFile = generatedDir.map { it.file("tree-sitter-user-config.json") }
        val xdkVersion = project.version.toString()

        inputs.property("version", xdkVersion)
        outputs.file(outputFile)
        outputs.file(userConfigFile)

        val workDirPathProvider = generatedDir.map { it.asFile.absolutePath }

        doLast {
            val configJson =
                """
                {
                  "grammars": [
                    {
                      "name": "xtc",
                      "camelcase": "XTC",
                      "scope": "source.xtc",
                      "path": ".",
                      "file-types": ["x", "xtc"]
                    }
                  ],
                  "metadata": {
                    "version": "$xdkVersion",
                    "license": "Apache-2.0",
                    "description": "XTC (Ecstasy) grammar for tree-sitter",
                    "links": {
                      "repository": "https://github.com/xtclang/xvm"
                    }
                  }
                }
                """.trimIndent()
            outputFile.get().asFile.writeText(configJson + "\n")

            val workDirPath = workDirPathProvider.get()
            val userConfigJson =
                """
                {
                  "parser-directories": ["$workDirPath"]
                }
                """.trimIndent()
            userConfigFile.get().asFile.writeText(userConfigJson + "\n")
        }
    }

// =============================================================================
// Grammar Validation
// =============================================================================

/**
 * Validate that the generated tree-sitter grammar compiles.
 * This runs `tree-sitter generate` which validates grammar.js and produces parser.c
 */
val validateTreeSitterGrammar =
    tasks.register<Exec>("validateTreeSitterGrammar") {
        group = "tree-sitter"
        description = "Validate tree-sitter grammar compiles"
        dependsOn(copyGrammarFiles, extractTreeSitterCli, generateTreeSitterConfig)
        enabled = treeSitterPlatformSupported

        // Declare inputs for proper up-to-date checking
        inputs.file(grammarJsFile)
        inputs.file(generatedDir.map { it.file("tree-sitter.json") })
        // scanner.c is copied to src/ by copyGrammarFiles and read by tree-sitter generate
        inputs.file(scannerCFile)
        inputs.property("cliVersion", treeSitterCliVersion)
        inputs.file(treeSitterCliDir.map { it.file("tree-sitter") }).withPathSensitivity(PathSensitivity.NONE)

        // Declare outputs - tree-sitter generate produces these files
        outputs.file(generatedDir.map { it.file("src/parser.c") })
        outputs.dir(generatedDir.map { it.dir("src/tree_sitter") })
        outputs.file(generatedDir.map { it.file("src/grammar.json") })
        outputs.file(generatedDir.map { it.file("src/node-types.json") })

        workingDir(generatedDir)
        executable(treeSitterCliExe.get())
        // Use native QuickJS runtime instead of requiring system Node.js.
        // (`tree-sitter generate` doesn't accept --config-path; only `parse`
        // does. generate doesn't emit the parser-directories warning anyway.)
        args("generate", "--js-runtime", "native")

        // Capture paths at configuration time for logging in doFirst
        val cliExePath = treeSitterCliExe.get()
        val grammarJsPath = grammarJsFile.get().asFile.absolutePath
        val workDirPath = generatedDir.get().asFile.absolutePath
        val buildDirPath =
            layout.buildDirectory
                .get()
                .asFile.absolutePath

        doFirst {
            logger.info(
                """
            |========== TREE-SITTER GRAMMAR VALIDATION ==========
            |tree-sitter CLI:  $cliExePath
            |grammar.js:       $grammarJsPath
            |working dir:      $workDirPath
            |====================================================
                """.trimMargin(),
            )

            // Assert we're using the build tree's tree-sitter CLI, not a system installation
            require(cliExePath.startsWith(buildDirPath)) {
                "ASSERTION FAILED: tree-sitter CLI must be from build directory!\n" +
                    "  Expected prefix: $buildDirPath\n" +
                    "  Actual path:     $cliExePath\n" +
                    "  This suggests a system-installed tree-sitter is being used."
            }

            // Assert grammar.js is from the build tree
            require(grammarJsPath.startsWith(buildDirPath)) {
                "ASSERTION FAILED: grammar.js must be from build directory!\n" +
                    "  Expected prefix: $buildDirPath\n" +
                    "  Actual path:     $grammarJsPath\n" +
                    "  This suggests grammar.js from an unexpected location is being used."
            }

            logger.info("Assertions passed: Using build-local tree-sitter and grammar.js")
        }
    }

// =============================================================================
// Parse Testing
// =============================================================================

/**
 * Test parsing Ecstasy files from the XDK libraries using tree-sitter CLI.
 * Uses the .x sources in lib_* and manualTests as a comprehensive test corpus.
 *
 * Supports filtering via -PtestFiles=pattern to test specific files.
 * Shows timing information sorted by parse time.
 */
abstract class TreeSitterParseTestTask
    @Inject
    constructor(
        private val execOps: ExecOperations,
    ) : DefaultTask() {
        @get:Input
        abstract val cliPath: Property<String>

        @get:Input
        abstract val workDir: Property<File>

        @get:Input
        abstract val libDirs: ListProperty<File>

        @get:Input
        abstract val rootDir: Property<File>

        @get:Input
        @get:Optional
        abstract val fileFilter: Property<String>

        @get:Input
        @get:Optional
        abstract val showTiming: Property<Boolean>

        @get:InputFiles
        abstract val skipListFiles: ConfigurableFileCollection

        data class ParseResult(
            val relativePath: String,
            val success: Boolean,
            val timeMs: Long,
        )

        @get:Input
        abstract val buildDirPath: Property<String>

        @TaskAction
        fun run() {
            val cliAbsPath = cliPath.get()
            val workDirAbsPath = workDir.get().absolutePath
            val buildDir = buildDirPath.get()

            // Log paths for debugging build issues
            logger.info(
                """
            |========== TREE-SITTER PARSE TEST ==========
            |tree-sitter CLI:  $cliAbsPath
            |working dir:      $workDirAbsPath
            |build dir:        $buildDir
            |=============================================
                """.trimMargin(),
            )

            // Assert we're using the build tree's tree-sitter CLI
            require(cliAbsPath.startsWith(buildDir)) {
                "ASSERTION FAILED: tree-sitter CLI must be from build directory!\n" +
                    "  Expected prefix: $buildDir\n" +
                    "  Actual path:     $cliAbsPath\n" +
                    "  This suggests a system-installed tree-sitter is being used."
            }

            // Assert working directory is in the build tree (contains grammar.js)
            require(workDirAbsPath.startsWith(buildDir)) {
                "ASSERTION FAILED: working directory must be in build directory!\n" +
                    "  Expected prefix: $buildDir\n" +
                    "  Actual path:     $workDirAbsPath\n" +
                    "  This suggests grammar.js from an unexpected location is being used."
            }

            logger.info("Assertions passed: Using build-local tree-sitter and grammar")

            val filter = fileFilter.orNull
            val showTimingInfo = showTiming.getOrElse(true)

            // Exclude generated copies and archived examples from the maintained source corpus.
            val excludedDirNames = setOf("build", "archive")
            var xtcFiles =
                libDirs.get().flatMap { libDir ->
                    libDir
                        .walkTopDown()
                        .onEnter { it == libDir || (it.name !in excludedDirNames && !it.name.startsWith(".")) }
                        .filter { it.isFile && it.extension == "x" }
                        .toList()
                }

            // Apply skip list (paths relative to compositeRoot, with `#` comments).
            // The skip list is split across two companion files so the real
            // grammar debt (parked.txt) isn't drowned out by files that are
            // permanently excluded from the Ecstasy compile (intentional.txt):
            //   - treeSitterParseSkipList.intentional.txt
            //   - treeSitterParseSkipList.parked.txt
            val skipFiles = skipListFiles.files.filter { it.isFile }
            val skipPaths: Set<String> =
                skipFiles
                    .flatMap { f ->
                        f.useLines { lines ->
                            lines
                                .map { it.substringBefore('#').trim() }
                                .filter { it.isNotEmpty() }
                                .toList()
                        }
                    }.toSet()
            if (skipPaths.isNotEmpty()) {
                val rootPath = rootDir.get()
                val (toCheck, skipped) =
                    xtcFiles.partition { file ->
                        file.relativeTo(rootPath).invariantSeparatorsPath !in skipPaths
                    }
                val skippedPaths = skipped.map { it.relativeTo(rootPath).invariantSeparatorsPath }.toSet()
                val staleEntries = skipPaths - skippedPaths
                if (staleEntries.isNotEmpty()) {
                    logger.warn(
                        "Skip-list contains ${staleEntries.size} stale entries (no matching .x file): " +
                            staleEntries.sorted().joinToString(", "),
                    )
                }
                val sources = skipFiles.joinToString(", ") { it.name }
                logger.lifecycle("Tree-sitter parse skip list: ${skipped.size} file(s) excluded (see $sources)")
                xtcFiles = toCheck
            }

            // Apply filter if specified
            if (!filter.isNullOrBlank()) {
                val patterns = filter.split(",").map { it.trim() }
                xtcFiles =
                    xtcFiles.filter { file ->
                        val relativePath = file.relativeTo(rootDir.get()).path
                        patterns.any { pattern ->
                            relativePath.contains(pattern, ignoreCase = true) ||
                                file.name.contains(pattern, ignoreCase = true)
                        }
                    }
                logger.info("Filter '$filter' matched ${xtcFiles.size} files")
            }

            if (xtcFiles.isEmpty()) {
                logger.warn("No .x files found matching filter")
                return
            }

            // Warmup: parse the first file once to factor out tree-sitter CLI startup time.
            // The CLI loads the grammar shared library and initializes internal state on first run,
            // which adds ~1 second overhead that would skew timing for the first file.
            // --config-path silences the "no parser directories" warning that would
            // otherwise spam the log with 4 lines per parse invocation (~3500 lines
            // for the full corpus on CI).
            val userConfigPath = workDir.get().resolve("tree-sitter-user-config.json").absolutePath
            val warmupFile = xtcFiles.first()
            execOps.exec {
                workingDir(workDir.get())
                executable(cliPath.get())
                args("parse", "--quiet", "--config-path", userConfigPath, warmupFile.absolutePath)
                isIgnoreExitValue = true
            }

            logger.info("Testing tree-sitter parser on ${xtcFiles.size} XTC files...")

            val results =
                xtcFiles.map { file ->
                    val startNanos = System.nanoTime()
                    val result =
                        execOps.exec {
                            workingDir(workDir.get())
                            executable(cliPath.get())
                            args("parse", "--quiet", "--config-path", userConfigPath, file.absolutePath)
                            isIgnoreExitValue = true
                        }
                    val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000
                    val relativePath = file.relativeTo(rootDir.get()).path
                    ParseResult(relativePath, result.exitValue == 0, elapsedMs)
                }

            val passed = results.count { it.success }
            val failed = results.size - passed
            val failures = results.filter { !it.success }.map { it.relativePath }

            // Log at lifecycle level so the summary appears in CI output without --info,
            // and so a developer running this task locally sees the result without
            // having to know about Gradle's logger levels.
            logger.lifecycle("Tree-sitter parse results: $passed passed, $failed failed")

            if (failures.isNotEmpty()) {
                val maxFailuresLogged = 20
                logger.lifecycle("Failed files (first $maxFailuresLogged):")
                failures.take(maxFailuresLogged).forEach { logger.lifecycle("  - $it") }
                if (failures.size > maxFailuresLogged) {
                    logger.lifecycle("  ... and ${failures.size - maxFailuresLogged} more")
                }
            }

            // Show timing information if requested or if filter is active (smaller dataset)
            if (showTimingInfo || (!filter.isNullOrBlank() && xtcFiles.size <= 50)) {
                logger.info("Parse timing (slowest first):")
                results.sortedByDescending { it.timeMs }.forEach { r ->
                    val status = if (r.success) "OK" else "FAIL"
                    logger.info("  %5dms [%4s] %s".format(r.timeMs, status, r.relativePath))
                }
                val totalMs = results.sumOf { it.timeMs }
                val avgMs = if (results.isNotEmpty()) totalMs / results.size else 0
                val sortedTimes = results.map { it.timeMs }.sorted()
                val medianMs =
                    if (sortedTimes.isNotEmpty()) {
                        val mid = sortedTimes.size / 2
                        if (sortedTimes.size % 2 == 0) (sortedTimes[mid - 1] + sortedTimes[mid]) / 2 else sortedTimes[mid]
                    } else {
                        0
                    }
                logger.info("Total: ${totalMs}ms, Average: ${avgMs}ms, Median: ${medianMs}ms per file (${results.size} files)")
            }

            // Fail the task once the full corpus has been processed and reported, so
            // the build surfaces every parse failure in one pass. Throwing earlier
            // would cut the failure list off mid-run; logging without throwing (the
            // previous behaviour) let regressions accumulate silently for months.
            if (failures.isNotEmpty()) {
                throw GradleException(
                    "tree-sitter parse failed for ${failures.size} file(s) out of ${results.size}. " +
                        "See the lifecycle log above for the full list.",
                )
            }
        }
    }

val testTreeSitterParse =
    tasks.register<TreeSitterParseTestTask>("testTreeSitterParse") {
        group = "tree-sitter"
        description =
            "Test tree-sitter parsing on XDK library files. Use -PtestFiles=pattern to filter. Timing shown by default; use -PshowTiming=false to disable."
        dependsOn(validateTreeSitterGrammar)
        enabled = treeSitterPlatformSupported

        // Use XdkPropertiesService to find composite root (works for included builds)
        val compositeRoot = XdkPropertiesService.compositeRootDirectory(projectDir)

        cliPath.set(treeSitterCliExe)
        // NOTE: Setting workDir to the generated directory allows tree-sitter CLI to find the grammar
        // via tree-sitter.json in the current directory. This produces harmless warnings about
        // "not configured any parser directories" because there's no global ~/.config/tree-sitter/config.json,
        // but the CLI still works correctly by discovering the grammar from the working directory.
        workDir.set(generatedDir.map { it.asFile })
        buildDirPath.set(layout.buildDirectory.map { it.asFile.absolutePath })
        rootDir.set(compositeRoot)

        // Sweep the XDK standard library (lib_*/) AND manualTests/src/main/x/ as
        // a unified parse-correctness corpus. The lib_* sources are the canonical
        // grammar surface; manualTests/ holds end-to-end test files that exercise
        // language features the standard library does not -- service async-call
        // shapes, multi-return destructuring, package-import resource providers,
        // etc. Both must parse cleanly for the grammar to be considered correct,
        // and including manualTests/ here means CI catches regressions on those
        // shapes without needing per-file unit tests for everything. The native
        // bridge (javatools_bridge/) and the compatibility kit (tck/) are swept
        // too. Archived examples (archive/ directories) and build output are not.
        val xdkLibDirs =
            compositeRoot
                .listFiles { f ->
                    f.isDirectory && f.name.startsWith("lib_")
                }?.toList() ?: emptyList()
        val manualTestsDir = File(compositeRoot, "manualTests/src/main/x").takeIf { it.isDirectory }
        val otherSourceDirs = listOf("javatools_bridge", "tck").map { File(compositeRoot, it) }.filter { it.isDirectory }
        libDirs.set(xdkLibDirs + otherSourceDirs + listOfNotNull(manualTestsDir))

        // Skip list of .x files deliberately excluded from the parse sweep.
        // Two companion files: `intentional.txt` for files with genuine syntax
        // errors that the reference compiler also rejects, and `parked.txt` for
        // genuine grammar gaps that we want to fix. Either may be absent; both
        // are loaded when present.
        skipListFiles.from(
            layout.projectDirectory.file("treeSitterParseSkipList.intentional.txt"),
            layout.projectDirectory.file("treeSitterParseSkipList.parked.txt"),
        )

        // Support filtering via -PtestFiles=pattern (comma-separated patterns)
        fileFilter.set(providers.gradleProperty("testFiles"))
        showTiming.set(providers.gradleProperty("showTiming").map { it.toBoolean() })
    }

// =============================================================================
// Zig Cross-Compilation
// =============================================================================
// Build native libraries for all platforms from any host using Zig.

/**
 * Task to cross-compile native library using Zig.
 */
abstract class ZigCrossCompileTask
    @Inject
    constructor(
        private val execOps: ExecOperations,
    ) : DefaultTask() {
        @get:InputFile
        @get:PathSensitive(PathSensitivity.NONE)
        abstract val zigCompiler: RegularFileProperty

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val zigLibraries: DirectoryProperty

        @get:Input
        val compilerArguments: List<String> get() = NativeLibraryCommands.compilerFlags

        @get:Input
        abstract val targetTriple: Property<String> // e.g., "aarch64-macos"

        @get:Input
        abstract val targetPlatform: Property<String> // e.g., "darwin-arm64"

        @get:InputFile
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val parserC: RegularFileProperty

        @get:InputFile
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val scannerC: RegularFileProperty

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val includeDir: DirectoryProperty

        @get:OutputFile
        abstract val outputLib: RegularFileProperty

        @TaskAction
        fun compile() {
            val outputFile = outputLib.get().asFile
            outputFile.parentFile.mkdirs()

            val platform = targetPlatform.get()
            val triple = targetTriple.get()
            logger.info("[zig] Starting cross-compile for $platform ($triple)...")

            val duration =
                measureTime {
                    execOps.exec {
                        executable(zigCompiler.get().asFile)
                        args(
                            NativeLibraryCommands.grammar(
                                triple,
                                includeDir.get().asFile,
                                parserC.get().asFile,
                                scannerC.get().asFile,
                                outputFile,
                            ),
                        )
                    }
                }

            logger.info("[zig] Finished $platform in $duration -> ${outputFile.name}")
        }
    }

// Cross-compilation target mapping
val crossCompileTargets =
    mapOf(
        "darwin-arm64" to "aarch64-macos",
        "darwin-x64" to "x86_64-macos",
        "linux-x64" to "x86_64-linux-gnu",
        "linux-arm64" to "aarch64-linux-gnu",
        "windows-x64" to "x86_64-windows-gnu",
    )

// Library extension for each platform
fun libExtForPlatform(platform: String): String =
    when {
        platform.startsWith("darwin") -> "dylib"
        platform.startsWith("windows") -> "dll"
        else -> "so"
    }

// Register cross-compile tasks for Ecstasy grammar library
crossCompileTargets.forEach { (platform, zigTarget) ->
    val ext = libExtForPlatform(platform)
    val taskName = "buildNativeLibrary_${platform.replace("-", "_")}"

    tasks.register<ZigCrossCompileTask>(taskName) {
        group = "tree-sitter"
        description = "Cross-compile Ecstasy grammar library for $platform using Zig"
        dependsOn(extractZig, validateTreeSitterGrammar)
        enabled = zigPlatformSupported

        zigCompiler.set(file(zigExe))
        zigLibraries.set(file(zigExe).parentFile.resolve("lib"))
        targetTriple.set(zigTarget)
        targetPlatform.set(platform)
        parserC.set(generatedDir.map { it.file("src/parser.c") })
        scannerC.set(generatedDir.map { it.file("src/scanner.c") })
        includeDir.set(generatedDir.map { it.dir("src") })
        outputLib.set(layout.buildDirectory.file("native-cross/$platform/libtree-sitter-xtc.$ext"))
    }
}

// =============================================================================
// Tree-sitter Runtime Library Cross-Compilation
// =============================================================================
// Build libtree-sitter (the core runtime) for all platforms.
// jtreesitter requires this at runtime alongside our grammar library.

/**
 * Task to cross-compile the tree-sitter runtime library using Zig.
 */
abstract class ZigBuildRuntimeTask
    @Inject
    constructor(
        private val execOps: ExecOperations,
    ) : DefaultTask() {
        @get:InputFile
        @get:PathSensitive(PathSensitivity.NONE)
        abstract val zigCompiler: RegularFileProperty

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val zigLibraries: DirectoryProperty

        @get:Input
        val compilerArguments: List<String> get() = NativeLibraryCommands.compilerFlags

        @get:Input
        abstract val targetTriple: Property<String>

        @get:Input
        abstract val targetPlatform: Property<String>

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val libSrcDir: DirectoryProperty

        @get:OutputFile
        abstract val outputLib: RegularFileProperty

        @TaskAction
        fun compile() {
            val outputFile = outputLib.get().asFile
            outputFile.parentFile.mkdirs()

            val platform = targetPlatform.get()
            val triple = targetTriple.get()
            val libSrc = libSrcDir.get().asFile

            logger.info("[zig] Building tree-sitter runtime for $platform ($triple)...")

            val libC = File(libSrc, "src/lib.c")
            if (!libC.exists()) {
                throw GradleException("tree-sitter lib.c not found at: ${libC.absolutePath}")
            }

            val duration =
                measureTime {
                    execOps.exec {
                        executable(zigCompiler.get().asFile)
                        args(NativeLibraryCommands.runtime(triple, libSrc, outputFile))
                    }
                }

            logger.info("[zig] Finished tree-sitter runtime $platform in $duration -> ${outputFile.name}")
        }
    }

// Register cross-compile tasks for tree-sitter runtime library
crossCompileTargets.forEach { (platform, zigTarget) ->
    val ext = libExtForPlatform(platform)
    val taskName = "buildTreeSitterRuntime_${platform.replace("-", "_")}"

    tasks.register<ZigBuildRuntimeTask>(taskName) {
        group = "tree-sitter"
        description = "Cross-compile tree-sitter runtime for $platform using Zig"
        dependsOn(extractZig, extractTreeSitterSource)
        enabled = zigPlatformSupported

        zigCompiler.set(file(zigExe))
        zigLibraries.set(file(zigExe).parentFile.resolve("lib"))
        targetTriple.set(zigTarget)
        targetPlatform.set(platform)
        libSrcDir.set(treeSitterLibSrc)
        outputLib.set(layout.buildDirectory.file("native-cross/$platform/libtree-sitter.$ext"))
    }
}

/**
 * Build all native libraries (grammar + runtime) for all platforms using Zig.
 */
val buildAllNativeLibraries =
    tasks.register("buildAllNativeLibraries") {
        group = "tree-sitter"
        description = "Build grammar and runtime libraries for all platforms using Zig"
        enabled = zigPlatformSupported

        crossCompileTargets.keys.forEach { platform ->
            val safePlatform = platform.replace("-", "_")
            dependsOn("buildNativeLibrary_$safePlatform")
            dependsOn("buildTreeSitterRuntime_$safePlatform")
        }
    }

/**
 * Populate the persistent cache with native libraries for all platforms.
 * This is useful for CI to warm the cache, or for developers building all platforms locally.
 * Libraries are stored in ~/.gradle/caches/tree-sitter-xtc/<hash>/<platform>/
 */
val populateNativeLibraryCache =
    tasks.register("populateNativeLibraryCache") {
        group = "tree-sitter"
        description = "Build and cache native libraries for all platforms"
        dependsOn(buildAllNativeLibraries)

        // Capture providers and values at configuration time (not script references)
        val crossBuildDir = layout.buildDirectory.dir("native-cross")
        val grammarFileValue = grammarJsFile.map { it.asFile }
        val scannerFileValue = scannerCFile.map { it.asFile }
        val parserDirValue = generatedDir.map { it.dir("src").asFile }
        val runtimeDirValue = treeSitterLibSrc.map { it.asFile }
        val compilerValue = file(zigExe)
        val compilerLibrariesValue = compilerValue.parentFile.resolve("lib")
        val targets = crossCompileTargets
        val cliVersionValue = treeSitterCliVersion
        val zigVersionValue = zigVersion
        val cacheDirValue = nativeLibCacheDir
        // Capture the map with pre-computed extensions to avoid script function reference
        val platformsWithExtensions = crossCompileTargets.keys.associateWith { libExtForPlatform(it) }

        inputs.dir(crossBuildDir)
        inputs.files(grammarFileValue, scannerFileValue, compilerValue).withPathSensitivity(PathSensitivity.NONE)
        inputs.files(parserDirValue, runtimeDirValue, compilerLibrariesValue).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.property("cliVersion", cliVersionValue)
        inputs.property("zigVersion", zigVersionValue)
        inputs.property("targets", targets)
        inputs.property("extensions", platformsWithExtensions)
        inputs.property("compilerArguments", NativeLibraryCommands.compilerFlags)

        doLastTask {
            val nativeInputs =
                NativeLibraryInputs(
                    cliVersionValue,
                    zigVersionValue,
                    compilerValue,
                    compilerLibrariesValue,
                    grammarFileValue.get(),
                    scannerFileValue.get(),
                    parserDirValue.get(),
                    runtimeDirValue.get(),
                )
            platformsWithExtensions.forEach { (platform, ext) ->
                val hash = nativeInputs.fingerprint(platform, targets.getValue(platform), ext)

                val cacheDir = File(cacheDirValue, "$hash/$platform")
                val sourceDir = crossBuildDir.get().dir(platform).asFile
                NativeLibraryCache.getOrBuild(cacheDir, ext) { grammar, runtime ->
                    File(sourceDir, "libtree-sitter-xtc.$ext").copyTo(grammar)
                    File(sourceDir, "libtree-sitter.$ext").copyTo(runtime)
                }
                logger.info("Cached native libraries: $platform (hash: ${hash.take(12)}...)")
            }

            logger.info("")
            logger.info("Native libraries cached in: ${cacheDirValue.absolutePath}")
            logger.info("Cache will be used automatically on subsequent builds.")
        }
    }

// =============================================================================
// Multi-Platform Native Library Build with Caching
// =============================================================================
// Build native libraries for ALL platforms using Zig cross-compilation.
// This ensures the fatJar works on any platform without needing native builds.

/**
 * Task that builds native libraries for ALL platforms using Zig cross-compilation.
 * Libraries are cached in ~/.gradle/caches/tree-sitter-xtc/<hash>/<platform>/
 */
abstract class BuildAllNativeLibrariesOnDemandTask
    @Inject
    constructor(
        private val execOps: ExecOperations,
    ) : DefaultTask() {
        @get:InputFile
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val grammarFile: RegularFileProperty

        @get:InputFile
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val scannerFile: RegularFileProperty

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val parserSrcDir: DirectoryProperty

        @get:Input
        abstract val cliVersion: Property<String>

        @get:Input
        abstract val zigVersion: Property<String>

        @get:InputFile
        @get:PathSensitive(PathSensitivity.NONE)
        abstract val zigCompiler: RegularFileProperty

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val zigLibraries: DirectoryProperty

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val runtimeSources: DirectoryProperty

        @get:Input
        val compilerArguments: List<String> get() = NativeLibraryCommands.compilerFlags

        @get:Input
        abstract val cacheDir: Property<String>

        @get:Input
        abstract val platforms: MapProperty<String, String> // platform -> zigTarget

        @get:Input
        abstract val platformExtensions: MapProperty<String, String> // platform -> extension

        @get:OutputDirectory
        abstract val outputDir: DirectoryProperty

        @TaskAction
        fun execute() {
            val platformMap = platforms.get()
            val extMap = platformExtensions.get()
            val cacheRoot = File(cacheDir.get())
            val outDir = outputDir.get().asFile
            val zigPath = zigCompiler.get().asFile
            val treeSitterLibSrc = runtimeSources.get().asFile
            val parserC = File(parserSrcDir.get().asFile, "parser.c")
            val scannerC = scannerFile.get().asFile
            val includeDir = parserSrcDir.get().asFile
            val nativeInputs =
                NativeLibraryInputs(
                    cliVersion.get(),
                    zigVersion.get(),
                    zigPath,
                    zigLibraries.get().asFile,
                    grammarFile.get().asFile,
                    scannerC,
                    includeDir,
                    treeSitterLibSrc,
                )

            logger.info(
                """
            |[zig] ========== NATIVE LIBRARY CROSS-COMPILATION ==========
            |[zig] Platforms: ${platformMap.keys.joinToString(", ")}
            |[zig] Zig compiler: $zigPath
            |[zig] Cache dir: ${cacheRoot.absolutePath}
                """.trimMargin(),
            )

            var builtCount = 0

            val totalDuration =
                measureTime {
                    platformMap.forEach { (platform, zigTarget) ->
                        val ext = extMap[platform] ?: error("No extension for platform: $platform")
                        val hash = nativeInputs.fingerprint(platform, zigTarget, ext)
                        val cachedDir = File(cacheRoot, "$hash/$platform")
                        val cachedGrammarLib = File(cachedDir, "libtree-sitter-xtc.$ext")
                        val cachedRuntimeLib = File(cachedDir, "libtree-sitter.$ext")

                        val platformOutDir = File(outDir, platform)
                        platformOutDir.mkdirs()
                        val grammarOutput = File(platformOutDir, "libtree-sitter-xtc.$ext")
                        val runtimeOutput = File(platformOutDir, "libtree-sitter.$ext")

                        NativeLibraryCache.getOrBuild(cachedDir, ext) { grammar, runtime ->
                            logger.info("[zig]   $platform: BUILDING with Zig ($zigTarget)...")
                            val duration =
                                measureTime {
                                    execOps.exec {
                                        executable(zigPath)
                                        args(NativeLibraryCommands.grammar(zigTarget, includeDir, parserC, scannerC, grammar))
                                    }
                                    execOps.exec {
                                        executable(zigPath)
                                        args(NativeLibraryCommands.runtime(zigTarget, treeSitterLibSrc, runtime))
                                    }
                                }
                            logger.info("[zig]   $platform: compiled in $duration")
                            builtCount++
                        }

                        // Copy to output
                        cachedGrammarLib.copyTo(grammarOutput, overwrite = true)
                        cachedRuntimeLib.copyTo(runtimeOutput, overwrite = true)
                    }
                }

            logger.info(
                """
            |[zig] ==========================================================
            |[zig] Result: $builtCount built, ${platformMap.size - builtCount} from cache, total: $totalDuration
            |[zig] ==========================================================
                """.trimMargin(),
            )
        }
    }

// Output directory for all platform libraries
val nativeLibOutputDir: Provider<Directory> = layout.buildDirectory.dir("native-out")

/**
 * Build native libraries for ALL platforms on-demand with caching.
 * This is the task that consumers should depend on.
 */
val buildAllNativeLibrariesOnDemand =
    tasks.register<BuildAllNativeLibrariesOnDemandTask>("buildAllNativeLibrariesOnDemand") {
        group = "tree-sitter"
        description = "Build native libraries for all platforms (cached in ~/.gradle/caches/)"
        dependsOn(copyGrammarFiles, extractZig, extractTreeSitterSource, validateTreeSitterGrammar)
        enabled = zigPlatformSupported

        grammarFile.set(grammarJsFile)
        scannerFile.set(scannerCFile)
        parserSrcDir.set(generatedDir.map { it.dir("src") })
        cliVersion.set(treeSitterCliVersion)
        this.zigVersion.set(libs.versions.lang.zig)
        zigCompiler.set(file(zigExe))
        zigLibraries.set(file(zigExe).parentFile.resolve("lib"))
        runtimeSources.set(treeSitterLibSrc)
        cacheDir.set(nativeLibCacheDir.absolutePath)
        platforms.set(crossCompileTargets)
        platformExtensions.set(crossCompileTargets.keys.associateWith { libExtForPlatform(it) })
        outputDir.set(nativeLibOutputDir)
    }

// =============================================================================
// Consumable Configuration for LSP Server
// =============================================================================

/**
 * Expose native libraries for ALL platforms for consumption by other projects.
 * Libraries are built on-demand using Zig cross-compilation and cached.
 */
val nativeLibraryElements =
    configurations.register("nativeLibraryElements") {
        isCanBeConsumed = true
        isCanBeResolved = false
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named("native-library"))
        }
        outgoing {
            // Expose the entire native-out directory containing all platforms
            artifact(nativeLibOutputDir) {
                builtBy(buildAllNativeLibrariesOnDemand)
            }
        }
    }
