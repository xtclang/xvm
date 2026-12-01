package org.xtclang.idea.lsp

import com.intellij.ide.ui.search.SearchableOptionProcessor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The words that find the plugin's settings pages in the Settings dialog's search, as the dialog's index takes them. */
class XtcSettingsSearchWordsTest {
    /** What the contributor adds: each word, with the configurable id it finds and the name its hit shows. */
    private data class Added(
        val word: String,
        val id: String,
        val hit: String?,
        val name: String?,
    )

    private fun added(): List<Added> {
        val added = mutableListOf<Added>()
        XtcSettingsSearchWords().processOptions(
            object : SearchableOptionProcessor() {
                override fun addOptions(
                    text: String,
                    path: String?,
                    hit: String?,
                    configurableId: String,
                    configurableDisplayName: String?,
                    applyStemming: Boolean,
                ) {
                    added += Added(text, configurableId, hit, configurableDisplayName)
                }
            },
        )
        return added
    }

    @Test
    fun `xtc finds every page and lsp the language server's`() {
        val added = added()
        val languageServer = listOf("xtc", "xtc.service", "xtc.service.defaults", "xtc.runtime")
        val everyPage = languageServer + listOf("xtc.compiler", "xtc.build", "xtc.build.pointer")
        assertThat(added.filter { it.word == "xtc" }.map { it.id }).containsExactlyInAnyOrderElementsOf(everyPage)
        assertThat(added.filter { it.word == "lsp" }.map { it.id }).containsExactlyInAnyOrderElementsOf(languageServer)
        assertThat(added.map { it.word }.toSet()).containsExactlyInAnyOrder("xtc", "lsp")
    }

    @Test
    fun `a hit shows the name of the page it finds`() {
        val names = XtcSettingsSearchWords.PAGES.associate { it.id to it.name }
        assertThat(added()).allSatisfy {
            assertThat(it.hit).isEqualTo(names.getValue(it.id))
            assertThat(it.name).isEqualTo(names.getValue(it.id))
        }
    }
}
