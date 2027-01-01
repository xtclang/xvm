package org.xtclang.idea.lsp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project
import java.nio.file.Files
import java.nio.file.Path

/**
 * The roots of the builds that IntelliJ links to a project besides its own directory, such as the Gradle builds it
 * imported, where a build's model reports are. The Gradle plugin's are registered only where the IDE has that plugin
 * (xtc-gradle.xml), so that the plugin needs neither Gradle nor Java in other JetBrains IDEs.
 */
interface BuildRoots {
    fun roots(project: Project): List<String>

    companion object {
        val EP_NAME: ExtensionPointName<BuildRoots> = ExtensionPointName("org.xtclang.idea.buildRoots")
    }
}

/** Aggregate evaluated reports, never source directories guessed from build-script text. */
internal object CompilerWorkspaceModels {
    const val PATH = ".gradle/xtc/lsp-workspace.json"
    private val BUILD_FILES = listOf("settings", "build").flatMap { listOf("$it.gradle.kts", "$it.gradle") }

    fun roots(project: Project): List<Path> =
        (listOfNotNull(project.basePath) + BuildRoots.EP_NAME.extensionList.flatMap { it.roots(project) })
            .map { Path.of(it).toAbsolutePath().normalize() }
            .distinct()
            .sorted()

    /** Those of [roots] with a Gradle build, which an import runs in. */
    fun gradleBuilds(roots: List<Path>): List<Path> = roots.filter { root -> BUILD_FILES.any { Files.isRegularFile(root.resolve(it)) } }

    fun read(roots: List<Path>): JsonObject? {
        val reports =
            roots.mapNotNull { root ->
                listOf(PATH, CompilerBuildModel.PATH)
                    .map(root::resolve)
                    .firstOrNull(Files::isRegularFile)
                    ?.let { CompilerBuildModel.parse(Files.readString(it)) }
            }
        return reports.takeIf { it.isNotEmpty() }?.let(::merge)
    }

    fun merge(reports: List<JsonObject>): JsonObject {
        val entries =
            reports
                .flatMap { it["sourceSets"].asJsonArray.toList() }
                .groupBy { it.asJsonObject["projectId"].asString to it.asJsonObject["sourceSet"].asString }
                .values
                .map { matches ->
                    require(matches.distinct().size == 1) { "Conflicting Gradle source-set ownership" }
                    matches.first()
                }
        return JsonObject().apply {
            addProperty("schemaVersion", 1)
            add("sourceSets", JsonArray().apply { entries.forEach(::add) })
            add(
                "buildRoots",
                JsonArray().apply {
                    reports.flatMap { it["buildRoots"]?.asJsonArray?.toList().orEmpty() }.distinct().forEach(::add)
                },
            )
        }
    }
}
