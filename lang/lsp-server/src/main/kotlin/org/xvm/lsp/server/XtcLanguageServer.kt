package org.xvm.lsp.server

import com.google.gson.Gson
import com.google.gson.JsonPrimitive
import org.eclipse.lsp4j.ApplyWorkspaceEditParams
import org.eclipse.lsp4j.ApplyWorkspaceEditResponse
import org.eclipse.lsp4j.CodeActionOptions
import org.eclipse.lsp4j.CodeLensOptions
import org.eclipse.lsp4j.CompletionOptions
import org.eclipse.lsp4j.ConfigurationItem
import org.eclipse.lsp4j.ConfigurationParams
import org.eclipse.lsp4j.DiagnosticRegistrationOptions
import org.eclipse.lsp4j.DidChangeWatchedFilesRegistrationOptions
import org.eclipse.lsp4j.DocumentLinkOptions
import org.eclipse.lsp4j.DocumentOnTypeFormattingOptions
import org.eclipse.lsp4j.DocumentRangeFormattingOptions
import org.eclipse.lsp4j.ExecuteCommandOptions
import org.eclipse.lsp4j.ExecuteCommandParams
import org.eclipse.lsp4j.FileOperationFilter
import org.eclipse.lsp4j.FileOperationOptions
import org.eclipse.lsp4j.FileOperationPattern
import org.eclipse.lsp4j.FileOperationsServerCapabilities
import org.eclipse.lsp4j.FileOperationsWorkspaceCapabilities
import org.eclipse.lsp4j.FileSystemWatcher
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializeResult
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.InlayHintRegistrationOptions
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.MessageType
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.ReferenceOptions
import org.eclipse.lsp4j.Registration
import org.eclipse.lsp4j.RegistrationParams
import org.eclipse.lsp4j.RenameFilesParams
import org.eclipse.lsp4j.RenameOptions
import org.eclipse.lsp4j.RenameParams
import org.eclipse.lsp4j.SemanticTokensLegend
import org.eclipse.lsp4j.SemanticTokensServerFull
import org.eclipse.lsp4j.SemanticTokensWithRegistrationOptions
import org.eclipse.lsp4j.ServerCapabilities
import org.eclipse.lsp4j.ServerInfo
import org.eclipse.lsp4j.SetTraceParams
import org.eclipse.lsp4j.ShowDocumentParams
import org.eclipse.lsp4j.SignatureHelpOptions
import org.eclipse.lsp4j.SymbolInformation
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.WatchKind
import org.eclipse.lsp4j.WorkDoneProgressCancelParams
import org.eclipse.lsp4j.WorkDoneProgressParams
import org.eclipse.lsp4j.WorkspaceDiagnosticParams
import org.eclipse.lsp4j.WorkspaceDiagnosticReport
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.WorkspaceFoldersOptions
import org.eclipse.lsp4j.WorkspaceServerCapabilities
import org.eclipse.lsp4j.WorkspaceSymbol
import org.eclipse.lsp4j.WorkspaceSymbolOptions
import org.eclipse.lsp4j.WorkspaceSymbolParams
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest
import org.eclipse.lsp4j.services.LanguageClient
import org.eclipse.lsp4j.services.LanguageClientAware
import org.eclipse.lsp4j.services.TextDocumentService
import org.eclipse.lsp4j.services.WorkspaceService
import org.slf4j.LoggerFactory
import org.xvm.debug.XtcDebugClient
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.AdapterCapability
import org.xvm.lsp.adapter.CodeAction
import org.xvm.lsp.adapter.EditorConfig
import org.xvm.lsp.adapter.FormattingConfig
import org.xvm.lsp.adapter.xdk.Found
import org.xvm.lsp.adapter.xdk.SymbolQuery
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.XdkCompiledCode
import org.xvm.lsp.adapter.xdk.XdkDependency
import org.xvm.lsp.adapter.xdk.XdkInstallation
import org.xvm.lsp.adapter.xdk.XdkLibraries
import org.xvm.lsp.adapter.xdk.XdkLibrarySources
import org.xvm.lsp.adapter.xdk.XdkRunSettings
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.adapter.xdk.XdkTypeMembers
import org.xvm.lsp.adapter.xdk.matchRank
import org.xvm.lsp.heap.HeapRoot
import org.xvm.lsp.mcp.AgentTools
import org.xvm.lsp.model.Diagnostic
import org.xvm.lsp.model.SymbolInfo
import org.xvm.lsp.model.toLsp
import org.xvm.lsp.protocol.AgentServerParams
import org.xvm.lsp.protocol.AgentServerResult
import org.xvm.lsp.protocol.AgentToolParams
import org.xvm.lsp.protocol.AgentToolResult
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.ConfigurationSections
import org.xvm.lsp.protocol.ConsumerDiscovery
import org.xvm.lsp.protocol.DebugMessageParams
import org.xvm.lsp.protocol.DebugSessionParams
import org.xvm.lsp.protocol.DebugSessionResponse
import org.xvm.lsp.protocol.DiscoverConsumersParams
import org.xvm.lsp.protocol.GradleProjectsParams
import org.xvm.lsp.protocol.HeapReportParams
import org.xvm.lsp.protocol.HeapReportResponse
import org.xvm.lsp.protocol.ModuleTests
import org.xvm.lsp.protocol.RenameProposal
import org.xvm.lsp.protocol.ReplacedLibrariesParams
import org.xvm.lsp.protocol.RunInputParams
import org.xvm.lsp.protocol.RunLens
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.RunResponse
import org.xvm.lsp.protocol.ServerOptions
import org.xvm.lsp.protocol.ServerProperties
import org.xvm.lsp.protocol.SourceModuleConfiguration
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.XtcProtocol
import org.xvm.lsp.protocol.XtcServerProtocol
import org.xvm.lsp.run.RunWorkerProcess
import org.xvm.lsp.treesitter.SemanticTokenLegend
import org.xvm.lsp.util.AgentWork
import org.xvm.lsp.util.ExecutionTrace
import org.xvm.lsp.util.ProgressLabels
import org.xvm.lsp.util.ServerLogs
import java.io.File
import java.io.IOException
import java.lang.management.ManagementFactory
import java.net.URI
import java.nio.file.Path
import java.util.Properties
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The request that asks whether the server has work in hand, which its own answer leaves out. */
internal const val BUSY = "xtc/busy"

/** How many of the client's [open] requests, by their IDs with their methods, the server is still answering, but [BUSY]. */
internal fun answering(open: Map<Any, String>): Int = open.values.count { it != BUSY }

/**
 * Ecstasy Language Server implementation using LSP4J.
 *
 * ## Implementation Status
 *
 * All LSP methods are wired up to call the adapter and log their invocations. The actual
 * implementation depends on the adapter:
 *
 * - **MockAdapter**: Basic regex-based parsing, most features log "not implemented"
 * - **TreeSitterAdapter**: Syntax-aware features (hover, completion, definition, references,
 *   symbols, folding, highlights)
 * - **XdkAdapter**: Compiler diagnostics and semantic features via the embedding API
 *
 * ## Backend Selection
 *
 * Select backend at build time: `./gradlew :lang:lsp-server:build -Plsp.adapter=treesitter`
 *
 * @see org.xvm.lsp.adapter.Adapter
 * @see org.xvm.lsp.adapter.treesitter.TreeSitterAdapter
 */
