package org.xvm.lsp.adapter.xdk

import com.google.gson.GsonBuilder
import org.xvm.lsp.model.Diagnostic
import org.xvm.lsp.model.Location
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.CompletableFuture

/**
 * The compile of an embedded build with a project's own XDK ([XdkToolchain]), which runs out of process, in an execution
 * worker started from that XDK: it compiles [ToolchainCompile.modules], in order, each against the modules before it
 * and [ToolchainCompile.modulePath], into [ToolchainCompile.output], and answers with what each module came to, in the
 * same order.
 */
internal fun interface XdkToolchainCompiler {
    fun compile(
        toolchain: XdkToolchain,
        request: ToolchainCompile,
    ): CompletableFuture<List<ToolchainCompiled>>
}

/** What a build with a toolchain compiles: its [modules] in build order, against [modulePath], into [output]. */
internal data class ToolchainCompile(
    val modules: List<Module>,
    val modulePath: List<File>,
    val output: File,
) {
    /**
     * One module: its [name], its [root], the [texts] of its source files, the editor's where it has them, by file, its
     * [resourceRoots], where configured, and the modules of the build it [depends] on.
     */
    data class Module(
        val name: String,
        val root: File,
        val texts: Map<File, String>,
        val resourceRoots: List<File>?,
        val depends: Set<String>,
    )
}

/**
 * What one module of a [ToolchainCompile] came to: its [artifact], with its SHA-256 [revision], where it compiled, the
 * [diagnostics] of its compile, each in a source file of its, and whether it was [skipped], as a module it depends on
 * did not compile.
 */
internal data class ToolchainCompiled(
    val name: String,
    val artifact: File?,
    val revision: String?,
    val diagnostics: List<ToolchainDiagnostic>,
    val skipped: Boolean = false,
)

/**
 * A diagnostic of a toolchain's compile: in the source file [file], where it has one, on the zero-based lines and columns
 * from [startLine] and [startColumn] to [endLine] and [endColumn], with the compiler's [severity] (`ERROR`, `WARNING`,
 * ...), [code] and [message].
 */
internal data class ToolchainDiagnostic(
    val file: String?,
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int,
    val endColumn: Int,
    val severity: String,
    val code: String?,
    val message: String,
)

/** The embedded build of modules with a project's own XDK, in the directories of [XdkBuild]. */
internal object XdkToolchainBuild {
    /**
     * The directories of the embedded build in [folder], `build/xtc/embedded/lib` for the modules and
     * `build/xtc/embedded/dependencies` for the binary dependencies, which this writes there, as [XdkBuild.write] does,
     * each file whole, and a staging directory of the build's own, where its compile writes, so that no other build of
     * the folder, nor a run of what one built, sees a module deleted or half written ([result]).
     */
    fun prepare(
        binaries: XdkDependencies,
        folder: File,
    ): Places {
        val root = File(folder, EMBEDDED)
        val lib = File(root, "lib").apply { mkdirs() }
        val dependencies = File(root, "dependencies").apply { mkdirs() }
        binaries.modules.values.forEach { replace(File(dependencies, artifactName(it.module)), it.bytes()) }
        val staging = Files.createTempDirectory(File(root, STAGING).apply { mkdirs() }.toPath(), "build-").toFile()
        return Places(lib, dependencies, staging)
    }

    /** Where a build with a toolchain writes: the folder's [lib] and [dependencies], and its own [staging], where it compiles to. */
    data class Places(
        val lib: File,
        val dependencies: File,
        val staging: File,
    )

    /**
     * The compile of the build of [order], whose sources, as captured for it, are [sources], by module name, into the
     * build's staging directory, against the binary dependencies, as [places] has them.
     */
    fun request(
        order: List<XdkSourceModule>,
        sources: Map<String, XdkSources>,
        places: Places,
    ) = ToolchainCompile(
        order.map { module ->
            ToolchainCompile.Module(
                module.name,
                module.root,
                sources.getValue(module.name).inputs.text,
                module.resourceFiles,
                module.dependencies,
            )
        },
        listOf(places.dependencies),
        places.staging,
    )

    /** Deletes the build's staging directory, once the build has ended, however it ended. */
    fun discard(places: Places) {
        places.staging.deleteRecursively()
    }

