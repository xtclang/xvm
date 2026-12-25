package org.xvm.lsp.adapter.xdk

import com.google.gson.GsonBuilder
import org.xvm.lsp.model.Diagnostic
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat

/** One source module's outcome in an embedded build. */
data class XdkBuiltModule(
    val name: String,
    val uri: String,
    val succeeded: Boolean,
    /** A dependency failed, so this module was not compiled. */
    val skipped: Boolean,
    /** The written .xtc file, when the module compiled. */
    val artifact: String?,
    /** An earlier compile of exactly these sources and dependency revisions supplied the artifact. */
    val reused: Boolean = false,
    /** SHA-256 identity of the written artifact. */
    val revision: String? = null,
) {
    /** The module as the logs give it: its name and the start of its artifact's revision, if it has one. */
    val logged: String get() = "$name@${revision?.take(12) ?: "none"}"
}

/**
 * Outcome of compiling source modules to disk. [modulePath] lists the directories that together
 * hold the built modules and their binary dependencies, which is what a run needs, and
 * [workingDirectory] is the workspace folder that owns them. [compiled] is the text of each source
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
)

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
 * Embedded build output: writes what one closure compile of a captured source snapshot produced into the owning
 * workspace folder's [XdkBuildOutput]: the modules into its `lib`, the binary dependencies they compiled against into
 * its `dependencies`, and a source manifest. A module that did not compile has no artifact there, so an earlier one is
 * never run in its place.
 */
internal object XdkBuild {
    fun write(
        modules: List<XdkBuildModule>,
        binaries: XdkDependencies,
        folder: File,
    ): XdkBuildResult {
        val output = XdkBuildOutput(folder)
        output.lib.mkdirs()
        output.dependencies.mkdirs()
        binaries.modules.values.forEach {
            output.artifact(it.module, output.dependencies).writeBytes(it.bytes())
        }
        val built =
            modules.map { outcome ->
                val file = output.artifact(outcome.module.name)
                outcome.artifact?.let { file.writeBytes(it.bytes()) } ?: file.delete()
                XdkBuiltModule(
                    outcome.module.name,
                    outcome.module.uri,
                    succeeded = outcome.artifact != null,
                    skipped = outcome.skipped,
                    artifact = file.path.takeIf { outcome.artifact != null },
                    reused = outcome.reused,
                    revision = outcome.artifact?.revision,
                )
            }
        output.manifest.writeText(manifest(modules, built))
        return XdkBuildResult(
            succeeded = modules.all { it.artifact != null },
            cancelled = false,
            modules = built,
            diagnostics = modules.flatMap { it.diagnostics },
            modulePath = output.modulePath,
            workingDirectory = folder.path,
            compiled = modules.flatMap { it.texts.entries }.associate { it.key to it.value },
        )
    }

    /** A cancelled build writes nothing. */
    fun cancelled(folder: File): XdkBuildResult =
        XdkBuildResult(
            succeeded = false,
            cancelled = true,
            modules = emptyList(),
            diagnostics = emptyList(),
            modulePath = XdkBuildOutput(folder).modulePath,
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
