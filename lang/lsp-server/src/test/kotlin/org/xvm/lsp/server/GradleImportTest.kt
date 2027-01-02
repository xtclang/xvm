package org.xvm.lsp.server

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock
import org.xvm.lsp.protocol.ImportGradleParams
import org.xvm.lsp.protocol.MayRunGradleParams
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.testing.awaitAsserted
import org.xvm.testing.awaited
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** The import of a build tree by a real Gradle: a build without the Ecstasy plugin that includes two with its tasks. */
class GradleImportTest {
    @TempDir lateinit var directory: Path

    private val joined: Path get() = directory.resolve(GradleImport.WORKSPACE_MODEL)

    @BeforeEach
    fun builds() {
        useRepositoryGradle(directory)
        directory.resolve("settings.gradle.kts").writeText("includeBuild(\"one\")\nincludeBuild(\"two\")\n")
        listOf("one", "two").forEach { name ->
            val build = directory.resolve(name).createDirectories()
            build.resolve("settings.gradle.kts").writeText("")
            build.resolve("build.gradle.kts").writeText(
                """
                val export = tasks.register("exportXtcLspModel") {
                    val model = file("${GradleImport.MODEL}")
                    val text = file("model.json")
                    inputs.file(text)
                    outputs.file(model)
                    doLast { model.writeText(text.readText()) }
                }
                tasks.register("prepareXtcLspModel") {
                    dependsOn(export)
                    val prepared = file("prepared")
                    doLast { prepared.writeText("") }
                }
                """.trimIndent(),
            )
            build.resolve("model.json").writeText(model(build))
        }
    }

    @Test
    @Tag("slow")
    fun `an import joins the models of all builds that have one, and a failed one leaves the last`() {
        import()
        val model = JsonParser.parseString(joined.readText()).asJsonObject
        assertThat(model["sourceSets"].asJsonArray.map { it.asJsonObject["projectDirectory"].asString })
            .containsExactlyInAnyOrder(uri(directory.resolve("one")), uri(directory.resolve("two")))
        // the outermost build first, where an editor runs Gradle
        assertThat(model["buildRoots"].asJsonArray.map { Path.of(URI(it.asString)) })
            .isEqualTo(listOf("", "one", "two").map { directory.toRealPath().resolve(it) })
        assertThat(directory.resolve("one/prepared")).doesNotExist()

        import(prepare = true)
        assertThat(directory.resolve("one/prepared")).exists()

        val last = joined.readText()
        directory.resolve("two/model.json").writeText("{}")
        assertThatThrownBy { import() }.rootCause().hasMessageContaining("model of two cannot be used")
        directory.resolve("two/build.gradle.kts").writeText("error(\"no such build\")")
        assertThatThrownBy { import() }.rootCause().hasMessageContaining("no such build")
        assertThat(joined).hasContent(last)
    }

    @Test
    @Tag("slow")
    fun `an import configures no task but the export where the plugin says where that is`() {
        // the other has an older plugin, which says nothing of its export
        listOf("one").forEach { name ->
            val script = directory.resolve("$name/build.gradle.kts")
            script.writeText(
                """
                import org.gradle.tooling.provider.model.ToolingModelBuilder
                import org.gradle.tooling.provider.model.ToolingModelBuilderRegistry

                class Export(val rootPath: String) : java.io.Serializable

                abstract class Exports @javax.inject.Inject constructor(registry: ToolingModelBuilderRegistry) {
                    init {
                        registry.register(object : ToolingModelBuilder {
                            override fun canBuild(name: String) = name == "org.xvm.lsp.gradle.ExportTask"
                            override fun buildAll(name: String, project: Project): Any = Export(project.buildTreePath + ":")
                        })
                    }
                }
                objects.newInstance<Exports>()
                tasks.register("runXtc") { error("runXtc was configured") }

                """.trimIndent() + script.readText(),
            )
        }
        directory.resolve("build.gradle.kts").writeText("tasks.register(\"broken\") { error(\"broken was configured\") }")
        assertThat(import()).isNotNull()
        assertThat(JsonParser.parseString(joined.readText()).asJsonObject["sourceSets"].asJsonArray).hasSize(2)
    }

