package org.xvm.lsp.adapter.xdk

import com.google.gson.GsonBuilder
import org.xvm.lsp.model.Diagnostic
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.text.Normalizer
import java.util.HexFormat

/** One source module's outcome in an embedded build. */
data class XdkBuiltModule(
    val name: String,
    val uri: String,
    val succeeded: Boolean,
    /** A dependency failed, so this module was not compiled. */
    val skipped: Boolean,
    /** The written .xtc file, when the module compiled and the build wrote it, as only one asked to write does. */
    val artifact: String?,
    /** An earlier compile of exactly these sources and dependency revisions supplied the artifact. */
    val reused: Boolean = false,
    /** SHA-256 identity of the compiled module, written or not. */
    val revision: String? = null,
) {
    /** The module as the logs give it: its name and the start of its artifact's revision, if it has one. */
    val logged: String get() = "$name@${revision?.take(12) ?: "none"}"
}

/**
 * Outcome of compiling source modules. [artifacts] holds the built modules and their binary dependencies, as bytes in
 * memory, which is what a run needs; a build that wrote them to disk lists their directories in [modulePath], which any
 * other leaves empty. [workingDirectory] is the workspace folder that owns them. [compiled] is the text of each source
 * file of the built modules exactly as compiled, by its canonical file, which a debugger matches to
 * the editor's text once the file is edited. [id] is the build's ID, which is that of the compiler queue job that ran
 * it, as the trace and the logs give it.
 */
data class XdkBuildResult(
    val succeeded: Boolean,
    val cancelled: Boolean,
    val modules: List<XdkBuiltModule>,
    val diagnostics: List<Diagnostic>,
    val modulePath: List<String>,
    val workingDirectory: String,
    val compiled: Map<File, String> = emptyMap(),
    val id: Long? = null,
    val artifacts: List<XdkDependency> = emptyList(),
    /** What was done before the compile, for people to read ([org.xvm.lsp.protocol.BuildResponse.notes]). */
    val notes: List<String> = emptyList(),
)

/** What an embedded build keeps of one module from the closure compile. */
internal class XdkBuildModule(
    val module: XdkSourceModule,
    /** Present only when the module compiled. */
    val artifact: XdkDependency?,
    val diagnostics: List<Diagnostic>,
    val skipped: Boolean,
    val reused: Boolean,
    /** SHA-256 of each source document's text, by URI, exactly as compiled. */
    val sources: Map<String, String>,
    /** Each source file's text, by its canonical file, exactly as compiled. */
    val texts: Map<File, String>,
    /** Revision of every module this one was compiled against, by name. */
    val dependencies: Map<String, String>,
) {
    /** The module's outcome, with [file], the .xtc file that the build wrote, if it wrote one. */
    fun built(file: File?): XdkBuiltModule =
        XdkBuiltModule(
            module.name,
            module.uri,
            succeeded = artifact != null,
            skipped = skipped,
            artifact = file?.path?.takeIf { artifact != null },
            reused = reused,
            revision = artifact?.revision,
        )
}

/**
 * Where the embedded build of the workspace folder [folder] keeps its files, apart from Gradle's outputs: the one place
 * that names them. [lib] holds the modules it compiled, [dependencies] the binary dependencies they compiled against,
 * [manifest] their sources, and [xunit] the files of a test run.
 */
internal class XdkBuildOutput(
    folder: File,
) {
    val root = File(folder, "build/xtc/embedded")
    val lib = File(root, "lib")
    val dependencies = File(root, "dependencies")
    val manifest = File(root, "manifest.json")
    val xunit = File(root, "xunit")

    /** The module path that runs the build's modules: [lib] and [dependencies]. */
    val modulePath: List<String> get() = listOf(lib.path, dependencies.path)

    /** The file of the module named [module] in [lib], or in [dependencies] for a binary one. */
    fun artifact(
        module: String,
        directory: File = lib,
    ) = File(directory, module.substringBefore('.') + ".xtc")
}

