package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.ClientInfo
import org.eclipse.lsp4j.CodeActionCapabilities
import org.eclipse.lsp4j.CodeActionKind
import org.eclipse.lsp4j.CodeActionKindCapabilities
import org.eclipse.lsp4j.CodeActionLiteralSupportCapabilities
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticCapabilities
import org.eclipse.lsp4j.DidChangeWatchedFilesParams
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.DocumentDiagnosticParams
import org.eclipse.lsp4j.DocumentSymbolCapabilities
import org.eclipse.lsp4j.FileEvent
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.MessageActionItem
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.PublishDiagnosticsCapabilities
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.ResourceOperationKind
import org.eclipse.lsp4j.ShowMessageRequestParams
import org.eclipse.lsp4j.SymbolKind
import org.eclipse.lsp4j.SymbolKindCapabilities
import org.eclipse.lsp4j.TextDocumentClientCapabilities
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.WorkspaceClientCapabilities
import org.eclipse.lsp4j.WorkspaceDiagnosticParams
import org.eclipse.lsp4j.WorkspaceDiagnosticReport
import org.eclipse.lsp4j.WorkspaceEditCapabilities
import org.eclipse.lsp4j.WorkspaceFolder
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.TestEventParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The workspace that the tools work on: its [folders], and the language server over them, in this process, which the
 * tools ask ([server]): the MCP server's own ([OwnWorkspace]), or an editor's ([EditorWorkspace]).
 *
 * An agent changes the files on disk, with its host's own tools, and no watcher reports it, or none in time. So a tool
 * asks the server through [current], which first looks at the disk and tells the server what changed since the look
 * before, as a watcher would have ([FileSnapshot]).
 */
internal abstract class McpWorkspace : AutoCloseable {
    abstract val folders: List<File>

    /** The language server, once it is initialized over [folders]. */
    abstract val server: CompletableFuture<XtcLanguageServer>

    /** The client that hears of the runs that a tool starts. */
    val client = RecordingClient()

    private val started = System.nanoTime()

    /** The files in [folders] as the last look found them; under this object's lock. */
    private var seen = FileSnapshot()

    /** Held while a tool edits the workspace's files ([editing]). */
    private val edits = ReentrantLock()

    /** How long since the workspace was made, which its start began with. */
    fun elapsed(): Duration = (System.nanoTime() - started).nanoseconds

    /**
     * The language server, once it has been told what changed on disk since the last look ([FileSnapshot]), and has
     * applied it: a tool that asks it next sees the files as they are now.
     */
    fun current(): CompletableFuture<XtcLanguageServer> =
        server.thenCompose { server ->
            if (look(server)) server.discoveryIdle().thenApply { server } else CompletableFuture.completedFuture(server)
        }

    /**
     * The language server, once it has been told of [written], files that a tool wrote, and of what else changed on disk
     * since the last look, and has applied it all. A look alone could miss a write: one in the same tick of the
     * filesystem's timestamps as the look before, at the same size ([FileSnapshot]), as a rename's to a name as long.
     */
    fun wrote(written: List<FileEvent>): CompletableFuture<XtcLanguageServer> =
        server.thenCompose { server ->
            look(server, written)
            server.discoveryIdle().thenApply { server }
        }

    /**
     * [action]'s answer, made while no other tool edits the workspace's files, so that one edit is read and written
     * whole before the next is made. A call that waits for another's edit ends with its interrupt, as on its cancel.
     */
    fun <T> editing(action: () -> T): T {
        edits.lockInterruptibly()
        try {
            return action()
        } finally {
            edits.unlock()
        }
    }

    /**
     * [action]'s answer, asked of [server] with the document at [uri] open in it with [text], its file's, once the
     * server has compiled its module, as an editor has open the document in which its user renames: a rename's proof
     * starts from the compile of the document's module, which a document that no editor opened does not have. The
     * document is closed again after [action], unless an editor opened it meanwhile, and the server reads its file from
     * the disk again.
     */
    open fun <T> withOpen(
        server: XtcLanguageServer,
        uri: String,
        text: String,
        action: () -> T,
    ): T {
        val documents = server.textDocumentService
        val document = TextDocumentIdentifier(uri)
        documents.didOpen(DidOpenTextDocumentParams(TextDocumentItem(uri, LANGUAGE, TOOL_VERSION, text)))
        try {
            // the document's diagnostics come once its module has compiled
            documents.diagnostic(DocumentDiagnosticParams(document)).answer()
            return action()
        } finally {
            server.closeDocument(uri, TOOL_VERSION)
        }
    }