    @Test
    fun `the client is asked about the build that Gradle runs, which a project of it does not name`() {
        val project = directory.resolve("one/app").createDirectories()
        val asked = CompletableFuture<String>()
        val client = client({ asked.complete(it) }) { CompletableFuture.completedFuture(false) }
        GradleRuns({ client }).use { runs ->
            assertThatThrownBy { runs.trusted(uri(project)).awaited() }.rootCause().hasMessageContaining("is not trusted")
            assertThat(Path.of(URI(asked.awaited()))).isEqualTo(project.parent.toRealPath())
        }
        // where Gradle looks for no settings above
        val buildSrc = directory.resolve("buildSrc").createDirectories().toRealPath()
        assertThat(GradleRuns.buildRoot(buildSrc.toFile())).isEqualTo(buildSrc.toFile())
    }

    @Test
    @Tag("slow")
    fun `an import once no build has the plugin leaves a model without modules`() {
        import()
        directory.resolve("settings.gradle.kts").writeText("")
        // as an export by hand leaves it, without the joined one
        directory.resolve(GradleImport.MODEL).writeText(joined.readText())
        joined.deleteExisting()
        assertThat(import()).isEqualTo(joined)
        assertThat(JsonParser.parseString(joined.readText()).asJsonObject["sourceSets"].asJsonArray).isEmpty()
    }

    @Test
    @Tag("slow")
    fun `an import deletes the model of an included build that no longer has the plugin`() {
        import()
        directory.resolve("two/build.gradle.kts").writeText("")
        val own = directory.resolve("two").resolve(GradleImport.WORKSPACE_MODEL).apply { writeText("{}") }
        import()
        assertThat(directory.resolve("two").resolve(GradleImport.MODEL)).doesNotExist()
        assertThat(own).exists()
        assertThat(directory.resolve("one").resolve(GradleImport.MODEL)).exists()
        assertThat(JsonParser.parseString(joined.readText()).asJsonObject["sourceSets"].asJsonArray).hasSize(1)
    }

    @Test
    @Tag("slow")
    fun `a project that is not trusted is not imported, nor one without the plugin`() {
        assertThatThrownBy { import(trusted = false) }.rootCause().hasMessageContaining("is not trusted")
        directory.resolve("settings.gradle.kts").writeText("")
        assertThat(import()).isNull()
        assertThat(joined).doesNotExist()
    }

    @Test
    fun `a second import of a build is refused while one runs, and one may start after a canceled one`() {
        val asked = CopyOnWriteArrayList<CompletableFuture<Boolean>>()
        val client = client { CompletableFuture<Boolean>().also(asked::add) }
        GradleRuns({ client }).use { runs ->
            val imports = GradleImport(runs)
            val params = ImportGradleParams(uri(directory))
            val first = imports.import(params)
            assertThatThrownBy { imports.import(params).awaited() }.rootCause().hasMessageContaining("already running")
            awaitAsserted { assertThat(asked).hasSize(1) }
            first.cancel(true)
            // the client may have been asked just before its answer was waited for
            awaitAsserted { assertThat(asked.single()).isCancelled() }
            assertThat(imports.import(params)).isNotDone()
        }
    }

    private fun import(
        prepare: Boolean = false,
        trusted: Boolean = true,
    ): Path? {
        val client = client { CompletableFuture.completedFuture(trusted) }
        return GradleRuns({ client }).use { GradleImport(it).import(ImportGradleParams(uri(directory), prepare)).awaited() }
    }

    private fun client(
        asked: (String) -> Unit = {},
        allowed: () -> CompletableFuture<Boolean>,
    ): LanguageClient =
        object : XtcClientProtocol, LanguageClient by mock(LanguageClient::class.java) {
            override fun mayRunGradle(params: MayRunGradleParams) = allowed().also { asked(params.root) }

            override fun runOutput(params: RunOutputParams) = Unit

            override fun runExited(params: RunExitedParams) = Unit
        }

    private fun uri(path: Path): String = path.toUri().toString()

    private fun model(build: Path): String {
        val paths = listOf("sourceRoots", "sourceFiles", "moduleRoots", "resourceSourceRoots", "resourceRoots", "modulePath")
        val names = mapOf("projectId" to "${uri(build)}#:", "projectPath" to ":", "sourceSet" to "main", "resourceTask" to ":copy")
        val files = mapOf("projectDirectory" to uri(build), "buildFile" to uri(build.resolve("build.gradle.kts")))
        val entry =
            (names + files).map { (name, value) -> "\"$name\": \"$value\"" } +
                (paths + "projectDependencies").map { "\"$it\": []" }
        return """{"schemaVersion": 1, "sourceSets": [{${entry.joinToString()}}]}"""
    }
}
