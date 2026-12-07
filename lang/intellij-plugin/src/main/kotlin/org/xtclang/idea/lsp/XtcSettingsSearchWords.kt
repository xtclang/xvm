package org.xtclang.idea.lsp

import com.intellij.ide.ui.search.SearchableOptionContributor
import com.intellij.ide.ui.search.SearchableOptionProcessor

/**
 * Words that find the plugin's settings pages in the Settings dialog's search, though no page shows them: xtc, the
 * language's file extension, command and short name, finds every page, and lsp the language server's. The searchable
 * options index that a release build of the plugin makes holds only what the pages show.
 */
class XtcSettingsSearchWords : SearchableOptionContributor() {
    override fun processOptions(processor: SearchableOptionProcessor) {
        for ((id, name, words) in PAGES) {
            for (word in words) processor.addOptions(word, null, name, id, name, false)
        }
    }

    /** A settings page of the plugin: its configurable id and name, and the words that find it besides its own. */
    internal data class Page(
        val id: String,
        val name: String,
        val words: List<String>,
    )

    internal companion object {
        /** The pages that set the language server: the Ecstasy node, its two service pages and the server's runtime. */
        private val LANGUAGE_SERVER = setOf("xtc", "xtc.service", "xtc.service.defaults", "xtc.runtime")

        /** Every settings page that plugin.xml declares: the Ecstasy node, the pages under it, and Build's pointer. */
        val PAGES: List<Page> =
            buildList {
                add("xtc" to "Ecstasy")
                EcstasyConfigurable.PAGES.mapTo(this) { it.id to it.name }
                add("xtc.build.pointer" to "Ecstasy")
            }.map { (id, name) -> Page(id, name, if (id in LANGUAGE_SERVER) listOf("xtc", "lsp") else listOf("xtc")) }
    }
}