    /**
     * Looks at the disk for what changed in [folders] since the last look, and tells [server] of it, and of [written] too;
     * whether anything changed. The lock holds until the server is told, so that a tool called meanwhile, whose look finds
     * nothing more, does not go on ahead of that.
     */
    @Synchronized
    private fun look(
        server: XtcLanguageServer,
        written: List<FileEvent> = emptyList(),
    ): Boolean {
        // what the look found first, as a file that a move created is created, not changed
        val changes = (look() + written).distinctBy(FileEvent::getUri)
        if (changes.isEmpty()) return false
        server.workspaceService.didChangeWatchedFiles(DidChangeWatchedFilesParams(changes))
        changed(changes)
        return true
    }

    /** Looks at the disk, and says what changed in [folders] since the last look, all that is there for the first. */
    @Synchronized
    protected fun look(): List<FileEvent> {
        val now = FileSnapshot.of(folders)
        return seen.changes(now).also { seen = now }
    }

    /** The server has been told of [changes] on disk. */
    protected open fun changed(changes: List<FileEvent>) = Unit

    /** Waits until an editor has read again its open files that changed on disk, which the server answers for as the editor has them. */
    open fun awaitReload() = Unit

    /** The files of which an editor has text that is not on disk, which an edit of the file would lose. */
    open fun unsaved(): Set<File> = emptySet()

    companion object {
        /** The language of Ecstasy's documents, as the editors open them. */
        private const val LANGUAGE = "xtc"

        /** The version of a document that a tool opened, which no editor's has: theirs count up from 0 or 1. */
        private const val TOOL_VERSION = -1
    }
}

/**
 * The workspace of the MCP server as a process of its own: an [XtcLanguageServer] over [folders], whose adapter
 * [adapter] makes, connected to [client] and initialized as an editor initializes it, so that the tools get the answers
 * that the editors get.
 *
 * It starts in the background, on a thread of its own, so that the MCP server answers its client at once, before the
 * compiler has loaded or the folders have been walked; [server] completes once it is initialized. The workspace's
 * diagnostics are then pulled once ([firstDiagnostics]), as an editor pulls them once it is initialized, so that the
 * first tool that needs them finds the workspace compiled.
 *
 * The client declares only what it can do. It pulls diagnostics, for the workspace as for a document, and asks for no
 * configuration, progress, file watchers or refreshes, which an agent has no use for. The first look at the disk is
 * before the server walks the folders, so that nothing changed during the walk is missed.
 */
internal class OwnWorkspace(
    override val folders: List<File>,
    adapter: () -> Adapter,
) : McpWorkspace() {
    override val server: CompletableFuture<XtcLanguageServer> =
        CompletableFuture.supplyAsync({ start(adapter) }) { Thread.ofVirtual().name("xtc-mcp-start").start(it) }

    /** The workspace's first diagnostics pull, which [close] cancels. */
    private val pull: CompletableFuture<WorkspaceDiagnosticReport> =
        server.thenCompose { it.workspaceDiagnostics(WorkspaceDiagnosticParams(emptyList())) }

    /**
     * The workspace's first diagnostics, which are pulled once the server is initialized. They fail as its start fails,
     * which [close] logs, and are cancelled as [close] stops the server, which is no failure either.
     */
    val firstDiagnostics: CompletableFuture<WorkspaceDiagnosticReport> =
        pull.whenComplete { report, failure ->
            when {
                failure == null ->
                    logger.info(
                        "the workspace's first diagnostics, after {}: {} documents, {} problems",
                        elapsed(),
                        report.items.size,
                        report.items.sumOf { it.map({ full -> full.items.size }, { 0 }) },
                    )

                server.isCompletedExceptionally || pull.isCancelled -> Unit

                else -> logger.warn("the workspace's first diagnostics failed", failure)
            }
        }

    private fun start(adapter: () -> Adapter): XtcLanguageServer {
        val server = XtcLanguageServer(adapter())
        try {
            // the first look, before the server walks the folders
            look()
            server.connect(client)
            server.initialize(initializeParams(folders)).join()
            server.initialized(InitializedParams())
        } catch (failure: Throwable) {
            server.close()
            throw failure
        }
        logger.info("the language server is ready over {}, after {}", folders, elapsed())
        return server
    }

    /**
     * Stops the language server. The first diagnostics, if they are still pulled, are cancelled, and a start that still
     * runs is waited for, up to [START_LIMIT], so that its server is stopped too.
     */
    override fun close() {
        pull.cancel(false)
        val running =
            try {
                server.get(START_LIMIT.inWholeMilliseconds, MILLISECONDS)
            } catch (failure: ExecutionException) {
                logger.warn("the language server could not start", failure.cause)
                null
            } catch (late: TimeoutException) {
                logger.warn("the language server still starts after {}, and is left to the end of the process", START_LIMIT)
                null
            }
        running?.shutdown()
    }

    private companion object {
        /** The kinds of code actions that xtc_fix lists: all of LSP's. */
        val CODE_ACTION_KINDS =
            listOf(
                CodeActionKind.QuickFix,
                CodeActionKind.Refactor,
                CodeActionKind.RefactorExtract,
                CodeActionKind.RefactorInline,
                CodeActionKind.RefactorRewrite,
                CodeActionKind.Source,
                CodeActionKind.SourceOrganizeImports,
            )

        /** How long [close] waits for a start that still runs. */
        val START_LIMIT = 30.seconds

        val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.OwnWorkspace")

        fun initializeParams(folders: List<File>): InitializeParams =
            InitializeParams().apply {
                clientInfo = ClientInfo(CLIENT_NAME)
                // how a note of the server, such as one of modules outside the workspace that a rename leaves as they
                // are, says to include them: an editor's settings name them, the MCP server's command line does here
                initializationOptions = JsonObject().apply { addProperty("xtcAddConsumers", ADD_CONSUMERS) }
                workspaceFolders = folders.map { WorkspaceFolder(it.toURI().toString(), it.name) }
                capabilities =
                    ClientCapabilities().apply {
                        // xtc_rename and xtc_fix apply the server's edits as an editor does: versioned document changes,
                        // with the files and folders they move
                        workspace =
                            WorkspaceClientCapabilities().apply {
                                workspaceEdit =
                                    WorkspaceEditCapabilities().apply {
                                        documentChanges = true
                                        resourceOperations = listOf(ResourceOperationKind.Rename)
                                    }
                            }
                        textDocument =
                            TextDocumentClientCapabilities().apply {
                                // xtc_fix lists the code actions, each with its edit, of every kind
                                codeAction =
                                    CodeActionCapabilities().apply {
                                        codeActionLiteralSupport =
                                            CodeActionLiteralSupportCapabilities(CodeActionKindCapabilities(CODE_ACTION_KINDS))
                                        isPreferredSupport = true
                                    }
                                diagnostic = DiagnosticCapabilities().apply { relatedDocumentSupport = true }
                                // xtc_outline shows a tree, and every kind as it is
                                documentSymbol =
                                    DocumentSymbolCapabilities().apply {
                                        hierarchicalDocumentSymbolSupport = true
                                        symbolKind = SymbolKindCapabilities(SymbolKind.entries)
                                    }
                                publishDiagnostics = PublishDiagnosticsCapabilities().apply { relatedInformation = true }
                            }
                    }
            }
    }
}