/**
 * Embedded build output: what one closure compile of a captured source snapshot produced, kept in memory for a run
 * ([compiled]), or also written ([write]) into the owning workspace folder's [XdkBuildOutput]: the modules into its
 * `lib`, the binary dependencies they compiled against into its `dependencies`, and a source manifest. A module that
 * did not compile has no artifact there, so an earlier one is never run in its place.
 */
internal object XdkBuild {
    /** What the compile produced, in memory only. */
    fun compiled(
        modules: List<XdkBuildModule>,
        binaries: XdkDependencies,
        folder: File,
    ): XdkBuildResult =
        XdkBuildResult(
            succeeded = modules.all { it.artifact != null },
            cancelled = false,
            modules = modules.map { it.built(null) },
            diagnostics = modules.flatMap { it.diagnostics },
            modulePath = emptyList(),
            workingDirectory = folder.path,
            compiled = modules.flatMap { it.texts.entries }.associate { it.key to it.value },
            artifacts = modules.mapNotNull { it.artifact } + binaries.modules.values,
        )

    /**
     * What the compile produced, written to the workspace folder's embedded build output too, for a build that is asked to
     * write; an [IOException] when a file there cannot be written or removed.
     */
    fun write(
        modules: List<XdkBuildModule>,
        binaries: XdkDependencies,
        folder: File,
    ): XdkBuildResult {
        val output = XdkBuildOutput(folder)
        // A failed source deletes its file, so even those names must be distinct.
        checkNames(output, output.lib, modules.map { it.module.name })
        checkNames(output, output.dependencies, binaries.modules.keys)
        output.lib.mkdirs()
        output.dependencies.mkdirs()
        binaries.modules.values.forEach {
            output.artifact(it.module, output.dependencies).writeBytes(it.bytes())
        }
        val built =
            modules.map { outcome ->
                val file = output.artifact(outcome.module.name)
                outcome.artifact?.let { file.writeBytes(it.bytes()) } ?: Files.deleteIfExists(file.toPath())
                outcome.built(file)
            }
        output.manifest.writeText(manifest(modules, built))
        return compiled(modules, binaries, folder).copy(modules = built, modulePath = output.modulePath)
    }

    /** Check each output directory before writing either of them or replacing the manifest. */
    private fun checkNames(
        output: XdkBuildOutput,
        directory: File,
        modules: Collection<String>,
    ) {
        val owners = mutableMapOf<String, String>()
        for (module in modules) {
            val file = output.artifact(module, directory)
            val name = Normalizer.normalize(file.name, Normalizer.Form.NFC)
            val key = Normalizer.normalize(name.lowercase().uppercase(), Normalizer.Form.NFC)
            val earlier = owners.putIfAbsent(key, module)
            if (earlier != null) {
                throw IOException("Modules $earlier and $module would both use the output file $file")
            }
        }
    }

    /** A cancelled build writes nothing. */
    fun cancelled(folder: File): XdkBuildResult =
        XdkBuildResult(
            succeeded = false,
            cancelled = true,
            modules = emptyList(),
            diagnostics = emptyList(),
            modulePath = emptyList(),
            workingDirectory = folder.path,
        )

    /** A build that cannot start, e.g. because the source graph is misconfigured, reports why. */
    fun failed(
        folder: File,
        diagnostic: Diagnostic,
    ): XdkBuildResult = cancelled(folder).copy(cancelled = false, diagnostics = listOf(diagnostic))

    fun sha256(text: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))

    private fun manifest(
        modules: List<XdkBuildModule>,
        built: List<XdkBuiltModule>,
    ): String =
        GsonBuilder().setPrettyPrinting().create().toJson(
            mapOf(
                "modules" to
                    modules.zip(built).map { (outcome, module) ->
                        linkedMapOf(
                            "name" to module.name,
                            "uri" to module.uri,
                            "succeeded" to module.succeeded,
                            "reused" to module.reused,
                            "revision" to module.revision,
                            "sources" to outcome.sources.toSortedMap(),
                            "dependencies" to outcome.dependencies.toSortedMap(),
                        )
                    },
            ),
        )
}

/** The tests of the source module [module], whose root is [uri]. */
data class XdkModuleTests(
    val module: String,
    val uri: String,
    val tests: XdkTest,
)
