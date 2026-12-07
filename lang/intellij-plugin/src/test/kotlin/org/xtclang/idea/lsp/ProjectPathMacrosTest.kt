package org.xtclang.idea.lsp

import com.redhat.devtools.lsp4ij.settings.LanguageServerSettings.LanguageServerDefinitionSettings
import com.redhat.devtools.lsp4ij.settings.ProjectLanguageServerSettings
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.xtclang.idea.LightEditor
import org.xvm.lsp.protocol.SourceModuleConfiguration
import java.nio.file.Path

/**
 * As LSP4IJ loads a project's configuration of a language server, as the project opens, it puts the project's path
 * macros, as `$PROJECT_DIR$`, in place of the project's paths wherever a path starts (redhat-developer/lsp4ij#2384), as
 * in a source module's URI. The plugin reads the configuration with its paths, as LSP4IJ gives it to the server.
 */
class ProjectPathMacrosTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor()

    @Test
    fun `a project graph loaded with path macros is read with its paths, and a rename of its module applies`() {
        val project = editor.fixture.project
        val store = ProjectLanguageServerSettings.getInstance(project)
        val uri =
            Path
                .of(checkNotNull(project.basePath))
                .resolve("App.x")
                .toUri()
                .toString()
        val app = SourceModuleConfiguration("App", uri)
        install(store, """{"xtc":{"compiler":{"sourceModules":[{"name":"App","uri":"$uri"}]}}}""")
        try {
            // as the project opens, or its shared settings file changes
            store.loadState(checkNotNull(store.state))
            assertThat(store.getLanguageServerSettings(CompilerSettings.SERVER_ID)?.configurationContent)
                .contains("\$PROJECT_DIR\$")
                .doesNotContain(uri)
            assertThat(SourceGraphConfiguration.read(CompilerSettings.content(project))).containsExactly(app)
            val renamed = app.copy(name = "Renamed")
            val replaced =
                SourceGraphEdit
                    .capture(project, CompilerSettings.SERVER_ID)
                    .replacement(listOf(app), listOf(renamed))
            assertThat(SourceGraphConfiguration.read(replaced)).containsExactly(renamed)
        } finally {
            // the tests share the light project; an empty configuration clears the stored one
            install(store, "")
        }
    }

    private fun install(
        store: ProjectLanguageServerSettings,
        content: String,
    ) = store.updateSettings(
        CompilerSettings.SERVER_ID,
        LanguageServerDefinitionSettings().apply { configurationContent = content },
    )
}
