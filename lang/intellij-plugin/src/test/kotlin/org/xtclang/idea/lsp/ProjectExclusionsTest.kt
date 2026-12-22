package org.xtclang.idea.lsp

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.runInEdtAndWait
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.ConfigurationItem
import org.eclipse.lsp4j.ConfigurationParams
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.xtclang.idea.LightEditor
import org.xtclang.idea.StubLanguageServer
import org.xvm.lsp.protocol.ConfigurationSections
import org.xvm.lsp.protocol.SourceExclusions
import org.xvm.testing.awaited
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * The project's exclusions in the compiler's section that the plugin's client answers the server with: a module's
 * excluded roots, without those under another, as file URIs, and the IDE's ignored names as globs. Marking a folder
 * Excluded, or unmarking it, tells the server, which walks its sources again. The server is the stub, and the client the
 * plugin's own.
 */
class ProjectExclusionsTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor(StubLanguageServer(client = ::XtcLanguageClient))

    @TempDir
    lateinit var directory: Path

    /** The `xtc.compiler` section that the plugin's client answers the server's `workspace/configuration` request for it with. */
    private fun answered(): JsonObject =
        Gson()
            .toJsonTree(
                editor.server.languageClient
                    .configuration(ConfigurationParams(listOf(ConfigurationItem().apply { section = ConfigurationSections.COMPILER })))
                    .awaited(),
            ).asJsonArray
            .single()
            .asJsonObject

    /** The folders that [compiler], a compiler section, excludes, as real paths. */
    private fun excluded(compiler: JsonObject): List<Path> =
        compiler.getAsJsonArray(SourceExclusions.EXCLUDED_FOLDERS).map { Path.of(URI(it.asString)).toRealPath() }

    /** The compiler sections of the configuration changes that the server has been told of since the first [since]. */
    private fun told(since: Int): List<JsonObject> =
        editor.server.configurationChanges.drop(since).map {
            JsonParser
                .parseString(it)
                .asJsonObject
                .getAsJsonObject("xtc")
                .getAsJsonObject("compiler")
        }

    private fun directory(path: String): VirtualFile =
        checkNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(Files.createDirectories(directory.resolve(path))))

    @Test
    fun `the compiler's section carries a module's excluded roots, and marking or unmarking one tells the server`() {
        editor.openConnected(editor.file(directory, "App.x", "module App {}\n"))
        val root = directory("")
        val generated = directory("generated")
        val vendor = directory("vendor")
        val nested = directory("vendor/nested")
        val paths = listOf(generated, vendor, nested).map { it.toNioPath().toRealPath() }
        assertThat(excluded(answered())).doesNotContainAnyElementsOf(paths)
        // the IDE's ignored names, each as a glob of the name at any depth
        val ignored =
            FileTypeManager
                .getInstance()
                .ignoredFilesList
                .split(';')
                .filter(String::isNotBlank)
        assertThat(ignored).isNotEmpty()
        assertThat(answered().getAsJsonArray(SourceExclusions.EXCLUDE).map { it.asString })
            .containsExactlyElementsOf(ignored.distinct().map { "**/$it" })

        val module = editor.fixture.module
        val changes = editor.server.configurationChanges.size
        runInEdtAndWait {
            ModuleRootModificationUtil.updateModel(module) { model ->
                model.addContentEntry(root).apply { listOf(generated, vendor, nested).forEach { addExcludeFolder(it) } }
            }
        }
        var unmarked = 0
        try {
            editor.await("the server is told of the excluded folders") { told(changes).any { paths[0] in excluded(it) } }
            // vendor/nested is in vendor, which already leaves it out
            assertThat(excluded(told(changes).last())).containsAll(paths.take(2)).doesNotContain(paths[2])
            assertThat(excluded(answered())).containsAll(paths.take(2)).doesNotContain(paths[2])
        } finally {
            unmarked = editor.server.configurationChanges.size
            runInEdtAndWait {
                ModuleRootModificationUtil.updateModel(module) { model ->
                    model.contentEntries.filter { it.file == root }.forEach(model::removeContentEntry)
                }
            }
        }
        editor.await("the server is told that they are not excluded") { told(unmarked).any { paths[0] !in excluded(it) } }
        assertThat(excluded(answered())).doesNotContainAnyElementsOf(paths)
    }
}
