package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.ClientInfo
import org.eclipse.lsp4j.CodeActionCapabilities
import org.eclipse.lsp4j.CodeActionKindCapabilities
import org.eclipse.lsp4j.CodeActionLiteralSupportCapabilities
import org.eclipse.lsp4j.DiagnosticCapabilities
import org.eclipse.lsp4j.DidChangeWatchedFilesParams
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
import org.xvm.debug.XtcDebugServer
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.TestEventParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.run.RunWorkerProcess
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File
import java.nio.file.attribute.FileTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The workspace that the tools work on: an [XtcLanguageServer] over [folders], in this process, whose adapter [adapter]
 * makes, initialized as an editor initializes it, so that the tools get the answers that the editors get.
 *
 * It starts in the background, on a thread of its own, so that the MCP server answers its client at once, before the
 * compiler has loaded or the folders have been walked; [server] completes once it is initialized. The workspace's
 * diagnostics are then pulled once ([firstDiagnostics]), as an editor pulls them once it is initialized, so that the
 * first tool that needs them finds the workspace compiled.
 *
 * The client declares only what it can do. It pulls diagnostics, for the workspace as for a document, and asks for no
 * configuration, progress, file watchers or refreshes, which an agent has no use for.
 *
 * An agent changes the files on disk, with its host's own tools, and no watcher reports it. So a tool asks the server
 * through [current], which first looks at the disk and tells the server what changed since the look before, as a watcher
 * would have ([FileSnapshot]). The first look is before the server walks the folders, so that nothing changed during the
 * walk is missed.
 */
