package org.xvm.lsp.server

import org.eclipse.lsp4j.CreateFilesParams
import org.eclipse.lsp4j.DeleteFilesParams
import org.eclipse.lsp4j.DidChangeConfigurationParams
import org.eclipse.lsp4j.DidChangeWatchedFilesParams
import org.eclipse.lsp4j.DidChangeWorkspaceFoldersParams
import org.eclipse.lsp4j.ExecuteCommandParams
import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.eclipse.lsp4j.RenameFilesParams
import org.eclipse.lsp4j.SymbolInformation
import org.eclipse.lsp4j.TextDocumentContentParams
import org.eclipse.lsp4j.TextDocumentContentResult
import org.eclipse.lsp4j.WorkspaceDiagnosticParams
import org.eclipse.lsp4j.WorkspaceDiagnosticReport
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.WorkspaceSymbol
import org.eclipse.lsp4j.WorkspaceSymbolParams
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.services.WorkspaceService
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.xdk.XdkAdapter
import java.util.concurrent.CompletableFuture

/**
 * Workspace service for Ecstasy Language Server. Handles workspace-wide features like symbol search
 * and configuration changes.
 */
class XtcWorkspaceService(
    private val server: XtcLanguageServer,
    private val adapter: Adapter,
) : WorkspaceService {
    companion object {
        private val logger = LoggerFactory.getLogger(XtcWorkspaceService::class.java)

        /** The most file events one log line names; a moved workspace's batch names the rest by their count. */
        private const val LOGGED_EVENTS = 20

        /** Each event's kind and URI, as a log line names them. */
        private fun describe(events: List<FileEvent>): String =
            events.take(LOGGED_EVENTS).joinToString { "${it.type} ${it.uri}" } +
                if (events.size > LOGGED_EVENTS) " and ${events.size - LOGGED_EVENTS} more" else ""
    }

    private val fileChanges = FileChangeSnapshots()

    private val receivedChanges = ReceivedFileChanges()

    override fun textDocumentContent(params: TextDocumentContentParams): CompletableFuture<TextDocumentContentResult> =
        server.readOnlyDocuments.content(params.uri)

    override fun diagnostic(params: WorkspaceDiagnosticParams): CompletableFuture<WorkspaceDiagnosticReport> =
        server.workspaceDiagnostics(params)

    /**
     * LSP: workspace/didChangeConfiguration
     *
     * @see org.eclipse.lsp4j.services.WorkspaceService.didChangeConfiguration
     */
    override fun didChangeConfiguration(params: DidChangeConfigurationParams) {
        logger.info("workspace/didChangeConfiguration: updating editor configuration")
        server.requestLogLevel()
        server.requestFormattingConfig()
        server.refreshPresentation()
        server.changeCompilerConfig(params.settings)
    }

    /**
     * LSP: workspace/didChangeWatchedFiles
     *
     * @see org.eclipse.lsp4j.services.WorkspaceService.didChangeWatchedFiles
     */
    override fun didChangeWatchedFiles(params: DidChangeWatchedFilesParams) {
        val time = System.currentTimeMillis()
        logger.info("workspace/didChangeWatchedFiles: {} changes: {}", params.changes.size, describe(params.changes))
        refreshFiles(params.changes)
        // the rediscovery the changes asked for runs on its own thread, and any compile it submits is queued by its end
        server.discoveryIdle().whenComplete { _, _ -> receivedChanges.received(params.changes.map { it.uri }, time) }
    }

    /**
     * When the server received the latest watched-file event of each file, by URI, in milliseconds since the epoch,
     * once it has acted on it: what it read of the file, it read after that time.
     */
    internal fun receivedFileChanges(): Map<String, Long> = receivedChanges.snapshot()

    override fun willRenameFiles(params: RenameFilesParams): CompletableFuture<WorkspaceEdit?> = server.willRenameFiles(params)

    // Creation/deletion do not justify rewriting references. Post-operation diagnostics reflect
    // the new membership; a pre-operation hook must never modify files speculatively.
    override fun willCreateFiles(params: CreateFilesParams): CompletableFuture<WorkspaceEdit?> = CompletableFuture.completedFuture(null)

    override fun willDeleteFiles(params: DeleteFilesParams): CompletableFuture<WorkspaceEdit?> = CompletableFuture.completedFuture(null)

    override fun didCreateFiles(params: CreateFilesParams): Unit =
        refreshFiles(params.files.map { FileEvent(it.uri, FileChangeType.Created) })

    override fun didDeleteFiles(params: DeleteFilesParams): Unit =
        refreshFiles(params.files.map { FileEvent(it.uri, FileChangeType.Deleted) })

    /** File operations can arrive without watcher notifications, especially after a client edit. */
    override fun didRenameFiles(params: RenameFilesParams) {
        logger.info("workspace/didRenameFiles: {} renames", params.files.size)
        refreshFiles(
            params.files.flatMap {
                listOf(
                    FileEvent(it.oldUri, FileChangeType.Deleted),
                    FileEvent(it.newUri, FileChangeType.Created),
                )
            },
        )
    }

    /** Acts on what [events] say of files: those of the client, and those of files that the server had Gradle make. */
    internal fun refreshFiles(events: List<FileEvent>) {
        val changes = fileChanges.changed(events) { (adapter as? XdkAdapter)?.readOtherwise(it) == true }
        val acted = changes.mapTo(hashSetOf()) { it.uri }
        val unchanged = events.filterNot { it.uri in acted }
        if (unchanged.isNotEmpty()) {
            logger.info(
                "file events of files unchanged since their last report and as the server read them, not acted on: {}",
                describe(unchanged),
            )
        }
        if (changes.isEmpty()) return
        // Resource content changes cannot add/remove source modules. Membership events still
        // rediscover, including directory events that can contain several source files.
        val membership = changes.filter { it.type != FileChangeType.Changed || it.uri.endsWith(".x") }
        if (membership.isNotEmpty()) {
            server.refreshCompilerDiscovery(membership.map { it.uri })
        }
        changes
            .distinctBy { it.uri to it.type }
            .forEach { change ->
                adapter.didChangeWatchedFile(change.uri, change.type.value)
                server.refreshForFile(change.uri)
            }
    }

    override fun didChangeWorkspaceFolders(params: DidChangeWorkspaceFoldersParams) {
        server.changeCompilerWorkspaceFolders(
            params.event.added.map { it.uri },
            params.event.removed.map { it.uri },
        )
    }

    /**
     * LSP: workspace/symbol
     *
     * @see org.eclipse.lsp4j.services.WorkspaceService.symbol
     */
    override fun symbol(params: WorkspaceSymbolParams): CompletableFuture<Either<List<SymbolInformation>, List<WorkspaceSymbol>>> =
        server.workspaceSymbols(params)

    override fun executeCommand(params: ExecuteCommandParams): CompletableFuture<Any> =
        if (params.command == ClientPresentation.OUTSIDE_USES) server.showOutsideUses(params) else server.executeCodeAction(params)

    override fun resolveWorkspaceSymbol(symbol: WorkspaceSymbol): CompletableFuture<WorkspaceSymbol> = server.resolveWorkspaceSymbol(symbol)
}
