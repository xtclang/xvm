package org.xtclang.idea

import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.openapi.fileTypes.PlainSyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import org.jetbrains.plugins.textmate.language.syntax.highlighting.TextMateSyntaxHighlighterFactory

/**
 * Ecstasy's syntax highlighter: TextMate's, of the plugin's grammar, until the plugin unloads.
 *
 * TextMate's tokens are element types that IntelliJ does not register, and only TextMate's editor highlighter can
 * store them. As the plugin unloads, IntelliJ removes its editor highlighter provider before this factory, and gives
 * each open Ecstasy editor a lexer editor highlighter of this factory's highlighter, which cannot store TextMate's
 * tokens: a plugin update reported an internal error for each such editor. Once the plugin unloads, the highlighter is
 * plain text's.
 */
class XtcSyntaxHighlighterFactory : TextMateSyntaxHighlighterFactory() {
    @Volatile
    private var unloading = false

    override fun getSyntaxHighlighter(
        project: Project?,
        virtualFile: VirtualFile?,
    ): SyntaxHighlighter = if (unloading) PlainSyntaxHighlighter() else super.getSyntaxHighlighter(project, virtualFile)

    /** The plugin unloads, and IntelliJ is about to remove its extensions: from now on, plain text's highlighter. */
    fun unload() {
        unloading = true
    }

    /** Tells the registered factory that the plugin unloads, before IntelliJ removes the plugin's extensions. */
    internal class Unloading : DynamicPluginListener {
        override fun beforePluginUnload(
            pluginDescriptor: IdeaPluginDescriptor,
            isUpdate: Boolean,
        ) {
            if (pluginDescriptor.pluginId.idString == PluginPaths.PLUGIN_ID) {
                (SyntaxHighlighterFactory.getLanguageFactory().forLanguage(XtcIntelliJLanguage) as? XtcSyntaxHighlighterFactory)?.unload()
            }
        }
    }
}
