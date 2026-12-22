package org.xvm.lsp.server

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkLibraryReplacement
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.adapter.xdk.XdkWorkspaceDiscovery
import org.xvm.lsp.protocol.ConfigurationSections
import org.xvm.lsp.protocol.SourceExclusions
import java.io.File
import java.net.URI
import java.net.URISyntaxException

/**
 * Strict editor configuration; absent values preserve the host graph and an empty list clears it.
 */
internal object CompilerConfiguration {
    const val SECTION = ConfigurationSections.COMPILER
    const val INITIALIZATION_KEY = "xtcCompiler"
    private val gson = GsonBuilder().serializeNulls().create()
    private val logger = LoggerFactory.getLogger(CompilerConfiguration::class.java)

    fun initial(options: Any?): JsonElement? = objectValue(options)?.get(INITIALIZATION_KEY)

    fun changed(settings: Any?): JsonElement? = objectValue(objectValue(settings)?.get("xtc"))?.get("compiler")

    /** Explicit presentation and log level (`server`) notifications do not request or replace the compiler graph. */
    fun presentationOnly(settings: Any?): Boolean =
        objectValue(objectValue(settings)?.get("xtc"))?.keySet()?.let { sections ->
            sections.isNotEmpty() &&
                sections.all { it in setOf("formatting", "presentation", "languageService", "server") }
        } == true

    fun automatic(raw: Any?): Boolean = objectValue(raw)?.get("sourceModules")?.isJsonNull == true

    fun buildModel(
        raw: Any?,
        includeExplicit: Boolean = false,
    ): XdkBuildModel? {
        val config = objectValue(raw) ?: return null
        if (!includeExplicit && config["sourceModules"]?.let { !it.isJsonNull } == true) return null
        val models = config["buildModels"]?.takeUnless { it.isJsonNull } ?: return null
        require(models.isJsonArray) { "buildModels must be an array" }
        return models.asJsonArray
            .takeIf { !it.isEmpty }
            ?.let {
                XdkBuildModel.read(
                    it.map { model ->
                        require(model.isJsonObject) { "Build models must be objects" }
                        model.asJsonObject
                    },
                )
            }
    }

    fun modules(
        raw: Any?,
        workspaceUris: List<String>,
        replaceLibraries: Boolean = true,
    ): List<XdkSourceModule>? {
        val config = objectValue(raw) ?: return null
        val entries = config.get("sourceModules") ?: return null
        if (entries.isJsonNull) return null
        require(entries.isJsonArray) { "sourceModules must be an array" }
        return entries.asJsonArray
            .map { entry ->
                require(entry.isJsonObject) { "Each source module must be an object" }
                val module = entry.asJsonObject
                val name = string(module.get("name"), "name")

                fun resolve(value: String): String {
                    val path = URI.create(value)
                    val resolved =
                        if (path.isAbsolute) {
                            path
                        } else {
                            require(workspaceUris.size == 1) {
                                "Relative source/resource URIs require exactly one workspace folder; use file URIs otherwise"
                            }
                            URI.create(workspaceUris.single().trimEnd('/') + "/").resolve(path)
                        }
                    require(resolved.scheme == "file") {
                        "Source and resource roots must use file URIs"
                    }
                    return resolved.toString()
                }
                val uri = resolve(string(module.get("uri"), "uri"))
                val resources =
                    module
                        .get("resourceRoots")
                        ?.takeUnless { it.isJsonNull }
                        ?.let { values ->
                            require(values.isJsonArray) {
                                "resourceRoots must be an array of file URIs"
                            }
                            values.asJsonArray.map { resolve(string(it, "resource root")) }
                        }
                val dependencies =
                    module
                        .get("dependencies")
                        ?.let { values ->
                            require(values.isJsonArray) {
                                "dependencies must be an array of module names"
                            }
                            values.asJsonArray.map { string(it, "dependency") }.toSet()
                        }.orEmpty()
                XdkSourceModule(name, uri, dependencies, resources)
            }.let { XdkLibraryReplacement.apply(it, workspaceUris.mapNotNull(XdkSources::file), replaceLibraries) }
    }

    /**
     * What discovery leaves out beside its own rules ([XdkWorkspaceDiscovery.Exclusions]): the globs of
     * [SourceExclusions.EXCLUDE] and the folders of [SourceExclusions.EXCLUDED_FOLDERS], absolute `file:` URIs. Unlike
     * the source graph, an absent field, or section, is none: each answer of the section says all that it excludes. A
     * field that is not an array of strings is an invalid configuration, as other fields' wrong types are; a folder that
     * is not an absolute file URI, and a glob that does not compile, are logged at WARN and left out.
     */
    fun exclusions(raw: Any?): XdkWorkspaceDiscovery.Exclusions {
        val config = objectValue(raw) ?: return XdkWorkspaceDiscovery.Exclusions.NONE

        fun strings(field: String): List<String> =
            config[field]
                ?.takeUnless { it.isJsonNull }
                ?.let { values ->
                    require(values.isJsonArray && values.asJsonArray.all { it.isJsonPrimitive && it.asJsonPrimitive.isString }) {
                        "$field must be an array of strings"
                    }
                    values.asJsonArray.map { it.asString }
                }.orEmpty()
        val folders =
            strings(SourceExclusions.EXCLUDED_FOLDERS).mapNotNull { uri ->
                excludedFolder(uri).also {
                    if (it == null) logger.warn("Source discovery ignores the excluded folder '{}', which is not an absolute file URI", uri)
                }
            }
        return XdkWorkspaceDiscovery.Exclusions.of(folders, strings(SourceExclusions.EXCLUDE))
    }

    /** The canonical folder that [uri] names, when it is an absolute `file:` URI. */
    private fun excludedFolder(uri: String): File? =
        try {
            URI(uri).takeIf { it.scheme == "file" }?.let { XdkSources.file(uri) }
        } catch (_: URISyntaxException) {
            null
        }

    private fun objectValue(raw: Any?) =
        gson
            .toJsonTree(raw)
            ?.takeUnless { it.isJsonNull }
            ?.let {
                require(it.isJsonObject) { "Compiler configuration must be an object" }
                it.asJsonObject
            }

    private fun string(
        value: JsonElement?,
        field: String,
    ): String {
        require(
            value != null &&
                value.isJsonPrimitive &&
                value.asJsonPrimitive.isString &&
                value.asString.isNotBlank(),
        ) {
            "$field must be a non-blank string"
        }
        return value.asString
    }
}