@Suppress("LoggingSimilarMessage")
class XtcLanguageServer internal constructor(
    private val adapter: Adapter,
    private val onExit: (Int) -> Unit = {},
    /** Shown to the user once the handshake completes, e.g. that the requested adapter could not start. */
    private val startupWarning: String? = null,
    /** Runs each background workspace walk; tests use it to hold one open. */
    private val rescans: (rescan: () -> Unit) -> Unit = { it() },
    /** The limits of the execution workers that run the server's programs; a test lifts them. */
    workerLimits: RunWorkerProcess.Limits,
    /** How long, in seconds, a workspace diagnostic pull waits at most ([WorkspacePulls]); [PULL_INTERVAL_PROPERTY] sets it. */
    pullSeconds: Long = System.getProperty(PULL_INTERVAL_PROPERTY)?.toLongOrNull() ?: DEFAULT_PULL_INTERVAL_SECONDS,
    /** Reads the XDK that the server's `folderXdk` option names ([FolderXdk]); a test holds it back. */
    private val folderXdkInstallation: (File) -> XdkBuildModel.Xdk = XdkInstallation::read,
    /** Where the bundled XDK was built, as its javatools' build information names it; a test names its own. */
    private val xdkBuild: XdkBuildModel.Build = XdkLibraries.build,
    /** The level of the server's own loggers, which the editor's setting changes; a test has loggers of its own. */
    private val loggers: ServerLoggers = ServerLoggers(),
) : XtcServerProtocol,
    LanguageClientAware,
    AutoCloseable {
    /** A server whose execution workers have their own limits. */
    constructor(
        adapter: Adapter,
        onExit: (Int) -> Unit = {},
        startupWarning: String? = null,
        rescans: (rescan: () -> Unit) -> Unit = { it() },
    ) : this(adapter, onExit, startupWarning, rescans, RunWorkerProcess.Limits())

    private val connectedClient = AtomicReference<LanguageClient?>()

    /**
     * What the client has been told, or is told next, of the XDK of the folders without a Gradle build ([tellFolderXdk]),
     * in the order the server asked: the handshake's messages before those of a folder that joins the window.
     */
    private val folderXdkMessages = AtomicReference<CompletableFuture<Void>>(CompletableFuture.completedFuture(null))

    /** The Gradle project of each source module that the applied build model names, as the client last heard them. */
    private val gradleProjects = AtomicReference<Map<String, String>>(emptyMap())

    /** What the Gradle project of each source module that the applied build model names runs it with. */
    private val runSettings = AtomicReference<Map<String, XdkRunSettings>>(emptyMap())
    private val client: LanguageClient?
        get() = connectedClient.get()

    private val refresh = ClientRefresh { client }
    internal val readOnlyDocuments = ReadOnlyDocuments(adapter)
    internal val clientTrace = ClientTrace { client }

    /** The client's requests the server has received and not yet answered, by their IDs, with their methods. */
    internal val openRequests = ConcurrentHashMap<Any, String>()
    internal val partialResults = PartialResults(client = { client })
    private val embeddedRuns =
        EmbeddedRuns(adapter, { client }, RunWorkerProcess(limits = workerLimits), runSettings = { runSettings.get() }, folders = ::folders)
    private val debugSessions = DebugSessions(embeddedRuns, { client })

    /** Whether the client opens a document that the server names, as `window/showDocument` asks. */
    private val showsDocuments = AtomicBoolean()

    /** The heap report that the server offers with a warning about the heap, which opens in the editor. */
    private val heapReportOffer =
        HeapReportOffer(
            ask = { client?.showMessageRequest(it) },
            report = { dump -> heapReport(HeapReportParams(dump = dump)) },
            show = { uri -> showsDocuments.get() && client?.showDocument(ShowDocumentParams(uri).apply { takeFocus = true }) != null },
        )

    /** The message that the reader handles and the requests not yet answered, as the wire's trace records them. */
    internal val messages = InFlightMessages()

    /**
     * The heap the garbage collections leave in use, the compile queue's waits, the messages that hold the server up and
     * the threads that spin, which the status reports; a message that holds up the reader is shown to the user too, and a
     * warning about the heap comes with the offer of a heap report.
     */
    private val health =
        ServerHealth(
            queue = { (adapter as? XdkAdapter)?.compilerQueueSnapshot() },
            heapWarned = heapReportOffer::warned,
            messages = messages,
            show = ::showWarning,
        )

    /** Counts a request that the server answered, for its activity lines in the log. */
    internal fun answered() = health.answered()

    /** Rescans walk the workspace on disk, so they run here, coalesced, never on the JSON-RPC reader thread. */
    private val discoveryRefresh = CoalescingTask("xtc-discovery") { rescans(::rediscover) }

    /** The walk that discovers the workspace folders added last; workspace-wide requests start after it. */
    @Volatile
    private var folderDiscovery: CompletableFuture<Void> = CompletableFuture.completedFuture(null)

    override fun setTrace(params: SetTraceParams): Unit = clientTrace.configure(params.value)

    /** Negotiated support for versioned edits, resource renames and file-watch registrations. */
    private data class EditCapabilities(
        val versioned: Boolean = false,
        val renameFiles: Boolean = false,
        val fileWatchers: Boolean = false,
        val relativeWatchPatterns: Boolean = false,
        val resourceWatchers: Boolean = false,
    )

    private val clientPresentation = AtomicReference(ClientPresentation())
    internal val presentation: ClientPresentation
        get() = clientPresentation.get()

    private val editCapabilities = AtomicReference(EditCapabilities())
    private val resourceFileWatchers = ResourceFileWatchers()
    private val progress = ConnectionProgress(client = { client })
    private val supportsProgress = AtomicBoolean()
    private val clientReady = CompletableFuture<Void>()
    private val indexing = CompletableFuture<Unit>()

    internal fun <T> observeQuery(
        method: String,
        params: WorkDoneProgressParams?,
        result: CompletableFuture<T>,
        uri: String = "",
    ): CompletableFuture<T> {
        val title =
            when (method) {
                // a navigation waits for its document's analysis, which can wait for the compiler's other work: the
                // progress of one that takes a while says what the compiler does meanwhile
                "textDocument/definition",
                "textDocument/declaration",
                "textDocument/typeDefinition",
                -> "Finding definition"

                "textDocument/implementation" -> "Finding implementations"

                "textDocument/references" -> "Finding references"

                "textDocument/rename",
                "xtc/rename",
                "xtc/renameFiles",
                "workspace/willRenameFiles",
                -> "Checking rename"

                "textDocument/codeAction" -> "Checking code actions"

                "workspace/diagnostic" -> "Checking workspace"

                else -> null
            }
        return if (title != null || params?.workDoneToken != null) {
            val folders = compilerSettings.get().folders
            val subject =
                if (uri.isNotBlank()) {
                    ProgressLabels.source(uri, folders)
                } else {
                    "Workspace: " + folders.take(2).joinToString(", ") { ProgressLabels.source(it) }.ifEmpty { "configured source graph" } +
                        if (folders.size > 2) " (+${folders.size - 2} more)" else ""
                }
            progress.track(title ?: method, params?.workDoneToken, result) {
                val activity = (adapter as? XdkAdapter)?.compilerProgressDescription()
                "$subject · ${activity?.let { "Compiler: $it" } ?: "Checking current source state"}"
            }
        } else {
            result
        }
    }

    override fun cancelProgress(params: WorkDoneProgressCancelParams): Unit = progress.cancel(params.token)

    internal val supportsVersionedEdits: Boolean
        get() = editCapabilities.get().versioned

    internal val supportsFileRenames: Boolean
        get() = editCapabilities.get().renameFiles

    /** Negotiated diagnostic transport and refresh features for this client connection. */
    private data class DiagnosticCapabilities(
        val pull: Boolean = false,
        val related: Boolean = false,
        val refresh: Boolean = false,
    )

    private val diagnosticCapabilities = AtomicReference(DiagnosticCapabilities())
    internal val usesPullDiagnostics: Boolean
        get() = diagnosticCapabilities.get().pull

    internal val supportsRelatedDiagnostics: Boolean
        get() = diagnosticCapabilities.get().related

    /** The workspace's diagnostic pulls, which wait while nothing changed since the last answer, as each reads every source. */
    internal val workspacePulls = WorkspacePulls(pullSeconds.seconds)

    internal fun refreshDiagnostics() {
        workspacePulls.changed()
        refresh.request(ClientRefresh.Feature.DIAGNOSTICS)
    }

    internal fun workspaceDiagnostics(params: WorkspaceDiagnosticParams): CompletableFuture<WorkspaceDiagnosticReport> =
        textDocumentService.workspaceDiagnostics(params)

    private val textDocumentService = XtcTextDocumentService(this, adapter)
    private val workspaceService = XtcWorkspaceService(this, adapter)
    internal val heapReports =
        HeapReports(adapter, ::heapRoots, listOf(adapter, textDocumentService, workspaceService, this), ServerLogs.directory)
    private val shutdownRequested = AtomicBoolean()

    /**
     * One immutable context per configuration request; late replies cannot replace newer settings.
     */
    private data class CompilerSettings(
        val folders: List<String> = emptyList(),
        val canRequest: Boolean = false,
        val revision: Long = 0,
        val closed: Boolean = false,
    )

    /** Response fields the client permits the server to populate lazily through resolve requests. */
    private data class ResolveCapabilities(
        val completionDocumentation: Boolean = false,
        val actionEdit: Boolean = false,
        val lensCommand: Boolean = false,
        val linkTarget: Boolean = false,
        val hintTooltip: Boolean = false,
        val symbolRange: Boolean = false,
    )

    private val documentSynchronization = AtomicReference(DocumentSynchronization())
    internal val synchronization: DocumentSynchronization
        get() = documentSynchronization.get()

    private val resolveCapabilities = AtomicReference(ResolveCapabilities())
    internal val resolvesCompletionDocumentation: Boolean
        get() = resolveCapabilities.get().completionDocumentation

    internal val resolvesCodeActionEdit: Boolean
        get() = resolveCapabilities.get().actionEdit

    internal val resolvesCodeLensCommand: Boolean
        get() = resolveCapabilities.get().lensCommand

    internal val resolvesDocumentLinkTarget: Boolean
        get() = resolveCapabilities.get().linkTarget

    internal val resolvesInlayHintTooltip: Boolean
        get() = resolveCapabilities.get().hintTooltip

    internal val resolvesWorkspaceSymbolRange: Boolean
        get() = resolveCapabilities.get().symbolRange

    internal fun applyEdit(params: ApplyWorkspaceEditParams): CompletableFuture<ApplyWorkspaceEditResponse> {
        val current =
            client?.takeUnless { compilerSettings.get().closed }
                ?: return CompletableFuture.failedFuture(
                    IllegalStateException("Language client disconnected"),
                )
        return current.applyEdit(params)
    }

    internal fun executeCodeAction(params: ExecuteCommandParams): CompletableFuture<Any> = textDocumentService.executeCodeAction(params)

    internal fun workspaceSymbols(
        params: WorkspaceSymbolParams,
    ): CompletableFuture<Either<List<SymbolInformation>, List<WorkspaceSymbol>>> = textDocumentService.workspaceSymbols(params)

    internal fun resolveWorkspaceSymbol(symbol: WorkspaceSymbol): CompletableFuture<WorkspaceSymbol> =
        textDocumentService.resolveWorkspaceSymbol(symbol)

    /** Negotiated semantic-token range, delta and refresh support. */
    private data class TokenCapabilities(
        val range: Boolean = false,
        val delta: Boolean = false,
        val refresh: Boolean = false,
    )

    private val tokenCapabilities = AtomicReference(TokenCapabilities())

    internal fun requireSemanticTokenRequest(delta: Boolean) {
        val options = tokenCapabilities.get()
        if (!(if (delta) options.delta else options.range)) {
            throw ResponseErrorException(
                ResponseError(
                    ResponseErrorCode.MethodNotFound,
                    "Semantic token operation was not negotiated",
                    null,
                ),
            )
        }
    }

    internal fun refreshSemanticFeatures() =
        refresh.request(
            ClientRefresh.Feature.TOKENS,
            ClientRefresh.Feature.INLAYS,
            ClientRefresh.Feature.INLINE_VALUES,
            ClientRefresh.Feature.LENSES,
            ClientRefresh.Feature.FOLDING,
        )

    private val fileOperationCapabilities =
        AtomicReference<FileOperationsWorkspaceCapabilities?>(null)

    internal fun willRenameFiles(params: RenameFilesParams): CompletableFuture<WorkspaceEdit?> =
        if (fileOperationCapabilities.get()?.willRename == true) {
            textDocumentService.renameFiles(params)
        } else {
            CompletableFuture.failedFuture(
                ResponseErrorException(
                    ResponseError(
                        ResponseErrorCode.MethodNotFound,
                        "File rename participation was not negotiated",
                        null,
                    ),
                ),
            )
        }

    private val compilerSettings = AtomicReference(CompilerSettings())

    companion object {
        /** The pull-diagnostics provider identifier the server registers and accepts in diagnostic requests. */
        const val PULL_DIAGNOSTICS_IDENTIFIER = "xtc"

        /**
         * The kinds of the server's code actions, those an action can have, which its parents, refactor and source,
         * are among: quick fixes, the refactorings and the source actions, Organize Imports among them.
         */
        internal val CODE_ACTION_KINDS: List<String> = CodeAction.CodeActionKind.entries.map { it.toLsp() }

        /** Edits during a workspace walk make its result stale; give up after this many walks in a row. */
        private const val MAX_RESCANS = 5

        /** The system property that sets how long, in seconds, a workspace diagnostic pull waits at most ([WorkspacePulls]). */
        internal const val PULL_INTERVAL_PROPERTY = "xtc.lsp.workspacePullSeconds"

        /** Twice a minute: a change that no watcher reports, which only a pull finds, shows within half a minute. */
        private const val DEFAULT_PULL_INTERVAL_SECONDS = 30L

        private val logger = LoggerFactory.getLogger(XtcLanguageServer::class.java)
        private const val SEMANTIC_TOKENS_ENV = "XTC_LSP_SEMANTIC_TOKENS"

        /** The server's name, as the `initialize` result's `serverInfo` gives it and `--version` prints it. */
        internal const val NAME = "Ecstasy Language Server"

        private fun loadBuildInfo(): Properties =
            Properties().apply {
                XtcLanguageServer::class.java.getResourceAsStream("/lsp-version.properties")?.use {
                    load(it)
                }
            }
    }

    private val buildInfo = loadBuildInfo()
    private val version = buildInfo.getProperty("lsp.version", "?")
    private val buildTime = buildInfo.getProperty("lsp.build.time", "?")
    private val commit = buildInfo.getProperty("lsp.commit", "?")
    private val branch = buildInfo.getProperty("lsp.branch", "?")

    /**
     * The commit that the bundled XDK, the compiler and libraries that the server carries, was built at, as its javatools'
     * build information names it; none where it names no hash, as a build outside git does.
     */
    private val xdkCommit = xdkBuild.knownCommit

    /** The XDK of the workspace folders without a Gradle build, which the handshake's `folderXdk` names; none until then. */
    private val folderXdk = AtomicReference(FolderXdk(null, folderXdkInstallation))

    /**
     * Whether the workspace's modules may replace the bundled libraries of their names ([ServerOptions.replaceLibraries]),
     * as the compiler adapter, the only one with a compiler configuration, holds it.
     */
    private fun replacesLibraries(): Boolean = (adapter as XdkAdapter).replacesLibraries()

    private val semanticTokensEnabled =
        (
            System.getProperty(ServerProperties.SEMANTIC_TOKENS)
                ?: System.getenv(SEMANTIC_TOKENS_ENV)
                ?: buildInfo.getProperty("lsp.semanticTokens", "true")
        ).toBoolean()

    /**
     * Editor-provided formatting configuration, received via `workspace/configuration`. This is
     * populated after initialization by [requestFormattingConfig] and updated when the client sends
     * `workspace/didChangeConfiguration`.
     *
     * @see FormattingConfig.resolve
     */
    private val formattingState = EditorFormattingState()
    val editorFormattingConfig: FormattingConfig?
        get() = formattingState.config

    fun refreshPresentation(): Unit = refresh.request(ClientRefresh.Feature.INLAYS, ClientRefresh.Feature.LENSES)

    /** Read the document's setting without retaining a second mutable configuration cache. */
    internal fun referenceCodeLens(uri: String): CompletableFuture<Boolean> {
        val connection = client
        if (!presentation.workspaceConfiguration || connection == null) return CompletableFuture.completedFuture(true)
        val item =
            ConfigurationItem().apply {
                section = ConfigurationSections.CODE_LENS
                scopeUri = uri
            }
        return CompletableFuture
            .supplyAsync { connection.configuration(ConfigurationParams(listOf(item))) }
            .thenCompose { it }
            .orTimeout(10, SECONDS)
            .thenApply { CodeLensSettings.references(it?.firstOrNull()) }
            .exceptionally { failure ->
                logger.warn("Reference CodeLens setting unavailable: {}", failure.message)
                false
            }
    }

    /**
     * Helper to handle LSP requests with consistent logging and async execution: the request's start and its end at
     * DEBUG, its end at INFO when it took [RequestLog.SLOW] or more or failed with an internal error ([RequestLog]).
     *
     * @param method The name of the LSP method (e.g., "textDocument/hover")
     * @param logParams A string describing the input parameters for logging
     * @param logResult A function that returns a string describing the result for logging
     * @param inner Whether the request is a text document query's work, whose own end is the line at INFO: this one's
     *   stays at DEBUG
     * @param block The actual implementation to execute
     */
    fun <R> supplyAsync(
        method: String,
        logParams: String,
        logResult: (R) -> String = { "completed" },
        inner: Boolean = false,
        block: () -> R,
    ): CompletableFuture<R> {
        RequestLog.started(logger, method, logParams)
        val trace = ExecutionTrace.current()
        val agent = AgentWork.current
        return CompletableFuture.supplyAsync {
            val started = TimeSource.Monotonic.markNow()
            val result =
                try {
                    AgentWork.within(agent) { ExecutionTrace.within(trace, block) }
                } catch (failure: Throwable) {
                    RequestLog.ended(logger, method, RequestLog.outcome(failure), started.elapsedNow(), inner = inner)
                    throw failure
                }
            val elapsed = started.elapsedNow()
            RequestLog.ended(logger, method, logResult(result), elapsed, failed = false, inner = inner)
            result
        }
    }

    override fun connect(client: LanguageClient) {
        connectedClient.set(client)
        // read when sent, under one lock, so the last one sent is the current set
        (adapter as? XdkAdapter)?.let { xdk ->
            xdk.onReplacedLibraries {
                CompletableFuture.runAsync {
                    synchronized(connectedClient) {
                        val folders = xdk.gradleFolders()
                        val params = ReplacedLibrariesParams(xdk.replacedLibraries().sorted(), folders.keys.toList(), folders)
                        (this.client as? XtcClientProtocol)?.replacedLibraries(params)
                    }
                }
            }
        }
        logger.info("connect: connected to language client")
    }

    /**
     * Keeps what the applied build model [inputs] says of its modules, nothing without a model: what their Gradle projects
     * run them with, which embedded runs take, and the projects, which the client hears of when they change.
     */
    private fun gradleModel(inputs: XdkBuildModel.Inputs?) {
        runSettings.set(inputs?.runs.orEmpty())
        gradleProjects(inputs?.projects.orEmpty())
    }

    /** Tells the client the Gradle projects of the build model's modules, none without a model, when they change. */
    private fun gradleProjects(projects: Map<String, String>) {
        if (gradleProjects.getAndSet(projects) == projects) return
        // read when sent, under one lock, so the last one sent is the current map
        CompletableFuture.runAsync {
            synchronized(connectedClient) {
                (client as? XtcClientProtocol)?.gradleProjects(GradleProjectsParams(gradleProjects.get()))
            }
        }
    }

    override fun initialize(params: InitializeParams): CompletableFuture<InitializeResult> {
        supportsProgress.set(params.capabilities?.window?.workDoneProgress == true)
        showsDocuments.set(
            params.capabilities
                ?.window
                ?.showDocument
                ?.isSupport == true,
        )
        clientPresentation.set(ClientPresentation.read(params))
        clientTrace.configure(params.trace)
        logServerBanner()
        logWorkspaceFolders(params)
        logClientCapabilities(params)

        val initialization = Gson().toJsonTree(params.initializationOptions)
        val options =
            try {
                ServerOptions.read(initialization)
            } catch (e: IllegalArgumentException) {
                return CompletableFuture.failedFuture(
                    ResponseErrorException(ResponseError(ResponseErrorCode.InvalidParams, e.message, null)),
                )
            }
        ServerOptions.unread(initialization).takeIf { it.isNotEmpty() }?.let {
            logger.warn("initialize: ignoring the fields of {} that the server does not read: {}", ServerOptions.KEY, it.joinToString())
        }
        folderXdk.set(FolderXdk(options.folderXdk, folderXdkInstallation))
        (adapter as? XdkAdapter)?.configure(options)

        if (adapter is XdkAdapter) {
            val folders = ClientPresentation.workspaceUris(params)
            val settings =
                CompilerSettings(folders, params.capabilities?.workspace?.configuration == true)
            synchronized(compilerSettings) {
                compilerSettings.set(settings)
                try {
                    val raw = CompilerConfiguration.initial(params.initializationOptions)
                    // before the first walk, which the workspace's indexing runs after this
                    adapter.excludeSources(CompilerConfiguration.exclusions(raw))
                    val model = CompilerConfiguration.buildModel(raw)
                    if (applyLibraryConfiguration(raw, folders, model)) {
                        // All source and binary inputs were validated and installed together.
                    } else if (model != null) {
                        val inputs = model.resolve(options.replaceLibraries)
                        gradleModel(inputs)
                        textDocumentService.refreshDependencies(XtcTextDocumentService.BUILD_CHANGED) {
                            adapter.replaceBuildInputs(inputs)
                        }
                    } else {
                        CompilerConfiguration
                            .modules(raw, folders, options.replaceLibraries)
                            ?.let(::replaceCompilerSourceModules)
                    }
                } catch (e: IllegalArgumentException) {
                    return CompletableFuture.failedFuture(
                        ResponseErrorException(
                            ResponseError(
                                ResponseErrorCode.InvalidParams,
                                "Invalid ${CompilerConfiguration.SECTION}: ${e.message}",
                                null,
                            ),
                        ),
                    )
                }
            }
        }

        val pull = adapter is XdkAdapter && params.capabilities?.textDocument?.diagnostic != null
        diagnosticCapabilities.set(
            DiagnosticCapabilities(
                pull,
                pull &&
                    params.capabilities
                        ?.textDocument
                        ?.diagnostic
                        ?.relatedDocumentSupport == true,
                pull && params.capabilities
                    ?.workspace
                    ?.diagnostics
                    ?.refreshSupport == true,
            ),
        )
        val workspaceEdits = params.capabilities?.workspace?.workspaceEdit
        editCapabilities.set(
            EditCapabilities(
                workspaceEdits?.documentChanges == true,
                workspaceEdits?.resourceOperations?.contains("rename") == true,
                params.capabilities
                    ?.workspace
                    ?.didChangeWatchedFiles
                    ?.dynamicRegistration == true,
                params.capabilities
                    ?.workspace
                    ?.didChangeWatchedFiles
                    ?.relativePatternSupport ==
                    true,
            ),
        )

        try {
            documentSynchronization.set(DocumentSynchronization.read(params))
        } catch (e: IllegalArgumentException) {
            return CompletableFuture.failedFuture(
                ResponseErrorException(
                    ResponseError(ResponseErrorCode.InvalidParams, e.message, null),
                ),
            )
        }
        val textCapabilities = params.capabilities?.textDocument
        resolveCapabilities.set(
            ResolveCapabilities(
                textCapabilities
                    ?.completion
                    ?.completionItem
                    ?.resolveSupport
                    ?.properties
                    ?.contains("documentation") == true,
                presentation.actionLiterals &&
                    textCapabilities?.codeAction?.dataSupport == true &&
                    textCapabilities.codeAction.resolveSupport
                        ?.properties
                        ?.contains("edit") ==
                    true,
                textCapabilities?.codeLens?.let {
                    it.resolveSupport?.properties?.contains("command") != false
                } == true,
                textCapabilities?.documentLink != null,
                textCapabilities
                    ?.inlayHint
                    ?.resolveSupport
                    ?.properties
                    ?.contains("tooltip") ==
                    true,
                params.capabilities
                    ?.workspace
                    ?.symbol
                    ?.resolveSupport
                    ?.properties
                    ?.contains("location.range") == true,
            ),
        )
        fileOperationCapabilities.set(params.capabilities?.workspace?.fileOperations)
        val tokenRequests =
            params.capabilities
                ?.textDocument
                ?.semanticTokens
                ?.requests
        val tokens =
            semanticTokensEnabled && AdapterCapability.SEMANTIC_TOKENS in adapter.capabilities
        tokenCapabilities.set(
            TokenCapabilities(
                tokens && tokenRequests?.range?.let { it.isRight || it.left == true } == true,
                tokens && tokenRequests?.full?.right?.delta == true,
                tokens && params.capabilities
                    ?.workspace
                    ?.semanticTokens
                    ?.refreshSupport == true,
            ),
        )

        readOnlyDocuments.configure(params.capabilities?.workspace?.textDocumentContent != null)
        val capabilities = buildServerCapabilities()

        val workspace = params.capabilities?.workspace
        refresh.configure(
            buildSet {
                if (diagnosticCapabilities.get().refresh) add(ClientRefresh.Feature.DIAGNOSTICS)
                if (tokenCapabilities.get().refresh) add(ClientRefresh.Feature.TOKENS)
                if (
                    workspace?.inlayHint?.refreshSupport == true &&
                    AdapterCapability.INLAY_HINT in adapter.capabilities
                ) {
                    add(ClientRefresh.Feature.INLAYS)
                }
                if (
                    workspace?.inlineValue?.refreshSupport == true &&
                    AdapterCapability.INLINE_VALUE in adapter.capabilities
                ) {
                    add(ClientRefresh.Feature.INLINE_VALUES)
                }
                if (
                    workspace?.codeLens?.refreshSupport == true &&
                    AdapterCapability.CODE_LENS in adapter.capabilities
                ) {
                    add(ClientRefresh.Feature.LENSES)
                }
                if (
                    workspace?.foldingRange?.refreshSupport == true &&
                    AdapterCapability.FOLDING_RANGE in adapter.capabilities
                ) {
                    add(ClientRefresh.Feature.FOLDING)
                }
            },
        )
        logger.info("initialize: Ecstasy Language Server initialized")

        // Health check before workspace indexing
        val healthy = adapter.healthCheck()
        if (!healthy) {
            logger.warn("initialize: adapter health check failed, skipping workspace indexing")
        } else {
            // Extract workspace folder paths and initialize workspace index
            val workspaceFolders =
                ClientPresentation.workspaceUris(params).mapNotNull { uri ->
                    runCatching { Path.of(URI(uri)).toString() }
                        .onFailure {
                            logger.warn("initialize: invalid workspace folder URI: {}", uri)
                        }.getOrNull()
                }

            // Extra source roots (XDK source trees, etc.) from init options, sysprop, or env.
            // Lets the indexer find modules whose sources live outside the user's open project.
            val extraRoots = SourceRootResolver.resolve(params.initializationOptions)
            val folders = (workspaceFolders + extraRoots).distinct()

            if (folders.isNotEmpty()) {
                if (params.workDoneToken != null) {
                    progress.track("Indexing workspace", params.workDoneToken, indexing)
                } else {
                    clientReady.thenRun {
                        progress.track("Indexing workspace", null, indexing)
                    }
                }
                try {
                    val scan =
                        adapter.initializeWorkspaceAsync(folders) { message, percent ->
                            logger.info(
                                "initialize: workspace indexing: {} ({}%)",
                                message,
                                percent,
                            )
                            progress.report(indexing, message, percent)
                        }
                    indexing.whenComplete { _, failure -> if (failure != null) scan.cancel(false) }
                    scan.whenComplete { _, failure ->
                        if (failure == null) {
                            indexing.complete(Unit)
                        } else {
                            indexing.completeExceptionally(failure)
                        }
                    }
                } catch (failure: Throwable) {
                    indexing.completeExceptionally(failure)
                    throw failure
                }
            }
        }

        // the version, with the bundled XDK's commit as its build metadata where it is known, for a client that checks its compiler
        val info = ServerInfo(NAME, listOfNotNull(version, xdkCommit).joinToString("+"))
        return CompletableFuture.completedFuture(InitializeResult(capabilities, info))
    }

    /**
     * LSP: initialized notification.
     *
     * Called after the client sends the `initialized` notification, signaling that the handshake is
     * complete and the server can send requests to the client. We use this to pull formatting
     * configuration from the client via `workspace/configuration`.
     */
    override fun initialized(params: InitializedParams?) {
        progress.initialized(supportsProgress.get())
        clientReady.complete(null)
        refresh.initialized()
        logger.info("initialized: handshake complete, requesting editor configuration")
        startupWarning?.let(::showWarning)
        if (
            editCapabilities
                .getAndUpdate {
                    it.copy(
                        fileWatchers = false,
                        resourceWatchers = it.resourceWatchers || it.fileWatchers,
                    )
                }.fileWatchers
        ) {
            registerFileWatcher()
            updateResourceWatchers()
        }
        loggers.override?.let {
            logger.info("initialized: log level {}, as {} sets it; the editor's log level does not apply", loggers.level(), it)
        }
        requestLogLevel()
        requestFormattingConfig()
        requestCompilerConfig()
        if (adapter is XdkAdapter) {
            val folders = compilerSettings.get().folders
            tellFolderXdk { listOfNotNull(folderXdk.get().warning(), folderXdk.get().notice(folders)) }
        } else {
            folderXdk.get().setting?.let {
                logger.warn(
                    "{}={} has no effect with the {} adapter, which compiles nothing",
                    "${ServerOptions.KEY}.folderXdk",
                    it,
                    adapter.displayName,
                )
            }
        }
    }

    /**
     * Tells the user of the XDK of the folders without a Gradle build ([FolderXdk]), what [messages] say of it, once the
     * server has read the XDK's files, which the first call starts ([FolderXdk.read]), off the reader thread, after what it
     * was asked to tell before.
     */
    private fun tellFolderXdk(messages: () -> List<MessageParams>) {
        if (adapter !is XdkAdapter) return
        synchronized(folderXdkMessages) {
            folderXdkMessages.set(
                folderXdkMessages
                    .get()
                    .thenAcceptBothAsync(folderXdk.get().read()) { _, _ -> messages().forEach { client?.showMessage(it) } }
                    .exceptionally { failure ->
                        logger.warn("folderXdk: cannot tell the XDK of the folders without a Gradle build", failure)
                        null
                    },
            )
        }
    }

    /** Completes once the client has been told what [tellFolderXdk] was asked to tell so far; for tests. */
    internal fun folderXdkTold(): CompletableFuture<Void> = folderXdkMessages.get()

    /** Apply explicit notification settings, or pull them from configuration-capable clients. */
    fun changeCompilerConfig(raw: Any?) {
        if (adapter !is XdkAdapter) return
        val value =
            try {
                if (CompilerConfiguration.presentationOnly(raw)) return
                CompilerConfiguration.changed(raw)
            } catch (e: IllegalArgumentException) {
                nextCompilerSettings()
                reportCompilerConfigError(e)
                return
            }
        val settings = nextCompilerSettings()
        if (value == null) requestCompilerConfig(settings) else applyCompilerConfig(value, settings)
    }

    private fun nextCompilerSettings(): CompilerSettings =
        synchronized(compilerSettings) {
            compilerSettings.updateAndGet { it.copy(revision = it.revision + 1) }
        }

    private fun requestCompilerConfig(settings: CompilerSettings = nextCompilerSettings()) {
        if (adapter !is XdkAdapter) return
        val currentClient = client ?: return
        if (settings.closed || !settings.canRequest) return
        currentClient
            .configuration(
                ConfigurationParams(
                    listOf(ConfigurationItem().apply { section = CompilerConfiguration.SECTION }),
                ),
            ).thenAccept { values -> applyCompilerConfig(values?.firstOrNull(), settings) }
            .exceptionally { failure ->
                logger.warn(
                    "workspace/configuration: compiler settings request failed: {}",
                    failure.message,
                )
                null
            }
    }

    private fun applyCompilerConfig(
        raw: Any?,
        settings: CompilerSettings,
    ) {
        synchronized(compilerSettings) {
            if (settings.closed || compilerSettings.get() !== settings) return
            val compiler = adapter as XdkAdapter
            val excluded = compiler.sourceExclusions()
            try {
                // first, so that a walk that the settings below run leaves out what they exclude
                compiler.excludeSources(CompilerConfiguration.exclusions(raw))
                val model = CompilerConfiguration.buildModel(raw)
                if (applyLibraryConfiguration(raw, settings.folders, model)) {
                    updateResourceWatchers()
                } else if (model != null) {
                    val inputs = model.resolve(replacesLibraries())
                    gradleModel(inputs)
                    textDocumentService.refreshDependencies(XtcTextDocumentService.BUILD_CHANGED) {
                        compiler.replaceBuildInputs(inputs)
                    }
                    updateResourceWatchers()
                } else if (CompilerConfiguration.automatic(raw)) {
                    gradleModel(null)
                    textDocumentService.refreshDependencies(XtcTextDocumentService.GRAPH_CHANGED) {
                        compiler.discoverSourceModules()
                    }
                    updateResourceWatchers()
                } else {
                    gradleModel(null)
                    CompilerConfiguration
                        .modules(raw, settings.folders, replacesLibraries())
                        ?.let(::replaceCompilerSourceModules)
                }
            } catch (e: IllegalArgumentException) {
                // the previous configuration stays, with what it excluded
                compiler.excludeSources(excluded)
                reportCompilerConfigError(e)
            }
        }
    }

    private fun applyLibraryConfiguration(
        raw: Any?,
        folders: List<String>,
        model: XdkBuildModel?,
    ): Boolean {
        val libraries = CompilerLibraries.read(raw, folders) ?: return false
        val compiler = adapter as XdkAdapter
        val explicit = CompilerConfiguration.modules(raw, folders, replacesLibraries())
        val evaluated =
            (model ?: if (libraries.modulePath == null) CompilerConfiguration.buildModel(raw, includeExplicit = true) else null)
                ?.resolve(replacesLibraries())
        gradleModel(evaluated)
        val inputs =
            XdkBuildModel.Inputs(
                explicit ?: if (model !=
                    null
                ) {
                    evaluated!!.modules
                } else {
                    compiler.sourceModuleInputs()
                },
                evaluated?.binaries.orEmpty(),
                composite = explicit == null && model != null,
                xdks = if (explicit == null && model != null) evaluated?.xdks.orEmpty() else emptyMap(),
            )
        val replacement = inputs.copy(binaries = libraries.resolve(inputs.binaries))
        val automatic = model == null && explicit == null && CompilerConfiguration.automatic(raw)
        textDocumentService.refreshDependencies(XtcTextDocumentService.BUILD_CHANGED) {
            compiler.replaceBuildInputs(replacement, automatic) + if (automatic) compiler.discoverSourceModules() else emptySet()
        }
        return true
    }

    /** Shows [message] to the user as a warning, when a client is connected. */
    internal fun showWarning(message: String) {
        client?.showMessage(MessageParams(MessageType.Warning, message))
    }

    /** Shows [message] to the user as information, when a client is connected. */
    internal fun showInfo(message: String) {
        client?.showMessage(MessageParams(MessageType.Info, message))
    }

    /**
     * Shows the message of a code action's [ClientPresentation.OUTSIDE_USES] command, its one argument, which the
     * client runs after the action's edit.
     */
    internal fun showOutsideUses(params: ExecuteCommandParams): CompletableFuture<Any> {
        val message =
            when (val value = params.arguments.orEmpty().singleOrNull()) {
                is String -> value
                is JsonPrimitive -> value.takeIf { it.isString }?.asString
                else -> null
            } ?: return CompletableFuture.failedFuture(
                ResponseErrorException(
                    ResponseError(ResponseErrorCode.InvalidParams, "${params.command} takes the message to show", null),
                ),
            )
        showInfo(message)
        return CompletableFuture.completedFuture(null)
    }

    private fun reportCompilerConfigError(failure: IllegalArgumentException) {
        val message =
            "Invalid ${CompilerConfiguration.SECTION}; previous source configuration retained: ${failure.message}"
        logger.warn(message)
        client?.showMessage(MessageParams(MessageType.Error, message))
    }

    /**
     * Asks the client for the level of the server's own loggers, its `xtc.server.logLevel`, and sets them to it at once,
     * unless `-Dxtc.logLevel` or `XTC_LOG_LEVEL` keeps them at theirs ([ServerLoggers]). A client without the setting
     * leaves them at theirs, and so does an invalid level, with a warning.
     */
    fun requestLogLevel() {
        if (!loggers.editable || !presentation.workspaceConfiguration || compilerSettings.get().closed) return
        val c = client ?: return
        val revision = loggers.request()
        val item = ConfigurationItem().apply { section = ConfigurationSections.LOG_LEVEL }
        c
            .configuration(ConfigurationParams(listOf(item)))
            .thenAccept { results ->
                loggers.accept(revision, results?.firstOrNull()) { level, before ->
                    logger.info("workspace/configuration: log level {}, as the editor sets it; it was {}", level, before)
                }
            }.exceptionally { failure ->
                logger.warn("Invalid or unavailable log level; it stays {}: {}", loggers.level(), failure.message)
                null
            }
    }

    /**
     * Request formatting configuration from the client via `workspace/configuration`.
     *
     * Sends a request for section `"xtc.formatting"`. The client (e.g., `XtcLanguageClient` in
     * IntelliJ) responds with IntelliJ Code Style settings. The response is parsed into an
     * [FormattingConfig] and stored as [editorFormattingConfig].
     */
    fun requestFormattingConfig() {
        if (!presentation.workspaceConfiguration || compilerSettings.get().closed) return
        val c = client ?: return
        val revision = formattingState.request()
        val item = ConfigurationItem().apply { section = ConfigurationSections.FORMATTING }
        c
            .configuration(ConfigurationParams(listOf(item)))
            .thenAccept { results ->
                if (
                    formattingState.accept(revision, results?.firstOrNull()) {
                        adapter.editorFormattingConfig = it
                    }
                ) {
                    logger.info(
                        "workspace/configuration: effective formatting config={}",
                        editorFormattingConfig,
                    )
                }
            }.exceptionally { failure ->
                logger.warn(
                    "Invalid or unavailable formatting configuration; previous values retained: {}",
                    failure.message,
                )
                null
            }
    }

    private fun logServerBanner() {
        val pid = ProcessHandle.current().pid()
        logger.info("initialize: ========================================")
        logger.info("initialize: Ecstasy Language Server v{} (pid={})", version, pid)
        logger.info("initialize: Backend: {}", adapter.displayName)
        logger.info("initialize: Built: {} from commit {} ({})", buildTime, commit, branch)
        logger.info("initialize: Bundled XDK built from commit {} ({})", xdkBuild.commit ?: "?", xdkBuild.branch ?: "?")
        logger.info("initialize: ========================================")
    }

    private fun logWorkspaceFolders(params: InitializeParams) {
        val folders = params.workspaceFolders
        if (!folders.isNullOrEmpty()) {
            logger.info("initialize: workspace folders: {}", folders.map { it.uri })
        } else {
            logger.info("initialize: no workspace folders provided")
        }
    }

    /**
     * Log client feature declarations, independently of the selected adapter. Provider availability
     * is defined by [AdapterCapability] and [buildServerCapabilities].
     */
    private fun logClientCapabilities(params: InitializeParams) {
        val td = params.capabilities?.textDocument
        val supportedFeatures =
            listOfNotNull(
                td?.hover?.let { "hover" },
                td?.completion?.let { "completion" },
                td?.definition?.let { "definition" },
                td?.declaration?.let { "declaration" },
                td?.typeDefinition?.let { "typeDefinition" },
                td?.implementation?.let { "implementation" },
                td?.references?.let { "references" },
                td?.documentSymbol?.let { "documentSymbol" },
                td?.formatting?.let { "formatting" },
                td?.rangeFormatting?.let { "rangeFormatting" },
                td?.onTypeFormatting?.let { "onTypeFormatting" },
                td?.rename?.let { "rename" },
                td?.codeAction?.let { "codeAction" },
                td?.semanticTokens?.let { "semanticTokens" },
                td?.documentHighlight?.let { "documentHighlight" },
                td?.selectionRange?.let { "selectionRange" },
                td?.foldingRange?.let { "foldingRange" },
                td?.signatureHelp?.let { "signatureHelp" },
                td?.inlayHint?.let { "inlayHint" },
                td?.documentLink?.let { "documentLink" },
                td?.codeLens?.let { "codeLens" },
                td?.typeHierarchy?.let { "typeHierarchy" },
                td?.callHierarchy?.let { "callHierarchy" },
                td?.linkedEditingRange?.let { "linkedEditingRange" },
                td?.synchronization?.let { "synchronization" },
                td?.publishDiagnostics?.let { "publishDiagnostics" },
                td?.diagnostic?.let { "diagnostic" },
            )
        if (supportedFeatures.isNotEmpty()) {
            logger.info("initialize: client capabilities: {}", supportedFeatures.joinToString(", "))
        }
    }

    /**
     * Build the server capabilities that we advertise to the client.
     *
     * Each provider corresponds to a method handled by the selected adapter. Optional response
     * fields are negotiated separately through [ClientPresentation] and the resolve options.
     */
    private fun buildServerCapabilities(): ServerCapabilities =
        ServerCapabilities().apply {
            positionEncoding = "utf-16"
            experimental =
                buildMap {
                    put(XtcProtocol.CAPABILITY, XtcProtocol.VERSION)
                    if (adapter is XdkAdapter) {
                        put("xtcRenameProposal", 1)
                        put("xtcFileMoveProposal", 1)
                    }
                }
            if (usesPullDiagnostics) {
                diagnosticProvider =
                    DiagnosticRegistrationOptions(true, true).apply {
                        identifier = PULL_DIAGNOSTICS_IDENTIFIER
                        workDoneProgress = true
                    }
            }
            textDocumentSync = Either.forRight(synchronization.capabilities())

            // --- Core navigation (treesitter) ---
            hoverProvider = Either.forLeft(true)
            completionProvider =
                CompletionOptions().apply {
                    triggerCharacters = listOf(".", ":", "<")
                    resolveProvider = resolvesCompletionDocumentation
                }
            if (presentation.inlineCompletion && AdapterCapability.INLINE_COMPLETION in adapter.capabilities) {
                inlineCompletionProvider = Either.forLeft(true)
            }
            definitionProvider = Either.forLeft(true)
            referencesProvider =
                if (adapter is XdkAdapter) {
                    Either.forRight(ReferenceOptions().apply { workDoneProgress = true })
                } else {
                    Either.forLeft(true)
                }
            documentSymbolProvider = Either.forLeft(true)

            // --- Structural features (treesitter) ---
            documentHighlightProvider = Either.forLeft(true)
            selectionRangeProvider = Either.forLeft(true)
            foldingRangeProvider = Either.forLeft(true)

            // --- Editing features (treesitter) ---
            renameProvider =
                Either.forRight(
                    RenameOptions().apply {
                        prepareProvider = true
                        workDoneProgress = true
                    },
                )
            // the kinds, as VS Code enables Organize Imports, its key and the editor menu's Refactor and Source Action
            // entries only for a provider that declares theirs
            codeActionProvider =
                if (!presentation.codeActions) {
                    Either.forLeft(false)
                } else {
                    Either.forRight(CodeActionOptions(CODE_ACTION_KINDS).apply { resolveProvider = resolvesCodeActionEdit })
                }
            // a client of legacy commands applies code actions through the server; one of literals runs a safe delete's
            // message on modules outside the workspace after its edit
            val actions = AdapterCapability.CODE_ACTION in adapter.capabilities
            val commands =
                listOfNotNull(
                    ClientPresentation.APPLY_CODE_ACTION.takeIf { actions && !presentation.actionLiterals && presentation.applyEdit },
                    ClientPresentation.OUTSIDE_USES.takeIf { actions && presentation.actionLiterals && adapter is XdkAdapter },
                )
            if (commands.isNotEmpty()) executeCommandProvider = ExecuteCommandOptions(commands)
            documentFormattingProvider = Either.forLeft(true)
            documentRangeFormattingProvider =
                Either.forRight(DocumentRangeFormattingOptions().apply { rangesSupport = true })
            documentOnTypeFormattingProvider =
                DocumentOnTypeFormattingOptions("\n").apply {
                    moreTriggerCharacter = listOf("}", ";", ")")
                }
            if (AdapterCapability.INLAY_HINT in adapter.capabilities) {
                inlayHintProvider =
                    if (resolvesInlayHintTooltip) {
                        Either.forRight(
                            InlayHintRegistrationOptions().apply { resolveProvider = true },
                        )
                    } else {
                        Either.forLeft(true)
                    }
            }

            if (AdapterCapability.INLINE_VALUE in adapter.capabilities) {
                inlineValueProvider = Either.forLeft(true)
            }

            // documentLinkProvider: URLs in comments / string literals.
            // See TreeSitterAdapter.getDocumentLinks for the matcher.
            documentLinkProvider = DocumentLinkOptions(resolvesDocumentLinkTarget)

            signatureHelpProvider =
                SignatureHelpOptions(
                    if (adapter is XdkAdapter) listOf("(", ",", "[") else listOf("(", ","),
                )

            // Semantic tokens: enabled by default. Disable with -Plsp.semanticTokens=false if
            // needed.
            val semanticTokensSetting =
                System.getProperty(ServerProperties.SEMANTIC_TOKENS)?.let { "system property ${ServerProperties.SEMANTIC_TOKENS}=$it" }
                    ?: System.getenv(SEMANTIC_TOKENS_ENV)?.let { "environment $SEMANTIC_TOKENS_ENV=$it" }
                    ?: "build property lsp.semanticTokens=${buildInfo.getProperty("lsp.semanticTokens", "true")}"
            if (
                semanticTokensEnabled && AdapterCapability.SEMANTIC_TOKENS in adapter.capabilities
            ) {
                logger.info(
                    "semantic tokens ENABLED via {} ({} types, {} modifiers)",
                    semanticTokensSetting,
                    SemanticTokenLegend.tokenTypes.size,
                    SemanticTokenLegend.tokenModifiers.size,
                )
                semanticTokensProvider =
                    SemanticTokensWithRegistrationOptions().apply {
                        legend =
                            SemanticTokensLegend(
                                SemanticTokenLegend.tokenTypes,
                                SemanticTokenLegend.tokenModifiers,
                            )
                        full =
                            if (tokenCapabilities.get().delta) {
                                Either.forRight(SemanticTokensServerFull(true))
                            } else {
                                Either.forLeft(true)
                            }
                        if (tokenCapabilities.get().range) range = Either.forLeft(true)
                    }
            } else {
                logger.warn("semantic tokens DISABLED via {}", semanticTokensSetting)
            }

            // --- Workspace features ---
            workspaceSymbolProvider =
                if (resolvesWorkspaceSymbolRange) {
                    Either.forRight(WorkspaceSymbolOptions(true))
                } else {
                    Either.forLeft(true)
                }
            if (adapter is XdkAdapter) {
                workspace =
                    WorkspaceServerCapabilities().apply {
                        fileOperations =
                            FileOperationsServerCapabilities().apply {
                                val filters =
                                    FileOperationOptions(
                                        listOf(
                                            FileOperationFilter(
                                                FileOperationPattern("**/*.x"),
                                                "file",
                                            ),
                                            FileOperationFilter(
                                                FileOperationPattern("**").apply {
                                                    matches = "folder"
                                                },
                                                "file",
                                            ),
                                        ),
                                    )
                                val client = fileOperationCapabilities.get()
                                if (client?.willRename == true && supportsVersionedEdits) {
                                    willRename = filters
                                }
                                if (client?.willCreate == true) willCreate = filters
                                if (client?.willDelete == true) willDelete = filters
                                if (client?.didRename == true) didRename = filters
                                if (client?.didCreate == true) didCreate = filters
                                if (client?.didDelete == true) didDelete = filters
                            }
                        textDocumentContent = readOnlyDocuments.options()
                        workspaceFolders =
                            WorkspaceFoldersOptions().apply {
                                supported = true
                                changeNotifications = Either.forRight(true)
                            }
                    }
            }

            // Code lenses: Run action on module declarations (TreeSitterAdapter)
            codeLensProvider = CodeLensOptions(resolvesCodeLensCommand)

            // Linked editing: rename-on-type for same-name identifiers (same-file,
            // TreeSitterAdapter)
            linkedEditingRangeProvider = Either.forLeft(true)

            // Advertise only operations implemented by the selected backend.
            if (AdapterCapability.HOVER !in adapter.capabilities) hoverProvider = null
            if (AdapterCapability.COMPLETION !in adapter.capabilities) completionProvider = null
            if (AdapterCapability.DEFINITION !in adapter.capabilities) definitionProvider = null
            if (AdapterCapability.REFERENCES !in adapter.capabilities) referencesProvider = null
            if (AdapterCapability.DOCUMENT_SYMBOL !in adapter.capabilities) {
                documentSymbolProvider = null
            }
            if (AdapterCapability.DOCUMENT_HIGHLIGHT !in adapter.capabilities) {
                documentHighlightProvider = null
            }
            if (AdapterCapability.SELECTION_RANGE !in adapter.capabilities) {
                selectionRangeProvider = null
            }
            if (AdapterCapability.FOLDING_RANGE !in adapter.capabilities) {
                foldingRangeProvider = null
            }
            if (
                AdapterCapability.RENAME !in adapter.capabilities ||
                (adapter is XdkAdapter && !supportsVersionedEdits)
            ) {
                renameProvider = null
            }
            if (AdapterCapability.CODE_ACTION !in adapter.capabilities) codeActionProvider = null
            if (AdapterCapability.FORMATTING !in adapter.capabilities) {
                documentFormattingProvider = null
            }
            if (AdapterCapability.RANGE_FORMATTING !in adapter.capabilities) {
                documentRangeFormattingProvider = null
            }
            if (AdapterCapability.ON_TYPE_FORMATTING !in adapter.capabilities) {
                documentOnTypeFormattingProvider = null
            }
            if (AdapterCapability.DOCUMENT_LINK !in adapter.capabilities) {
                documentLinkProvider = null
            }
            if (AdapterCapability.SIGNATURE_HELP !in adapter.capabilities) {
                signatureHelpProvider = null
            }
            if (AdapterCapability.WORKSPACE_SYMBOL !in adapter.capabilities) {
                workspaceSymbolProvider = null
            }
            if (AdapterCapability.CODE_LENS !in adapter.capabilities) codeLensProvider = null
            if (AdapterCapability.LINKED_EDITING !in adapter.capabilities) {
                linkedEditingRangeProvider = null
            }

            // Compiler semantic navigation.
            if (AdapterCapability.TYPE_DEFINITION in adapter.capabilities) {
                typeDefinitionProvider = Either.forLeft(true)
            }
            if (AdapterCapability.DECLARATION in adapter.capabilities) {
                declarationProvider = Either.forLeft(true)
            }
            if (AdapterCapability.IMPLEMENTATION in adapter.capabilities) {
                implementationProvider = Either.forLeft(true)
            }
            if (AdapterCapability.TYPE_HIERARCHY in adapter.capabilities) {
                typeHierarchyProvider = Either.forLeft(true)
            }
            if (AdapterCapability.CALL_HIERARCHY in adapter.capabilities) {
                callHierarchyProvider = Either.forLeft(true)
            }
        }

    override fun shutdown(): CompletableFuture<Any> {
        logger.info("shutdown: shutting down Ecstasy Language Server")
        shutdownRequested.set(true)
        close()
        return CompletableFuture.completedFuture(null)
    }

    /** Release resources on both a protocol shutdown and an abrupt transport disconnect. */
    override fun close() {
        val alreadyClosed =
            synchronized(compilerSettings) {
                compilerSettings.getAndUpdate { it.copy(closed = true) }.closed
            }
        if (alreadyClosed) return
        clientReady.cancel(false)
        indexing.cancel(false)
        discoveryRefresh.close()
        health.close()
        agentTools.close()
        debugSessions.close()
        embeddedRuns.close()
        heapReports.close()
        formattingState.close()
        resourceFileWatchers.close()
        refresh.close()
        readOnlyDocuments.close()
        clientTrace.close()
        progress.close()
        partialResults.close()
        editCapabilities.set(EditCapabilities())
        adapter.use {
            textDocumentService.close()
        }
    }

    override fun exit() {
        logger.info("exit: exiting Ecstasy Language Server")
        try {
            close()
        } finally {
            onExit(if (shutdownRequested.get()) 0 else 1)
        }
    }

    override fun getTextDocumentService(): TextDocumentService = textDocumentService

    override fun getWorkspaceService(): WorkspaceService = workspaceService

    // =========================================================================
    // Custom Ecstasy LSP Methods
    // =========================================================================
    //
    // LSP allows servers to define custom methods beyond the standard protocol.
    // Custom methods use the @JsonRequest annotation with a method name. Those that the
    // IntelliJ plugin calls are declared, with their annotations, by lang/protocol's
    // XtcServerProtocol, which this class implements: an override must not repeat the
    // annotation, as lsp4j's endpoint refuses a method name that it finds twice.
    //
    // Convention: Custom methods should be prefixed with the language/server name
    // to avoid collisions (e.g., "xtc/health check", "xtc/getModuleInfo").
    //
    // How it works:
    // 1. Client sends JSON-RPC request: {"jsonrpc":"2.0","id":1,"method":"xtc/health check"}
    // 2. LSP4J routes to the annotated method via reflection
    // 3. Method returns CompletableFuture with the response
    // 4. Response sent back: {"jsonrpc":"2.0","id":1,"result":{...}}
    //
    // IntelliJ/LSP4IJ: Use LanguageServerManager to send custom requests:
    //   languageServer.sendRequest("xtc/healthCheck", null)
    //
    // VS Code: Use sendRequest on the LanguageClient:
    //   client.sendRequest("xtc/healthCheck")
    //
    // =========================================================================

    /** Effective immutable inputs for host configuration views and explicit override creation. */
    override fun compilerSourceModules(): CompletableFuture<List<SourceModuleConfiguration>> =
        supplyAsync(
            "xtc/compilerSourceModules",
            "effective inputs",
        ) {
            (adapter as? XdkAdapter)
                ?.effectiveSourceModules()
                ?.map { it.toProtocol() }
                .orEmpty()
        }

    /**
     * The declarations that [query] asks for, as Go to Symbol finds them, the workspace's own first, then the
     * libraries', each with its qualified name; with [exact], only those that it names exactly. Each part comes closest
     * first: a name that is the one asked for, then one that starts with it, then the rest, each by qualified name and
     * place, so that the same query gets the same order. The modules whose declarations it can't know are the answer's
     * too ([Found.unasked]).
     */
    internal fun symbols(
        query: String,
        exact: Boolean = false,
    ): CompletableFuture<Found<QualifiedSymbol>> {
        val asked = SymbolQuery(query).name
        val closest =
            compareBy<SymbolInfo>({ matchRank(it.name, asked) }, { it.qualifiedName }, { it.location.uri }, { it.location.startLine })

        fun qualified(
            symbols: List<SymbolInfo>,
            library: Boolean,
        ): List<QualifiedSymbol> =
            symbols
                .filter { !exact || it.isNamed(query) }
                .sortedWith(closest)
                .map { QualifiedSymbol(it.name, it.qualifiedName, it.kind.toLsp(), it.location.toLsp(), library) }
        val libraries = supplyAsync("library symbols", query) { qualified(adapter.findLibrarySymbols(query, all = true), library = true) }
        val own = compiler.foundSymbolsAsync(query)
        return own
            .thenCombine(libraries) { found, others -> Found(qualified(found.items, library = false) + others, found.unasked) }
            .cancelling(own)
    }

    /**
     * The uses in the workspace of the declaration whose name is at [position] in the document at [uri], the workspace's or
     * a library's, and the modules that may have more ([Found.unasked]), which Find Usages answers with none at all.
     */
    internal fun uses(
        uri: String,
        position: Position,
    ): CompletableFuture<Found<Location>> {
        val uses = compiler.foundUsesAsync(uri, position.line, position.character)
        return uses.thenApply { found -> Found(found.items.map { it.toLsp() }, found.unasked) }.cancelling(uses)
    }

    /** What keeps sources of the workspace from being compiled, which an editor shows on their open documents. */
    internal fun uncompiled(): XdkAdapter.Uncompiled = compiler.uncompiled()

    private val compiler: XdkAdapter
        get() = adapter as? XdkAdapter ?: throw UnsupportedOperationException("the ${adapter.displayName} adapter compiles nothing")

    /** This answer, whose cancel reaches the [request] that it is made of. */
    private fun <T> CompletableFuture<T>.cancelling(request: CompletableFuture<*>): CompletableFuture<T> =
        also { it.whenComplete { _, _ -> request.cancel(false) } }

    /**
     * The text of the document at [uri] that the server's answers are of ([XdkAdapter.sourceText]), or null for one that it
     * can't read.
     */
    internal fun sourceText(uri: String): String? = XdkLibrarySources.fileOf(uri)?.let { (adapter as? XdkAdapter)?.sourceText(it) }

    override fun endOfLine(params: TextDocumentIdentifier): CompletableFuture<String?> =
        supplyAsync("xtc/endOfLine", params.uri.substringAfterLast('/'), { it ?: "none" }) {
            EditorConfig.endOfLine(params.uri, editorFormattingConfig)
        }

    /**
     * Modules under the given folders that import the current source graph, directly or through each other.
     * Nothing is installed: the host adds the ones it wants to its explicit source modules.
     */
    override fun discoverConsumers(params: DiscoverConsumersParams): CompletableFuture<ConsumerDiscovery> {
        val roots = params.roots.map { XdkSources.file(it) }
        if (roots.isEmpty() || roots.any { it == null || !it.isDirectory }) {
            return CompletableFuture.failedFuture(
                ResponseErrorException(ResponseError(ResponseErrorCode.InvalidParams, "Expected file URIs of existing folders", null)),
            )
        }
        return supplyAsync(
            "xtc/discoverConsumers",
            params.roots.joinToString(),
            { "${it.modules.size} consumers, ${it.conflicts.size} conflicts" },
        ) {
            val found = (adapter as? XdkAdapter)?.discoverConsumers(roots.filterNotNull())
            ConsumerDiscovery(
                found?.modules.orEmpty().map { it.toProtocol() },
                found?.conflicts.orEmpty().map { it.toProtocol() },
            )
        }
    }

    /** Embedded build: compiles into memory through the compiler queue, and writes the modules when asked to. */
    override fun build(params: BuildParams): CompletableFuture<BuildResponse> = embeddedRuns.build(params)

    /**
     * Embedded run: builds the module, then runs it in the execution worker JVM. Output and the exit are
     * reported as `xtc/runOutput` and `xtc/runExited` notifications for the client-chosen run ID.
     */
    override fun run(params: RunParams): CompletableFuture<RunResponse> = embeddedRuns.run(params)

    /** Runs a module as `xtc/run` does, for a tool in this process, [client], which hears of the run in the client's place. */
    internal fun run(
        params: RunParams,
        client: XtcClientProtocol,
    ): CompletableFuture<RunResponse> = embeddedRuns.run(params) { client }

    /** The workspace's folders. */
    internal fun folders(): List<File> = compilerSettings.get().folders.mapNotNull { XdkSources.file(it) }

    /** The files that the client has open, with their text there ([XtcTextDocumentService.openFiles]). */
    internal fun openFiles(): Map<File, OpenFile> = textDocumentService.openFiles()

    /** Opens [document] for a tool, unless the client has it open; whether it did ([XtcTextDocumentService.openUnlessOpen]). */
    internal fun openDocument(document: TextDocumentItem): Boolean = textDocumentService.openUnlessOpen(document)

    /** Closes the document at [uri] that a tool opened at [version] ([XtcTextDocumentService.close]). */
    internal fun closeDocument(
        uri: String,
        version: Int,
    ) = textDocumentService.close(uri, version)

    /**
     * The text of the document at [uri] that the server's answers are of ([XdkAdapter.sourceText]), or null for one that it
     * can't read.
     */
    internal fun sourceText(uri: String): String? = XdkLibrarySources.fileOf(uri)?.let { (adapter as? XdkAdapter)?.sourceText(it) }

    private val agentTools = AgentTools(this) { version }

    override fun agentTool(params: AgentToolParams): CompletableFuture<AgentToolResult> = agentTools.call(params)

    /** Off the thread that reads the client's messages, as the tools first look at the workspace's files. */
    override fun agentServer(params: AgentServerParams): CompletableFuture<AgentServerResult> =
        CompletableFuture.supplyAsync({ agentTools.serve(params) }, Thread::startVirtualThread)

    /** The Run lenses of one document, for clients that mark the same lines elsewhere, such as IntelliJ's gutter. */
    override fun runLenses(params: TextDocumentIdentifier): CompletableFuture<List<RunLens>> =
        supplyAsync("xtc/runLenses", params.uri, { "${it.size} lenses" }) {
            (adapter as? XdkAdapter)?.runLensLines(params.uri).orEmpty().map { (module, line) -> RunLens(module, line) }
        }

    /**
     * The tests of each source module, from its latest compilation, as trees under the module: a test's selector is
     * what a run's `tests` take to run it alone ([RunParams.tests]). A module no editor has opened has them from the
     * workspace pull's compile, which this brings up to date as a pull does.
     */
    override fun tests(): CompletableFuture<List<ModuleTests>> =
        supplyAsync("xtc/tests", "test modules") {
            (adapter as? XdkAdapter)
                ?.testsAsync()
                ?.join()
                .orEmpty()
                .map { it.toProtocol() }
        }

    override fun stopRun(params: StopRunParams): CompletableFuture<Boolean> = CompletableFuture.completedFuture(embeddedRuns.stop(params))

    /** The editor's text of the document at [uri] changed: the breakpoints of a debugged program built from it move with its lines. */
    internal fun sourceChanged(uri: String): CompletableFuture<Void> = embeddedRuns.sourceChanged(uri)

    /** Process IDs of the live execution workers, for tests. */
    internal fun runWorkerPids(): List<Long> = embeddedRuns.workerPids()

    /** The command line of each live execution worker, by process ID, for tests. */
    internal fun runWorkerCommands(): Map<Long, List<String>> = embeddedRuns.workerCommands()

    /** Console input for a run, or its end. False when no such run is building or running. */
    override fun runInput(params: RunInputParams): CompletableFuture<Boolean> =
        CompletableFuture.completedFuture(embeddedRuns.input(params))

    /**
     * Starts a Debug Adapter Protocol session carried by this connection: its messages travel as `xtc/debugMessage`
     * notifications in both directions, and a launch builds and runs the module as `xtc/run` does.
     */
    override fun debugStart(): CompletableFuture<DebugSessionResponse> = CompletableFuture.completedFuture(debugSessions.start())

    /** One DAP message from the client to a debug session. */
    override fun debugMessage(params: DebugMessageParams) = debugSessions.receive(params)

    /** Ends a debug session, which stops the program it launched. */
    override fun debugEnd(params: DebugSessionParams) = debugSessions.end(params)

    /** Starts a debug session for [client], one in this process, which asks the session itself, with no DAP messages. */
    internal fun debug(client: XtcDebugClient): DebugSession = debugSessions.open(client)

    /** Hosts opting into this extension own persistence and undo of explicit graph replacements. */
    override fun renameProposal(params: RenameParams): CompletableFuture<RenameProposal?> = textDocumentService.renameProposal(params)

    /**
     * The compiled code of the module [name]'s methods named [method], or of all of them ([XdkAdapter.compiledCodeAsync]),
     * from memory, with no build or file; null for an adapter that does not compile.
     */
    internal fun compiledCode(
        name: String,
        method: String?,
    ): CompletableFuture<XdkCompiledCode?>? = (adapter as? XdkAdapter)?.compiledCodeAsync(name, method)

    /**
     * The members of the type that [type] names in the module-colon form, declared in [uri], at private access or at public
     * ([XdkAdapter.typeMembersAsync]), from memory, with no build or file; null for an adapter that does not compile.
     */
    internal fun typeMembers(
        type: String,
        uri: String,
        private: Boolean,
    ): CompletableFuture<XdkTypeMembers?>? = (adapter as? XdkAdapter)?.typeMembersAsync(type, uri, private)

    /**
     * The problems of [text], a whole module's source that no file holds, named [name] in their locations, compiled apart
     * from the workspace ([XdkAdapter.checkSourceAsync]); null for an adapter that does not compile.
     */
    internal fun checkSource(
        text: String,
        name: String,
    ): CompletableFuture<List<Diagnostic>>? = (adapter as? XdkAdapter)?.checkSourceAsync(text, name)

    /** xtc/rename's proposal and the compiler's, whose notes it does not show ([XtcTextDocumentService.provedRename]). */
    internal fun provedRename(params: RenameParams): CompletableFuture<ProvedRename?> = textDocumentService.provedRename(params)

    override fun renameFilesProposal(params: RenameFilesParams): CompletableFuture<RenameProposal?> =
        textDocumentService.renameFilesProposal(params)

    /**
     * Custom health check method that clients can call to verify the server is working.
     *
     * Returns a map with:
     * - healthy: boolean - overall health status
     * - version: string - server version
     * - adapter: string - active adapter name
     * - backend: string - backend type (mock, treesitter, compiler)
     * - message: string - human-readable status message
     *
     * Usage from client: Send JSON-RPC request with method "xtc/health check"
     *
     * NOTE: Called at runtime via JSON-RPC by LSP clients (e.g., IntelliJ plugin, VS Code
     * extension) sending a request with method "xtc/health check". LSP4J dispatches via reflection.
     */
    override fun languageServiceStatus(): CompletableFuture<Map<String, Any?>> =
        CompletableFuture.completedFuture(
            mapOf(
                "adapter" to adapter.displayName,
                "embeddedExecution" to (adapter is XdkAdapter),
                "version" to version,
                "xdkCommit" to (xdkCommit ?: "?"),
                "pid" to ProcessHandle.current().pid(),
                "runtime" to System.getProperty("java.runtime.version"),
                "jvmOptions" to ManagementFactory.getRuntimeMXBean().inputArguments.filter { it.startsWith("-X") },
                "logs" to ServerLogs.status(),
                // the level of the server's own loggers, and the -D option or environment variable that keeps it, if any
                "logLevel" to loggers.status(),
                "textSynchronization" to if (synchronization.incremental) "incremental" else "full",
                "serverSaveFormatting" to
                    (synchronization.formatOnSave && synchronization.waitUntil),
                "saveHookSupported" to synchronization.waitUntil,
                "formatting" to editorFormattingConfig,
                "semanticTokens" to
                    (
                        semanticTokensEnabled &&
                            AdapterCapability.SEMANTIC_TOKENS in adapter.capabilities
                    ),
                "capabilities" to buildServerCapabilities(),
                "bundledXdk" to
                    if (adapter is XdkAdapter) {
                        mapOf("readOnly" to true, "modules" to XdkLibraries.packagedResources)
                    } else {
                        null
                    },
                "compilerLibraries" to (adapter as? XdkAdapter)?.libraryConfiguration(),
                // the bundled libraries that the workspace's own modules replace, as the XVM repository's replace them all
                "replacedLibraries" to (adapter as? XdkAdapter)?.replacedLibraries().orEmpty().sorted(),
                "replacedFolders" to (adapter as? XdkAdapter)?.replacedFolders().orEmpty(),
                // the folders that build and run with Gradle, as the server builds and runs only with the bundled XDK, and why
                "gradleFolders" to (adapter as? XdkAdapter)?.gradleFolders().orEmpty(),
                // the XDK of the folders without a Gradle build, and those that build with it while it is not the bundled one
                "folderXdk" to (adapter as? XdkAdapter)?.let { folderXdk.get().status(compilerSettings.get().folders) },
                // the Gradle project of each source module, which the client runs its tasks in, from the build model
                "gradleProjects" to gradleProjects.get().toSortedMap(),
                "compilerQueue" to (adapter as? XdkAdapter)?.compilerQueueSnapshot(),
                // the runs it still tracks, builds, programs and test runs, which is none once each, and its program, ended
                "embeddedRuns" to embeddedRuns.tracked(),
                // what the server is still answering, but this request, which an idle server has none of
                "openRequests" to openRequests.values.filter { it != "xtc/languageServiceStatus" }.sorted(),
                // the documents whose current diagnostics the client has still to pull, which a pushing server has none of
                "unreportedDiagnostics" to if (usesPullDiagnostics) textDocumentService.unreportedDiagnostics() else emptyList(),
                // when the server received each file's latest watched-file event, by URI, which a client that changed the
                // file on disk compares with the time of its change
                "watchedFileChanges" to workspaceService.receivedFileChanges(),
                "heap" to health.heapStatus(),
                // the latest minute in which the server worked, as its activity line logged it
                "activity" to health.activity(),
                // the latest lines the server logged about its heap and its compile queue, oldest first
                "health" to health.events(),
            ),
        )

    /**
     * Whether the server has work in hand that a client may be waiting for: the client's requests it has received and
     * not answered, this one left out, and its compiler's jobs, running, queued or waiting out their debounce, after
     * which it refreshes the diagnostics. A client that waits for something to change, such as an editor's test, can
     * tell from it that nothing on the server's side is coming.
     */
    override fun busy(): CompletableFuture<Map<String, Any?>> {
        val queue = (adapter as? XdkAdapter)?.compilerQueueSnapshot().orEmpty()

        fun size(key: String) = (queue[key] as? Int) ?: 0
        return CompletableFuture.completedFuture(
            mapOf(
                "requests" to answering(openRequests),
                "compilerJobs" to size("runningSize") + size("queueSize") + size("debouncingSize"),
            ),
        )
    }

    override fun heapReport(params: HeapReportParams?): CompletableFuture<HeapReportResponse> {
        val dump = params?.dump == true
        RequestLog.started(
            logger,
            "xtc/heapReport",
            "walking the caches" + if (dump) ", after a full collection, a heap dump and its parse" else "",
        )
        val started = TimeSource.Monotonic.markNow()
        return heapReports.report(dump, params?.keepDump == true).whenComplete { response, failure ->
            val elapsed = started.elapsedNow()
            if (failure == null) {
                RequestLog.ended(logger, "xtc/heapReport", response.summary, elapsed, failed = false)
            } else {
                logger.warn("xtc/heapReport: failed after {}", elapsed, failure)
            }
        }
    }

    /** The server's own heap report roots, which follow the adapter's: its documents, then the rest of its services. */
    private fun heapRoots(): List<HeapRoot> =
        textDocumentService.heapRoots +
            listOf(
                HeapRoot(HeapRoot.DOCUMENTS, "", "read-only documents", listOf(readOnlyDocuments)),
                HeapRoot(HeapRoot.REMAINDER, "", "adapter", listOf(adapter)),
                HeapRoot(HeapRoot.REMAINDER, "", "text documents", listOf(textDocumentService)),
                HeapRoot(HeapRoot.REMAINDER, "", "workspace", listOf(workspaceService)),
                HeapRoot(HeapRoot.REMAINDER, "", "server", listOf(this)),
            )

    override fun exportLogs(): CompletableFuture<Map<String, String>> =
        supplyAsync("xtc/exportLogs", "bounded server log archive") {
            ServerLogs.export(languageServiceStatus().join())
        }

    @JsonRequest("xtc/healthCheck")
    fun healthCheck(): CompletableFuture<Map<String, Any>> =
        supplyAsync(
            "xtc/healthCheck",
            "",
            { result -> result.toString() },
        ) {
            val healthy = adapter.healthCheck()
            mapOf(
                "healthy" to healthy,
                "version" to version,
                "xdkCommit" to (xdkCommit ?: "?"),
                "adapter" to adapter.displayName,
                "buildTime" to buildTime,
                "message" to
                    if (healthy) "Ecstasy Language Server is healthy" else "Health check failed",
            )
        }

    /**
     * Register source file watchers (and workspace resource changes in compiler mode). This enables
     * the client to notify us when Ecstasy files are created, changed, or deleted on disk (outside
     * the editor), which we use to keep the workspace index up to date.
     */
    private fun registerFileWatcher() {
        val currentClient = client ?: return
        val watcherOptions =
            DidChangeWatchedFilesRegistrationOptions(
                listOf(
                    FileSystemWatcher(
                        Either.forLeft(if (adapter is XdkAdapter) "**/*" else "**/*.x"),
                        WatchKind.Create + WatchKind.Change + WatchKind.Delete,
                    ),
                ),
            )
        val registration =
            Registration(
                "xtc-file-watcher",
                "workspace/didChangeWatchedFiles",
                watcherOptions,
            )
        currentClient.registerCapability(RegistrationParams(listOf(registration))).whenComplete {
            _,
            failure,
            ->
            if (failure == null) {
                logger.info("initialized: registered file watcher for **/*.x")
            } else {
                logger.warn("initialized: client rejected file watcher registration", failure)
            }
        }
    }

    // =========================================================================
    // Helper Methods
    // =========================================================================

    fun changeCompilerWorkspaceFolders(
        added: List<String>,
        removed: List<String>,
    ) {
        val compiler = adapter as? XdkAdapter ?: return
        synchronized(compilerSettings) {
            compilerSettings.updateAndGet { settings ->
                settings.copy(
                    folders = (settings.folders.filterNot { it in removed } + added).distinct(),
                    revision = settings.revision + 1,
                )
            }
        }
        compiler.updateWorkspaceFolders(added, removed)
        folderDiscovery = discoveryRefresh.request()
        // the notice names only the added folders
        tellFolderXdk { listOfNotNull(folderXdk.get().notice(added)) }
    }

    /**
     * Completes once the walk for the workspace folders added last has finished. Workspace-wide requests wait for it,
     * so they see those folders; a folder can be large, so it is walked off the reader thread.
     */
    internal fun folderDiscovery(): CompletableFuture<Void> = folderDiscovery

    /**
     * Applies file events that can change module membership before the next message is read, reading only the
     * files and folders they name, so a request sent after them sees them. A walk of the whole workspace then
     * follows in the background, for anything the watcher missed; it changes the graph only if it finds a
     * difference, and nothing waits for it.
     */
    fun refreshCompilerDiscovery(uris: Collection<String>) {
        val compiler = adapter as? XdkAdapter ?: return
        if (compilerSettings.get().closed) return
        try {
            if (textDocumentService.refreshDependencies(XtcTextDocumentService.GRAPH_CHANGED) { compiler.applyFileEvents(uris) }) {
                updateResourceWatchers()
            } else {
                logger.info("Source discovery changed while applying {} file events; the workspace walk applies them", uris.size)
            }
        } catch (failure: IllegalArgumentException) {
            reportCompilerConfigError(failure)
        } catch (failure: IOException) {
            logger.warn("Source discovery failed; keeping previous graph: {}", failure.message)
        }
        discoveryRefresh.request()
    }

    /** Completes once every requested rediscovery has finished, for tests that need the new graph. */
    internal fun discoveryIdle(): CompletableFuture<Void> = discoveryRefresh.idle()

    /**
     * Scans without any lock, then adopts the scan under the document lock only if nothing it read changed;
     * an edit during the walk means scanning again.
     */
    private fun rediscover() {
        val compiler = adapter as? XdkAdapter ?: return
        try {
            repeat(MAX_RESCANS) {
                if (compilerSettings.get().closed) return
                val scan = compiler.scanDiscoveredSources() ?: return
                if (textDocumentService.refreshDependencies(XtcTextDocumentService.GRAPH_CHANGED, scan.install)) {
                    updateResourceWatchers()
                    return
                }
            }
            logger.info("Source discovery changed during {} rescans; the next file event retries", MAX_RESCANS)
        } catch (failure: IllegalArgumentException) {
            reportCompilerConfigError(failure)
        } catch (failure: IOException) {
            logger.warn("Source discovery failed; keeping previous graph: {}", failure.message)
        }
    }

    private fun updateResourceWatchers() {
        val compiler = adapter as? XdkAdapter ?: return
        val currentClient = client ?: return
        if (!editCapabilities.get().resourceWatchers) return
        val folders = compilerSettings.get().folders.mapNotNull { XdkSources.file(it)?.toPath() }
        val external =
            compiler
                .inputWatchRoots()
                .filter { root ->
                    folders.none { root.toPath().startsWith(it) }
                }.mapTo(linkedSetOf()) { it.toURI().toString() }
        resourceFileWatchers.update(
            currentClient,
            external,
            editCapabilities.get().relativeWatchPatterns,
        )
    }

    fun refreshForFile(uri: String): Unit = textDocumentService.refreshForFile(uri)

    /** Host API; project discovery/configuration is separate from installing matching artifacts. */
    fun replaceCompilerDependencies(dependencies: List<XdkDependency>) {
        val compiler = adapter as? XdkAdapter ?: error("Compiler dependencies require XdkAdapter")
        textDocumentService.refreshDependencies(XtcTextDocumentService.LIBRARIES_CHANGED) {
            compiler.replaceDependencies(dependencies)
        }
    }

    /**
     * Host-supplied source roots/edges enable automatic dependency builds on editor/file events.
     */
    fun replaceCompilerSourceModules(modules: List<XdkSourceModule>) {
        val compiler = adapter as? XdkAdapter ?: error("Compiler source modules require XdkAdapter")
        textDocumentService.refreshDependencies(XtcTextDocumentService.GRAPH_CHANGED) {
            compiler.replaceSourceModules(modules)
        }
        updateResourceWatchers()
    }

    fun publishDiagnostics(
        uri: String,
        diagnostics: List<Diagnostic>,
        version: Int? = null,
    ) {
        if (usesPullDiagnostics) return
        val currentClient = client ?: return
        val options = presentation
        val lspDiagnostics =
            diagnostics.map {
                it.toLsp(uri).apply {
                    if (!options.diagnosticRelatedInformation) relatedInformation = null
                    tags = tags?.filter(options.diagnosticTags::contains)?.ifEmpty { null }
                }
            }
        currentClient.publishDiagnostics(
            PublishDiagnosticsParams(
                uri,
                lspDiagnostics,
                version.takeIf { options.diagnosticVersions },
            ),
        )
    }
}
