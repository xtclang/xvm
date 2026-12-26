package org.xvm.lsp.mcp

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The workspace of an editor whose language server, [editors], the tools ask too, for an agent that works beside the
 * editor: it is compiled already, takes no second process, and answers for the text in the editor, saved or not.
 *
 * The editor owns its documents, and the disk is what it shares with the agent. A tool that edits writes to disk, as the
 * agent's own do, and the editor reloads what it has open, as after any change from elsewhere; so a file with text that
 * the editor has not saved is not edited ([unsaved]). Until the editor has reloaded a file, the server answers for its
 * old text, so a tool waits for that ([awaitReload]), up to [reloadLimit], after which the text counts as unsaved.
 */
internal class EditorWorkspace(
    private val editors: XtcLanguageServer,
    private val reloadLimit: Duration = 5.seconds,
) : McpWorkspace() {
    override val folders: List<File> get() = editors.folders()
    override val server: CompletableFuture<XtcLanguageServer> = CompletableFuture.completedFuture(editors)

    /** The files that changed on disk, of which the editor may have an older text open. */
    private val changed = ConcurrentHashMap.newKeySet<File>()

    init {
        // what is there now the server knows of, from its own walk and the editor's watcher
        look()
    }

    override fun changed(changes: List<FileEvent>) {
        changes.filter { it.type != FileChangeType.Deleted }.mapNotNullTo(changed) { Roots.file(it.uri)?.canonicalFile }
    }

    override fun awaitReload() {
        val since = TimeSource.Monotonic.markNow()
        while (changed.isNotEmpty()) {
            val behind = unsaved()
            changed.removeIf { it !in behind || since.elapsedNow() > reloadLimit }
            if (changed.isNotEmpty()) Thread.sleep(POLL.inWholeMilliseconds)
        }
    }

    /** An editor's text may have its own line breaks, as IntelliJ's has only LF, which is no change of the file. */
    override fun unsaved(): Set<File> =
        editors
            .openFiles()
            .filter { (file, open) -> !file.isFile || XdkSources.read(file).lines() != open.text.lines() }
            .keys

    /** The editor's own open document serves, when it has one. */
    override fun <T> withOpen(
        server: XtcLanguageServer,
        uri: String,
        text: String,
        action: () -> T,
    ): T = if (Roots.file(uri)?.canonicalFile in server.openFiles()) action() else super.withOpen(server, uri, text, action)

    /** The server is the editor's, which goes on. */
    override fun close() = Unit

    private companion object {
        /** How often [awaitReload] looks whether the editor has reloaded a file. */
        val POLL = 20.milliseconds
    }
}
