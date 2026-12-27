package org.xvm.lsp.mcp

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.server.OpenFile
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.attribute.FileTime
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
        // the server knows what was there as it started, from its own walk; what was written since, as by the agent just
        // before its first call, the editor's watcher may not have said yet
        lookedAt(FileTime.fromMillis(ManagementFactory.getRuntimeMXBean().startTime))
    }

    override fun changed(changes: List<FileEvent>) {
        changes.filter { it.type != FileChangeType.Deleted }.mapNotNullTo(changed) { XdkSources.file(it.uri) }
    }

    override fun awaitReload() {
        val since = TimeSource.Monotonic.markNow()
        while (changed.isNotEmpty()) {
            val open = editors.openFiles()
            changed.removeIf { file -> open[file]?.let { behind(file, it) } != true || since.elapsedNow() > reloadLimit }
            if (changed.isNotEmpty()) Thread.sleep(POLL.inWholeMilliseconds)
        }
    }

    /**
     * Whether the editor has yet to read [file] again: it is neither the text there nor what the editor itself saved. The
     * same text written again by another, as when the agent takes an edit back, is not what the editor saved.
     */
    private fun behind(
        file: File,
        open: OpenFile,
    ): Boolean {
        if (!file.isFile) return false
        val lines = XdkSources.read(file).lines()
        val isSaved = lines == open.saved.lines() && Files.getLastModifiedTime(file.toPath()) == open.written
        return lines != open.text.lines() && !isSaved
    }

    /** An editor's text may have its own line breaks, as IntelliJ's has only LF, which is no change of the file. */
    override fun unsaved(): Set<File> =
        editors
            .openFiles()
            .filter { (file, open) -> !file.isFile || XdkSources.read(file).lines() != open.text.lines() }
            .keys

    /** The server is the editor's, which goes on. */
    override fun close() = Unit

    private companion object {
        /** How often [awaitReload] looks whether the editor has reloaded a file. */
        val POLL = 20.milliseconds
    }
}