internal class McpWorkspace(
    val folders: List<File>,
    /** The limits of the processes that run the workspace's programs; a test lifts them. */
    private val workerLimits: RunWorkerProcess.Limits = RunWorkerProcess.Limits(),
    /** The limits of the programs' debug sessions; a test lifts them too. */
    debugLimits: XtcDebugServer.Limits = XtcDebugServer.Limits(console = EVALUATION_LIMIT),
    adapter: () -> Adapter,
) : AutoCloseable {
    private val started = TimeSource.Monotonic.markNow()

    /** The files in [folders] as the last look found them; under this object's lock. */
    private var seen = FileSnapshot()

    /** The runs that the tools started, of which the language server reports to its client. */
    val runs = Runs()

    /** The programs that the tools debug. */
    val debugged = Debugged(debugLimits)

    /** How long a call waits for the end of a program that it stops: longer than the server gives it before it ends its process. */
    val stopLimit: Duration = workerLimits.stop + 10.seconds

    /** Held while a tool edits the workspace's files ([editing]). */
    private val edits = ReentrantLock()

    /** The language server, once it is initialized over [folders]; a start that fails is logged. */
    val server: CompletableFuture<XtcLanguageServer> =
        CompletableFuture
            .supplyAsync({ start(adapter) }) { Thread.ofVirtual().name("xtc-mcp-start").start(it) }
            .whenComplete { _, failure -> if (failure != null) logger.warn("the language server could not start", failure.cause) }

    /** The workspace's first diagnostics pull, which does not start once [close] has cancelled it. */
    private val pull: CompletableFuture<WorkspaceDiagnosticReport> =
        server.thenCompose { it.workspaceDiagnostics(WorkspaceDiagnosticParams(emptyList())) }

    /**
     * The workspace's first diagnostics, which are pulled once the server is initialized. They fail as its start fails,
     * which is logged there, as an edit overtakes them, and as [close] stops the server, none of which is a failure of theirs.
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

                failure.overtaken() -> logger.info("an edit overtook the workspace's first diagnostics, after {}", elapsed())

                else -> logger.warn("the workspace's first diagnostics failed", failure)
            }
        }

    /** How long since the workspace was made, which its start began with. */
    fun elapsed(): Duration = started.elapsedNow()

    /**
     * The language server, once it has been told what changed on disk since the last look ([FileSnapshot]), and has
     * applied it: a tool that asks it next sees the files as they are now.
     */
    fun current(): CompletableFuture<XtcLanguageServer> =
        server.thenCompose { server ->
            look(server)
            server.discoveryIdle().thenApply { server }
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

    /** The last look at the disk, which the server has been told of: what it answers next is of these files, or of later ones. */
    @Synchronized
    fun known(): FileSnapshot = seen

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
     * Looks at the disk for what changed in [folders] since the last look, and tells [server] of it, and of [written] too.
     * The lock holds until the server is told, so that a tool called meanwhile, whose look finds nothing more, does not go
     * on ahead of that; a change that it could not be told of is found again by the next look.
     */
    @Synchronized
    private fun look(
        server: XtcLanguageServer,
        written: List<FileEvent> = emptyList(),
    ) {
        val now = FileSnapshot.of(folders)
        // what the look found first, as a file that a move created is created, not changed
        val changes = (seen.changes(now) + written).distinctBy(FileEvent::getUri)
        if (changes.isNotEmpty()) server.workspaceService.didChangeWatchedFiles(DidChangeWatchedFilesParams(changes))
        seen = now
    }

    /** Looks at the disk, and says what changed in [folders] since the last look, all that is there for the first. */
    @Synchronized
    protected fun look(): List<FileEvent> {
        val now = FileSnapshot.of(folders)
        // what the look found first, as a file that a move created is created, not changed
        val changes = (seen.changes(now) + written).distinctBy(FileEvent::getUri)
        if (changes.isNotEmpty()) {
            server.workspaceService.didChangeWatchedFiles(DidChangeWatchedFilesParams(changes))
            changed(changes)
        }
        seen = now
    }

    /** Takes the files as they are now for those of the last look, but for what was written after [time], if given, which the next one finds. */
    @Synchronized
    protected fun lookedAt(time: FileTime? = null) {
        val now = FileSnapshot.of(folders)
        seen = time?.let(now::unchangedSince) ?: now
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

    /** The workspace's first diagnostics pull, which does not start once [close] has cancelled it. */
    private val pull: CompletableFuture<WorkspaceDiagnosticReport> =
        server.thenCompose { it.workspaceDiagnostics(WorkspaceDiagnosticParams(emptyList())) }

    /**
     * The workspace's first diagnostics, which are pulled once the server is initialized. They fail as its start fails,
     * which [close] logs, as an edit overtakes them, and as [close] stops the server, none of which is a failure of theirs.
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

                failure.overtaken() -> logger.info("an edit overtook the workspace's first diagnostics, after {}", elapsed())

                else -> logger.warn("the workspace's first diagnostics failed", failure)
            }
        }

    private fun start(adapter: () -> Adapter): XtcLanguageServer {
        val made = adapter()
        val server = XtcLanguageServer(made, workerLimits = workerLimits)
        try {
            // else the server would find no module, and no problem
            check(made.healthCheck()) { "the compiler could not be set up" }
            // the first look, before the server walks the folders
            synchronized(this) { seen = FileSnapshot.of(folders) }
            server.connect(ToolsClient(runs))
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
     * Stops the language server, and with it the first diagnostics, if they are still pulled. A start that still runs is
     * waited for, up to [START_LIMIT], so that its server is stopped too; one that takes longer is stopped once it has
     * started, if the process still runs.
     */
    override fun close() {
        pull.cancel(false)
        val running =
            try {
                server.get(START_LIMIT.inWholeMilliseconds, MILLISECONDS)
            } catch (_: ExecutionException) {
                // it could not start, which is logged
                null
            } catch (late: TimeoutException) {
                logger.warn("the language server still starts after {}, and is stopped once it has", START_LIMIT)
                server.thenAccept { it.shutdown() }
                null
            }
        running?.shutdown()
    }

    private companion object {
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
                                            CodeActionLiteralSupportCapabilities(
                                                CodeActionKindCapabilities(XtcLanguageServer.CODE_ACTION_KINDS),
                                            )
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

/** What the tools are called as a client, of the language server and of its debug sessions. */
internal const val CLIENT_NAME = "Ecstasy MCP server"

/** How the language server's notes say to include modules outside the workspace: `xtcAddConsumers`. */
private const val ADD_CONSUMERS = "add their folders to the MCP server's command line"

/**
 * The client of the in-process language server ([McpWorkspace]). What it reports of a run goes to [runs], for the tool
 * that started it, and its messages go to the log. The tools pull the diagnostics, and what the server asks, the client
 * answers as a user who chooses nothing.
 */
private class ToolsClient(
    private val runs: Runs,
) : XtcClientProtocol {
    override fun publishDiagnostics(params: PublishDiagnosticsParams) = Unit

    override fun showMessage(params: MessageParams) = logger.info("the language server shows: {}", params.message)

    override fun showMessageRequest(params: ShowMessageRequestParams): CompletableFuture<MessageActionItem?> {
        showMessage(params)
        return CompletableFuture.completedFuture(null)
    }

    override fun logMessage(params: MessageParams) = logger.debug("the language server logs: {}", params.message)

    override fun telemetryEvent(event: Any?) = Unit

    override fun runOutput(params: RunOutputParams) = runs.output(params)

    override fun runExited(params: RunExitedParams) = runs.exited(params)

    override fun testEvent(params: TestEventParams) = runs.tested(params)

    private companion object {
        val logger = LoggerFactory.getLogger("org.xvm.lsp.mcp.ToolsClient")
    }
}