    /**
     * The result of the build of [modules] with [toolchain] in [folder], whose compile with it gave [compiled], from the
     * [sources] captured for each module, by name, with the editor's text where it has it. Each module that compiled
     * replaces its artifact in the folder's library directory with the one its compile staged, in one step, and the
     * artifact of each that did not is deleted, so that an earlier one is never run in its place; then the build's
     * manifest, which names the toolchain, is written whole.
     */
    fun result(
        toolchain: XdkToolchain,
        modules: List<XdkSourceModule>,
        sources: Map<String, XdkSources>,
        compiled: List<ToolchainCompiled>,
        places: Places,
        folder: File,
    ): XdkBuildResult {
        val outcomes = compiled.associateBy { it.name }
        val built =
            modules.map { module ->
                val outcome = outcomes[module.name]
                val artifact = File(places.lib, artifactName(module.name))
                outcome?.artifact?.let { move(it, artifact) } ?: Files.deleteIfExists(artifact.toPath())
                XdkBuiltModule(
                    module.name,
                    module.uri,
                    succeeded = outcome?.artifact != null,
                    skipped = outcome?.skipped == true,
                    artifact = artifact.path.takeIf { outcome?.artifact != null },
                    revision = outcome?.revision,
                )
            }
        val diagnostics =
            modules.flatMap { module ->
                val outcome = outcomes[module.name]
                val captured = sources[module.name]
                when {
                    outcome == null -> listOf(failure(module.uri, "The XDK's compiler gave no outcome for ${module.name}"))

                    outcome.skipped ->
                        listOf(
                            Diagnostic(
                                Location(module.uri, 0, 0, 0, 0),
                                Diagnostic.Severity.ERROR,
                                "Not compiled: a module it depends on did not compile",
                                Diagnostic.Codes.DEPENDENCY_FAILED,
                                Diagnostic.SOURCE,
                            ),
                        )

                    else -> outcome.diagnostics.map { it.toDiagnostic(module.uri, captured) }
                }
            }
        val texts = sources.values.flatMap { it.inputs.text.entries }.associate { it.key to it.value }
        replace(File(folder, "$EMBEDDED/manifest.json"), manifest(toolchain, built, sources).toByteArray())
        return XdkBuildResult(
            succeeded = built.all { it.succeeded },
            cancelled = false,
            modules = built,
            diagnostics = diagnostics,
            modulePath = listOf(places.lib.path, places.dependencies.path),
            workingDirectory = folder.path,
            compiled = texts,
            toolchain = toolchain,
        )
    }

    /** A failure of the whole build of a module whose root is [uri]: in its root's first line. */
    fun failure(
        uri: String,
        message: String,
    ) = Diagnostic(Location(uri, 0, 0, 0, 0), Diagnostic.Severity.ERROR, message, Diagnostic.Codes.ANALYSIS_FAILED, Diagnostic.SOURCE)

    /** The diagnostic in its source file's document, which [sources] names, or else in the module's root, [root]. */
    private fun ToolchainDiagnostic.toDiagnostic(
        root: String,
        sources: XdkSources?,
    ): Diagnostic {
        val uri = file?.let { name -> sources?.sourceUris?.get(name) ?: XdkSources.file(name)?.toURI()?.toString() }
        return Diagnostic(
            uri?.let { Location(it, startLine, startColumn, endLine, endColumn) } ?: Location(root, 0, 0, 0, 0),
            when (severity) {
                "FATAL", "ERROR" -> Diagnostic.Severity.ERROR
                "WARNING" -> Diagnostic.Severity.WARNING
                "INFO" -> Diagnostic.Severity.INFORMATION
                else -> Diagnostic.Severity.HINT
            },
            if (uri == null && file != null) "In $file: $message" else message,
            code,
            Diagnostic.SOURCE,
        )
    }

    private fun manifest(
        toolchain: XdkToolchain,
        built: List<XdkBuiltModule>,
        sources: Map<String, XdkSources>,
    ): String =
        GsonBuilder().setPrettyPrinting().create().toJson(
            mapOf(
                "xdk" to linkedMapOf("version" to toolchain.version, "key" to toolchain.key, "source" to toolchain.source.path),
                "modules" to
                    built.map { module ->
                        linkedMapOf(
                            "name" to module.name,
                            "uri" to module.uri,
                            "succeeded" to module.succeeded,
                            "reused" to false,
                            "revision" to module.revision,
                            "sources" to
                                sources[module.name]
                                    ?.inputs
                                    ?.text
                                    ?.entries
                                    ?.associate { (file, text) -> sources.getValue(module.name).uri(file) to XdkBuild.sha256(text) }
                                    ?.toSortedMap(),
                        )
                    },
            ),
        )

    /** The SHA-256 of [bytes], in hex: an artifact's revision. */
    fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** The file of the module [module] in a build's directories, as [XdkBuild] names it. */
    private fun artifactName(module: String) = module.substringBefore('.') + ".xtc"

    /** Writes [bytes] to [target] whole: to a file beside it first, which then takes its place in one step. */
    private fun replace(
        target: File,
        bytes: ByteArray,
    ) {
        val written = Files.createTempFile(target.parentFile.toPath(), ".${target.name}.", ".tmp")
        try {
            Files.write(written, bytes)
            move(written.toFile(), target)
        } finally {
            Files.deleteIfExists(written)
        }
    }

    /** Moves [source] to [target], which it replaces in one step where the file system can, as on one directory's. */
    private fun move(
        source: File,
        target: File,
    ) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** The embedded build's directory in a workspace folder. */
    private const val EMBEDDED = "build/xtc/embedded"

    /** The directory of the builds' staging directories in [EMBEDDED]. */
    private const val STAGING = ".staging"
}