/** How the language server's notes say to include modules outside the workspace: `xtcAddConsumers`. */
private const val ADD_CONSUMERS = "add their folders to the MCP server's command line"

/** The name by which the in-process language server knows the MCP server, its client. */
internal const val CLIENT_NAME = "Ecstasy MCP server"

/**
 * The client of the in-process language server ([McpWorkspace]). It keeps what the server tells an editor, for the tools
 * to read: the diagnostics that it publishes, which a server publishes only to an adapter without pulls, by document,
 * and the last [MESSAGES] messages that it shows. The reports of a run go to the tool that started it ([runs]). What
 * the server asks, it answers as a user who chooses nothing.
 */
internal class RecordingClient : XtcClientProtocol {
    val runs = Runs()

    private val diagnostics = ConcurrentHashMap<String, List<Diagnostic>>()

    /** The messages shown, oldest first; under its own lock. */
    private val messages = ArrayDeque<MessageParams>()

    /** The documents' last published diagnostics, by URI; a document without problems has none. */
    fun diagnostics(): Map<String, List<Diagnostic>> = diagnostics.toMap()

    /** The last [MESSAGES] messages shown, oldest first. */
    fun messages(): List<MessageParams> = synchronized(messages) { messages.toList() }

    override fun publishDiagnostics(params: PublishDiagnosticsParams) {
        if (params.diagnostics.isEmpty()) diagnostics.remove(params.uri) else diagnostics[params.uri] = params.diagnostics
    }

    override fun showMessage(params: MessageParams) = shown(params)

    override fun showMessageRequest(params: ShowMessageRequestParams): CompletableFuture<MessageActionItem?> {
        shown(params)
        return CompletableFuture.completedFuture(null)
    }

    override fun logMessage(params: MessageParams) = logger.debug("the language server logs: {}", params.message)

    override fun telemetryEvent(event: Any?) = Unit

    override fun runOutput(params: RunOutputParams) = runs.output(params)

    override fun runExited(params: RunExitedParams) = runs.exited(params)

    override fun testEvent(params: TestEventParams) = runs.tested(params)

    private fun shown(params: MessageParams) {
        logger.info("the language server shows: {}", params.message)
        synchronized(messages) {
            messages.addLast(params)
            if (messages.size > MESSAGES) messages.removeFirst()
        }
    }

    private companion object {
        /** How many of the messages shown are kept. */
        const val MESSAGES = 100

        val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.RecordingClient")
    }
}
